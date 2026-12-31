package cloud.nalet.chino.mobile.cast

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The position the TV plays, written back while casting, as the phone's own
 * player writes it. A fake TV reports its status and ticks the way the Cast
 * SDK's RemoteMediaClient does: a status when something changes, a tick a
 * second while it plays.
 */
class CastProgressTest {
    /** The fake TV and the writes the reporter made of what it reported. */
    private class Tv(var writer: CastWriter? = ME) {
        var now = 0L
        val writes = mutableListOf<CastProgressWrite>()
        var asks = 0
        var session: String? = null
        val reporter = CastProgressReporter(
            writer = { writer }, now = { now }, write = { writes += it }, askStatus = { asks++ }, sessionOf = { session },
        )
        var tag: CastTag? = tagOf("m1")
        var durationMs = 5_400_000L

        fun status(state: RemotePlayerState, positionMs: Long, idle: RemoteIdleReason = RemoteIdleReason.None) =
            reporter.onStatus(RemoteMediaStatus(tag, state, idle, positionMs, durationMs))

        /** One tick, a second after the last. */
        fun tick(positionMs: Long) {
            now += 1_000
            reporter.onProgress(positionMs, durationMs)
        }

        /** Plays [seconds] from [fromMs], a tick a second. */
        fun play(fromMs: Long, seconds: Int) {
            status(RemotePlayerState.Playing, fromMs)
            for (s in 1..seconds) tick(fromMs + s * 1_000L)
        }
    }

    private fun write(itemId: String, sec: Int, final: Boolean, durationSec: Int = 5400, account: String = ME.accountId) =
        CastProgressWrite(account, itemId, sec, durationSec, final)

    @Test
    fun nothingIsWrittenBeforeTheTvPlays() {
        val tv = Tv()
        tv.reporter.loading("L1", "m1", startMs = 600_000)
        tv.status(RemotePlayerState.Loading, 0)
        tv.status(RemotePlayerState.Buffering, 0)
        repeat(30) { tv.tick(0) }
        tv.reporter.onSessionEnding()
        assertTrue(tv.writes.isEmpty())
    }

    @Test
    fun theTvsPositionIsWrittenEveryTenSecondsWhilePlayingForTheAccountItIsOf() {
        val tv = Tv()
        tv.reporter.loading("L1", "m1", startMs = 600_000)
        tv.play(fromMs = 600_000, seconds = 25)
        assertEquals(listOf(write("m1", 610, final = false), write("m1", 620, final = false)), tv.writes)
    }

    @Test
    fun aPositionShortOfWhereTheTvWasToldToStartIsNotPlayedYet() {
        val tv = Tv()
        tv.reporter.loading("L1", "m1", startMs = 600_000)
        // The head of the stream, reported before the start lands.
        tv.status(RemotePlayerState.Playing, 0)
        for (s in 1..9) tv.tick(s * 1_000L)
        tv.tick(600_400)
        assertEquals(listOf(write("m1", 600, final = false)), tv.writes)
    }

    @Test
    fun aPauseWritesThePositionReached() {
        val tv = Tv()
        tv.play(fromMs = 1_000_000, seconds = 5)
        tv.status(RemotePlayerState.Paused, 1_005_000)
        assertEquals(listOf(write("m1", 1005, final = false)), tv.writes)
        // Paused, the ticks write nothing more.
        repeat(60) { tv.tick(1_005_000) }
        assertEquals(1, tv.writes.size)
    }

    @Test
    fun stopCastingKeepsTheLastPositionTheTvConfirmed() {
        val tv = Tv()
        tv.play(fromMs = 1_000_000, seconds = 4)
        tv.reporter.onSessionEnding()
        assertEquals(listOf(write("m1", 1004, final = true)), tv.writes)
        assertNull(tv.reporter.trackedItemId)
    }

    @Test
    fun theEndWritesTheLastPositionTheServerDecidesItIsFinished() {
        val tv = Tv()
        tv.play(fromMs = 5_390_000, seconds = 9)
        tv.status(RemotePlayerState.Idle, 0, RemoteIdleReason.Finished)
        // The last second played, not the idle player's 0: chino-api's rule
        // then marks the title finished.
        assertEquals(listOf(write("m1", 5399, final = true)), tv.writes)
    }

