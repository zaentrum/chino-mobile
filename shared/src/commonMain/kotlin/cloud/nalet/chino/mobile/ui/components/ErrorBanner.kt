package cloud.nalet.chino.mobile.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.X
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.nalet.chino.mobile.data.auth.RenewalPauses
import cloud.nalet.chino.mobile.ui.theme.ChinoErrorBg
import cloud.nalet.chino.mobile.ui.theme.ChinoErrorBorder
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoRed

/**
 * The design system's error banner (its strip, state error): a red bar of
 * 3 dp down its left edge, a thin red border, the error's dark red fill, the
 * error's glyph - a cross - before [text] in the body face, and [action]
 * after it, a quiet button. Announced as it appears.
 */
@Composable
fun ErrorBanner(
    text: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: () -> Unit = {},
    /** A quiet cross at its end that puts it away; null: none. */
    onDismiss: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .background(ChinoErrorBg)
            .border(1.dp, ChinoErrorBorder, RectangleShape),
    ) {
        Box(modifier = Modifier.width(3.dp).fillMaxHeight().background(ChinoRed))
        Row(
            modifier = Modifier.weight(1f).padding(start = 13.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ErrorGlyph(modifier = Modifier.padding(top = 3.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = text,
                    color = ChinoFg,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                )
                if (action != null) {
                    val press = {
                        RenewalPauses.personPressed()
                        onAction()
                    }
                    QuietButton(label = action, onClick = press, height = 32.dp, modifier = Modifier.align(Alignment.End))
                }
            }
        }
        if (onDismiss != null) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .align(Alignment.CenterVertically)
                    .clickable(role = Role.Button, onClick = onDismiss)
                    .semantics { contentDescription = DISMISS },
                contentAlignment = Alignment.Center,
            ) {
                Icon(imageVector = Lucide.X, contentDescription = null, tint = ChinoMuted, modifier = Modifier.size(16.dp))
            }
        }
    }
}

/** The cross's name for a screen reader. */
internal const val DISMISS = "dismiss"

/** The design system's glyph for an error: a cross, 14 dp, square ends. */
@Composable
private fun ErrorGlyph(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(14.dp)) {
        val unit = size.width / 12f
        val stroke = 1.5f * unit
        drawLine(ChinoRed, Offset(2.75f * unit, 2.75f * unit), Offset(9.25f * unit, 9.25f * unit), stroke, StrokeCap.Square)
        drawLine(ChinoRed, Offset(9.25f * unit, 2.75f * unit), Offset(2.75f * unit, 9.25f * unit), stroke, StrokeCap.Square)
    }
}
