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

/** The bar's line under the title: "playing on Living Room TV". */
internal fun barLine(row: DeviceRow): String {
    val state = stateWord(row) ?: return deviceName(row.name)
    val joint = if (row.connected) "on" else "to"
    return "$state $joint ${deviceName(row.name)}"
}

/** What the bar says of a press that did not do what it asked. */
internal fun noticeSentence(notice: DeviceNotice): String {
    val name = notice.name.ifBlank { THE_DEVICE_FIRST }
    return when (notice.outcome) {
        AskOutcome.CannotPlay -> "$name can't play this title."
        AskOutcome.NeedsClick -> "$name needs a click first."
        else -> "$name doesn't answer."
    }
}
