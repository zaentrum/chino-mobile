package cloud.nalet.chino.mobile.ui.zap

import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.play.OpenPlaySession
import cloud.nalet.chino.mobile.data.play.OpenedPlaySession
import cloud.nalet.chino.mobile.data.play.PlayBeat
import cloud.nalet.chino.mobile.data.play.PlayDevice
import cloud.nalet.chino.mobile.data.play.PlayOpenings
import cloud.nalet.chino.mobile.data.play.PlaySession
import cloud.nalet.chino.mobile.data.play.PlaySessionPort
import cloud.nalet.chino.mobile.data.play.SessionState
import cloud.nalet.chino.mobile.ui.player.MediaRefusal
import cloud.nalet.chino.mobile.ui.player.PlaybackFailure
import cloud.nalet.chino.mobile.ui.player.PlayerSession
import cloud.nalet.chino.mobile.ui.player.SESSION_RELOADS
import cloud.nalet.chino.mobile.ui.player.SIGN_ANEW_WINDOW_MS
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/** One visit to Zap: its play session, the cards' links and what the server
 *  refuses them. */
@OptIn(ExperimentalCoroutinesApi::class)
class ZapPlayTest {
    private val calls = mutableListOf<String>()
    private var openRefused: ApiStatusException? = null

    private val port = object : PlaySessionPort {
        override suspend fun open(body: OpenPlaySession): OpenedPlaySession {
            calls += "open ${body.kind} ${body.itemId}"
            openRefused?.let { throw it }
            return OpenedPlaySession("s1", "pass-1")
        }

        override suspend fun beat(id: String, body: PlayBeat) {
            calls += "beat ${body.itemId} ${body.state} ${body.positionSec}"
        }

        override suspend fun end(id: String) {
            calls += "end $id"
        }
    }

    private var token = "tok"

    private fun TestScope.zap() = ZapPlay(
        visit = PlayerSession(
            open = { itemId, extraId, hidden ->
                PlaySession(
                    port, "zap", { PlayDevice("d", "Pocket", "phone") }, "c", backgroundScope, PlayOpenings(),
                    { testScheduler.currentTime }, itemId, extraId, hidden = hidden,
                )
            },
        ),
        streamToken = { token },
        now = { testScheduler.currentTime },
    )

    private val master = "https://media.example.com/api/v1/items/m1/play/master.m3u8?stream=old&q=high"
    private fun signed(with: String) = master.replace("stream=old", "stream=$with")

    @Test
    fun aVisitOpensItsSessionAndTheCardsStreamWithItsPass() = runTest {
        val zap = zap()
        assertEquals(signed("tok"), zap.link(master))

        assertIs<SessionState.Open>(zap.open("m1"))

        assertEquals(listOf("open zap m1"), calls)
        assertEquals(signed("pass-1"), zap.link(master))
        assertEquals("https://media.example.com/a.jpg", zap.link("https://media.example.com/a.jpg"))
        // Kept on the phone under the token's link, whatever it is asked with.
        assertEquals(signed("tok"), zap.cacheKey(signed("pass-1")))
    }

    @Test
    fun aServerWithoutSessionsStreamsWithTheTokenOfTheMoment() = runTest {
        openRefused = ApiStatusException(404, "/api/v1/play/sessions")
        val zap = zap()
        assertEquals(SessionState.None, zap.open("m1"))

        token = "tok-2"

        assertEquals(signed("tok-2"), zap.link(master))
    }

    @Test
    fun theBeatNamesTheCardAndWhereItIsAndTheLeftVisitEnds() = runTest {
        val zap = zap()
        zap.open("m1")
        zap.show("m2")
        runCurrent()
        zap.report(42, paused = true)
        advanceTimeBy(31_000)
        assertEquals("beat m2 paused 42", calls.last())

        zap.end()
        runCurrent()

        assertEquals("end s1", calls.last())
    }

    @Test
    fun aVisitWhoseFirstCardIsGoneOpensForTheNextOne() = runTest {
        openRefused = ApiStatusException(404, "/api/v1/play/sessions", "title_not_found")
        val zap = zap()
        assertEquals(SessionState.Missing, zap.open("gone"))
        zap.show("gone")
        runCurrent()
        assertEquals(listOf("open zap gone"), calls)

        openRefused = null
        zap.show("m2")
        runCurrent()

        assertEquals(listOf("open zap gone", "open zap m2"), calls)
        assertEquals(signed("pass-1"), zap.link(master))
    }

    @Test
    fun aCardPausedBeforeTheSessionWasThereIsSaidAsPaused() = runTest {
        val zap = zap()
        // The app paused while the feed was still loading.
        zap.report(12, paused = true)

        zap.open("m1")
        advanceTimeBy(31_000)

        assertEquals("beat m1 paused 12", calls.last())
    }

    @Test
    fun aCardRefusedAsItsSessionEndedIsLoadedAgainAtMostSoOften() = runTest {
        val zap = zap()
        zap.open("m1")

        assertEquals(0L, zap.reloadAfterEnded(reloads = 0))
        advanceTimeBy(1_000)
        assertEquals(4_000L, zap.reloadAfterEnded(reloads = 1))
        assertNull(zap.reloadAfterEnded(reloads = SESSION_RELOADS))
        assertEquals("beat m1 playing null", calls.last())
    }

    @Test
    fun aRefusedTokenIsSignedAnewOnceAndThenItIsSaid() = runTest {
        val zap = zap()
        assertNull(zap.refused(404))
        assertNull(zap.refused(null))

        assertEquals(MediaRefusal.SignAnew, zap.refused(401))
        advanceTimeBy(1_000)
        assertEquals(MediaRefusal.Stop(PlaybackFailure.SignInNotAccepted), zap.refused(401))

        zap.tryAgain()
        assertEquals(MediaRefusal.SignAnew, zap.refused(401))
        // A token that outlived another pause is signed anew, not said.
        advanceTimeBy(SIGN_ANEW_WINDOW_MS)
        assertEquals(MediaRefusal.SignAnew, zap.refused(401))
    }

    @Test
    fun theLinksAreServedByTheVisitOnScreen() = runTest {
        val first = zap()
        val second = zap()
        token = "tok-2"
        ZapLinks.serve(first)
        ZapLinks.serve(second)
        ZapLinks.leave(first)
        assertEquals(signed("tok-2"), ZapLinks.link(master))

        ZapLinks.leave(second)

        assertEquals(master, ZapLinks.link(master))
    }
}
