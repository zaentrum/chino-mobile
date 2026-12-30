@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.mobile.data.devices

import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import io.ktor.client.engine.mock.respond
import kotlin.test.Test
import kotlin.test.assertEquals

/** What another device asks of this phone, from the connection to the answer
 *  chino-api takes. */
class DeviceAsksTest {
    private class Asks(val server: StandInServer, val phone: Phone, val players: AskedPlayers, val player: FakePlayer) {
        /** What was answered, to which ask. */
        val answers: List<String> get() = server.answers.map { "${it.path.substringAfterLast('/')} ${it.body}" }
    }

    private fun asks(
        slow: CompletableDeferred<Unit>? = null,
        block: suspend TestScope.(Asks) -> Unit,
    ) = runTest {
        val server = StandInServer(this)
        val players = AskedPlayers(StandardTestDispatcher(testScheduler), { testScheduler.currentTime })
        val player = FakePlayer()
        players.register(player)
        var waiting = slow
        val phone = Phone(this, server) { ask, account, holds ->
            waiting?.also { waiting = null }?.await()
            players.take(ask, account, holds)
        }
        phone.open()
        block(Asks(server, phone, players, player))
    }

    private suspend fun Asks.greet() = phone.last.hello(arrived = ARRIVED)

    @Test
    fun theContractsAskIsDoneAndAnswered() = asks { asks ->
        asks.greet()
        asks.phone.last.say(
            "event: ask\ndata: {\"id\":\"r7\",\"from\":\"Alex's phone\",\"until\":1794768133000," +
                "\"do\":\"seek\",\"positionSec\":1200}\n\n",
        )
        assertEquals(listOf("seek 1200000", "from Alex's phone/null"), asks.player.did)
        val answer = asks.server.answers.single()
        assertEquals("/api/v1/me/devices/asks/r7", answer.path)
        assertEquals("Bearer token-of-anna", answer.authorization)
        assertEquals("""{"done":true,"state":"playing","positionSec":1200}""", answer.body)
    }

    @Test
    fun anAskIsGivenItsEndOnThisDevicesClock() = runTest {
        val server = StandInServer(this)
        val ends = mutableListOf<Long?>()
        val phone = Phone(this, server) { ask, _, _ ->
            ends += ask.endsAtMs
            null
        }
        phone.open()
        phone.last.hello(arrived = ARRIVED)
        val at = testScheduler.currentTime
        phone.last.ask(askData(until = ARRIVED + 4_000))
        assertEquals(listOf<Long?>(BOOT + at + 4_000), ends)
    }

    @Test
    fun aRefusalSaysItsReason() = asks { asks ->
        asks.greet()
        asks.phone.last.ask(askData("start"))
        assertEquals(listOf("""a-1 {"done":false,"reason":"cannot_play"}"""), asks.answers)
    }

    @Test
    fun noneForSubtitlesIsSaidAsNull() = asks { asks ->
        asks.greet()
        asks.phone.last.ask(askData("subtitles", id = "off", more = ",\"track\":null"))
        asks.phone.last.ask(askData("subtitles", id = "unsaid"))
        asks.phone.last.ask(askData("subtitles", id = "on", more = ",\"track\":\"sub-1\""))
        assertEquals(
            listOf("subtitles null", "from Alex's phone/null", "subtitles sub-1", "from Alex's phone/null"),
            asks.player.did,
        )
        assertEquals("""unsaid {"done":false,"reason":"cannot_play"}""", asks.answers[1])
    }

    @Test
    fun twoAtOnceAreDoneOneAfterTheOther() {
        val first = CompletableDeferred<Unit>()
        asks(slow = first) { asks ->
            asks.greet()
            asks.phone.last.say("event: ask\ndata: ${askData(id = "one")}\n\nevent: ask\ndata: ${askData("play", id = "two")}\n\n")
            assertEquals(emptyList(), asks.player.did)
            first.complete(Unit)
            runCurrent()
            assertEquals(listOf("pause", "from Alex's phone/null", "play", "from Alex's phone/null"), asks.player.did)
            assertEquals(listOf("one", "two"), asks.answers.map { it.substringBefore(' ') })
        }
    }

    @Test
    fun oneThatGrewTooOldWhileWaitingItsTurnIsDropped() {
        val first = CompletableDeferred<Unit>()
        asks(slow = first) { asks ->
            asks.greet()
            asks.phone.last.ask(askData(id = "one", until = ARRIVED + 60_000))
            asks.phone.last.ask(askData(id = "two"))
            asks.phone.pass(5_001)
            first.complete(Unit)
            runCurrent()
            assertEquals(listOf("one"), asks.answers.map { it.substringBefore(' ') })
            assertEquals(listOf("pause", "from Alex's phone/null"), asks.player.did)
        }
    }

