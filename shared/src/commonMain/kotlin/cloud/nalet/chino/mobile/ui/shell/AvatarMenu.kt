package cloud.nalet.chino.mobile.ui.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import cloud.nalet.chino.mobile.data.addons.Contribution
import cloud.nalet.chino.mobile.data.addons.menuItemName
import cloud.nalet.chino.mobile.ui.components.Avatar
import cloud.nalet.chino.mobile.ui.components.personPresses
import cloud.nalet.chino.mobile.ui.slots.slotIcon
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder2
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoFg2
import cloud.nalet.chino.mobile.ui.theme.ChinoMono
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import cloud.nalet.chino.mobile.ui.theme.ChinoSurface
import cloud.nalet.chino.mobile.ui.theme.ChinoSurfaceHi
import com.composables.icons.lucide.Download
import com.composables.icons.lucide.ListVideo
import com.composables.icons.lucide.LogOut
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Settings
import com.composables.icons.lucide.User

/*
 * The avatar in the top bar and the menu under it (the specification, chino,
 * figure 2.7 and section 2.4.1; change 2.C1), drawn as the design system's
 * user menu is for a touch screen: who is signed in, account, the downloads
 * where the phone keeps them, the watch history, and settings,
 * the pages the server's addons offer in a group of their own (19.5.5), and
 * sign out last, set apart under a rule.
 *
 * It opens 4 dp under the bar, as figure 2.7 draws it, its right edge on
 * the avatar's. It closes with a tap outside it or on the avatar, with Back
 * and with Esc. With a keyboard the arrow keys move between its items, round
 * from the last to the first; the focus goes into the menu as it opens and
 * back to the avatar as it closes, as Android moves it between windows.
 */

/** The avatar for a screen reader: whose it is, and what it opens (2.8,
 *  change 2.C9). */
internal fun userMenuName(displayName: String): String = "$displayName, user menu"

/** Whether the avatar's menu is open, as a screen reader says it. */
internal const val MENU_EXPANDED = "expanded"
internal const val MENU_COLLAPSED = "collapsed"

/** The words of the menu's items (2.8). */
internal const val MENU_ACCOUNT = "account"
internal const val MENU_DOWNLOADS = "downloads"
internal const val MENU_WATCH_HISTORY = "watch history"
internal const val MENU_SETTINGS = "settings"
internal const val MENU_SIGN_OUT = "sign out"

/**
 * [displayName]'s avatar, a button that opens the menu under it. [pages] are
 * the addons' pages in the server's order; none, and their group isn't there.
 * [signOutEnabled] is false while a sign-out runs. [barFoot] is where the bar
 * ends, in the window's pixels: the menu opens under it.
 */
