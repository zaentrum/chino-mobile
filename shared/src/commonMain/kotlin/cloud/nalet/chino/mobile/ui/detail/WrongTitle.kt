package cloud.nalet.chino.mobile.ui.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupPositionProvider
import cloud.nalet.chino.mobile.data.WrongShown
import cloud.nalet.chino.mobile.data.model.WrongState
import cloud.nalet.chino.mobile.ui.addons.announcePolitely
import cloud.nalet.chino.mobile.ui.components.ActionMenu
import cloud.nalet.chino.mobile.ui.components.ActionMenuItem
import cloud.nalet.chino.mobile.ui.components.CARD_MENU_GUTTER
import cloud.nalet.chino.mobile.ui.components.TITLE_ACTION_HEIGHT
import cloud.nalet.chino.mobile.ui.theme.ChinoFg2
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.Flag
import com.composables.icons.lucide.Lucide

/*
 * Wrong movie, wrong show, wrong episode (docs/chino title actions 6.5.5,
 * change 6.C31): the menu at the end of a title's row and of an episode's
 * actions line, and its one item. What a press did stands in the item, and
 * nowhere else on the page.
 */

/** The item's words for a title of [itemKind]; null for one without it. */
internal fun wrongKind(itemKind: String?): String? = when (itemKind) {
    "movie" -> "wrong movie"
    "series" -> "wrong show"
    "episode" -> "wrong episode"
    else -> null
}

/** The item's whole text: "wrong movie", "wrong movie · reported",
 *  "wrong movie · reported · not sent". */
internal fun wrongItemText(kind: String, shown: WrongShown): String = listOfNotNull(
    kind,
    shown.state.word,
    "not sent".takeIf { shown.notSent },
).joinToString(" · ")

/** The icon before the item's text: a check for a reported title, a flag for
 *  every other state. */
internal fun wrongIcon(shown: WrongShown): ImageVector = if (shown.state == WrongState.Reported) Lucide.Check else Lucide.Flag

/** The menu's button, and the menu, for a screen reader: the title's name, or
 *  an episode's code. */
internal fun moreForName(name: String): String = "more for $name"

/** What a title's page does about it, where the server takes the word. */
internal class WrongActions(
    /** Whether the title or episode [id] has the menu now. */
    val offered: (id: String) -> Boolean,
    val shown: (id: String) -> WrongShown,
    val press: (id: String) -> Unit,
)

/**
 * The menu's button, three small squares, one title action square, and under
 * it the menu while [open]. A press on the item asks at once and leaves the
 * menu open; closed, the button has the focus again.
 */
@Composable
internal fun WrongButton(
    /** The item's words ([wrongKind]). */
    kind: String,
    /** The title's name, or the episode's code. */
    name: String,
    shown: WrongShown,
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    onPress: () -> Unit,
) {
    val button = remember { FocusRequester() }
    val more = moreForName(name)
    // The menu's anchor, one square in the row.
    Box {
        Box(
            modifier = Modifier
                .size(TITLE_ACTION_HEIGHT)
                .focusRequester(button)
                .clickable(role = Role.Button) { onOpenChange(true) }
                .semantics { contentDescription = more },
            contentAlignment = Alignment.Center,
        ) {
            Icon(imageVector = MoreSquares, contentDescription = null, tint = ChinoFg2, modifier = Modifier.size(16.dp))
        }
        if (open) {
            // Pressed in this opening: a screen reader is told what the item
            // says from then on.
            var pressed by remember { mutableStateOf(false) }
            val text = wrongItemText(kind, shown)
            if (pressed) LaunchedEffect(text) { announcePolitely(text) }
            ActionMenu(
                position = rememberButtonMenuPosition(),
                onDismiss = {
                    onOpenChange(false)
                    button.requestFocus()
                },
                modifier = Modifier.semantics { paneTitle = more },
            ) {
                ActionMenuItem(
                    label = text,
                    icon = wrongIcon(shown),
                    onClick = {
                        pressed = true
                        onPress()
                    },
                    // Said again as it changes. On the words' own node: Android
                    // tells of a live region's words, not of a text under it.
                    labelModifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }
}

@Composable
private fun rememberButtonMenuPosition(): PopupPositionProvider {
    val density = LocalDensity.current
    val safe = WindowInsets.safeDrawing
    val direction = LocalLayoutDirection.current
    val left = safe.getLeft(density, direction)
    val top = safe.getTop(density)
    val right = safe.getRight(density, direction)
    val bottom = safe.getBottom(density)
    return remember(density, left, top, right, bottom) {
        with(density) { ButtonMenuPosition(MENU_DROP.roundToPx(), CARD_MENU_GUTTER.roundToPx(), left, top, right, bottom) }
    }
}

/**
 * Where a button's menu opens: [gap] under it, its end on the button's end;
 * moved in where it would reach past the window's [gutter] or the system's
 * bars, and over the button where there is no room under it. Asked again as
 * the window or the button changes, as when the phone turns. In pixels.
 */
internal class ButtonMenuPosition(
    private val gap: Int,
    private val gutter: Int,
    private val left: Int = 0,
    private val top: Int = 0,
    private val right: Int = 0,
    private val bottom: Int = 0,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val end = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.right - popupContentSize.width else anchorBounds.left
        val x = end.coerceAtMost(windowSize.width - right - gutter - popupContentSize.width).coerceAtLeast(left + gutter)
        val under = anchorBounds.bottom + gap
        val y = if (under + popupContentSize.height <= windowSize.height - bottom - gutter) {
            under
        } else {
            (anchorBounds.top - gap - popupContentSize.height).coerceAtLeast(top + gutter)
        }
        return IntOffset(x, y)
    }
}

/** How far under its button the menu starts. */
private val MENU_DROP = 4.dp

/** The action menu's three small squares, as the web draws them. */
private val MoreSquares: ImageVector by lazy {
    ImageVector.Builder(name = "chino.more", defaultWidth = 16.dp, defaultHeight = 16.dp, viewportWidth = 16f, viewportHeight = 16f)
        .apply {
            for (x in listOf("2", "6.75", "11.5")) {
                addPath(pathData = PathParser().parsePathString("M$x,7 h2.5 v2.5 h-2.5 Z").toNodes(), fill = SolidColor(Color.Black))
            }
        }
        .build()
}
