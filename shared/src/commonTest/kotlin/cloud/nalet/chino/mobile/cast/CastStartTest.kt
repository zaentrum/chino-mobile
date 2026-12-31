@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.mobile.cast

import cloud.nalet.chino.mobile.data.api.TrackInfo
import cloud.nalet.chino.mobile.data.devices.AskedPlayers
import cloud.nalet.chino.mobile.data.devices.DeviceAnswer
import cloud.nalet.chino.mobile.data.devices.DeviceAsked
import cloud.nalet.chino.mobile.data.devices.MoveServer
import cloud.nalet.chino.mobile.data.devices.Stands
import cloud.nalet.chino.mobile.data.devices.StartOrder
import cloud.nalet.chino.mobile.data.devices.asked
import cloud.nalet.chino.mobile.data.devices.refusal
import cloud.nalet.chino.mobile.data.play.PlayDevice
import cloud.nalet.chino.mobile.data.play.PlayOpenings
import cloud.nalet.chino.mobile.data.play.PlaySession
import cloud.nalet.chino.mobile.data.play.SessionState
import cloud.nalet.chino.mobile.data.play.TookPlaySession
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A title another device starts on the TV this phone casts to, or moves
 *  there and away: a stand-in of the TV and of the phone that casts. */
class CastStartTest {
    private class Tv(val test: TestScope) : CastControls, CastStarter {
        val server = MoveServer(test)
        val clock = server.now
        val did = mutableListOf<String>()
        val saves = mutableListOf<String>()
        var connected = true

        /** Out of reach: it says nothing, and hears nothing. */
        var cut = false

        /** Whether it answers a pause. */
        var answers = true
        var on: CastNow? = null
        private var sinceMs = 0L
        var loads: suspend () -> CastLoadResult = {
            delay(1_000)
            CastLoadResult.Playing
        }
        var held: PlaySession? = null
        var readable = true
        var backTo: String? = null
        var names = true
        var askedSoon = 0

        init {
            // At no moment do two devices play the title.
            test.backgroundScope.launch {
                while (true) {
                    assertEquals(false, server.other.plays && on?.let { it.itemId == server.other.itemId && it.state == "playing" } == true, "two play at ${clock()}")
                    delay(5)
                }
            }
        }

        fun plays(itemId: String, atMs: Long, state: String = "playing") {
            on = CastNow(itemId, null, state, false, atMs, 3_600_000)
            sinceMs = clock()
        }

        override fun casting() = connected
        override fun now(): CastNow? = on?.takeUnless { cut }?.let { if (it.state == "playing") it.copy(positionMs = it.positionMs + clock() - sinceMs) else it }
        override fun title(itemId: String): CastTitle? = null
        override fun coming(itemId: String) = false
        override fun namesRead() = names

        private fun set(state: String) {
            on = now()?.copy(state = state)
            sinceMs = clock()
        }

        override suspend fun play(): Boolean {
            did += "play"
            set("playing")
            return true
        }

        override suspend fun pause(): Boolean {
            did += "pause"
            if (!answers) awaitCancellation()
            delay(100)
            set("paused")
            return true
        }

        override suspend fun seek(ms: Long): Boolean {
            did += "seek $ms"
            on = now()?.copy(positionMs = ms)
            sinceMs = clock()
            return true
        }

        override fun audio(track: String) = listOf(2L).takeIf { track == "a1" }
        override fun subtitles(track: String?) = if (track == null) listOf(2L) else null
        override suspend fun tracks(ids: List<Long>): Boolean {
            did += "tracks $ids"
            return true
        }

        override suspend fun volume(level: Int?, muted: Boolean?) = true
        override fun stop() {
            did += "stop"
            on = null
            connected = false
            held?.close()
        }

        override fun load(itemId: String) = Unit
        override suspend fun start(order: StartOrder) = startOnTv(order, this, this)
        override fun handOver(atMs: Long) {
            saves += "${on?.itemId} ${atMs / 1000}"
            on = null
            connected = false
        }

        override fun askSoon() {
            askedSoon++
        }

        override fun connected() = connected
        override fun stands(): Stands? = now()?.let { Stands(it.itemId, it.extraId, it.positionMs, it.state == "paused") }
        override suspend fun read(itemId: String, extraId: String?, positionMs: Long?, paused: Boolean): CastMediaInput? {
            delay(50)
            if (!readable) return null
            return CastMediaInput(
                "http://tv/api", itemId, extraId, "http://tv/$itemId/master.m3u8", null, null, durationMs = 3_600_000,
                startMs = positionMs ?: 300_000, autoplay = !paused, sidecars = emptyList(),
                subtitleStart = CastSubtitleStart.Off, writesProgress = true, restart = true,
            )
        }