    @Test
    fun anotherPhonesMediaAnExtraAndAnotherSendersAreNotWritten() {
        val other = Tv().apply { tag = tagOf("m1", owner = "another-phone") }
        other.play(fromMs = 1_000_000, seconds = 30)
        other.reporter.onSessionEnding()
        assertTrue(other.writes.isEmpty())

        val extra = Tv().apply { tag = tagOf("m1", extraId = "x1", progress = false) }
        extra.play(fromMs = 0, seconds = 30)
        extra.reporter.onSessionEnding()
        assertTrue(extra.writes.isEmpty())

        val none = Tv().apply { tag = null }
        none.play(fromMs = 0, seconds = 30)
        assertTrue(none.writes.isEmpty())
    }

    @Test
    fun ticksAfterAnAccountSwitchWriteNothing() {
        // Another account is picked on the phone (setActive and a new
        // shell); the TV plays on and reports no new status, only the SDK's
        // one-second ticks.
        val tv = Tv()
        tv.play(fromMs = 1_000_000, seconds = 5)
        tv.writer = YOU
        for (s in 6..20) tv.tick(1_000_000 + s * 1_000L)
        tv.reporter.onSessionEnding()
        assertTrue(tv.writes.isEmpty(), "written while another account is signed in: ${tv.writes}")
        assertNull(tv.reporter.trackedItemId)
    }

    @Test
    fun anAccountSwitchLetsTheTitleGoUnwritten() {
        val tv = Tv()
        tv.play(fromMs = 1_000_000, seconds = 5)
        tv.writer = YOU
        tv.reporter.writerChanged()
        tv.status(RemotePlayerState.Paused, 1_006_000)
        tv.reporter.onSessionEnding()
        assertTrue(tv.writes.isEmpty())
    }

    @Test
    fun anAccountTheServerDeletedIsLetGoWithNoWriteWhateverTheTvStillReports() {
        // Delete account while its title plays on the TV: the server has
        // deleted what it kept of the account, and the phone writes nothing
        // more of it - not the last position, not one the TV reports while
        // casting stops, though the account is still signed in meanwhile.
        val tv = Tv()
        tv.play(fromMs = 1_000_000, seconds = 5)
        tv.reporter.letGoUnwritten(ME.accountId)
        assertNull(tv.reporter.trackedItemId)
        tv.play(fromMs = 1_006_000, seconds = 15)
        tv.status(RemotePlayerState.Paused, 1_021_000)
        tv.reporter.onSessionEnding()
        assertTrue(tv.writes.isEmpty(), "written for a deleted account: ${tv.writes}")
        // The next account signed in writes as before.
        tv.writer = YOU
        tv.reporter.writerChanged()
        tv.tag = tagOf("m2", owner = YOU.owner)
        tv.play(fromMs = 0, seconds = 3)
        tv.reporter.onSessionEnding()
        assertEquals(listOf(write("m2", 3, final = true, account = YOU.accountId)), tv.writes)
    }

    @Test
    fun theSameTitleLoadedAgainKeepsItsStartGuard() {
        val tv = Tv()
        tv.play(fromMs = 2_400_000, seconds = 3)
        // The phone loads the same title again from 12:00; the receiver ends
        // the old media session first.
        tv.reporter.loading("L2", "m1", startMs = 720_000)
        tv.status(RemotePlayerState.Idle, 0, RemoteIdleReason.Interrupted)
        assertEquals(listOf(write("m1", 2403, final = true)), tv.writes)
        tv.writes.clear()
        // The head, before the start lands.
        tv.tag = tagOf("m1", load = "L2")
        tv.status(RemotePlayerState.Playing, 3_000)
        for (s in 4..13) tv.tick(s * 1_000L)
        assertTrue(tv.writes.isEmpty(), "the head written over the resume point: ${tv.writes}")
    }

