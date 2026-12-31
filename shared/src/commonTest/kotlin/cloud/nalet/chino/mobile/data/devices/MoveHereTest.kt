@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.mobile.data.devices

import cloud.nalet.chino.mobile.data.play.TookPlaySession
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A title the person takes to this phone from its own list: as another
 *  device's start, and said nothing of where they ended it themself. The stage
 *  fails where two play. */
class MoveHereTest {
    private fun stage(block: suspend TestScope.(Stage) -> Unit) = runTest { block(Stage(this)) }

    private val wish = StartWish("item-1", positionSec = 600, session = "old", local = true)

    private fun Stage.moves(wish: StartWish = this@MoveHereTest.wish, onCast: Boolean = false): Deferred<DeviceAnswer?> =
        test.async(start = CoroutineStart.UNDISPATCHED) { players.startHere(wish, account, onCast) }

    /** The other device plays on, and no place was saved from here. */
    private fun Stage.stayedThere(what: String) {
        assertTrue(server.other.plays, "$what: the other device plays on")
        assertEquals(emptyList(), server.saves.filter { it.startsWith("phone item-1 ") }, what)
        assertEquals(emptyList(), screens.filter { it.order != null }, what)
        assertEquals(emptyList(), held, what)
    }

    @Test
    fun theTitleGoesOnHereOnceTheOtherDeviceHasStopped() = stage { _ ->
        for ((loadsInMs, moves) in listOf(1_000L to true, 19_000L to false, null to false)) {
            val stage = Stage(this)
            stage.loadsInMs = loadsInMs
            val answer = stage.outcome(stage.moves())
            if (moves) {
                assertEquals(DeviceAnswer.done("playing", 601), answer)
                assertTrue(stage.top.plays)
                assertEquals(listOf("other item-1 601", "phone item-1 601"), stage.server.saves)
                // Nobody else asked: no line says from whom.
                assertEquals(emptyList(), stage.top.did.filter { it.startsWith("from") })
            } else {
                assertEquals(DeviceAnswer.notNow, answer, "$loadsInMs")
                stage.stayedThere("$loadsInMs")
            }
        }
    }

    @Test
    fun aRefusedTakeIsSaidAndTheTitleStaysThere() = stage { _ ->
        val refusals = mapOf(
            "404 without a code" to refusal(404),
            "503" to refusal(503),
        )
        for ((what, refusal) in refusals) {
            val stage = Stage(this)
            stage.server.takes += { throw refusal }
            stage.server.takes += { throw refusal }
            assertEquals(false, stage.outcome(stage.moves())?.done, what)
            stage.stayedThere(what)
        }
    }

    @Test
    fun whatThePersonDoesHereMeanwhileEndsItWithoutAWord() = stage { _ ->
        val ends = mapOf<String, suspend Stage.() -> Unit>(
            "a press" to { top.order?.press() },
            "the app put away" to {
                inFront = false
                players.putAway()
            },
            "the player left" to { close(top) },
            "a stop" to { ask("stop") },
        )
        for ((what, end) in ends) {
            val stage = Stage(this)
            val move = stage.moves()
            stage.pass(700)
            stage.end()
            assertNull(stage.outcome(move), what)
            stage.pass(5_000)
            stage.stayedThere(what)
        }
    }

    @Test
    fun aPressAfterTheTakeWasSentStopsNeither() = stage { stage ->
        val move = stage.moves()
        stage.pass(1_250)
        assertEquals(1, stage.server.calls.count { it.startsWith("take") })
        stage.top.order?.press()
        assertEquals(true, stage.outcome(move)?.done)
        assertTrue(stage.top.plays)
    }

    @Test
    fun anotherAccountOrAnAppThatIsNotInFrontMovesNothing() = stage { stage ->
        val move = stage.moves()
        stage.account = "ben"
        assertEquals(false, stage.outcome(move)?.done)
        stage.stayedThere("another account")
        stage.inFront = false
        assertEquals(DeviceAnswer.notNow, stage.players.startHere(wish, "ben", false))
    }