        override suspend fun keepPlace() {
            stands()?.let { saves += "${it.itemId} ${it.positionMs / 1000}" }
        }

        override suspend fun put(input: CastMediaInput, from: String?): CastLoadResult {
            val session = PlaySession(
                port = server, kind = "play", device = { PlayDevice("d/cast", "TV", "tv") }, client = "c", scope = test.backgroundScope,
                openings = PlayOpenings(), now = clock, itemId = input.itemId, extraId = input.extraId, elapsed = clock, from = from,
            )
            held = session
            when (session.settled()) {
                is SessionState.Open -> Unit
                else -> return CastLoadResult.Ended
            }
            on = null
            did += "load ${input.itemId} ${input.startMs / 1000} ${if (input.autoplay) "playing" else "paused"}"
            val result = loads()
            if (result == CastLoadResult.Playing) plays(input.itemId, input.startMs, if (input.autoplay) "playing" else "paused")
            return result
        }

        override fun session() = held
        override fun hasIt(itemId: String, extraId: String?) = on?.itemId == itemId
        override suspend fun audioTracks(itemId: String, extraId: String?, more: Boolean) = emptyList<TrackInfo>()
        override fun goesTo(ms: Long) = Unit
        override suspend fun save(ms: Long) {
            saves += "${on?.itemId} ${ms / 1000}"
        }

        override fun back(former: Stands?) {
            backTo = former?.let { "${it.itemId} ${it.positionMs / 1000} ${if (it.paused) "paused" else "playing"}" } ?: "nothing"
            on = null
            held?.close()
        }
    }

    private class Cast(val test: TestScope) {
        val tv = Tv(test)
        val asks = CastAsked(tv, tv.clock)
        val players = AskedPlayers(StandardTestDispatcher(test.testScheduler), tv.clock).apply { cast = asks }

        fun start(session: String? = "old", more: DeviceAsked.() -> DeviceAsked = { this }): Deferred<DeviceAnswer?> {
            val ask = asked("start", cast = true).copy(itemId = "item-1", session = session, endsAtMs = tv.clock() + 20_000).more()
            return test.backgroundScope.async(start = CoroutineStart.UNDISPATCHED) { players.take(ask, "anna") { true } }
        }

        suspend fun handover(itemId: String = "item-1") =
            players.take(asked("handover", cast = true).copy(itemId = itemId, endsAtMs = tv.clock() + 2_000), "anna") { true }

        fun pass(ms: Long) {
            test.advanceTimeBy(ms)
            test.runCurrent()
        }
    }

    private fun cast(block: suspend TestScope.(Cast) -> Unit) = runTest { block(Cast(this)) }

    private val notNow = DeviceAnswer.notNow

    @Test
    fun aTitleIsMovedToTheTvAndGoesOnWhereTheOtherDeviceStood() = cast { cast ->
        val answer = cast.start().await()
        assertEquals("playing", answer?.state)
        assertEquals(answer?.positionSec, (cast.tv.server.other.positionMs / 1000).toInt())
        assertEquals(listOf("load item-1 300 paused", "seek ${answer!!.positionSec!! * 1000L}", "play"), cast.tv.did)
        // This phone wrote no place before the take, and one after it.
        assertEquals(listOf("item-1 ${answer.positionSec}"), cast.tv.saves)
        assertEquals("playing", cast.tv.now()?.state)
    }

    @Test
    fun heldItIsPausedAgainWhoeverHasItPlay() = cast { cast ->
        cast.tv.server.takes += {
            // Its own remote, while the other device is still asked.
            cast.tv.server.other.pause()
            cast.tv.play()
            delay(500)
            assertEquals("paused", cast.tv.now()?.state)
            TookPlaySession(700, "paused")
        }
        assertEquals(DeviceAnswer.done("paused", 700), cast.start().await())
        assertEquals("paused", cast.tv.now()?.state)
    }

    @Test
    fun whereNothingComesOfItTheTvPlaysOnWhatItPlayed() = cast { _ ->
        val fails = mapOf<String, Tv.() -> Unit>(
            "not_now" to { server.takes += { throw refusal(503) } },
            "cannot_play" to { loads = { CastLoadResult.Failed(CastFailure("TV", "", "item-1", false)) } },
            "never" to { loads = { awaitCancellation() } },
        )
        for ((why, set) in fails) {
            val cast = Cast(this)
            cast.tv.plays("item-9", 50_000)
            cast.tv.set()
            assertEquals(DeviceAnswer.refused(if (why == "never") "not_now" else why), cast.start().await(), why)
            assertEquals("item-9 50 playing", cast.tv.backTo, why)
            assertEquals(listOf("item-9 50"), cast.tv.saves, why)
            assertTrue(cast.tv.server.other.plays, why)
        }
    }

