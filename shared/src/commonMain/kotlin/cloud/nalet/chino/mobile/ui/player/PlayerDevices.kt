package cloud.nalet.chino.mobile.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.devices.DeviceBar
import cloud.nalet.chino.mobile.data.devices.DeviceBarState
import cloud.nalet.chino.mobile.data.devices.PlayState
import cloud.nalet.chino.mobile.data.devices.RowMeans
import cloud.nalet.chino.mobile.data.devices.RowPlaying
import cloud.nalet.chino.mobile.data.devices.StartWish
import cloud.nalet.chino.mobile.data.devices.offersDevices
import cloud.nalet.chino.mobile.data.downloads.DeviceKind
import cloud.nalet.chino.mobile.data.play.Shown
import cloud.nalet.chino.mobile.sinceBootMillis
import cloud.nalet.chino.mobile.ui.components.Toast
import cloud.nalet.chino.mobile.ui.components.ToastKind
import cloud.nalet.chino.mobile.ui.devices.DevicesList
import cloud.nalet.chino.mobile.ui.devices.devicesShown
import cloud.nalet.chino.mobile.ui.devices.loadingLine
import cloud.nalet.chino.mobile.ui.devices.noticeSentence
import cloud.nalet.chino.mobile.ui.downloads.LocalDeviceKind
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/*
 * The player's button **devices** (casting.md 14.7.7): the list, and a row that
 * takes this title away. The player plays on until the server asks it to hand
 * the title over.
 */

/** The title of a player as it stands at the press of a row. */
internal data class LeavingTitle(
    val itemId: String,
    val extraId: String?,
    /** As the player's top bar writes it. */
    val title: String,
    val positionMs: Long,
    val durationMs: Long?,
    val paused: Boolean,
    val audio: String?,
    /** The subtitle on, or none; null: not known. */
    val subtitle: Shown?,
) {
    /** The start that moves it, out of the play session [session]. */
    fun wish(session: String) = StartWish(
        itemId = itemId,
        extraId = extraId,
        positionSec = (positionMs / 1000).toInt(),
        audio = audio,
        subtitle = subtitle?.name,
        subtitleSaid = subtitle != null,
        paused = paused,
        session = session,
    )

    /** As the bar writes it while it loads elsewhere: an episode by its show
     *  and its code. */
    fun row(nowMs: Long): RowPlaying {
        val episode = EPISODE_TITLE.matchEntire(title)?.groupValues
        return RowPlaying(
            itemId, episode?.get(1) ?: title, PlayState.Loading, positionMs, durationMs, 0.0, nowMs, 0,
            show = episode?.get(2) ?: title, extraId = extraId,
        )
    }
}

/** "Pioneer One — S01E03 · The Man" ([composePlayerTitle]). */
private val EPISODE_TITLE = Regex("""((.+) — S\d+E\d+(?:–\d+)?) · .*""")

/** What a player shows of the devices. [offered]: the button is there.
 *  [movingTo]: the title is on its way to the device named so. */
internal data class DevicesShown(val offered: Boolean = false, val listOpen: Boolean = false, val movingTo: String? = null) {
    /** The controls stay: the list is open, or the title is on its way. */
    val holdsControls: Boolean get() = listOpen || movingTo != null

    /** "loading on Living Room TV", under the title. */
    val line: String? get() = movingTo?.let(::loadingLine)
}

private fun shownOf(state: DeviceBarState, itemId: String, extraId: String?) = DevicesShown(
    offered = state.moves && offersDevices(state.rows),
    listOpen = state.listOpen,
    movingTo = state.starting?.takeIf { it.playing.itemId == itemId && it.playing.extraId == extraId }?.name,
)

internal class PlayerDevices(private val bar: DeviceBar, val shown: DevicesShown, val pick: (RowMeans) -> Unit) {
    val offered: Boolean get() = shown.offered

    fun open() = bar.openList()
}

/**
 * The devices of the player of [itemId], or of its extra. [title]: as it stands
 * now; null while there is none to move. [session]: the play session it is
 * taken over out of, null where there is none; where nothing came of it after
 * that, [movedNot]. [moved]: the title plays there. [quiet]: the player is not
 * shown yet, and says nothing.
 */
@Composable
internal fun playerDevices(
    itemId: String,
    extraId: String?,
    title: () -> LeavingTitle?,
    session: suspend () -> String?,
    movedNot: () -> Unit,
    moved: () -> Unit,
    quiet: () -> Boolean,
): PlayerDevices {
    val container = LocalAppContainer.current
    val bar = container.deviceBar
    val there = remember(bar) { bar.state.map { shownOf(it, itemId, extraId) }.distinctUntilChanged() }
        .collectAsState(shownOf(bar.state.value, itemId, extraId)).value
    val onServer = devicesShown()
    val scope = rememberCoroutineScope()
    val tablet by rememberUpdatedState(LocalDeviceKind.current == DeviceKind.Tablet)
    // What came to nothing is said where the player's messages stand.
    LaunchedEffect(bar) {
        val before = bar.state.value.notice
        bar.state.collect { now ->
            val notice = now.notice?.takeIf { it != before && !quiet() } ?: return@collect
            container.toasts.tryEmit(Toast(noticeSentence(notice, tablet), ToastKind.Information))
            bar.dismissNotice()
        }
    }
    val pick: (RowMeans) -> Unit = { meant ->
        title()?.let { leaving ->
            scope.launch {
                // A press while another start is out never comes to a session.
                var asked = false
                val plays = bar.moveFromPlayer(meant, leaving.row(sinceBootMillis())) {
                    asked = true
                    session()?.let(leaving::wish)
                }
                if (plays) moved() else if (asked) movedNot()
            }
        }
    }
    return PlayerDevices(bar, if (onServer) there else DevicesShown(), pick)
}

/** The list over the player. */
@Composable
internal fun PlayerDevicesList(devices: PlayerDevices) {
    if (devices.shown.listOpen) DevicesList(padNavigationBar = true, inPlayer = true, onPick = devices.pick)
}

/** A top bar's [title] over the [line] of a move that is under way; as it is
 *  without one. A screen reader says the line as it appears. */
@Composable
internal fun OverLine(line: String?, place: Modifier, title: @Composable (Modifier) -> Unit) {
    if (line == null) {
        title(place)
        return
    }
    Column(modifier = place, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        title(Modifier)
        Text(text = line, color = Color.White, fontSize = 14.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}