@Composable
internal fun AvatarMenu(
    displayName: String,
    email: String,
    pages: List<Contribution>,
    onAccount: () -> Unit,
    onSettings: () -> Unit,
    /** Opens the downloads, under account; null where the menu has none. */
    onDownloads: (() -> Unit)? = null,
    /** Opens the watch history (16.C29), after the downloads; null where the menu has none. */
    onWatchHistory: (() -> Unit)? = null,
    onPage: (Contribution) -> Unit,
    onSignOut: () -> Unit,
    signOutEnabled: Boolean = true,
    size: Dp = 36.dp,
    /** The square a finger touches, the avatar in its middle: a phone's
     *  48 dp (2.C3). The menu's right edge is on the avatar's. */
    touch: Dp = size,
    barFoot: Float = Float.NaN,
    /** Whether it is open, where that is kept beyond this avatar: the
     *  shell's, so that the menu stays open as the phone turns and the bar
     *  is drawn anew. */
    openState: androidx.compose.runtime.MutableState<Boolean>? = null,
) {
    val density = LocalDensity.current
    val own = remember { mutableStateOf(false) }
    var open by (openState ?: own)
    // The window, and where the avatar ends in it; the system's bars and
    // cutouts, which the menu keeps clear of.
    var window by remember { mutableStateOf(IntSize.Zero) }
    val safe = WindowInsets.safeDrawing
    val insetStart = safe.getLeft(density, LayoutDirection.Ltr)
    val insetEnd = safe.getRight(density, LayoutDirection.Ltr)
    val insetBottom = safe.getBottom(density)
    var avatarFoot by remember { mutableFloatStateOf(Float.NaN) }
    val leave: () -> Unit = { open = false }
    Box(contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(touch)
                .clickable(role = Role.Button) { open = !open }
                // One name for the two: the avatar's own is whose it is.
                .clearAndSetSemantics {
                    contentDescription = userMenuName(displayName)
                    // Whether it is open, said as its state, and what opens
                    // or closes it.
                    stateDescription = if (open) MENU_EXPANDED else MENU_COLLAPSED
                    if (open) collapse { leave(); true } else expand { open = true; true }
                },
            contentAlignment = Alignment.Center,
        ) {}
        // The avatar, which the menu opens under.
        Box(
            modifier = Modifier
                .onGloballyPositioned { at ->
                    window = at.findRootCoordinates().size
                    avatarFoot = at.localToRoot(Offset(0f, at.size.height.toFloat())).y
                }
                // The button says whose it is.
                .clearAndSetSemantics {},
        ) {
            Avatar(displayName = displayName, email = email, size = size)
        if (open) {
            // Under the bar where it is known, else under the avatar.
            val top = if (barFoot.isNaN() || avatarFoot.isNaN()) avatarFoot else maxOf(barFoot, avatarFoot)
            val gap = with(density) { MENU_GAP.roundToPx() } + if (top.isNaN()) 0 else (top - avatarFoot).toInt()
            val position = remember(density, gap, insetStart, insetEnd) {
                with(density) { UnderTheAvatar(gap = gap, margin = MENU_MARGIN.roundToPx(), left = insetStart, right = insetEnd) }
            }
            // The window's width and its height under the bar, inside the
            // system's bars: the menu keeps within them, and scrolls where it
            // doesn't fit.
            val room = if (window == IntSize.Zero || top.isNaN()) DpSize.Unspecified else with(density) {
                DpSize((window.width - insetStart - insetEnd).toDp(), (window.height - top - insetBottom).toDp())
            }
            // Focusable: Back and Esc reach it, and a tap outside it closes it
            // rather than pressing what is under it.
            Popup(popupPositionProvider = position, onDismissRequest = leave, properties = PopupProperties(focusable = true)) {
                MenuSheet(name = userMenuName(displayName), room = room, onEsc = leave) {
                    WhoIsSignedIn(displayName, email)
                    MenuGroup {
                        MenuItem(Lucide.User, MENU_ACCOUNT, onClick = { open = false; onAccount() })
                        if (onDownloads != null) MenuItem(Lucide.Download, MENU_DOWNLOADS, onClick = { open = false; onDownloads() })
                        if (onWatchHistory != null) MenuItem(Lucide.ListVideo, MENU_WATCH_HISTORY, onClick = { open = false; onWatchHistory() })
                        MenuItem(Lucide.Settings, MENU_SETTINGS, onClick = { open = false; onSettings() })
                    }
                    if (pages.isNotEmpty()) {
                        MenuGroup { pages.forEach { page -> AddonPageItem(page, onClick = { open = false; onPage(page) }) } }
                    }
                    MenuGroup {
                        MenuItem(Lucide.LogOut, MENU_SIGN_OUT, onClick = { open = false; onSignOut() }, enabled = signOutEnabled)
                    }
                }
            }
        }
        }
    }
}

/** The menu's sheet: one square surface under the avatar, at least as wide as
 *  figure 2.7 draws it, named for a screen reader by its avatar. */
@Composable
private fun MenuSheet(name: String, room: DpSize, onEsc: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val focus = LocalFocusManager.current
    val within = if (room == DpSize.Unspecified) DpSize(MENU_MAX_WIDTH, Dp.Infinity) else {
        DpSize(
            width = min(MENU_MAX_WIDTH, (room.width - MENU_MARGIN * 2).coerceAtLeast(0.dp)),
            height = (room.height - MENU_GAP - MENU_MARGIN).coerceAtLeast(0.dp),
        )
    }
    Surface(
        shape = RectangleShape,
        color = ChinoSurface,
        border = BorderStroke(1.dp, ChinoBorder2),
        shadowElevation = 8.dp,
        modifier = Modifier
            // A window of its own: the app's root sees no tap on it.
            .personPresses()
            .semantics { paneTitle = name }
            .onPreviewKeyEvent { e ->
                val does: (() -> Unit)? = when (e.key) {
                    Key.Escape -> onEsc
                    // One after the other, and round at either end.
                    Key.DirectionDown -> ({ focus.moveFocus(FocusDirection.Next) })
                    Key.DirectionUp -> ({ focus.moveFocus(FocusDirection.Previous) })
                    else -> null
                }
                if (does != null && e.type == KeyEventType.KeyDown) does()
                does != null
            },
    ) {
        Column(
            modifier = Modifier
                .width(IntrinsicSize.Max)
                .widthIn(min = min(MENU_WIDTH, within.width), max = within.width)
                .heightIn(max = within.height)
                .verticalScroll(rememberScrollState()),
            content = content,
        )
    }
}

/** Who is signed in: the name and, quieter, the email address - not where
 *  there is none, or where it is the name already. Heard as one. */