    @Test
    fun oneStartAtATimeWhoeverAskedForIt() = stage { stage ->
        val move = stage.moves()
        stage.pass(100)
        assertEquals(DeviceAnswer.notNow, stage.start("item-2").await())
        assertEquals(DeviceAnswer.notNow, stage.moves(wish.copy(itemId = "item-2")).await())
        assertEquals(true, stage.outcome(move)?.done)
        assertEquals("item-1", stage.top.itemId)
    }

    @Test
    fun anExtraComesHereAndSavesNoPlace() = stage { stage ->
        stage.server.other.pause()
        assertEquals(true, stage.outcome(stage.moves(wish.copy(extraId = "x1", session = null, positionSec = 30)))?.done)
        assertEquals("x1", stage.top.extraId)
        assertEquals(emptyList(), stage.server.saves)
    }

    @Test
    fun whatThisPhonePlayedIsBackWhereNothingComesOfIt() = stage { stage ->
        stage.show(PhonePlayer(stage, "item-9", atMs = 50_000, plays = true))
        stage.loadsInMs = null
        assertEquals(false, stage.outcome(stage.moves())?.done)
        assertEquals("item-9", stage.top.itemId)
        assertTrue(stage.top.plays)
        assertEquals(50, stage.top.positionMs() / 1000 - 0)
    }

    // ---- to the TV this phone casts to, and from it

    @Test
    fun theTvTakesTheTitleOfThisPhonesOwnPlayer() = stage { stage ->
        val gone = mutableListOf<String>()
        val here = PhonePlayer(stage, "item-9", atMs = 50_000, plays = true)
        stage.show(here)
        stage.players.cast = object : AskedCast {
            override suspend fun take(ask: DeviceAsked, from: AskedBy, holds: () -> Boolean): DeviceAnswer? = null
            override suspend fun start(order: StartOrder) {
                assertTrue(order.wish.local)
                delay(1_000)
                // The phone plays on until the server asks it.
                assertTrue(here.plays)
                val said = stage.ask("handover", "item-9")
                gone += "${said?.positionSec}"
                order.finish(DeviceAnswer.done("playing", said?.positionSec))
            }
        }
        val answer = stage.outcome(stage.moves(StartWish("item-9", session = "s-own", local = true), onCast = true))
        assertEquals(DeviceAnswer.done("playing", 51), answer)
        assertEquals(listOf("51"), gone)
        assertEquals(0, stage.screens.size)
        assertEquals(listOf("phone item-9 51"), stage.server.saves)
    }

    @Test
    fun aTvThatTakesNothingLeavesThisPhonesPlayerAlone() = stage { stage ->
        val here = PhonePlayer(stage, "item-9", atMs = 50_000, plays = true)
        stage.show(here)
        // No cast at all, and one that can't.
        assertEquals(false, stage.outcome(stage.moves(StartWish("item-9", session = "s-own", local = true), onCast = true))?.done)
        stage.players.cast = AskedCast { _, _, _ -> null }
        assertEquals(DeviceAnswer.cannotPlay, stage.outcome(stage.moves(StartWish("item-9", session = "s-own", local = true), onCast = true)))
        assertEquals(here, stage.top)
        assertTrue(here.plays)
        assertEquals(emptyList(), stage.server.saves)
    }

    @Test
    fun whatThisPhoneCastsComesToItsPlayer() = stage { stage ->
        val asks = mutableListOf<String>()
        stage.players.cast = AskedCast { ask, _, _ ->
            asks += ask.what
            DeviceAnswer.done("paused", 700)
        }
        stage.server.takes += {
            val answer = stage.ask("handover", "item-1", cast = true)
            stage.server.other.pause()
            TookPlaySession(answer?.positionSec, answer?.state)
        }
        assertEquals(DeviceAnswer.done("paused", 700), stage.outcome(stage.moves()))
        assertEquals(listOf("handover"), asks)
        assertEquals(false, stage.top.plays)
    }
}
