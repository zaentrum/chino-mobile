@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.mobile.data.devices

import cloud.nalet.chino.mobile.data.api.respondText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OwnDevicesTest {
    private fun phone(block: suspend TestScope.(Phone, StandInServer) -> Unit) = runTest {
        val server = StandInServer(this)
        block(Phone(this, server), server)
    }

    @Test
    fun aConnectionSaysWhoConnects() = phone { phone, server ->
        phone.open(shown = false)
        val connection = server.connections.single()
        assertEquals("Bearer token-of-anna", connection.authorization)
        assertEquals(
            """{"device":{"id":"0123456789abcdef0123456789abcdef","name":"Alex's phone","kind":"phone"},""" +
                """"client":"chino-mobile","shown":false,"can":["play","pause","seek","back","forward","skip",""" +
                """"next","previous","audio","subtitles","volume","stop"]}""",
            connection.body,
        )
    }

    @Test
    fun nothingIsConnectedUntilItIsWanted() = phone { phone, server ->
        phone.pass(60_000)
        assertTrue(server.connections.isEmpty())
    }

    @Test
    fun helloBringsNoneOneOrThreeDevices() = phone { phone, _ ->
        phone.open()
        phone.last.hello()
        assertEquals(OWN, phone.seen.ref)
        assertEquals(emptyList(), phone.names)

        phone.last.hello(deviceData())
        assertEquals(listOf("Living Room TV"), phone.names)

        phone.last.hello(
            deviceData(),
            deviceData(ref = TABLET, name = "Living Room TV", kind = "tablet"),
            deviceData(ref = LAPTOP, name = "n".repeat(60), kind = "computer"),
        )
        assertEquals(listOf("Living Room TV", "Living Room TV", "n".repeat(60)), phone.names)
    }

    @Test
    fun aDeviceComesChangesAndLeaves() = phone { phone, _ ->
        phone.open()
        phone.last.hello()
        phone.last.device(deviceData())
        assertNull(phone.seen.devices.getValue(TV).told.playing)

        phone.pass(2_000)
        phone.last.device(deviceData(playing = playingData()))
        val playing = phone.seen.devices.getValue(TV)
        assertEquals("playing", playing.told.playing?.state)
        assertEquals(BOOT + 2_000, playing.heardAtMs)

        phone.last.device(deviceData(connected = false, playing = playingData(itemId = null, title = null, code = null, positionSec = null)))
        val gone = phone.seen.devices.getValue(TV).told
        assertEquals(false, gone.connected)
        assertNull(gone.playing?.title)
        assertNull(gone.playing?.itemId)

        phone.last.event("gone", """{"ref":"$TV"}""")
        assertEquals(emptyList(), phone.names)
    }

    @Test
    fun anEventCutInTheMiddleIsNotReadAndTheNextHelloIsTheWholeList() = phone { phone, server ->
        phone.open()
        phone.last.hello(deviceData(), deviceData(ref = TABLET, name = "Kitchen tablet", kind = "tablet"))
        phone.last.say("event: gone\ndata: {\"ref\":\"$TV\"}")
        phone.last.cut()
        // Kept while the next connection is opened.
        assertEquals(listOf("Living Room TV", "Kitchen tablet"), phone.names)

        phone.pass(1_000)
        assertEquals(2, server.connections.size)
        phone.last.hello(deviceData(ref = LAPTOP, name = "Study", kind = "computer"))
        assertEquals(listOf("Study"), phone.names)
    }

    @Test
    fun theNextConnectionFollowsAfterOneTwoFourAndThenEightSeconds() = phone { phone, server ->
        server.unanswered(6)
        phone.open()
        phone.pass(60_000)
        assertEquals(listOf(0L, 1_000L, 3_000L, 7_000L, 15_000L, 23_000L), server.connections.take(6).map { it.openedAtMs })
    }

    @Test
    fun thePausesBeginAtOneSecondAgainOnlyAfterAConnectionThatStoodAMinute() = phone { phone, server ->
        server.unanswered(3)
        phone.open()
        phone.pass(7_000)
        // Greeted and closed at once: the pauses go on where they were.
        phone.last.hello()
        phone.last.end()
        phone.pass(7_999)
        assertEquals(4, server.connections.size)
        phone.pass(1)
        assertEquals(5, server.connections.size)

        phone.last.hello()
        phone.pass(30_000)
        phone.last.say(": hb\n\n")
        phone.pass(30_000)
        phone.last.end()
        phone.pass(999)
        assertEquals(5, server.connections.size)
        phone.pass(1)
        assertEquals(6, server.connections.size)
    }

    @Test
    fun anAnswerThatRefusesIsWaitedOnAsLongAsItSaysElseAMinute() = phone { phone, server ->
        server.refuse(HttpStatusCode.BadGateway)
        server.refuse(HttpStatusCode.Forbidden)
        server.refuse(HttpStatusCode.ServiceUnavailable, retryAfter = "1000")
        server.refuse(HttpStatusCode.InternalServerError, retryAfter = "Sun, 15 Nov 2026 19:00:00 GMT")
        phone.open()
        phone.pass(500_000)
        assertEquals(listOf(0L, 60_000L, 120_000L, 420_000L, 480_000L), server.connections.map { it.openedAtMs })
    }

    @Test
    fun aPassing404IsWaitedOnAndDoesNotEndIt() = phone { phone, server ->
        server.refuse(HttpStatusCode.NotFound, "<html>application is not available</html>")
        phone.open()
        phone.pass(59_999)
        assertEquals(1, server.connections.size)
        phone.pass(1)
        assertEquals(2, server.connections.size)
    }

    @Test
    fun anEventBeforeHelloIsNotRead() = phone { phone, _ ->
        phone.open()
        phone.last.device(deviceData())
        assertEquals(emptyList(), phone.names)
    }

    @Test
    fun aSilentConnectionIsLeftAfter45Seconds() = phone { phone, server ->
        phone.open()
        phone.last.hello(deviceData())
        phone.pass(40_000)
        phone.last.say(": hb\n\n")
        phone.pass(44_999)
        assertEquals(1, server.open.size)
        assertEquals(1, server.connections.size)

        phone.pass(1)
        assertEquals(40_000L + 45_000, server.connections.single().closedAtMs)
        phone.pass(1_000)
        assertEquals(2, server.connections.size)
    }

    @Test
    fun tenSecondsWithoutAConnectionNothingIsKnown() = phone { phone, server ->
        phone.open()
        phone.last.hello(deviceData())
        server.unanswered(20)
        phone.last.cut()
        phone.pass(9_999)
        assertEquals(listOf("Living Room TV"), phone.names)
        phone.pass(1)
        assertEquals(emptyList(), phone.names)
        assertEquals("anna", phone.seen.account)
    }

    @Test
    fun aConnectionThatIsNeverGreetedForgetsTheListToo() = phone { phone, server ->
        phone.open()
        phone.last.hello(deviceData())
        phone.last.end()
        phone.pass(1_000)
        // Open, and saying nothing.
        assertEquals(2, server.connections.size)
        assertEquals(1, server.open.size)
        phone.pass(9_000)
        assertEquals(emptyList(), phone.names)
    }

    @Test
    fun replacedByAnotherConnectionNoneIsOpenedAgain() = phone { phone, server ->
        phone.open()
        phone.last.hello(deviceData())
        phone.last.end(why = "replaced")
        assertEquals(emptyList(), phone.names)
        assertTrue(phone.devices.replaced)
        phone.pass(600_000)
        assertEquals(1, server.connections.size)

        phone.put(away = true)
        phone.put(away = false)
        assertEquals(2, server.connections.size)
        assertFalse(phone.devices.replaced)
    }

    @Test
    fun theServerStoppingIsConnectedAfreshAfterAPause() = phone { phone, server ->
        phone.open()
        phone.last.hello()
        phone.last.end(why = "server")
        assertEquals(1, server.connections.size)
        phone.pass(1_000)
        assertEquals(2, server.connections.size)
    }

    @Test
    fun aFullAccountWaitsAMinute() = phone { phone, server ->
        server.refuse(HttpStatusCode.TooManyRequests, """{"error":"too_many_devices","values":{"maxDevices":32}}""")
        phone.open()
        phone.pass(59_999)
        assertEquals(1, server.connections.size)
        phone.pass(1)
        assertEquals(2, server.connections.size)
    }

    @Test
    fun aServerNotReadyIsAskedAgainWhenItSaid() = phone { phone, server ->
        server.refuse(HttpStatusCode.ServiceUnavailable, """{"error":"devices_not_now"}""", retryAfter = "5")
        phone.open()
        phone.pass(4_999)
        assertEquals(1, server.connections.size)
        phone.pass(1)
        assertEquals(2, server.connections.size)
    }

    @Test
    fun aServerThatSaysItHasNoDevicesIsAskedAgainAfterAMinute() = phone { phone, server ->
        phone.open()
        phone.last.hello(deviceData())
        server.refuse(HttpStatusCode.NotFound, """{"error":"devices_off"}""")
        phone.last.end()
        phone.pass(1_000)
        assertEquals(2, server.connections.size)
        // Its own word: nothing of other devices is said from this moment.
        assertEquals(emptyList(), phone.names)
        phone.pass(59_999)
        assertEquals(2, server.connections.size)
        phone.pass(1)
        assertEquals(3, server.connections.size)
    }

    @Test
    fun aRetryAfterOfNoneIsAMinute() = phone { phone, server ->
        server.refuse(HttpStatusCode.ServiceUnavailable, retryAfter = "0")
        phone.open()
        phone.pass(59_999)
        assertEquals(1, server.connections.size)
        phone.pass(1)
        assertEquals(2, server.connections.size)
    }

    @Test
    fun theServerBackInReachDoesNotCutARefusalsWait() = phone { phone, server ->
        server.refuse(HttpStatusCode.TooManyRequests, """{"error":"too_many_devices"}""")
        phone.open()
        phone.pass(5_000)
        phone.devices.serverReached(true)
        runCurrent()
        phone.pass(54_999)
        assertEquals(1, server.connections.size)
        phone.pass(1)
        assertEquals(2, server.connections.size)
    }

    @Test
    fun theSpreadNeverMakesAWaitLongerThanFiveMinutes() = runTest {
        val server = StandInServer(this)
        val phone = Phone(this, server, jitter = { it })
        server.refuse(HttpStatusCode.ServiceUnavailable, retryAfter = "290")
        phone.open()
        phone.pass(299_999)
        assertEquals(1, server.connections.size)
        phone.pass(1)
        assertEquals(2, server.connections.size)
    }

    @Test
    fun aReplacedConnectionOpensAgainAsTheAppComesToTheFront() = phone { phone, server ->
        phone.open()
        phone.last.hello(deviceData())
        phone.last.end(why = "replaced")
        phone.pass(600_000)
        assertEquals(1, server.connections.size)
        // A phone that casts never let go of it.
        phone.devices.cameToFront()
        runCurrent()
        assertEquals(2, server.connections.size)
        assertFalse(phone.devices.replaced)
    }

    @Test
    fun anotherAccountsConnectionOpensOnceTheOldOneIsClosed() = phone { phone, server ->
        phone.open("anna")
        phone.last.hello(deviceData())
        server.signedIn = "ben"
        phone.devices.want(DevicesWanted("ben", true))
        // Nothing of anna's is known from this moment.
        assertEquals("ben", phone.seen.account)
        assertEquals(emptyList(), phone.names)
        assertNull(phone.seen.ref)
        runCurrent()
        val (first, second) = server.connections
        assertEquals(0L, first.closedAtMs)
        assertEquals("Bearer token-of-ben", second.authorization)
        assertEquals(listOf(second), server.open)
    }

    @Test
    fun putAwayTheConnectionClosesAndBackInFrontItOpens() = phone { phone, server ->
        phone.open()
        phone.last.hello(deviceData())
        phone.put(away = true)
        assertTrue(server.open.isEmpty())
        assertEquals(emptyList(), phone.names)
        phone.pass(600_000)
        assertEquals(1, server.connections.size)

        phone.put(away = false)
        assertEquals(2, server.connections.size)
        assertEquals(1, server.open.size)
    }

    @Test
    fun theSwitchChangedConnectsAgainAndKeepsTheList() = phone { phone, server ->
        phone.open(shown = true)
        phone.last.hello(deviceData())
        phone.devices.want(DevicesWanted("anna", shown = false))
        runCurrent()
        assertEquals(2, server.connections.size)
        assertEquals(1, server.open.size)
        assertTrue("\"shown\":false" in phone.last.body)
        assertEquals(listOf("Living Room TV"), phone.names)
    }

    @Test
    fun theNextSignInIsConnectedWithBeforeThisOneEnds() = phone { phone, server ->
        phone.signInEndsAtMs = EPOCH + 300_000
        phone.renewsAfterMs = 240_000
        phone.open()
        phone.last.hello(deviceData())
        phone.pass(30_000)
        phone.last.say(": hb\n\n")
        repeat(7) {
            phone.pass(30_000)
            phone.last.say(": hb\n\n")
        }
        assertEquals(1, server.connections.size)
        phone.pass(15_000)
        assertEquals(1, phone.renewals)
        assertEquals(2, server.connections.size)
        assertEquals(255_000L, phone.last.openedAtMs)
        assertEquals(listOf(phone.last), server.open)
        assertEquals(listOf("Living Room TV"), phone.names)
    }

    @Test
    fun aConnectionThatEndsWithItsSignInIsFollowedAtOnce() = phone { phone, server ->
        phone.signInEndsAtMs = EPOCH + 30_000
        phone.open()
        phone.last.hello()
        phone.pass(30_000)
        phone.last.end()
        assertEquals(2, server.connections.size)
        assertEquals(30_000L, phone.last.openedAtMs)
    }

    @Test
    fun aConnectionThatEndsAsItOpensIsNotFollowedAtOnceAgain() = phone { phone, server ->
        phone.signInEndsAtMs = EPOCH - 1
        phone.open()
        phone.last.hello()
        phone.last.end()
        assertEquals(1, server.connections.size)
    }

    @Test
    fun theServerOutOfReachEndsTheConnectionAndBackInReachOpensItAtOnce() = phone { phone, server ->
        phone.open()
        phone.last.hello(deviceData())
        server.unanswered(5)
        phone.devices.serverReached(false)
        runCurrent()
        assertEquals(0L, server.connections.first().closedAtMs)
        phone.pass(10_000)
        assertEquals(emptyList(), phone.names)
        val tried = server.connections.size
        phone.pass(100)
        assertEquals(tried, server.connections.size)
        phone.devices.serverReached(true)
        runCurrent()
        assertEquals(tried + 1, server.connections.size)
        assertEquals(10_100L, phone.last.openedAtMs)
    }

    @Test
    fun theServersClockIsReadFromHello() = phone { phone, _ ->
        phone.open()
        phone.last.hello(arrived = 9_000_000_000L)
        assertEquals(9_000_000_000L - BOOT, phone.seen.clockOffsetMs)
    }

    @Test
    fun anAskNamesWhoAsksAndIsSentOnce() = phone { phone, server ->
        phone.open()
        phone.last.hello(deviceData(playing = playingData()))
        val asking = async { phone.devices.pause(TV) }
        runCurrent()
        assertEquals(AskOutcome.Done, asking.await())
        val ask = server.asks.single()
        assertEquals("/api/v1/me/devices/$TV/ask", ask.path)
        assertEquals("Bearer token-of-anna", ask.authorization)
        assertEquals("""{"do":"pause","by":"$OWN"}""", ask.body)
    }

    @Test
    fun anAskWithoutAnAnswerIsGivenUpAfterThreeSeconds() = phone { phone, server ->
        phone.open()
        phone.last.hello(deviceData(playing = playingData()))
        server.silentAsk()
        val asking = async { phone.devices.pause(TV) }
        phone.pass(2_999)
        assertTrue(asking.isActive)
        phone.pass(1)
        assertEquals(AskOutcome.NoAnswer, asking.await())
        phone.pass(60_000)
        phone.last.say(": hb\n\n")
        assertEquals(1, server.asks.size)
    }

    @Test
    fun theServersRefusalsOfAnAsk() = phone { phone, server ->
        phone.open()
        phone.last.hello(deviceData(playing = playingData()))
        suspend fun answered(status: HttpStatusCode, body: String): AskOutcome {
            server.asked = { respondText(body, status) }
            val asking = async { phone.devices.pause(TV) }
            runCurrent()
            return asking.await()
        }
        fun refused(reason: String) = """{"error":"device_refused","reason":"$reason","detail":"the device can't do what was asked"}"""

        assertEquals(AskOutcome.NoAnswer, answered(HttpStatusCode.GatewayTimeout, """{"error":"device_no_answer"}"""))
        assertEquals(AskOutcome.NoAnswer, answered(HttpStatusCode.NotFound, """{"error":"device_gone"}"""))
        assertEquals(AskOutcome.NoAnswer, answered(HttpStatusCode.ServiceUnavailable, """{"error":"devices_not_now"}"""))
        assertEquals(AskOutcome.CannotPlay, answered(HttpStatusCode.Conflict, refused("cannot_play")))
        assertEquals(AskOutcome.NeedsClick, answered(HttpStatusCode.Conflict, refused("needs_click")))
        assertEquals(AskOutcome.Refused, answered(HttpStatusCode.Conflict, refused("not_now")))
        assertEquals(AskOutcome.Refused, answered(HttpStatusCode.TooManyRequests, """{"error":"too_many_asks"}"""))
        assertEquals(7, server.asks.size)
    }

    /** A pause asked of [ref] once, and what became of it. */
    private suspend fun OwnDevices.pause(ref: String): AskOutcome =
        AskOutcome.valueOf(ask(ref, Ask(Control.Toggle, "pause")).outcome.name)

    @Test
    fun aStartIsDoneBesideTheOtherAsksAndAnsweredWhenItIsDone() = runTest {
        val server = StandInServer(this)
        val done = kotlinx.coroutines.CompletableDeferred<DeviceAnswer>()
        val phone = Phone(this, server) { ask, _, _ -> if (ask.what == "start") done.await() else DeviceAnswer.notNow }
        phone.open()
        phone.last.hello(arrived = ARRIVED)
        phone.last.ask(askData("start", id = "a-1", until = ARRIVED + 20_000, more = ""","itemId":"item-1","session":"old""""))
        phone.last.ask(askData("pause", id = "a-2", until = ARRIVED + 20_000))
        assertEquals(listOf("/api/v1/me/devices/asks/a-2"), server.answers.map { it.path })
        phone.pass(15_000)
        done.complete(DeviceAnswer.done("playing", 601))
        runCurrent()
        assertEquals("/api/v1/me/devices/asks/a-1", server.answers.last().path)
        assertEquals("""{"done":true,"state":"playing","positionSec":601}""", server.answers.last().body)
    }

    /** What this phone may be asked for stays said while it is put away and
     *  comes back: the others would see it leave, and lose their choice. */
    @Test
    fun awayAndBackFiveTimesTheConnectionStandsAndSaysTheSame() = runTest {
        val server = StandInServer(this)
        var inFront = true
        val phone = Phone(this, server, can = { deviceCan(moves = true) }) { ask, _, _ ->
            if (ask.what == "start" && !inFront) DeviceAnswer.notNow else DeviceAnswer.done("playing", 1)
        }
        phone.open()
        phone.last.hello(arrived = ARRIVED)
        repeat(5) { i ->
            inFront = false
            phone.pass(1_000)
            phone.last.ask(askData("start", id = "away-$i", until = ARRIVED + 60_000))
            inFront = true
            phone.pass(1_000)
            phone.last.ask(askData("start", id = "back-$i", until = ARRIVED + 60_000))
        }
        assertEquals(1, server.connections.size)
        assertTrue(""""stop","start","handover"]""" in phone.last.body)
        assertEquals(List(5) { listOf(false, true) }.flatten(), server.answers.map { """"done":true""" in it.body })
    }

    @Test
    fun onlyAServerThatMovesTitlesIsToldOfIt() {
        assertEquals(DEVICE_CAN, deviceCan(moves = false))
        assertEquals(listOf("start", "handover"), deviceCan(moves = true) - DEVICE_CAN.toSet())
    }

    @Test
    fun aStartNamesNoSubtitleOrSaysNothingOfIt() {
        fun ask(more: String) = (deviceEvent("ask", askData("start", more = more)) as DeviceEvent.Ask).ask
        assertEquals(true, ask(""","itemId":"i","subtitle":null""").subtitleSaid)
        assertEquals(false, ask(""","itemId":"i"""").subtitleSaid)
        val wish = startWish(ask(""","itemId":"i","extraId":"x","positionSec":12.7,"audio":"a1","subtitle":"sub-1","paused":true,"session":"s""""))
        assertEquals(StartWish("i", "x", 12, "a1", "sub-1", subtitleSaid = true, paused = true, session = "s"), wish)
        assertNull(startWish(ask("")))
    }
}
