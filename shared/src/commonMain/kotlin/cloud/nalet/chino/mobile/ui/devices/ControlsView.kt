package cloud.nalet.chino.mobile.ui.devices

import cloud.nalet.chino.mobile.data.devices.Ask
import cloud.nalet.chino.mobile.data.devices.Control
import cloud.nalet.chino.mobile.data.devices.ControlsOf
import cloud.nalet.chino.mobile.data.devices.DEVICE_ASK_MS
import cloud.nalet.chino.mobile.data.devices.placeOf
import cloud.nalet.chino.mobile.data.devices.titleKey

/*
 * What the full controls draw and ask, worked out of what their device says
 * and what is asked of it.
 */

/** A step of back and forward, in seconds. */
internal const val STEP_SECONDS = 10

internal data class ControlsView(
    val key: String,
    /** Nothing of what the device plays is known: its title and its buttons
     *  are not drawn. */
    val blank: Boolean,
    /** The title an ask is tied to. */
    val titleKey: String? = null,
    val itemId: String? = null,
    /** The title, a show's name for an episode; null where none is named. */
    val heading: String? = null,
    /** An episode's code and name. */
    val episode: String? = null,
    /** What the device does and where. */
    val where: String = "",
    /** The device is paused: the button says play. */
    val paused: Boolean = false,
    /** Every button but close and devices does nothing. */
    val off: Boolean = true,
    val devicesOff: Boolean = true,
    val canToggle: Boolean = false,
    val previous: Boolean = false,
    val back: Boolean = false,
    val forward: Boolean = false,
    val next: Boolean = false,
    val stop: Boolean = false,
    /** What the button that stops reads. */
    val stopWord: String = STOP,
    /** The part a skip would leave: `intro` or `recap`. */
    val skip: String? = null,
    /** The menus' button is there; [tracksRead]: and their rows are. */
    val tracks: Boolean = false,
    val tracksRead: Boolean = false,
    val volume: Boolean = false,
    /** The level and whether the sound is off, as they will be once what is
     *  asked is done. */
    val level: Int = 0,
    val muted: Boolean = false,
    /** Where the handle stands. */
    val positionSec: Double? = null,
    /** How long the title is; null: no seek bar. */
    val durationSec: Int? = null,
    /** A drag along the bar asks. */
    val seeks: Boolean = false,
    val busy: Set<Control> = emptySet(),
    /** The presses on back and on forward that are out or wait. */
    val backCount: Int = 0,
    val forwardCount: Int = 0,
    /** The names of the tracks the device says it plays. */
    val audio: String? = null,
    val subtitle: String? = null,
)

/** [of]'s device with [title] as it is known, at [nowMs]. */
internal fun controlsView(of: ControlsOf, title: RemoteTitle, nowMs: Long): ControlsView {
    val device = of.device
    val playing = device?.told?.playing
    if (device == null || playing == null) return ControlsView(of.key, blank = true)
    val told = device.told
    val can = told.can.toSet()
    val answer = of.answered
    val pending = of.pending
    val state = answer?.state ?: playing.state
    val length = playing.durationSec?.takeIf { it > 0 && playing.positionSec != null }
    // A place asked for and not answered yet is where the handle stays, for
    // as long as an answer is waited for.
    val asked = pending?.seekSec?.takeIf { pending.seekTitle == playing.titleKey && nowMs - pending.seekAtMs < DEVICE_ASK_MS }
    val gone = of.unreachableAtMs != null
    val off = !told.connected || gone || !of.told
    val part = playing.part?.takeIf { it == "intro" || it == "recap" }
    val level = pending?.level ?: answer?.level ?: playing.volume
    val code = playing.code
    return ControlsView(
        key = of.key,
        blank = false,
        titleKey = playing.titleKey,
        itemId = playing.itemId,
        heading = playing.title,
        episode = if (playing.title == null || code == null) null else listOfNotNull(code, title.episodeName).joinToString(" · "),
        where = whereLine(state, told.connected, told.name),
        paused = state == "paused",
        off = off,
        devicesOff = gone || !of.told,
        canToggle = if (state == "paused") "play" in can else "pause" in can,
        previous = "previous" in can && title.hasPrevious,
        back = "back" in can,
        forward = "forward" in can,
        next = "next" in can && title.hasNext,
        stop = "stop" in can,
        stopWord = if (of.cast?.ours == true) STOP_CASTING else STOP,
        skip = part.takeIf { "skip" in can },
        tracks = ("audio" in can || "subtitles" in can) && title.hasTracks,
        tracksRead = ("audio" in can && title.audio.isNotEmpty()) || ("subtitles" in can && title.hasSubtitles),
        volume = "volume" in can && playing.volume != null,
        level = level ?: 0,
        muted = (pending?.muted ?: answer?.muted ?: playing.muted) == true,
        positionSec = asked?.toDouble() ?: placeOf(device, answer, nowMs, of.unreachableAtMs),
        durationSec = length,
        // A place in a title of no told length isn't offered.
        seeks = "seek" in can && length != null,
        busy = pending?.controls.orEmpty(),
        backCount = pending?.back ?: 0,
        forwardCount = pending?.forward ?: 0,
        audio = playing.audio,
        subtitle = playing.subtitle,
    )
}

internal fun ControlsView.toggle(): Ask = Ask(Control.Toggle, if (paused) "play" else "pause")

internal fun ControlsView.back(): Ask = Ask(Control.Back, "back", titleKey)

internal fun ControlsView.forward(): Ask = Ask(Control.Forward, "forward", titleKey)

/** A drag along the seek bar that ends at [toSec], begun at [fromSec]; null
 *  where it ends where it began, or the bar asks nothing. */
internal fun ControlsView.seek(toSec: Int, fromSec: Int?): Ask? {
    val length = durationSec ?: return null
    if (!seeks) return null
    val to = toSec.coerceIn(0, length)
    if (to == fromSec) return null
    return Ask(Control.Seek, "seek", titleKey, positionSec = to)
}

/** The level dragged to [to]. While it is muted only a level above the
 *  device's brings the sound back: a step down asks nothing, as an ask has a
 *  level or `muted`, never both, and any level above 0 unmutes. */
internal fun ControlsView.levelTo(to: Int): Ask? {
    val level = to.coerceIn(0, 100)
    val asks = if (muted) level > this.level else level != this.level
    return if (asks) Ask(Control.Volume, "volume", level = level) else null
}

internal fun ControlsView.mute(): Ask = Ask(Control.Mute, "volume", muted = !muted)

internal fun ControlsView.skipAsk(): Ask? = skip?.let { Ask(Control.Skip, "skip", titleKey, part = it) }

internal fun ControlsView.previousEpisode(): Ask = Ask(Control.Previous, "previous", titleKey)

internal fun ControlsView.nextEpisode(): Ask = Ask(Control.Next, "next", titleKey)

internal fun ControlsView.stopAsk(): Ask = Ask(Control.Stop, "stop")

internal fun ControlsView.audioAsk(row: AudioRow): Ask = Ask(Control.Audio, "audio", titleKey, track = row.name, twin = row.twin)

/** [name]: null is no subtitles. */
internal fun ControlsView.subtitleAsk(name: String?): Ask = Ask(Control.Subtitles, "subtitles", titleKey, track = name)
