@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.mobile.data.devices

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A player of a title as the asks find it: what was done to it, in order. */
internal class FakePlayer(override val account: String? = "anna") : AskedPlayer, AskedControls {
    var covered = false
    var download = false
    var shows = true
    var why = "not_now"
    var state = "playing"
    var ended = false
    var positionMs = 1_043_000L
    var durationMs: Long? = 2_483_000L
    var part: String? = null
    var next: String? = "item-2"
    var previous: String? = "item-0"
    var tracksKnown = true
    var audios = listOf("a0", "a1")
    var subtitleNames = listOf("sub-1", "emb:4")
    val did = mutableListOf<String>()

    override fun covered() = covered
    override fun download() = download
    override fun controls(): AskedControls? = takeIf { shows }
    override fun whyNone() = why

    override fun stop(): Int? {
        did += "stop"
        return (positionMs / 1000).toInt()
    }

    override fun state() = state
    override fun ended() = ended
    override fun positionMs() = positionMs
    override fun durationMs() = durationMs

    override fun play() {
        did += "play"
        state = "playing"
    }

    override fun pause() {
        did += "pause"
        state = "paused"
    }

    override fun seekTo(ms: Long) {
        did += "seek $ms"
        positionMs = ms
    }

    override fun part() = part

    override fun skip() {
        did += "skip"
    }

    override fun open(next: Boolean): String? = (if (next) this.next else previous)?.also { did += "open $it" }

    override fun tracksKnown() = tracksKnown
    override fun audio(track: String) = (track in audios).also { if (it) did += "audio $track" }
    override fun subtitles(track: String?) =
        (track == null || track in subtitleNames).also { if (it) did += "subtitles $track" }

    override fun volume(level: Int?, muted: Boolean?) {
        did += "volume $level $muted"
    }

    override fun asked(from: AskedBy) {
        did += "from ${from.name}/${from.kind}"
    }
}

internal fun asked(
    what: String,
    from: String? = "Alex's phone",
    positionSec: Double? = null,
    part: String? = null,
    track: String? = null,
    level: Double? = null,
    muted: Boolean? = null,
    trackSaid: Boolean = track != null,
    cast: Boolean = false,
) = DeviceAsked(
    id = "a-1",
    from = from,
    until = UNTIL,
    what = what,
    positionSec = positionSec,
    part = part,
    track = track,
    level = level,
    muted = muted,
    cast = cast,
).copy(trackSaid = trackSaid)

class AskedPlayersTest {
    private class Asks(test: TestScope) {
        var nowMs = 1_000L
        val players = AskedPlayers(StandardTestDispatcher(test.testScheduler), { nowMs }, { name -> "phone".takeIf { name == "Alex's phone" } })
        val player = FakePlayer()
        val leave = players.register(player)

        suspend fun take(ask: DeviceAsked) = players.take(ask, "anna") { true }
    }

    private fun asks(block: suspend TestScope.(Asks) -> Unit) = runTest { block(Asks(this)) }

    /** What a done ask is answered with, the player as it is after it. */
    private fun done(state: String, positionSec: Int) = DeviceAnswer.done(state, positionSec)

    private val from = "from Alex's phone/phone"

    @Test
    fun whatTheButtonsDoIsDoneAndAnsweredWithTheStateAfterIt() = asks { asks ->
        val player = asks.player
        assertEquals(done("paused", 1043), asks.take(asked("pause")))
        assertEquals(done("playing", 1043), asks.take(asked("play")))
        assertEquals(done("playing", 1053), asks.take(asked("forward")))
        assertEquals(done("playing", 1043), asks.take(asked("back")))
        assertEquals(done("playing", 1200), asks.take(asked("seek", positionSec = 1200.0)))
        player.part = "intro"
        assertEquals(done("playing", 1200), asks.take(asked("skip", part = "intro")))
        assertEquals(done("playing", 1200), asks.take(asked("audio", track = "a1")))
        assertEquals(done("playing", 1200), asks.take(asked("subtitles", track = "emb:4")))
        assertEquals(done("playing", 1200), asks.take(asked("subtitles", track = null, trackSaid = true)))
        assertEquals(done("playing", 1200), asks.take(asked("volume", level = 40.0)))
        assertEquals(done("playing", 1200), asks.take(asked("volume", muted = true)))
        assertEquals(
            listOf(
                "pause", from, "play", from, "seek 1053000", from, "seek 1043000", from, "seek 1200000", from,
                "skip", from, "audio a1", from, "subtitles emb:4", from, "subtitles null", from,
                "volume 40 null", from, "volume null true", from,
            ),
            player.did,
        )
    }

