package cloud.nalet.chino.mobile.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.nalet.chino.mobile.data.devices.AskedBy
import cloud.nalet.chino.mobile.ui.devices.iconOf

/** The words of the line that says who just asked (14.10). */
internal object FromDeviceWords {
    const val ANOTHER = "from another device"

    fun from(name: String): String = "from ${shownSender(name)}"
}

/** A sender's name is cut after this many characters. */
private const val SENDER_SHOWN = 32

/** A bar wider than this has the line at its right, else under the title. */
internal val FROM_BESIDE_TITLE: Dp = 480.dp

/** [name] as the line shows it. */
internal fun shownSender(name: String): String {
    var at = 0
    var characters = 0
    while (at < name.length && characters < SENDER_SHOWN) {
        at += if (name[at].isHighSurrogate() && at + 1 < name.length && name[at + 1].isLowSurrogate()) 2 else 1
        characters++
    }
    return if (at < name.length) name.substring(0, at) + "…" else name
}

/** Who asked for what just happened, with the icon of the device's kind, in
 *  [lines] at most. A screen reader says it as it appears. */
@Composable
internal fun FromDeviceLine(by: AskedBy, modifier: Modifier = Modifier, lines: Int = 1) {
    Row(
        modifier = modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(iconOf(by.kind.orEmpty()), contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
        Text(
            text = if (by.name.isEmpty()) FromDeviceWords.ANOTHER else FromDeviceWords.from(by.name),
            color = Color.White,
            fontSize = 14.sp,
            maxLines = lines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A top bar's title with the line of [from]: at the right of a bar wider than
 *  [FROM_BESIDE_TITLE], in one line, else under the title, where it may take
 *  two. */
@Composable
internal fun RowScope.TitleAndFrom(barWidth: Dp, from: AskedBy?, title: @Composable (Modifier) -> Unit) {
    if (from != null && barWidth > FROM_BESIDE_TITLE) {
        title(Modifier.weight(1f))
        FromDeviceLine(from, Modifier.widthIn(max = barWidth * 0.45f))
    } else {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            title(Modifier)
            from?.let { FromDeviceLine(it, lines = 2) }
        }
    }
}

/** Runs [action] at every press in what it is put on, taking nothing from it. */
internal fun Modifier.onAnyPress(action: () -> Unit): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) action()
        }
    }
}
