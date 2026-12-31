package cloud.nalet.chino.mobile.data.devices

import cloud.nalet.chino.mobile.data.api.ChinoJson
import cloud.nalet.chino.mobile.data.play.PlayDevice
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/*
 * A person's own devices, as chino-api says them (the contract: people.md,
 * A person's own devices).
 */

/** The body of POST /v1/me/devices/connect. No field has a default: the
 *  client writes no default, and each of these is to be on the wire.
 *  [shown]: the account's other devices are told of this one. [can]: the asks
 *  this device carries out. */
@Serializable
data class DevicesConnect(
    val device: PlayDevice,
    val client: String,
    val shown: Boolean,
    val can: List<String>,
)

/** Another device of the account's, whole. [connected] false: it plays, and
 *  has no connection now. [can]: what it may be asked for. */
@Serializable
data class ToldDevice(
    val ref: String,
    val name: String = "",
    val kind: String = "",
    val connected: Boolean = true,
    val can: List<String> = emptyList(),
    val playing: DevicePlaying? = null,
)

/** What a device plays. Of a title the server names to nobody here, all that
 *  says which it is is null. [ageMs]: how old [positionSec] was as this was
 *  written. */
@Serializable
data class DevicePlaying(
    val session: String = "",
    val itemId: String? = null,
    val extraId: String? = null,
    val title: String? = null,
    val code: String? = null,
    val state: String? = null,
    val positionSec: Int? = null,
    val ageMs: Long? = null,
    val durationSec: Int? = null,
    val rate: Double? = null,
    val audio: String? = null,
    val subtitle: String? = null,
    val volume: Int? = null,
    val muted: Boolean? = null,
    val part: String? = null,
    val startedAt: String? = null,
)

/** The first event of a connection: every other device there is. [arrived]:
 *  when the connection's request reached the server, by its clock. */
@Serializable
data class DevicesHello(
    val arrived: Long? = null,
    val ref: String,
    val devices: List<ToldDevice> = emptyList(),
)

/** A device that left. */
@Serializable
data class DeviceGone(val ref: String)

/** What another device asks of this one. [until]: the time of the server's
 *  clock the ask holds to; past it, it is neither carried out nor answered.
 *  [cast]: it is asked of what this phone casts. Beside [what], what it
 *  names: where to ([positionSec]), which [part] to skip, which [track] (null
 *  with [trackSaid]: no subtitles), the [level] from 0 to 100 or [muted].
 *  `start` and `handover` name the title, and `start` the tracks, whether it
 *  stands ([paused]) and the play [session] to take over ([StartWish]). */
@Serializable
data class DeviceAsked(
    val id: String,
    val from: String? = null,
    @SerialName("do") val what: String,
    val until: Long? = null,
    val cast: Boolean = false,
    val positionSec: Double? = null,
    val part: String? = null,
    val track: String? = null,
    val level: Double? = null,
    val muted: Boolean? = null,
    val itemId: String? = null,
    val extraId: String? = null,
    val audio: String? = null,
    val subtitle: String? = null,
    val paused: Boolean? = null,
    val session: String? = null,
    /** As [trackSaid], for [subtitle]. */
    @Transient val subtitleSaid: Boolean = false,
    /** Whether the ask names a track at all: it may name none, by null. */
    @Transient val trackSaid: Boolean = false,
    /** [until] by this device's clock, set as the ask's turn comes: what is
     *  cast may be waited for no longer. */
    @Transient val endsAtMs: Long? = null,
) {
    /** Whether the ask still holds at [nowMs] of this device's clock, the
     *  server's being [offsetMs] ahead of it. Where it doesn't say until
     *  when, or the server's clock isn't known, it can't be told to: it is
     *  not carried out. */
    fun holds(nowMs: Long, offsetMs: Long?): Boolean =
        until != null && offsetMs != null && nowMs + offsetMs <= until
}

/** The body of POST /v1/me/devices/asks/{id}: the state after it, or why it
 *  could not be done. */
@Serializable
data class DeviceAnswer(
    val done: Boolean,
    val state: String? = null,
    val positionSec: Int? = null,
    val reason: String? = null,
) {
    companion object {
        fun done(state: String? = null, positionSec: Int? = null) = DeviceAnswer(true, state, positionSec)

        fun refused(reason: String) = DeviceAnswer(false, reason = reason)

        /** There is no player to do it with, or none that may now. */
        val notNow = refused("not_now")

        /** This phone can't play or do what was named. */
        val cannotPlay = refused("cannot_play")
    }
}