    @Test
    fun oneReadThirtySecondsLateIsNeitherDoneNorAnswered() = asks { asks ->
        asks.greet()
        asks.phone.pass(30_000)
        asks.phone.last.ask(askData())
        assertEquals(emptyList(), asks.player.did)
        assertEquals(emptyList(), asks.answers)
    }

    @Test
    fun oneReadLateBehindItsHelloIsNeitherDoneNorAnswered() = asks { asks ->
        // The phone slept: hello and the ask are read together, thirty
        // seconds after the connection was asked for.
        asks.phone.pass(30_000)
        asks.phone.last.say("event: hello\ndata: ${helloData(arrived = ARRIVED)}\n\nevent: ask\ndata: ${askData()}\n\n")
        assertEquals(emptyList(), asks.player.did)
        assertEquals(emptyList(), asks.answers)
    }

    @Test
    fun withoutAnEndOrAClockNothingIsDone() = asks { asks ->
        asks.phone.last.hello()
        asks.phone.last.ask(askData())
        asks.phone.last.hello(arrived = ARRIVED)
        asks.phone.last.ask(askData(until = null))
        assertEquals(emptyList(), asks.player.did)
        assertEquals(emptyList(), asks.answers)
    }

    @Test
    fun oneBeforeHelloIsNotRead() = asks { asks ->
        asks.phone.last.ask(askData())
        asks.greet()
        assertEquals(emptyList(), asks.player.did)
        assertEquals(emptyList(), asks.answers)
    }

    @Test
    fun theAnswerGoesOutThoughTheConnectionIsCutWhileItIsDone() {
        val doing = CompletableDeferred<Unit>()
        asks(slow = doing) { asks ->
            asks.greet()
            asks.phone.last.ask(askData())
            asks.phone.last.cut()
            doing.complete(Unit)
            runCurrent()
            assertEquals(listOf("a-1"), asks.answers.map { it.substringBefore(' ') })
        }
    }

    @Test
    fun anotherAccountChosenWhileItIsDoneTheAnswerGoesOutAsTheFirst() {
        val doing = CompletableDeferred<Unit>()
        asks(slow = doing) { asks ->
            asks.greet()
            // Taken before the account changes, done and answered after.
            asks.phone.last.ask(askData())
            asks.server.signedIn = "ben"
            asks.phone.devices.want(DevicesWanted("ben", true))
            runCurrent()
            doing.complete(Unit)
            runCurrent()
            assertEquals("Bearer token-of-anna", asks.server.answers.single().authorization)
        }
    }

    @Test
    fun oneWaitingWhenAnotherAccountIsChosenIsDroppedWithoutAnAnswer() {
        val first = CompletableDeferred<Unit>()
        asks(slow = first) { asks ->
            asks.greet()
            asks.phone.last.ask(askData(id = "one"))
            asks.phone.last.ask(askData(id = "two"))
            asks.server.signedIn = "ben"
            asks.phone.devices.want(DevicesWanted("ben", true))
            runCurrent()
            first.complete(Unit)
            runCurrent()
            assertEquals(listOf("one"), asks.answers.map { it.substringBefore(' ') })
        }
    }

    @Test
    fun aServerThatDoesNotTakeTheAnswerEndsNothing() = asks { asks ->
        asks.greet()
        asks.server.answered = { respond("", HttpStatusCode.NotFound) }
        asks.phone.last.ask(askData(id = "one"))
        asks.phone.last.ask(askData("play", id = "two"))
        assertEquals(listOf("one", "two"), asks.answers.map { it.substringBefore(' ') })
        assertEquals(1, asks.server.open.size)
    }

    @Test
    fun aPlayerThatFailsAnswersNotNowAndTheNextAskIsStillTaken() = runTest {
        val server = StandInServer(this)
        var fails = true
        val phone = Phone(this, server) { _, _, _ ->
            if (fails) {
                fails = false
                error("released")
            }
            DeviceAnswer.done("paused", 1)
        }
        phone.open()
        phone.last.hello(arrived = ARRIVED)
        phone.last.ask(askData(id = "one"))
        phone.last.ask(askData(id = "two"))
        assertEquals(
            listOf("""{"done":false,"reason":"not_now"}""", """{"done":true,"state":"paused","positionSec":1}"""),
            server.answers.map { it.body },
        )
    }
}