@Composable
private fun WhoIsSignedIn(displayName: String, email: String) {
    Column(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(displayName, color = ChinoFg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        if (email.isNotBlank() && email != displayName) Text(email, color = ChinoMuted, fontSize = 12.sp)
    }
}

/** Items that belong together, under a rule of their own. */
@Composable
private fun MenuGroup(items: @Composable ColumnScope.() -> Unit) {
    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(ChinoBorder2))
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), content = items)
}

/** A page's item: its icon, its title, and the addon's name, quieter, at its
 *  end - heard as "discover · Sample addon". */
@Composable
internal fun AddonPageItem(page: Contribution, onClick: () -> Unit) =
    MenuItem(slotIcon(page.icon), page.title, onClick = onClick, end = page.addonTitle, said = menuItemName(page))

/**
 * One of the menu's items: its icon, its [word] in the mono face, and [end],
 * quieter, at its end; heard as [said]. A finger high; its words wrap as the
 * text grows, and the item grows with them.
 */
@Composable
private fun MenuItem(
    icon: ImageVector,
    word: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    end: String? = null,
    said: String = word,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .background(if (focused) ChinoSurfaceHi else Color.Transparent)
            .drawBehind { if (focused) drawRect(ChinoCloudBlue, size = Size(2.dp.toPx(), size.height)) }
            .clickable(interactionSource = interaction, indication = LocalIndication.current, enabled = enabled, role = Role.Button, onClick = onClick)
            .let { item ->
                if (end == null) item else item.clearAndSetSemantics {
                    contentDescription = said
                    role = Role.Button
                    onClick { onClick(); true }
                }
            }
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = if (focused) ChinoFg2 else ChinoMuted, modifier = Modifier.size(18.dp))
        Layout(
            content = {
                Text(word, color = if (focused) ChinoFg else ChinoFg2, fontSize = 14.sp, style = ChinoMono)
                if (end != null) Text(end, color = ChinoMuted, fontSize = 14.sp, style = ChinoMono)
            },
            measurePolicy = WordAndEnd,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * An item's word, and the words at its end: the word at the start and the
 * end's at the end, as wide as they are where they fit. Where they don't, the
 * end's words keep at least three eighths of the width, and both wrap. The
 * menu is as wide as its widest item's words side by side.
 */
private object WordAndEnd : MeasurePolicy {
    private const val GAP = 12

    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val gap = GAP.dp.roundToPx()
        val room = constraints.maxWidth
        val word = measurables[0]
        val end = measurables.getOrNull(1)
        val endWidth = end?.let { e ->
            val wants = e.maxIntrinsicWidth(Constraints.Infinity)
            if (room == Constraints.Infinity) wants else minOf(wants, maxOf(room * 3 / 8, room - gap - word.maxIntrinsicWidth(Constraints.Infinity)))
        } ?: 0
        val wordRoom = if (room == Constraints.Infinity) room else maxOf(0, room - if (end != null) endWidth + gap else 0)
        val w = word.measure(Constraints(maxWidth = wordRoom))
        val e = end?.measure(Constraints(maxWidth = endWidth))
        val width = if (room == Constraints.Infinity) w.width + (e?.let { gap + it.width } ?: 0) else maxOf(constraints.minWidth, room)
        val height = maxOf(w.height, e?.height ?: 0).coerceIn(constraints.minHeight, constraints.maxHeight)
        return layout(width, height) {
            w.placeRelative(0, (height - w.height) / 2)
            e?.placeRelative(width - e.width, (height - e.height) / 2)
        }
    }

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
        measurables.sumOf { it.maxIntrinsicWidth(height) } + (measurables.size - 1) * GAP.dp.roundToPx()

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
        measurables.sumOf { it.minIntrinsicWidth(height) } + (measurables.size - 1) * GAP.dp.roundToPx()
}

/** As wide as figure 2.7 draws the menu, and wider for longer words up to the
 *  design system's 20 rem. */
private val MENU_WIDTH = 248.dp
private val MENU_MAX_WIDTH = 320.dp

/** Under the bar, and to the window's edges. */
private val MENU_GAP = 4.dp
private val MENU_MARGIN = 8.dp

/**
 * Where the menu opens: [gap] under the avatar - under the bar, where the
 * avatar ends above the bar's foot - its end on the avatar's, the right edge
 * where people read from the left, and never nearer than [margin] to the
 * window's sides, inside what the system's bars and cutouts take of them on
 * the [left] and the [right]. In pixels.
 */
internal class UnderTheAvatar(
    private val gap: Int,
    private val margin: Int,
    private val left: Int = 0,
    private val right: Int = 0,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.right - popupContentSize.width else anchorBounds.left
        return IntOffset(
            x.coerceAtMost(windowSize.width - right - margin - popupContentSize.width).coerceAtLeast(left + margin),
            anchorBounds.bottom + gap,
        )
    }
}