/** What this phone says it can be asked for (connect's `can`), for what its
 *  players do and for what it casts. */
val DEVICE_CAN = listOf(
    "play", "pause", "seek", "back", "forward", "skip", "next", "previous", "audio", "subtitles", "volume", "stop",
)

/** The same where the server moves titles between devices ([moves]). */
internal fun deviceCan(moves: Boolean): List<String> = if (moves) DEVICE_CAN + listOf("start", "handover") else DEVICE_CAN

/** An event of the connection, read. */
sealed interface DeviceEvent {
    data class Hello(val hello: DevicesHello) : DeviceEvent
    data class Device(val device: ToldDevice) : DeviceEvent
    data class Gone(val ref: String) : DeviceEvent
    data class Ask(val ask: DeviceAsked) : DeviceEvent
}

/** The event [name] with [data], or null for one this app does not read - the
 *  catalog's notes, one of a later server's, or one it can't decode. */
fun deviceEvent(name: String, data: String): DeviceEvent? = try {
    when (name) {
        "hello" -> DeviceEvent.Hello(ChinoJson.decodeFromString(DevicesHello.serializer(), data))
        "device" -> DeviceEvent.Device(ChinoJson.decodeFromString(ToldDevice.serializer(), data))
        "gone" -> DeviceEvent.Gone(ChinoJson.decodeFromString(DeviceGone.serializer(), data).ref)
        "ask" -> {
            val said = ChinoJson.parseToJsonElement(data) as? JsonObject
            val ask = ChinoJson.decodeFromString(DeviceAsked.serializer(), data)
            DeviceEvent.Ask(ask.copy(trackSaid = said?.containsKey("track") == true, subtitleSaid = said?.containsKey("subtitle") == true))
        }
        else -> null
    }
} catch (e: IllegalArgumentException) {
    null
}

/** The body of POST /v1/me/devices/{ref}/ask: only what [ask]'s `do` takes,
 *  and a `track` of null written, which is no subtitles. [by]: the asking
 *  device's own ref, as hello said it. */
internal fun askBody(by: String?, ask: Ask): JsonObject = buildJsonObject {
    put("do", ask.does)
    by?.let { put("by", it) }
    ask.positionSec?.let { put("positionSec", it) }
    ask.part?.let { put("part", it) }
    if (ask.does == "audio" || ask.does == "subtitles") put("track", JsonPrimitive(ask.track))
    ask.level?.let { put("level", it) }
    ask.muted?.let { put("muted", it) }
}

/** The body of a `start`: what [wish] names, and a `subtitle` of null written
 *  where it means none. [by] as in [askBody]. */
internal fun startBody(by: String?, wish: StartWish): JsonObject = buildJsonObject {
    put("do", "start")
    by?.let { put("by", it) }
    put("itemId", wish.itemId)
    wish.extraId?.let { put("extraId", it) }
    wish.positionSec?.let { put("positionSec", it) }
    wish.audio?.let { put("audio", it) }
    if (wish.subtitleSaid) put("subtitle", JsonPrimitive(wish.subtitle))
    put("paused", wish.paused)
    wish.session?.let { put("session", it) }
}

/** What a device answered to an ask: [state] and [positionSec] where it did
 *  it. */
internal data class AskReply(val outcome: Outcome, val state: String? = null, val positionSec: Double? = null)

/** The answer of a device that did what was asked, as [body] says it. */
internal fun doneReply(body: String): AskReply {
    val said = try {
        ChinoJson.parseToJsonElement(body) as? JsonObject
    } catch (e: IllegalArgumentException) {
        null
    }
    fun value(name: String) = said?.get(name) as? JsonPrimitive
    return AskReply(
        Outcome.Done,
        state = value("state")?.takeIf { it.isString }?.content,
        positionSec = value("positionSec")?.doubleOrNull,
    )
}

/** The title an ask or a place is about: the extra where it is one, which
 *  has the item id of its film. */
val DevicePlaying.titleKey: String? get() = extraId ?: itemId

/** The reason of a 409 `device_refused`, or null. */
internal fun refusalReason(body: String): String? = said(body, "reason")

/** Whether a 404 is the server's own word that it has no devices. */
internal fun saysDevicesOff(body: String): Boolean = said(body, "error") == "devices_off"

private fun said(body: String, name: String): String? = try {
    ((ChinoJson.parseToJsonElement(body) as? JsonObject)?.get(name) as? kotlinx.serialization.json.JsonPrimitive)?.content
} catch (e: IllegalArgumentException) {
    null
}