    @Test
    fun aTitleThatCantBeReadTakesNothingAway() = cast { cast ->
        cast.tv.plays("item-9", 50_000)
        cast.tv.readable = false
        assertEquals(notNow, cast.start().await())
        assertNull(cast.tv.backTo)
        assertEquals("item-9", cast.tv.on?.itemId)
        assertEquals(emptyList(), cast.tv.saves)
    }

    @Test
    fun aRefusedOpeningSaysWhy() = cast { cast ->
        cast.tv.server.openings += { throw refusal(409, "too_many_streams") }
        assertEquals(DeviceAnswer.refused("too_many_streams"), cast.start(session = null).await())
        assertEquals("nothing", cast.tv.backTo)
        val taking = Cast(this)
        taking.tv.server.openings += { throw refusal(409, "too_many_streams") }
        assertEquals(notNow, taking.start().await())
    }

    @Test
    fun aPressHereEndsItBeforeTheTakeAndTheConnectionsEndDoes() = cast { _ ->
        val pressed = Cast(this)
        val start = pressed.start()
        pressed.pass(500)
        assertEquals(notNow, pressed.asks.takeOwn(asked("play", cast = true).copy(endsAtMs = 9_000)))
        assertEquals(notNow, start.await())
        assertTrue(pressed.tv.server.other.plays)

        val lost = Cast(this)
        val other = lost.start()
        lost.pass(500)
        lost.tv.connected = false
        assertEquals(notNow, other.await())
        assertTrue(lost.tv.server.other.plays)
    }

    @Test
    fun aStopEndsTheStartAndTheCast() = cast { cast ->
        cast.tv.plays("item-9", 50_000)
        val start = cast.start()
        cast.pass(500)
        assertEquals(DeviceAnswer.done(), cast.players.take(asked("stop", cast = true), "anna") { true })
        assertEquals(notNow, start.await())
        assertEquals("stop", cast.tv.did.last())
        assertNull(cast.tv.backTo)
    }

    @Test
    fun theTracksAskedForAreOnBeforeItPlays() = cast { cast ->
        cast.start { copy(audio = "a1", subtitle = null, subtitleSaid = true) }.await()
        assertEquals(listOf("tracks [2]", "tracks [2]"), cast.tv.did.filter { it.startsWith("tracks") })
        assertTrue(cast.tv.did.indexOf("play") > cast.tv.did.lastIndexOf("tracks [2]"))
        // Names that are never read hold it up for a while, not for ever.
        val nameless = Cast(this)
        nameless.tv.names = false
        assertEquals(true, nameless.start { copy(audio = "a1") }.await()?.done)
    }

    @Test
    fun handedOverTheCastEndsAtTheTvsPlace() = cast { cast ->
        cast.tv.server.other.pause()
        cast.tv.plays("item-1", 125_000)
        assertEquals(DeviceAnswer.done("playing", 125), cast.handover())
        assertEquals(listOf("item-1 125"), cast.tv.saves)
        assertEquals(false, cast.tv.connected)
        assertEquals(listOf("pause"), cast.tv.did)
    }

    @Test
    fun aTvThatDoesntSayItPausedIsStoppedWhereItMustBeByThen() = cast { cast ->
        cast.tv.server.other.pause()
        cast.tv.plays("item-1", 125_000)
        cast.tv.answers = false
        val from = cast.tv.clock()
        assertEquals(DeviceAnswer.done("playing", 126), cast.handover())
        assertEquals(HANDOVER_PAUSE_MS, cast.tv.clock() - from)
        assertEquals(false, cast.tv.connected)
    }

    @Test
    fun aHandoverIsRefusedForAnotherTitleAndForATvOutOfReach() = cast { cast ->
        cast.tv.server.other.pause()
        cast.tv.plays("item-1", 125_000)
        assertEquals(notNow, cast.handover("item-2"))
        assertEquals(0, cast.tv.askedSoon)
        cast.tv.cut = true
        assertEquals(notNow, cast.handover())
        assertEquals(1, cast.tv.askedSoon)
        assertEquals(emptyList(), cast.tv.saves)
        assertTrue(cast.tv.connected)
        // Paused, it says so.
        cast.tv.cut = false
        cast.tv.plays("item-1", 125_000, "paused")
        assertEquals(DeviceAnswer.done("paused", 125), cast.handover())
    }
}
