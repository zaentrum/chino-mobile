@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.mobile.cast

import cloud.nalet.chino.mobile.data.api.Segment
import cloud.nalet.chino.mobile.data.devices.AskedBy
import cloud.nalet.chino.mobile.data.devices.DeviceAnswer
import cloud.nalet.chino.mobile.data.devices.asked
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CastAsksTest {
    /** A TV that does what it is told, says no, or says nothing. */
    private class Tv(private val test: TestScope) : CastControls {
        var casting = true
        var playing: CastNow? = CastNow("item-1", null, "playing", false, 100_000, 600_000)
        var title: CastTitle? = CastTitle(
            previousId = "item-0",
            nextId = "item-2",
            segments = listOf(Segment("intro", 90_000, 130_000)),
        )
        var says: Boolean? = true
        var audios = mapOf("a1" to listOf(2L))
        var subtitleTracks = mapOf<String?, List<Long>>("sub-1" to listOf(5L), null to emptyList())
        val did = mutableListOf<String>()

        /** How long it was waited for, where it says nothing. */
        var waitedMs: Long? = null

        private suspend fun command(what: String, then: () -> Unit = {}): Boolean {
            did += what
            val answer = says
            if (answer == null) {
                val from = test.testScheduler.currentTime
                try {
                    awaitCancellation()
                } finally {
                    waitedMs = test.testScheduler.currentTime - from
                }
            }
            if (answer) then()
            return answer
        }

        /** Whether all its tracks can be named by now. */
        var named = true

        override fun namesRead() = named
        override fun casting() = casting
        override fun now() = playing
        override fun title(itemId: String) = title
        override suspend fun play() = command("play") { playing = playing?.copy(state = "playing") }
        override suspend fun pause() = command("pause") { playing = playing?.copy(state = "paused") }
        override suspend fun seek(ms: Long) = command("seek $ms") { playing = playing?.copy(state = "loading") }
        override fun audio(track: String) = audios[track]
        override fun subtitles(track: String?) = subtitleTracks[track]
        override suspend fun tracks(ids: List<Long>) = command("tracks $ids")
        override suspend fun volume(level: Int?, muted: Boolean?) = command("volume $level $muted")

        override fun stop() {
            did += "stop"
        }

        /** The title on its way to the TV. */
        var onItsWay: String? = null

        override fun coming(itemId: String) = onItsWay == itemId

        override fun load(itemId: String) {
            did += "load $itemId"
            onItsWay = itemId
        }
    }

    private class Asks(test: TestScope) {
        val tv = Tv(test)
        var nowMs = 1_000L
        val cast = CastAsked(tv) { nowMs }

        suspend fun take(
            what: String,
            positionSec: Double? = null,
            part: String? = null,
            track: String? = null,
            level: Double? = null,
            muted: Boolean? = null,
            trackSaid: Boolean = track != null,
            leftMs: Long = 4_000,
        ) = cast.take(
            asked(what, positionSec = positionSec, part = part, track = track, level = level, muted = muted, trackSaid = trackSaid, cast = true),
        ) { leftMs }
    }

    private fun asks(block: suspend TestScope.(Asks) -> Unit) = runTest { block(Asks(this)) }

    @Test
    fun theTvDoesWhatItIsAskedAndTheAnswerSaysHowItIsThen() = asks { asks ->
        assertEquals(DeviceAnswer.done("paused", 100), asks.take("pause"))
        assertEquals(DeviceAnswer.done("playing", 100), asks.take("play"))
        assertEquals(DeviceAnswer.done("loading", 110), asks.take("forward"))
        assertEquals(DeviceAnswer.done("loading", 90), asks.take("back"))
        assertEquals(DeviceAnswer.done("loading", 600), asks.take("seek", positionSec = 900.0))
        assertEquals(DeviceAnswer.done("loading", 130), asks.take("skip", part = "intro"))
        assertEquals(DeviceAnswer.done("loading", 100), asks.take("audio", track = "a1"))
        assertEquals(DeviceAnswer.done("loading", 100), asks.take("subtitles", track = "sub-1"))
        assertEquals(DeviceAnswer.done("loading", 100), asks.take("subtitles", trackSaid = true))
        assertEquals(DeviceAnswer.done("loading", 100), asks.take("volume", level = 40.4))
        assertEquals(DeviceAnswer.done("loading", 100), asks.take("volume", muted = true))
        assertEquals(
            listOf(
                "pause", "play", "seek 110000", "seek 90000", "seek 600000", "seek 130000",
                "tracks [2]", "tracks [5]", "tracks []", "volume 40 null", "volume null true",
            ),
            asks.tv.did,
        )
    }

    /** No network lies between this phone's controls and its TV. */
    @Test
    fun theControlsOwnAskHasTheWholeTimeAndASilentTvIsNoAnswer() = asks { asks ->
        val ask = asked("pause", cast = true).copy(endsAtMs = asks.nowMs + 3_000)
        asks.tv.says = null
        assertNull(asks.cast.takeOwn(ask))
        assertEquals(3_000L, asks.tv.waitedMs)
        asks.tv.says = false
        assertEquals(DeviceAnswer.notNow, asks.cast.takeOwn(ask))
        asks.tv.says = true
        assertEquals(DeviceAnswer.done("paused", 100), asks.cast.takeOwn(ask))
    }

    @Test
    fun aTrackAskedBeforeItsNamesAreReadIsNotNow() = asks { asks ->
        asks.tv.named = false
        assertEquals(DeviceAnswer.notNow, asks.take("audio", track = "a9"))
        assertEquals(DeviceAnswer.notNow, asks.take("subtitles", track = "sub-9"))
        asks.tv.named = true
        assertEquals(DeviceAnswer.cannotPlay, asks.take("audio", track = "a9"))
        assertEquals(DeviceAnswer.cannotPlay, asks.take("subtitles", track = "sub-9"))
    }

    @Test
    fun aTvThatSaysNoIsNotNow() = asks { asks ->
        asks.tv.says = false
        for (what in listOf("play", "pause", "forward")) assertEquals(DeviceAnswer.notNow, asks.take(what))
        assertEquals(DeviceAnswer.notNow, asks.take("volume", level = 10.0))
        assertEquals(DeviceAnswer.notNow, asks.take("audio", track = "a1"))
    }

    @Test
    fun aTvThatSaysNothingIsWaitedForNoLongerThanTheAskHolds() = asks { asks ->
        asks.tv.says = null
        assertEquals(DeviceAnswer.notNow, asks.take("pause", leftMs = 4_000))
        assertEquals(2_500L, asks.tv.waitedMs)
        assertEquals(DeviceAnswer.notNow, asks.take("pause", leftMs = 1_300))
        assertEquals(1_000L, asks.tv.waitedMs)
    }

    @Test
    fun theTimeLeftIsWhatTheAskStillHasOnThisPhonesClock() = asks { asks ->
        asks.tv.says = null
        val from = AskedBy("Alex's phone")
        val ask = asked("pause", cast = true).copy(endsAtMs = asks.nowMs + 1_300)
        assertEquals(DeviceAnswer.notNow, asks.cast.take(ask, from) { true })
        assertEquals(1_000L, asks.tv.waitedMs)
        // Too late by its turn: neither sent nor answered.
        assertNull(asks.cast.take(ask, from) { false })
        assertEquals(listOf("pause"), asks.tv.did)
    }

    @Test
    fun anAskWithNoTimeLeftForTheTvIsNeitherSentNorAnswered() = asks { asks ->
        assertNull(asks.take("pause", leftMs = 300))
        assertEquals(emptyList(), asks.tv.did)
    }

    @Test
    fun whatTheCastCantDoIsSaidSo() = asks { asks ->
        assertEquals(DeviceAnswer.cannotPlay, asks.take("audio", track = "a9"))
        assertEquals(DeviceAnswer.cannotPlay, asks.take("audio"))
        assertEquals(DeviceAnswer.cannotPlay, asks.take("subtitles", track = "sub-9"))
        assertEquals(DeviceAnswer.cannotPlay, asks.take("subtitles"))
        assertEquals(DeviceAnswer.cannotPlay, asks.take("volume"))
        assertEquals(DeviceAnswer.cannotPlay, asks.take("start"))
        assertEquals(emptyList(), asks.tv.did)
        asks.tv.playing = asks.tv.playing?.copy(state = "loading")
        assertEquals(DeviceAnswer.notNow, asks.take("audio", track = "a9"))
    }

    @Test
    fun whatCantBeDoneNowIsNotSent() = asks { asks ->
        val tv = asks.tv
        assertEquals(DeviceAnswer.notNow, asks.take("skip", part = "credits"))
        assertEquals(DeviceAnswer.notNow, asks.take("skip"))
        tv.playing = tv.playing?.copy(ended = true, durationMs = null)
        for (what in listOf("play", "back", "forward")) assertEquals(DeviceAnswer.notNow, asks.take(what))
        assertEquals(DeviceAnswer.notNow, asks.take("seek", positionSec = 1.0))
        assertEquals(DeviceAnswer.notNow, asks.take("seek"))
        tv.playing = null
        for (what in listOf("play", "pause", "next")) assertEquals(DeviceAnswer.notNow, asks.take(what))
        assertEquals(emptyList(), tv.did)
    }

    @Test
    fun stopStopsCastingAlsoWhileATitleIsOnItsWay() = asks { asks ->
        assertEquals(DeviceAnswer.done(positionSec = 100), asks.take("stop"))
        asks.tv.playing = null
        assertEquals(DeviceAnswer.done(), asks.take("stop"))
        assertEquals(listOf("stop", "stop"), asks.tv.did)
        asks.tv.casting = false
        assertEquals(DeviceAnswer.notNow, asks.take("stop"))
        assertEquals(2, asks.tv.did.size)
    }

    @Test
    fun nextPutsTheNextTitleOnTheTvAndNothingIsDoneUntilItIsThere() = asks { asks ->
        assertEquals(DeviceAnswer.done("loading", 0), asks.take("next"))
        assertEquals(listOf("load item-2"), asks.tv.did)
        assertEquals(DeviceAnswer.notNow, asks.take("pause"))
        assertEquals(DeviceAnswer.notNow, asks.take("next"))
        asks.tv.playing = asks.tv.playing?.copy(itemId = "item-2")
        assertEquals(DeviceAnswer.done("paused", 100), asks.take("pause"))
    }

    @Test
    fun aTitleThatNeverComesDoesNotLeaveTheCastDeaf() = asks { asks ->
        assertEquals(DeviceAnswer.done("loading", 0), asks.take("previous"))
        asks.nowMs += 19_999
        assertEquals(DeviceAnswer.notNow, asks.take("pause"))
        asks.nowMs += 1
        assertEquals(DeviceAnswer.done("paused", 100), asks.take("pause"))
    }

    @Test
    fun aTitleThatIsNotOnItsWayAnyMoreLeavesTheCastAtOnce() = asks { asks ->
        assertEquals(DeviceAnswer.done("loading", 0), asks.take("next"))
        asks.tv.onItsWay = null
        assertEquals(DeviceAnswer.done("paused", 100), asks.take("pause"))
    }

    @Test
    fun whatIsNotReadOfTheTitleYetIsNotNow() = asks { asks ->
        asks.tv.title = CastTitle(previousId = null, nextId = "item-2", segments = null)
        assertEquals(DeviceAnswer.notNow, asks.take("skip", part = "intro"))
        assertEquals(DeviceAnswer.done("loading", 0), asks.take("next"))
    }

    @Test
    fun withNothingFoundOfTheTitleYetOrNoNeighbourItIsNotNow() = asks { asks ->
        val tv = asks.tv
        tv.title = null
        assertEquals(DeviceAnswer.notNow, asks.take("next"))
        assertEquals(DeviceAnswer.notNow, asks.take("skip", part = "intro"))
        tv.title = CastTitle(previousId = null, nextId = null, segments = emptyList())
        assertEquals(DeviceAnswer.notNow, asks.take("next"))
        assertEquals(DeviceAnswer.notNow, asks.take("previous"))
        tv.title = CastTitle(previousId = "item-0", nextId = "item-2", segments = emptyList())
        tv.playing = tv.playing?.copy(extraId = "trailer")
        assertEquals(DeviceAnswer.notNow, asks.take("next"))
        assertEquals(emptyList(), tv.did)
    }
}
