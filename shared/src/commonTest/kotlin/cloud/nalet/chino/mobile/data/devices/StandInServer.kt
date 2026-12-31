@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.mobile.data.devices

import cloud.nalet.chino.mobile.data.api.FakeServer
import cloud.nalet.chino.mobile.data.api.respondJson
import cloud.nalet.chino.mobile.data.api.respondText
import cloud.nalet.chino.mobile.data.play.PlayDevice
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.io.IOException

/** Another device's ref, as the server makes them. */
internal const val TV = "d_x81kQ0pZ3cWm5nYb2tLr4A"
internal const val TABLET = "d_p2Bv9sHc1qDd7fGg0jKk3w"
internal const val LAPTOP = "d_m4Nn6rTt8uUv0xXz2aCc5e"
internal const val OWN = "d_7QmPq1sRt3uVw5xYz7aBcD"

internal fun playingData(
    session: String = "s-1",
    itemId: String? = "item-1",
    title: String? = "Pioneer One",
    code: String? = "S01E03",
    state: String? = "playing",
    positionSec: Int? = 1043,
    ageMs: Long = 400,
    durationSec: Int? = 2483,
    startedAt: String = "2026-11-15T18:42:00Z",
): String {
    fun text(value: String?) = value?.let { "\"$it\"" } ?: "null"
    return """{"session":"$session","itemId":${text(itemId)},"extraId":null,"title":${text(title)},"code":${text(code)},""" +
        """"state":${text(state)},"positionSec":$positionSec,"ageMs":$ageMs,"durationSec":$durationSec,"rate":1,""" +
        """"audio":"a0","subtitle":null,"volume":80,"muted":false,"part":null,"startedAt":"$startedAt"}"""
}

internal fun deviceData(
    ref: String = TV,
    name: String = "Living Room TV",
    kind: String = "tv",
    connected: Boolean = true,
    can: String = """["play","pause"]""",
    playing: String = "null",
): String = """{"ref":"$ref","name":"$name","kind":"$kind","connected":$connected,"can":$can,"playing":$playing}"""

internal fun helloData(vararg devices: String, arrived: Long? = null): String =
    "{" + (arrived?.let { "\"arrived\":$it," } ?: "") + "\"ref\":\"$OWN\",\"devices\":[${devices.joinToString(",")}]}"

/** The server's clock as the tests say it arrived, and the end of an ask sent
 *  then: the contract's own example of one. */
internal const val ARRIVED = 1_794_768_128_000L
internal const val UNTIL = 1_794_768_133_000L

/** An ask of this device, as the server sends it on. */
internal fun askData(
    what: String = "pause",
    id: String = "a-1",
    from: String? = "Alex's phone",
    until: Long? = UNTIL,
    /** More fields, each with its comma in front. */
    more: String = "",
): String = "{\"id\":\"$id\"," + (from?.let { "\"from\":\"$it\"," } ?: "") +
    (until?.let { "\"until\":$it," } ?: "") + "\"do\":\"$what\"$more}"

/** chino-api's three routes of a person's devices, in the real form: a stream
 *  that stays open and is written to, an ask answered, and the answer to an
 *  ask of this device taken. */
internal class StandInServer(private val test: TestScope) {
    inner class Connection(val authorization: String?, val body: String) {
        val stream = ByteChannel(autoFlush = true)
        val openedAtMs = test.testScheduler.currentTime
        var closedAtMs: Long? = null

        suspend fun say(text: String) {
            stream.writeStringUtf8(text)
            stream.flush()
            test.runCurrent()
        }

        suspend fun event(name: String, data: String) = say("event: $name\ndata: $data\n\n")
        suspend fun hello(vararg devices: String, arrived: Long? = null) = event("hello", helloData(*devices, arrived = arrived))
        suspend fun device(data: String) = event("device", data)
        suspend fun ask(data: String) = event("ask", data)

        /** The server ends the connection, [why] said first where it says. */
        suspend fun end(why: String? = null) {
            if (why != null) say(": $why\n\n")
            stream.flushAndClose()
            test.runCurrent()
        }

        /** The connection breaks. */
        fun cut() {
            stream.cancel(IOException("cut"))
            test.runCurrent()
        }
    }

    class Ask(val path: String, val authorization: String?, val body: String)

    val connections = mutableListOf<Connection>()
    val asks = mutableListOf<Ask>()

    /** This device's answers to what was asked of it. */
    val answers = mutableListOf<Ask>()

