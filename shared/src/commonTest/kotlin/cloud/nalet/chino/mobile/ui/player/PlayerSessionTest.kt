package cloud.nalet.chino.mobile.ui.player

import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.play.OpenPlaySession
import cloud.nalet.chino.mobile.data.play.PlayReport
import cloud.nalet.chino.mobile.data.play.OpenedPlaySession
import cloud.nalet.chino.mobile.data.play.PlayBeat
import cloud.nalet.chino.mobile.data.play.PlayDevice
import cloud.nalet.chino.mobile.data.play.PlayOpenings
import cloud.nalet.chino.mobile.data.play.PlaySession
import cloud.nalet.chino.mobile.data.play.PlaySessionPort
import cloud.nalet.chino.mobile.data.play.SessionState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame

/** A player screen's one session: kept across its titles, handed to the next
 *  player, ended as it is left - and ended before a cast opens one. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerSessionTest {
    private val calls = mutableListOf<String>()
    private var endAnswer: CompletableDeferred<Unit>? = null
    private var openFails = false
    private var sessionUnknown = false

    private val port = object : PlaySessionPort {
        private var opened = 0
        override suspend fun open(body: OpenPlaySession): OpenedPlaySession {
            calls += "open ${body.itemId}"
            if (openFails) error("no answer")
            opened++
            return OpenedPlaySession("s$opened", "pass-$opened")
        }

        override suspend fun beat(id: String, body: PlayBeat) {
            calls += "beat $id ${body.itemId}"
            if (sessionUnknown) throw ApiStatusException(404, "/api/v1/play/sessions")
        }

        override suspend fun end(id: String) {
            endAnswer?.await()
            calls += "end $id"
        }
    }

    private val openings = PlayOpenings()

    private fun TestScope.player(handed: PlaySession? = null) = PlayerSession(
        open = { itemId, extraId, hidden ->
            PlaySession(
                port, "play", { PlayDevice("d", "Pocket", "phone") }, "c", backgroundScope, openings,
                { testScheduler.currentTime }, itemId, extraId, hidden = hidden,
            )
        },
        handed = handed,
    )

    @Test
    fun aSessionFirstAskedForWhileHiddenIsNotOpenedAndSaysNothingUntilBack() = runTest {
        val player = player()
        // The title was still loading as the app was put away.
        player.away(true)
        val session = player.of("one", null)
        runCurrent()
        advanceTimeBy(300_000)
        runCurrent()

        assertEquals(emptyList(), calls)
        assertEquals(SessionState.Opening, session.state.value)

        player.away(false)
        runCurrent()

        assertEquals(listOf("open one"), calls)
        assertEquals("pass-1", session.pass())
    }

    @Test
    fun betweenTwoEpisodesNothingIsOpenedWhileHidden() = runTest {
        val player = player()
        val session = player.of("one", null)
        runCurrent()
        sessionUnknown = true
        session.check()
        sessionUnknown = false
        calls.clear()

        // The next episode of a lost session is an opening of its own.
        player.away(true)
        player.of("two", null)
        advanceTimeBy(300_000)
        runCurrent()
        assertEquals(emptyList(), calls)

        player.away(false)
        runCurrent()
        assertEquals(listOf("open two"), calls)
    }

    @Test
    fun theNextEpisodeKeepsTheSessionAndNamesItself() = runTest {
        val first = player()
        val session = first.of("one", null)
        runCurrent()

        val handed = first.handOn()
        first.end()
        val next = player(handed)
        assertSame(session, next.of("two", null))
        runCurrent()

        assertEquals(listOf("open one", "beat s1 two"), calls)
    }

    @Test
    fun aHandedSessionIsTakenByItsOwnTitleAloneAndElseEnds() = runTest {
        val handed = HandedSession()
        val first = player()
        val session = first.of("one", null)
        runCurrent()

        handed.hand("two", first.handOn())
        assertSame(session, handed.take("two"))
        assertNull(handed.take("two"))

        // The screen it was meant for never came: another title's does.
        handed.hand("two", session)
        assertNull(handed.take("three"))
        runCurrent()
        assertNull(handed.take("two"))
        assertEquals(listOf("open one", "end s1"), calls)
    }

    @Test
    fun leftItEndsTheSession() = runTest {
        val player = player()
        player.of("one", null)
        runCurrent()

        player.end()
        runCurrent()

        assertEquals(listOf("open one", "end s1"), calls)
        assertNull(player.session.value)
    }

    @Test
    fun theCastOpensOnlyOnceThePlayersSessionHasEnded() = runTest {
        val player = player()
        player.of("one", null)
        runCurrent()
        endAnswer = CompletableDeferred()

        player.end()
        backgroundScope.launch {
            player.awaitEnded()
            calls += "cast"
        }
        runCurrent()
        assertEquals(listOf("open one"), calls)
        endAnswer!!.complete(Unit)
        runCurrent()

        assertEquals(listOf("open one", "end s1", "cast"), calls)
    }

    @Test
    fun aCastThatDidNotStartTakesTheSessionBack() = runTest {
        val player = player()
        player.of("one", null)
        runCurrent()
        player.end()
        runCurrent()

        val again = player.of("one", null)
        runCurrent()

        assertEquals(listOf("open one", "end s1", "open one"), calls)
        assertEquals("pass-2", again.pass())
    }

    @Test
    fun aPlayerRefusedAsItsSessionEndedLoadsAgainOrLeavesItToTheScreen() {
        val open = SessionState.Open("s1", "pass-1", openedAtMs = 0)
        assertEquals(AfterRefusal.Reload, afterRefusal(open, reloads = 0))
        assertEquals(AfterRefusal.Reload, afterRefusal(SessionState.None, reloads = 1))
        assertEquals(AfterRefusal.GiveUp, afterRefusal(open, reloads = SESSION_RELOADS))
        assertEquals(AfterRefusal.Leave, afterRefusal(SessionState.Stopped("admin"), reloads = 0))
        assertEquals(AfterRefusal.Leave, afterRefusal(SessionState.Busy(1, emptyList()), reloads = 0))
    }

    @Test
    fun aLostSessionIsKeptForItsOwnTitleAloneAndAnotherTitleIsOpened() = runTest {
        val player = player()
        val session = player.of("one", null)
        runCurrent()
        sessionUnknown = true
        session.check()
        runCurrent()
        sessionUnknown = false
        calls.clear()

        // Tried again after it stopped: the same title, the same session.
        assertSame(session, player.of("one", null))
        assertNull(player.handOn())
        val next = player.of("two", null)
        runCurrent()

        assertNotSame(session, next)
        assertEquals(listOf("open two"), calls)
    }

    @Test
    fun thePlayerInTheBackgroundSaysSoToItsSession() = runTest {
        val player = player()
        player.of("one", null).report(PlayReport(paused = true))
        runCurrent()
        calls.clear()

        player.away(true)
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals(emptyList(), calls)

        player.away(false)
        runCurrent()
        assertEquals(listOf("beat s1 one"), calls)
    }

    @Test
    fun aSessionThatPlaysNoMoreIsReplacedAndNotHandedOn() = runTest {
        openFails = true
        val player = player()
        val session = player.of("one", null)
        runCurrent()
        assertEquals(SessionState.None, session.state.value)
        assertNull(player.handOn())

        openFails = false
        player.of("one", null)
        runCurrent()

        assertEquals(listOf("open one", "open one"), calls)
        assertEquals("pass-1", player.session.value?.pass())
    }
}
