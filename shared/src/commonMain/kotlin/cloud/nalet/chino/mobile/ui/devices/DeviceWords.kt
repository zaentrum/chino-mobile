package cloud.nalet.chino.mobile.ui.devices

import cloud.nalet.chino.mobile.data.devices.AskOutcome
import cloud.nalet.chino.mobile.data.devices.DeviceNotice
import cloud.nalet.chino.mobile.data.devices.DeviceRow
import cloud.nalet.chino.mobile.data.devices.PlayState

/* The words of the bar, the list and the switch (section 14.10). */

internal const val DEVICES = "devices"
internal const val THIS_PHONE = "this phone"
internal const val THIS_TABLET = "this tablet"
internal const val PLAY = "play"
internal const val PAUSE = "pause"
internal const val SHOW_ON_MY_OTHER_DEVICES = "Show on my other devices"

private const val PLAYING = "playing"
private const val PAUSED = "paused"
private const val LOADING = "loading"
private const val READY = "ready"
private const val NO_CONNECTION = "no connection"

/** A device that names itself nothing, in a line and at a sentence's start. */
private const val THE_DEVICE = "the device"
private const val THE_DEVICE_FIRST = "The device"

internal fun deviceName(name: String): String = name.ifBlank { THE_DEVICE }

/** What a row's device does, beside its name; null where it plays
 *  nothing. */
internal fun stateWord(row: DeviceRow): String? {
    val playing = row.playing ?: return null
    if (!row.connected) return NO_CONNECTION
    return when (playing.state) {
        PlayState.Playing -> PLAYING
        PlayState.Paused -> PAUSED
        PlayState.Loading -> LOADING
    }
}

/** The bar's line under the title: "playing on Living Room TV"; "ready on" of
 *  the chosen device while nothing plays. */
internal fun barLine(row: DeviceRow): String {
    val state = stateWord(row) ?: return line(READY, connected = true, row.name)
    return line(state, row.connected, row.name)
}

/** A title on its way to the device [name], as a player says it. */
internal fun loadingLine(name: String): String = line(LOADING, connected = true, name)

/** What a device does and where, as the full controls say it under the title,
 *  in the bar's words. [state]: the device's `playing`, `paused` or
 *  `loading`. */
internal fun whereLine(state: String?, connected: Boolean, name: String): String {
    val word = when {
        !connected -> NO_CONNECTION
        state == "playing" -> PLAYING
        state == "paused" -> PAUSED
        else -> LOADING
    }
    return line(word, connected, name)
}

private fun line(state: String, connected: Boolean, name: String): String {
    val joint = if (connected) "on" else "to"
    return "$state $joint ${deviceName(name)}"
}

/* The full controls' buttons, for a screen reader, beside [PLAY], [PAUSE],
 * [DEVICES] and the sheet's [cloud.nalet.chino.mobile.ui.auth.CLOSE]. */
internal const val PREVIOUS_EPISODE = "previous episode"
internal const val BACK_10 = "back 10 seconds"
internal const val FORWARD_10 = "forward 10 seconds"
internal const val NEXT_EPISODE = "next episode"
internal const val SKIP_INTRO = "skip intro"
internal const val SKIP_RECAP = "skip recap"
internal const val AUDIO_AND_SUBTITLES = "audio and subtitles"
internal const val VOLUME = "volume"
internal const val STOP = "stop"
/** Stop on the title this phone itself casts. */
internal const val STOP_CASTING = "stop casting"

/* The panel of tracks, in the player's words. */
internal const val AUDIO_HEADING = "audio"
internal const val SUBTITLES_HEADING = "subtitles"
internal const val SUBTITLES_NONE = "off"
internal const val MORE_LANGUAGES = "more languages"

/** What is said of a press that did not do what it asked. [tablet]: what this
 *  device is. */
internal fun noticeSentence(notice: DeviceNotice, tablet: Boolean): String {
    val name = when {
        notice.thisDevice -> if (tablet) "This tablet" else "This phone"
        else -> notice.name.ifBlank { THE_DEVICE_FIRST }
    }
    return when (notice.outcome) {
        AskOutcome.TooManyStreams -> "This account already plays on as many devices as it may."
        AskOutcome.CannotPlay -> "$name can't play this title."
        AskOutcome.NeedsClick -> "$name needs a click first."
        else -> "$name doesn't answer."
    }
}
