@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.mobile.cast

import cloud.nalet.chino.mobile.data.api.AudioPick
import cloud.nalet.chino.mobile.data.api.SidecarSubtitle
import cloud.nalet.chino.mobile.data.api.SubtitlePick
import cloud.nalet.chino.mobile.data.api.TrackInfo
import cloud.nalet.chino.mobile.data.devices.Ask
import cloud.nalet.chino.mobile.data.devices.Control
import cloud.nalet.chino.mobile.data.devices.DeviceAnswer
import cloud.nalet.chino.mobile.data.devices.Outcome
import cloud.nalet.chino.mobile.data.devices.askOwnCast
import cloud.nalet.chino.mobile.data.devices.asked
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CastAskControlsTest {
    /** A connected TV that plays anna's title; it says of its level only what
     *  [hears] makes of a turn. */
    private class Tv : AskedTv {
        var isConnected = true
        var shows: RemoteMediaStatus? = playingOf("anna-1")
        var level = 0.5
        var quiet = false
        val told = mutableListOf<String>()

        /** The level the TV says after being turned to one; null: nothing. */
        var hears: (Double) -> Double? = { it }
        var hearsMute = true
        private var heard: (() -> Unit)? = null

        override fun connected() = isConnected
        override fun status() = shows
        override suspend fun play() = command("play")
        override suspend fun pause() = command("pause")
        override suspend fun seek(ms: Long) = command("seek $ms")
        override suspend fun tracks(ids: List<Long>) = command("tracks $ids")
        override fun level() = level
        override fun muted() = quiet

        override fun turn(level: Double) {
            told += "level $level"
            val says = hears(level) ?: return
            this.level = says
            heard?.invoke()
        }

        override fun mute(quiet: Boolean) {
            told += "mute $quiet"
            if (!hearsMute) return
            this.quiet = quiet
            heard?.invoke()
        }

        override fun onVolume(heard: () -> Unit): () -> Unit {
            this.heard = heard
            return { this.heard = null }
        }

        private fun command(what: String): Boolean {
            told += what
            return true
        }
    }

    private class Phone : AskedPhone {
        var isCut = false
        var casts = true
        val told = mutableListOf<String>()

        override fun cut() = isCut
        override fun owner() = "anna-1"
        override fun underWay() = casts
        override fun meantToPlay(status: RemoteMediaStatus) = true
        override fun title(itemId: String): CastTitle? = null
        var seen = CastTracksSeen(emptyList(), emptyList(), null, null, null)
        override fun tracks(tag: CastTag) = seen
        override fun picked(itemId: String, audio: AudioPick?, subtitle: SubtitlePick?) {
            told += "picked ${audio ?: subtitle}"
        }
        override fun coming(itemId: String) = false
        override fun load(itemId: String) {
            told += "load $itemId"
        }
        override fun stop() {
            told += "stop"
        }
    }

    private class Cast(test: TestScope) {
        val tv = Tv()
        val phone = Phone()
        val controls = CastAskControls({ tv }, phone)
        val asks = CastAsked(controls) { test.testScheduler.currentTime }

        suspend fun take(what: String, level: Double? = null, muted: Boolean? = null) =
            asks.take(asked(what, level = level, muted = muted, cast = true)) { 4_000L }
    }

    private fun cast(block: suspend TestScope.(Cast) -> Unit) = runTest { block(Cast(this)) }

    @Test
    fun aTrackAskedOfTheCastIsAPickWithItsKind11C56() = cast { c ->
        c.phone.seen = CastTracksSeen(
            tracks = listOf(
                TvTrack(2, TvTrackType.Audio, "de", "German Commentary"),
                TvTrack(1000, TvTrackType.Text, "en", "English", sidecarId = "s1", sdh = true),
            ),
            active = emptyList(),
            master = null,
            masterUrl = null,
            sidecars = listOf(SidecarSubtitle(id = "s1", lang = "eng", url = "u", label = "English SDH")),
            audio = listOf(TrackInfo(name = "German Commentary", language = "ger", commentary = true)),
        )
        // The phone's own controls, and another device's ask.
        assertEquals(Outcome.Done, askOwnCast(c.asks, Ask(Control.Audio, "audio", track = "tv:2"), testScheduler.currentTime).outcome)
        c.asks.take(asked("subtitles", track = "tv:1000", cast = true)) { 4_000L }
        c.asks.take(asked("subtitles", trackSaid = true, cast = true)) { 4_000L }
        assertEquals(
            listOf(
                "picked ${AudioPick("de", commentary = true)}",
                "picked ${SubtitlePick("en", sdh = true)}",
                "picked ${SubtitlePick("off")}",
            ),
            c.phone.told,
        )
        // A track the TV hasn't is none.
        c.phone.told.clear()
        c.asks.take(asked("audio", track = "tv:9", cast = true)) { 4_000L }
        assertEquals(emptyList(), c.phone.told)
    }

    @Test
    fun aTvThatDoesNotAnswerIsNotCastingAndIsToldNothing() = cast { c ->
        assertTrue(c.controls.casting())
        c.phone.isCut = true
        assertFalse(c.controls.casting())
        assertNull(c.controls.now())
        assertEquals(DeviceAnswer.notNow, c.take("stop"))
        assertEquals(DeviceAnswer.notNow, c.take("pause"))
        c.phone.isCut = false
        c.tv.isConnected = false
        assertFalse(c.controls.casting())
        assertNull(c.controls.now())
        assertEquals(emptyList(), c.tv.told + c.phone.told)
    }

    @Test
    fun aTitleAnotherAccountPutOnTheTvDoesNotObey() = cast { c ->
        c.phone.casts = false
        c.tv.shows = playingOf("ben-1")
        assertNull(c.controls.now())
        for (what in listOf("play", "pause", "stop")) assertEquals(DeviceAnswer.notNow, c.take(what))
        assertEquals(DeviceAnswer.notNow, c.take("volume", level = 10.0))
        assertEquals(emptyList(), c.tv.told + c.phone.told)
    }

    @Test
    fun aLevelAskedOfAMutedTvBringsTheSoundBack() = cast { c ->
        c.tv.quiet = true
        assertEquals(DeviceAnswer.done("playing", 100), c.take("volume", level = 20.0))
        assertEquals(listOf("level 0.2", "mute false"), c.tv.told)
        // A level of nothing leaves it mute.
        c.tv.told.clear()
        c.tv.quiet = true
        assertEquals(DeviceAnswer.done("playing", 100), c.take("volume", level = 0.0))
        assertEquals(listOf("level 0.0"), c.tv.told)
    }

    /** This phone's own controls work whatever its TV plays. */
    @Test
    fun theControlsOwnWorkATitleAnotherAccountPutThere() = cast { c ->
        c.phone.casts = false
        c.tv.shows = playingOf("ben-1")
        val own = c.controls.own()
        assertTrue(own.casting())
        assertEquals("item-1", own.now()?.itemId)
        assertNull(c.controls.now())
    }

    /** Media with none of the app's tag: another device is refused; the
     *  phone's own controls play, pause and stop it. */
    @Test
    fun mediaWithoutTheTagObeysThePhonesControlsAlone() = cast { c ->
        c.phone.casts = false
        c.tv.shows = playingOf("anna-1").copy(tag = null)
        for (what in listOf("play", "pause", "stop")) assertEquals(DeviceAnswer.notNow, c.take(what))
        assertEquals(emptyList(), c.tv.told + c.phone.told)
        for ((control, does) in listOf(Control.Toggle to "pause", Control.Toggle to "play", Control.Stop to "stop")) {
            assertEquals(Outcome.Done, askOwnCast(c.asks, Ask(control, does), testScheduler.currentTime).outcome, does)
        }
        assertEquals(listOf("pause", "play"), c.tv.told)
        assertEquals(listOf("stop"), c.phone.told)
    }

    /** A TV whose level is fixed takes the word and never says it moved: that
     *  is a refusal to the phone's controls too, not a silent TV. */
    @Test
    fun aLevelThatStaysPutIsRefusedToThePhonesControls() = cast { c ->
        c.tv.hears = { null }
        c.tv.hearsMute = false
        for (ask in listOf(Ask(Control.Volume, "volume", level = 20), Ask(Control.Mute, "volume", muted = true))) {
            val before = testScheduler.currentTime
            assertEquals(Outcome.Refused, askOwnCast(c.asks, ask, before).outcome, "$ask")
            assertEquals(TV_ANSWER_MS, testScheduler.currentTime - before)
        }
        assertEquals(listOf("level 0.2", "mute true"), c.tv.told)
    }

    @Test
    fun aLevelTheTvNeverTookIsNotDone() = cast { c ->
        c.tv.hears = { null }
        assertEquals(DeviceAnswer.notNow, c.take("volume", level = 20.0))
        assertEquals(listOf("level 0.2"), c.tv.told)
    }

    @Test
    fun anotherChangeOfTheLevelIsNoAnswer() = cast { c ->
        // Turned up on the TV while it was asked to go down.
        c.tv.hears = { 0.7 }
        assertEquals(DeviceAnswer.notNow, c.take("volume", level = 20.0))
    }

    @Test
    fun theLevelAskedForOrTowardItIsDone() = cast { c ->
        assertEquals(DeviceAnswer.done("playing", 100), c.take("volume", level = 20.0))
        // A TV with steps of its own stops short of it.
        c.tv.hears = { 0.3 }
        assertEquals(DeviceAnswer.done("playing", 100), c.take("volume", level = 60.0))
        // There already: nothing to hear.
        c.tv.hears = { null }
        assertEquals(DeviceAnswer.done("playing", 100), c.take("volume", level = 30.0))
    }

    @Test
    fun muteIsDoneWhenTheTvSaysSo() = cast { c ->
        assertEquals(DeviceAnswer.done("playing", 100), c.take("volume", muted = true))
        c.tv.hearsMute = false
        assertEquals(DeviceAnswer.notNow, c.take("volume", muted = false))
    }

    private companion object {
        fun playingOf(owner: String) = RemoteMediaStatus(
            tag = CastTag("item-1", null, owner, writesProgress = true, load = "l1", linksExpireAtMs = 0),
            state = RemotePlayerState.Playing,
            positionMs = 100_000,
            durationMs = 600_000,
        )
    }
}