    /** What answers one of them: taken, unless set. */
    var answered: suspend MockRequestHandleScope.() -> HttpResponseData = { respond("", HttpStatusCode.NoContent) }

    /** The connections that are open. */
    val open: List<Connection> get() = connections.filter { it.closedAtMs == null }

    /** What answers the next connections, one each, in place of a stream. */
    val refusals = mutableListOf<suspend MockRequestHandleScope.() -> HttpResponseData>()

    /** What answers an ask; as the device did it unless set. */
    var asked: suspend MockRequestHandleScope.() -> HttpResponseData = { respondJson("""{ "state": "playing", "positionSec": 1200 }""") }

    var signedIn: String = "anna"

    val fake = FakeServer(
        dispatcher = StandardTestDispatcher(test.testScheduler),
        signedIn = { signedIn },
    ) { request -> answer(request) }

    fun refuse(status: HttpStatusCode, body: String = "", retryAfter: String? = null) {
        refusals += {
            if (retryAfter == null) {
                respondText(body, status)
            } else {
                respond(body, status, headersOf(HttpHeaders.RetryAfter, retryAfter))
            }
        }
    }

    /** The next [times] connections get no answer. */
    fun unanswered(times: Int = 1) {
        repeat(times) { refusals += { throw IOException("no answer") } }
    }

    private suspend fun MockRequestHandleScope.answer(request: HttpRequestData): HttpResponseData {
        val path = request.url.encodedPath
        val authorization = request.headers[HttpHeaders.Authorization]
        val body = request.body.toByteArray().decodeToString()
        if (path.startsWith("/api/v1/me/devices/asks/")) {
            answers += Ask(path, authorization, body)
            return answered()
        }
        if (path.endsWith("/ask")) {
            asks += Ask(path, authorization, body)
            return asked()
        }
        check(path == "/api/v1/me/devices/connect") { "not a route of the devices: $path" }
        val connection = Connection(authorization, body)
        connections += connection
        request.executionContext.invokeOnCompletion { connection.closedAtMs = test.testScheduler.currentTime }
        if (refusals.isNotEmpty()) return refusals.removeAt(0).invoke(this)
        return respond(connection.stream, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/event-stream"))
    }

    /** An answer that never comes. */
    fun silentAsk() {
        asked = { awaitCancellation() }
    }
}

internal const val EPOCH = 1_800_000_000_000L
internal const val BOOT = 5_000_000L

/** The app's connection over [server], on the test's clock. */
internal class Phone(
    private val test: TestScope,
    val server: StandInServer,
    jitter: (upToMs: Long) -> Long = { 0 },
    can: () -> List<String> = { DEVICE_CAN },
    take: suspend (DeviceAsked, account: String, holds: () -> Boolean) -> DeviceAnswer? = { _, _, _ -> null },
) {
    /** When the sign-in of each account ends, and how often it was renewed. */
    var signInEndsAtMs = EPOCH + 3_600_000
    var renewals = 0
    var renewsAfterMs: Long? = null

    val devices = OwnDevices(
        server = DevicesServer(server.fake.http),
        scope = test.backgroundScope,
        device = { PlayDevice("0123456789abcdef0123456789abcdef", "Alex's phone", "phone") },
        client = "chino-mobile",
        signInOf = { account ->
            val due = renewsAfterMs
            if (due != null && test.testScheduler.currentTime >= due) {
                renewals++
                renewsAfterMs = null
                signInEndsAtMs = EPOCH + test.testScheduler.currentTime + 300_000
            }
            SignIn("token-of-$account-$renewals", signInEndsAtMs)
        },
        sinceBoot = { BOOT + test.testScheduler.currentTime },
        epochNow = { EPOCH + test.testScheduler.currentTime },
        jitter = jitter,
        can = can,
        take = take,
    )

    /** Wanted, and connected. */
    fun open(account: String = "anna", shown: Boolean = true) {
        server.signedIn = account
        devices.want(DevicesWanted(account, shown))
        test.runCurrent()
    }

    fun put(away: Boolean) {
        devices.want(if (away) null else DevicesWanted(server.signedIn, true))
        test.runCurrent()
    }

    val last: StandInServer.Connection get() = server.connections.last()
    val seen: DevicesSeen get() = devices.seen.value
    val names: List<String> get() = seen.devices.values.map { it.told.name }

    fun pass(ms: Long) {
        test.testScheduler.advanceTimeBy(ms)
        test.runCurrent()
    }
}