    @Test
    fun aNewLoadOfTheTitleEndsTheOldOneAtItsPositionEvenWithoutAnIdle() {
        val tv = Tv()
        tv.play(fromMs = 2_400_000, seconds = 3)
        tv.reporter.loading("L2", "m1", startMs = 720_000)
        tv.tag = tagOf("m1", load = "L2")
        tv.status(RemotePlayerState.Buffering, 0)
        tv.status(RemotePlayerState.Playing, 720_000)
        for (s in 1..10) tv.tick(720_000 + s * 1_000L)
        assertEquals(listOf(write("m1", 2403, final = true), write("m1", 730, final = false)), tv.writes)
    }

    @Test
    fun anotherTitleOnTheTvEndsTheFirstAtItsLastPosition() {
        val tv = Tv()
        tv.play(fromMs = 1_000_000, seconds = 5)
        tv.tag = tagOf("m2", load = "L2")
        tv.status(RemotePlayerState.Buffering, 0)
        assertEquals(listOf(write("m1", 1005, final = true)), tv.writes)
        assertEquals("m2", tv.reporter.trackedItemId)
    }

    @Test
    fun theLengthIsTheTvsInSeconds() {
        val tv = Tv().apply { durationMs = 1_320_500 }
        tv.play(fromMs = 60_000, seconds = 10)
        assertEquals(1320, tv.writes.single().durationSec)
    }

    @Test
    fun afterAGapInTheTicksNothingCountsUntilTheTvReports() {
        val tv = Tv()
        tv.play(fromMs = 1_000_000, seconds = 5)
        // The phone was frozen a minute. The SDK reckons on from its last
        // status; the TV had paused at 1030 s meanwhile.
        tv.now += 60_000
        tv.reporter.onProgress(1_066_000, tv.durationMs)
        for (s in 67..70) tv.tick(1_000_000 + s * 1_000L)
        assertEquals(1, tv.asks, "the TV is asked once, not at every tick")
        assertTrue(tv.writes.isEmpty())
        // The TV's own word.
        tv.status(RemotePlayerState.Paused, 1_030_000)
        tv.reporter.onSessionEnding()
        assertTrue(tv.writes.all { it.positionSec <= 1005 }, "a guess written: ${tv.writes}")
        assertEquals(write("m1", 1005, final = true), tv.writes.last())
    }

    @Test
    fun afterAGapTheTvsNextStatusCountsAgain() {
        val tv = Tv()
        tv.play(fromMs = 1_000_000, seconds = 5)
        tv.now += 60_000
        tv.reporter.onProgress(1_066_000, tv.durationMs)
        tv.status(RemotePlayerState.Playing, 1_066_000)
        for (s in 67..80) tv.tick(1_000_000 + s * 1_000L)
        assertEquals(listOf(write("m1", 1067, final = false), write("m1", 1077, final = false)), tv.writes)
    }

    @Test
    fun whileTheConnectionIsLostNothingCounts() {
        val tv = Tv()
        tv.play(fromMs = 1_000_000, seconds = 5)
        tv.reporter.onSuspended()
        for (s in 6..30) tv.tick(1_000_000 + s * 1_000L)
        assertTrue(tv.writes.isEmpty())
        assertTrue(tv.asks >= 1)
        tv.reporter.onSessionEnding()
        assertEquals(listOf(write("m1", 1005, final = true)), tv.writes)
    }

    @Test
    fun whereATitleStoodAsItFailedIsTheLastPositionTheTvConfirmed() {
        // 52 minutes without a pause: the TV sends no status meanwhile, only
        // the ticks; then a segment it can't read, straight to idle.
        val tv = Tv()
        tv.play(fromMs = 0, seconds = 3_130)
        tv.status(RemotePlayerState.Idle, 0, RemoteIdleReason.Error)
        assertEquals(write("m1", 3130, final = true), tv.writes.last())
        assertEquals(3_130_000L, tv.reporter.lastConfirmedMs("L1"))
        // Not the last status's 0:00: the later of the two.
        assertEquals(3_130_000L, castRecoveryAtMs(tv.reporter.lastConfirmedMs("L1"), lastStatusMs = 0L))
        assertEquals(3_200_000L, castRecoveryAtMs(3_130_000L, lastStatusMs = 3_200_000L))
        assertNull(castRecoveryAtMs(null, null))
        assertNull(tv.reporter.lastConfirmedMs("L9"))
    }