    @Test
    fun aSeekStaysInTheTitle() = asks { asks ->
        assertEquals(done("playing", 2483), asks.take(asked("seek", positionSec = 9_000.0)))
        assertEquals(done("playing", 0), asks.take(asked("seek", positionSec = -5.0)))
        asks.player.positionMs = 4_000
        assertEquals(done("playing", 0), asks.take(asked("back")))
    }

    @Test
    fun aLevelIsWholeAndWithinNoneAndAll() = asks { asks ->
        asks.take(asked("volume", level = 250.0))
        asks.take(asked("volume", level = -1.0))
        asks.take(asked("volume", level = 33.6))
        assertEquals(listOf("volume 100 null", from, "volume 0 null", from, "volume 34 null", from), asks.player.did)
    }

    @Test
    fun whatCantBeDoneNowIsSaidSoAndNothingIsDone() = asks { asks ->
        val player = asks.player
        suspend fun refused(ask: DeviceAsked, set: FakePlayer.() -> Unit): DeviceAnswer? {
            val fresh = FakePlayer().apply(set)
            val leave = asks.players.register(fresh)
            val answer = asks.take(ask)
            assertEquals(emptyList(), fresh.did, ask.what)
            leave()
            return answer
        }
        val notNow = DeviceAnswer.notNow
        val cannotPlay = DeviceAnswer.cannotPlay
        for (what in listOf("pause", "stop")) {
            assertEquals(notNow, refused(asked(what)) { covered = true })
            assertEquals(notNow, refused(asked(what)) { download = true })
        }
        for (why in listOf("too_many_streams", "session_ended", "title_not_found", "not_now")) {
            assertEquals(
                DeviceAnswer.refused(why),
                refused(asked("play")) {
                    shows = false
                    this.why = why
                },
            )
        }
        assertEquals(notNow, refused(asked("play")) { ended = true })
        for (what in listOf("back", "forward")) assertEquals(notNow, refused(asked(what)) { durationMs = null })
        assertEquals(notNow, refused(asked("seek", positionSec = 3.0)) { durationMs = null })
        assertEquals(notNow, refused(asked("seek")) {})
        assertEquals(notNow, refused(asked("skip", part = "intro")) { part = "credits" })
        assertEquals(notNow, refused(asked("skip", part = "intro")) {})
        assertEquals(notNow, refused(asked("skip")) {})
        assertEquals(notNow, refused(asked("next")) { next = null })
        assertEquals(notNow, refused(asked("previous")) { previous = null })
        assertEquals(cannotPlay, refused(asked("audio", track = "a7")) {})
        assertEquals(notNow, refused(asked("audio", track = "a7")) { tracksKnown = false })
        assertEquals(cannotPlay, refused(asked("audio")) {})
        assertEquals(cannotPlay, refused(asked("subtitles", track = "nope")) {})
        assertEquals(notNow, refused(asked("subtitles", track = "nope")) { tracksKnown = false })
        // No track said at all is not "none".
        assertEquals(cannotPlay, refused(asked("subtitles")) {})
        assertEquals(cannotPlay, refused(asked("volume")) {})
        assertEquals(cannotPlay, refused(asked("start")) {})
        assertEquals(emptyList(), player.did)
    }

    @Test
    fun stopLeavesThePlayerWhateverItShowsAndItTakesNothingMore() = asks { asks ->
        asks.player.shows = false
        assertEquals(DeviceAnswer.done(positionSec = 1043), asks.take(asked("stop")))
        // Its screen may still be there: in the background it closes later.
        asks.nowMs += 600_000
        assertEquals(DeviceAnswer.notNow, asks.take(asked("stop")))
        asks.player.shows = true
        assertEquals(DeviceAnswer.notNow, asks.take(asked("play")))
        assertEquals(listOf("stop"), asks.player.did)
        assertNull(asks.players.playing.value)
    }

