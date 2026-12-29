package cloud.nalet.chino.mobile.data.devices

import cloud.nalet.chino.mobile.data.api.ChinoJson
import cloud.nalet.chino.mobile.data.play.PlayDevice
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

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
 *  clock the ask holds to; past it, it is neither carried out nor answered. */
@Serializable
data class DeviceAsked(
    val id: String,
    val from: String? = null,
    @SerialName("do") val what: String,
    val until: Long? = null,
    val cast: Boolean = false,
) {
    /** Whether the ask still holds at [nowMs] of this device's clock, the
     *  server's being [offsetMs] ahead of it. Without either the ask does not
     *  say until when, and holds. */
    fun holds(nowMs: Long, offsetMs: Long?): Boolean =
        until == null || offsetMs == null || nowMs + offsetMs <= until
}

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
        "ask" -> DeviceEvent.Ask(ChinoJson.decodeFromString(DeviceAsked.serializer(), data))
        else -> null
    }
} catch (e: IllegalArgumentException) {
    null
}

/** The body of POST /v1/me/devices/{ref}/ask. [by]: the asking device's own
 *  ref, as hello said it. */
@Serializable
data class DeviceAskBody(
    @SerialName("do") val what: String,
    val by: String?,
)

/** The reason of a 409 `device_refused`, or null. */
internal fun refusalReason(body: String): String? = said(body, "reason")

/** Whether a 404 is the server's own word that it has no devices. */
internal fun saysDevicesOff(body: String): Boolean = said(body, "error") == "devices_off"

private fun said(body: String, name: String): String? = try {
    ((ChinoJson.parseToJsonElement(body) as? JsonObject)?.get(name) as? kotlinx.serialization.json.JsonPrimitive)?.content
} catch (e: IllegalArgumentException) {
    null
}