    @Test
    fun aRecoveryWritesNothingShortOfWhereTheTitleStood() {
        val tv = Tv()
        tv.play(fromMs = 0, seconds = 3_130)
        tv.status(RemotePlayerState.Idle, 0, RemoteIdleReason.Error)
        tv.writes.clear()
        // Loaded once more at 52:10; the TV lands a few seconds short of it,
        // on a key frame, and the viewer pauses at once.
        tv.reporter.loading("L2", "m1", startMs = 3_130_000, floorMs = 3_130_000)
        tv.tag = tagOf("m1", load = "L2")
        tv.status(RemotePlayerState.Playing, 3_125_000)
        tv.tick(3_126_000)
        tv.status(RemotePlayerState.Paused, 3_126_000)
        tv.reporter.onSessionEnding()
        assertTrue(tv.writes.isEmpty(), "an earlier position over 52:10: ${tv.writes}")
    }

    @Test
    fun aRecoveryWritesOnOncePastWhereTheTitleStood() {
        val tv = Tv()
        tv.reporter.loading("L2", "m1", startMs = 3_130_000, floorMs = 3_130_000)
        tv.tag = tagOf("m1", load = "L2")
        tv.play(fromMs = 3_125_000, seconds = 15)
        assertEquals(listOf(write("m1", 3135, final = false)), tv.writes)
    }

    private companion object {
        val ME = CastWriter("account-a", "owner-a")
        val YOU = CastWriter("account-b", "owner-b")

        fun tagOf(
            itemId: String,
            load: String = "L1",
            owner: String = ME.owner,
            extraId: String? = null,
            progress: Boolean = true,
        ) = CastTag(itemId, extraId, owner, progress, load, linksExpireAtMs = 0L)
    }

    @Test
    fun handedOverItsPlaceIsWrittenOnceMoreAndNothingAfter() {
        val tv = Tv()
        tv.session = "s1"
        tv.reporter.loading("L1", "m1", startMs = 600_000)
        tv.play(fromMs = 600_000, seconds = 5)
        tv.reporter.letGo(607_400)
        // The TV still says it plays it, and stops.
        tv.play(fromMs = 608_000, seconds = 25)
        tv.status(RemotePlayerState.Idle, 633_000, RemoteIdleReason.Canceled)
        tv.reporter.onSessionEnding()
        assertEquals(listOf(write("m1", 607, final = true).copy(session = "s1")), tv.writes)
    }

    @Test
    fun handedOverBeforeItPlayedItStandsWhereItWasToStartAndNothingIsWritten() {
        val tv = Tv()
        tv.reporter.loading("L1", "m1", startMs = 600_000)
        tv.status(RemotePlayerState.Buffering, 0)
        assertEquals(600_000, tv.reporter.placeMs("L1", 0))
        tv.reporter.letGo(600_000)
        assertTrue(tv.writes.isEmpty())
    }

    @Test
    fun aTitleTakenOverFromTheTvIsWrittenNoMore() {
        val tv = Tv()
        tv.play(fromMs = 600_000, seconds = 5)
        tv.reporter.movedAway()
        tv.play(fromMs = 606_000, seconds = 25)
        tv.reporter.onSessionEnding()
        assertTrue(tv.writes.isEmpty())
    }

    @Test
    fun toldToGoOnElsewhereNothingShortOfItCounts() {
        val tv = Tv()
        tv.reporter.loading("L1", "m1", startMs = 900_000)
        tv.status(RemotePlayerState.Paused, 900_000)
        // The other device stood before the place this one was loaded at.
        tv.reporter.goesTo(600_000)
        tv.reporter.saveAt(600_000)
        tv.play(fromMs = 600_000, seconds = 10)
        assertEquals(listOf(write("m1", 600, final = false), write("m1", 610, final = false)), tv.writes)
    }

    @Test
    fun aPlaceNamesTheSessionItWasPlayedInAlsoOnceTheNextTitlesIsOpen() {
        val tv = Tv()
        tv.session = "s1"
        tv.play(fromMs = 600_000, seconds = 5)
        tv.session = null
        tv.tag = tagOf("m2", load = "L2")
        tv.status(RemotePlayerState.Playing, 1_000)
        assertEquals(listOf(write("m1", 605, final = true).copy(session = "s1")), tv.writes)
    }
}
