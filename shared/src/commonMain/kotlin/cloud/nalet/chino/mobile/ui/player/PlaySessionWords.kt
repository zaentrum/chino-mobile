package cloud.nalet.chino.mobile.ui.player

import cloud.nalet.chino.mobile.data.notices.parseInstant

/*
 * The words of the two things an account's limits and an admin can do to a
 * stream (specification, chino 17.10.1), as the specification writes them.
 */

/** The dialog at the limit of streams. */
const val PLAYING_ELSEWHERE = "playing elsewhere"
const val STOP_STREAM = "stop"
const val CANCEL_STREAM = "cancel"
const val COULDNT_STOP_STREAM = "Couldn't stop that stream."

/** A stop button to a screen reader: which stream it stops, by the device
 *  and the title. */
fun stopStreamName(device: String, title: String?): String =
    listOfNotNull("$STOP_STREAM: $device", title).joinToString(", ")

/** The screen in the player's place once the stream was stopped. */
const val STREAM_STOPPED = "this stream was stopped"
const val STREAM_STOPPED_BACK = "back"

/** A title this account may not see (17.9). */
const val TITLE_GONE = "this title isn't in the library anymore"

/** "This account plays on 2 devices at once, and both are playing." */
fun elsewhereSentence(maxStreams: Int): String = when {
    maxStreams <= 1 -> "This account plays on 1 device at a time, and it is playing."
    maxStreams == 2 -> "This account plays on 2 devices at once, and both are playing."
    else -> "This account plays on $maxStreams devices at once, and all $maxStreams are playing."
}

/** "since 18:42", "paused since 18:42", by the phone's clock; null for a
 *  time that can't be read. */
fun sinceWords(startedAt: String?, state: String?, utcOffsetMillis: (Long) -> Long): String? {
    val at = startedAt?.let(::parseInstant) ?: return null
    val minutes = (at + utcOffsetMillis(at)).floorDiv(60_000L).mod(24L * 60).toInt()
    val time = "${(minutes / 60).toString().padStart(2, '0')}:${(minutes % 60).toString().padStart(2, '0')}"
    return if (state == "paused") "paused since $time" else "since $time"
}

/** Who stopped it: [by] "admin", with their [name] where the server says it,
 *  or "self". */
fun stoppedSentence(by: String, name: String?): String = when {
    by != "admin" -> "It was stopped from another device of this account."
    name != null -> "$name, an admin of this server, stopped it."
    else -> "An admin of this server stopped it."
}
