package cloud.nalet.chino.mobile.data.play

import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.api.ChinoJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/*
 * The play session's bodies (specification, portal/people.md, "A play
 * session"): what a player sends and what chino-api answers.
 */

/** The screen a session plays on: [id] is the app installation's - with
 *  "/cast" behind it for a screen that plays a cast by itself -, [name] what
 *  its owner calls it, [kind] one of "tv", "phone", "tablet", "computer". */
@Serializable
data class PlayDevice(val id: String, val name: String, val kind: String)

/** POST /v1/play/sessions. [kind]: "play" or "zap". */
@Serializable
data class OpenPlaySession(
    val kind: String,
    val itemId: String,
    val extraId: String? = null,
    val device: PlayDevice,
    val client: String,
    /** The session of another of the person's devices this one is to take
     *  over ([TakePlaySession]). */
    val from: String? = null,
)

/** A session opened: [stream] is its pass, the `?stream=` of everything it
 *  plays; it is beaten every [beatSeconds]. [from]: the session it waits to
 *  take over; null where it is an ordinary one. */
@Serializable
data class OpenedPlaySession(
    val id: String,
    val stream: String,
    val beatSeconds: Int = 30,
    val from: String? = null,
)

/** POST /v1/play/sessions/{old}/take: [session] takes the old one over. */
@Serializable
data class TakePlaySession(val session: String)

/** Its answer: where the title goes on, null for its own saved place, and
 *  whether it played there ("playing", "paused"). */
@Serializable
data class TookPlaySession(val positionSec: Int? = null, val state: String? = null)

/** What came of one take. */
internal sealed interface TakeAnswer {
    data class Taken(val positionSec: Int?, val paused: Boolean) : TakeAnswer
    data object NoAnswer : TakeAnswer

    /** A server error, or the waiting session ran out: opened once more, it
     *  may be taken again. */
    data object Again : TakeAnswer
    data object Refused : TakeAnswer
}

/** POST /v1/play/sessions/{id}/beat. [state]: "playing" or "paused", and
 *  "loading" for a server with devices. A field left out leaves what the
 *  session said before; [subtitle] and [part] say "none" by an explicit null
 *  ([JsonNull]). */
@Serializable
data class PlayBeat(
    val state: String,
    val itemId: String? = null,
    val extraId: String? = null,
    val positionSec: Int? = null,
    val height: Int? = null,
    val durationSec: Int? = null,
    val rate: Double? = null,
    val audio: String? = null,
    val subtitle: JsonElement? = null,
    val volume: Int? = null,
    val muted: Boolean? = null,
    val part: JsonElement? = null,
)

/** Another stream of the account, as a refused opening lists it. */
@Serializable
data class OtherPlaySession(
    val id: String,
    val device: Screen = Screen(),
    val title: String? = null,
    val state: String? = null,
    val startedAt: String? = null,
) {
    @Serializable
    data class Screen(val name: String = "", val kind: String = "")
}

/** 409 `too_many_streams`. */
@Serializable
internal data class TooManyStreams(
    val maxStreams: Int = 1,
    val sessions: List<OtherPlaySession> = emptyList(),
)

/** 410 `session_ended`: [by] "admin", "self" or "timeout"; [name] the admin's,
 *  where the server says it. [moved]: another device of the person's took it
 *  over. */
@Serializable
internal data class SessionEnded(val by: String? = null, val name: String? = null, val moved: Boolean = false)

/** The server refused it as another device of the person's took the
 *  session over. */
internal fun Throwable.saysMoved(): Boolean =
    this is ApiStatusException && status == 410 && playAnswer<SessionEnded>(body)?.moved == true

/** [body] as a [T], or null where it is none. */
internal inline fun <reified T> playAnswer(body: String): T? =
    runCatching { ChinoJson.decodeFromString<T>(body) }.getOrNull()
