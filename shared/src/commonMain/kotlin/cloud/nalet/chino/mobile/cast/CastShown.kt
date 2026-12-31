package cloud.nalet.chino.mobile.cast

import cloud.nalet.chino.mobile.data.devices.CAST_ROW
import cloud.nalet.chino.mobile.data.devices.CastHere
import cloud.nalet.chino.mobile.data.devices.CastPlays
import cloud.nalet.chino.mobile.data.devices.CastTrack
import cloud.nalet.chino.mobile.data.devices.DevicePlaying
import cloud.nalet.chino.mobile.data.devices.KnownDevice
import cloud.nalet.chino.mobile.data.devices.PlayState
import cloud.nalet.chino.mobile.data.devices.ToldDevice
import cloud.nalet.chino.mobile.data.devices.castCode
import cloud.nalet.chino.mobile.ui.player.EMBEDDED_SUBTITLE_PREFIX
import kotlin.math.roundToInt

/** What a cast can be asked whatever it plays; its tracks and its level are
 *  added where it has them. */
private val CAST_CAN = listOf("play", "pause", "seek", "back", "forward", "skip", "next", "previous", "stop")

/** And where the TV's media has none of the app's tag, which something else
 *  put there: its place, its tracks and its level are not this app's. */
private val UNTAGGED_CAN = listOf("play", "pause", "stop")

/**
 * This phone's cast as its full controls show it: [here], what the bar shows
 * of it, with the title and the series as the TV's media names them, its
 * [tracks] and those [active], its level from 0 to 1, the [part] that plays,
 * and whether there is an episode before and after it. [word] counts what the
 * TV has said. [tagged]: the media has the app's tag.
 */
internal fun castPlays(
    here: CastHere,
    extraId: String?,
    title: String?,
    series: String?,
    tracks: List<TvTrack>,
    active: Collection<Long>,
    rate: Double?,
    volume: Double?,
    muted: Boolean?,
    part: String?,
    hasPrevious: Boolean,
    hasNext: Boolean,
    word: Long,
    tagged: Boolean = true,
): CastPlays {
    val code = castCode(title, series)
    val level = volume?.let { (it * 100).roundToInt() }
    // The parts in another language are in no menu, and never marked.
    val audio = tracks.filter { it.type == TvTrackType.Audio }
    val text = tracks.filter { it.type == TvTrackType.Text && !it.forced }
    val can = if (!tagged) UNTAGGED_CAN else CAST_CAN +
        listOfNotNull("audio".takeIf { audio.isNotEmpty() }, "subtitles".takeIf { text.isNotEmpty() }, "volume".takeIf { level != null })
    val playing = DevicePlaying(
        session = here.session.orEmpty(),
        itemId = here.itemId,
        extraId = extraId,
        title = if (code != null) series else title,
        code = code,
        state = when (here.state) {
            PlayState.Playing -> "playing"
            PlayState.Paused -> "paused"
            PlayState.Loading -> "loading"
        },
        positionSec = (here.positionMs / 1000).toInt(),
        durationSec = here.durationMs?.let { (it / 1000).toInt() },
        rate = rate,
        audio = audio.firstOrNull { it.id in active }?.let(::tvTrackName),
        subtitle = text.firstOrNull { it.id in active }?.let(::tvTrackName),
        volume = level,
        muted = muted,
        part = part,
    )
    return CastPlays(
        device = KnownDevice(
            ToldDevice(ref = CAST_ROW, name = here.name, kind = "tv", connected = here.connected, can = can, playing = playing),
            heardAtMs = here.heardAtMs,
            word = word,
        ),
        audio = audio.map { CastTrack(tvTrackName(it), it.language, it.name) },
        subtitles = text.map {
            CastTrack(tvTrackName(it), it.language, it.name, it.sdh, own = it.sidecarId?.startsWith(EMBEDDED_SUBTITLE_PREFIX) == true)
        },
        hasPrevious = hasPrevious,
        hasNext = hasNext,
    )
}

/** The cast as shown once its TV stops answering: [here] as cut off then. */
internal fun CastPlays.cutOff(here: CastHere, word: Long): CastPlays {
    val told = device.told
    val playing = told.playing?.copy(positionSec = (here.positionMs / 1000).toInt())
    return copy(device = KnownDevice(told.copy(connected = false, playing = playing), here.heardAtMs, word))
}
