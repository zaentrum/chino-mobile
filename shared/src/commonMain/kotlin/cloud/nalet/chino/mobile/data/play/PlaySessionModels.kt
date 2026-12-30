package cloud.nalet.chino.mobile.data.play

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
)

/** A session opened: [stream] is its pass, the `?stream=` of everything it
 *  plays; it is beaten every [beatSeconds]. */
@Serializable
data class OpenedPlaySession(
    val id: String,
    val stream: String,
    val beatSeconds: Int = 30,
)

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
 *  where the server says it. */
@Serializable
internal data class SessionEnded(val by: String? = null, val name: String? = null)

/** [body] as a [T], or null where it is none. */
internal inline fun <reified T> playAnswer(body: String): T? =
    runCatching { ChinoJson.decodeFromString<T>(body) }.getOrNull()