    @Test
    fun afterNextNothingIsDoneUntilTheNextPlayerIsUp() = asks { asks ->
        assertEquals(done("loading", 0), asks.take(asked("next")))
        assertEquals(listOf("open item-2"), asks.player.did)
        assertEquals(DeviceAnswer.notNow, asks.take(asked("pause")))
        asks.nowMs += 19_999
        assertEquals(DeviceAnswer.notNow, asks.take(asked("pause")))
        val next = FakePlayer()
        asks.players.register(next)
        assertEquals(done("paused", 1043), asks.take(asked("pause")))
        assertEquals(listOf("pause", from), next.did)
    }

    @Test
    fun aNextPlayerThatNeverComesDoesNotLeaveThePhoneDeaf() = asks { asks ->
        assertEquals(done("loading", 0), asks.take(asked("previous")))
        asks.nowMs += 20_000
        assertEquals(done("paused", 1043), asks.take(asked("pause")))
    }

    @Test
    fun whoAskedGoesAlongToTheTitleAskedForAndNoOther() = asks { asks ->
        asks.take(asked("next"))
        assertNull(asks.players.carriedFrom("item-3", "anna"))
        assertNull(asks.players.carriedFrom("item-2", "ben"))
        asks.nowMs += 19_999
        assertEquals(AskedBy("Alex's phone", "phone"), asks.players.carriedFrom("item-2", "anna"))
        // Once.
        assertNull(asks.players.carriedFrom("item-2", "anna"))
    }

    @Test
    fun whoAskedIsNotCarriedAfterTwentySeconds() = asks { asks ->
        asks.take(asked("next"))
        asks.nowMs += 20_000
        assertNull(asks.players.carriedFrom("item-2", "anna"))
    }

    @Test
    fun aSenderWithoutANameHasNoneAndNoKind() = asks { asks ->
        asks.take(asked("pause", from = null))
        asks.take(asked("pause", from = "  "))
        asks.take(asked("pause", from = "Study"))
        assertEquals(listOf("pause", "from /null", "pause", "from /null", "pause", "from Study/null"), asks.player.did)
    }

    @Test
    fun anAskIsTheTopPlayersAndOfItsOwnAccount() = asks { asks ->
        assertEquals(DeviceAnswer.notNow, asks.players.take(asked("pause"), "ben") { true })
        val trailer = FakePlayer()
        val leave = asks.players.register(trailer)
        asks.take(asked("pause"))
        assertEquals(listOf("pause", from), trailer.did)
        assertEquals(emptyList(), asks.player.did)
        leave()
        asks.take(asked("pause"))
        assertEquals(listOf("pause", from), asks.player.did)
        asks.leave()
        assertEquals(DeviceAnswer.notNow, asks.take(asked("pause")))
    }

    @Test
    fun oneNoLongerInTimeIsNeitherDoneNorAnswered() = asks { asks ->
        assertNull(asks.players.take(asked("pause"), "anna") { false })
        assertEquals(emptyList(), asks.player.did)
    }

    @Test
    fun whatIsCastIsNeverAskedOfThePlayerOnThePhone() = asks { asks ->
        for (what in listOf("pause", "stop", "next")) {
            assertEquals(DeviceAnswer.notNow, asks.take(asked(what, cast = true)))
        }
        assertEquals(emptyList(), asks.player.did)
    }

    @Test
    fun whatIsCastIsAskedOfWhatCasts() = asks { asks ->
        val cast = mutableListOf<String>()
        asks.players.cast = AskedCast { ask, from, _ ->
            cast += "${ask.what} of ${from.name}"
            done("paused", 3)
        }
        assertEquals(done("paused", 3), asks.take(asked("pause", cast = true)))
        assertEquals(listOf("pause of Alex's phone"), cast)
        assertEquals(emptyList(), asks.player.did)
    }

    @Test
    fun whetherItPlaysIsTheTopPlayersWord() = asks { asks ->
        assertNull(asks.players.playing.value)
        asks.players.says(asks.player, true)
        assertEquals(true, asks.players.playing.value)
        val trailer = FakePlayer()
        val leave = asks.players.register(trailer)
        assertNull(asks.players.playing.value)
        asks.players.says(asks.player, true)
        assertNull(asks.players.playing.value)
        asks.players.says(trailer, false)
        assertEquals(false, asks.players.playing.value)
        leave()
        asks.leave()
        assertNull(asks.players.playing.value)
    }
}
