package cloud.nalet.chino.mobile.ui.devices

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.ui.auth.CLOSE
import cloud.nalet.chino.mobile.ui.components.SystemBackHandler
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder2
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoMono
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import cloud.nalet.chino.mobile.ui.theme.ChinoSurfaceHi
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.Lucide

/**
 * The player's panel of audio and subtitles for another device, without the
 * timing: its rows and names, the marks as the device says them. A tap asks
 * the device for the track and closes the panel.
 */
@Composable
internal fun TracksPanel(view: ControlsView, title: RemoteTitle, onClose: () -> Unit) {
    val bar = LocalAppContainer.current.deviceBar
    SystemBackHandler(enabled = true, onBack = onClose)
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(SCRIM)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose)
                .semantics { contentDescription = CLOSE },
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = PANEL_MAX)
                .fillMaxWidth()
                .heightIn(max = maxHeight - TOP_LEFT)
                .background(ChinoSurfaceHi)
                .border(1.dp, ChinoBorder2)
                // Every touch on the panel is its own: none closes it.
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
                .windowInsetsPadding(WindowInsets.navigationBars)
                .testTag(TRACKS_PANEL_TAG)
                .verticalScroll(rememberScrollState())
                .selectableGroup()
                .padding(vertical = 4.dp),
        ) {
            fun choose(press: () -> Unit) {
                press()
                onClose()
            }
            if (title.audio.isNotEmpty()) {
                Heading(AUDIO_HEADING)
                title.audio.forEach { row ->
                    TrackRow(row.label, selected = view.audio == row.name, detail = row.detail) {
                        choose { bar.ask(view.audioAsk(row)) }
                    }
                }
            }
            if (title.hasSubtitles) Subtitles(view, title) { name -> choose { bar.ask(view.subtitleAsk(name)) } }
        }
    }
}

@Composable
private fun Subtitles(view: ControlsView, title: RemoteTitle, choose: (name: String?) -> Unit) {
    val menu = remember(title, view.subtitle) { remoteMenu(title, view.subtitle) }
    val marked = markedSubtitle(menu, view.subtitle)
    var more by remember(title) { mutableStateOf(menu.more.any { it.name == marked }) }
    Heading(SUBTITLES_HEADING)
    TrackRow(SUBTITLES_NONE, selected = marked == null) { choose(null) }
    menu.top.forEach { row -> TrackRow(row.label, selected = marked == row.name) { choose(row.name) } }
    if (menu.more.isEmpty()) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { more = !more }
            .semantics {
                role = Role.Button
                stateDescription = if (more) "open" else "closed"
            }
            .heightIn(min = ROW)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Dot(shown = false)
        Text(text = MORE_LANGUAGES, color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Icon(
            imageVector = if (more) Lucide.ChevronDown else Lucide.ChevronRight,
            contentDescription = null,
            tint = ChinoMuted,
            modifier = Modifier.size(16.dp),
        )
    }
    if (more) menu.more.forEach { row -> TrackRow(row.label, selected = marked == row.name) { choose(row.name) } }
}

@Composable
private fun Heading(text: String) {
    Text(
        text = text,
        color = ChinoMuted,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        style = ChinoMono,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** One row of a single-choice menu, as the player's: the picked one blue
 *  behind a small filled dot; the others keep the dot's room. */
@Composable
private fun TrackRow(text: String, selected: Boolean, detail: String? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = ROW)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Dot(shown = selected)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = text,
                color = if (selected) ChinoCloudBlue else Color.White,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            )
            detail?.let { Text(text = it, color = ChinoMuted, fontSize = 11.sp, lineHeight = 14.sp) }
        }
    }
}

@Composable
private fun Dot(shown: Boolean) {
    Box(modifier = Modifier.width(16.dp).height(18.dp), contentAlignment = Alignment.CenterStart) {
        if (shown) Box(modifier = Modifier.size(6.dp).background(ChinoCloudBlue, CircleShape))
    }
}

/** The panel, for tests. */
internal const val TRACKS_PANEL_TAG = "device-tracks"

private val PANEL_MAX = 420.dp
private val TOP_LEFT = 48.dp
private val ROW = 48.dp
private val SCRIM = Color(0x99000000)
