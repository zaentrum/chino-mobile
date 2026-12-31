package cloud.nalet.chino.mobile.cast

import cloud.nalet.chino.mobile.data.api.TrackInfo
import cloud.nalet.chino.mobile.data.devices.AskedBy
import cloud.nalet.chino.mobile.data.devices.AskedControls
import cloud.nalet.chino.mobile.data.devices.START_LOOK_MS
import cloud.nalet.chino.mobile.data.devices.Stands
import cloud.nalet.chino.mobile.data.devices.StartOrder
import cloud.nalet.chino.mobile.data.devices.StartedPlayer
import cloud.nalet.chino.mobile.data.devices.carryOut
import cloud.nalet.chino.mobile.data.play.PlaySession
import cloud.nalet.chino.mobile.data.play.SessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/*
 * A title another of the person's devices starts on the TV this phone casts
 * to, or moves there (casting.md 14.7.6): the phone loads it as casting from
 * here does, holds it paused until the TV can play it, and takes over what
 * the other device plays. The order is the one of the phone's own player
 * (DeviceStart.kt).
 */

/** How long the names of the TV's tracks are waited for where the start asks
 *  for one, once the title is there. */
private const val NAMES_WAIT_MS = 3_000L

/** What a start on the TV needs of the phone that casts. */
internal interface CastStarter {
    fun connected(): Boolean

    /** The title of this phone's that the TV plays, and where; null: none. */
    fun stands(): Stands?

    /** What the TV is told of a title, paused or not, from [positionMs], null:
     *  its saved place; null where it can't be read. */
    suspend fun read(itemId: String, extraId: String?, positionMs: Long?, paused: Boolean): CastMediaInput?

    /** The place of what the TV plays is saved, a second waited for at most,
     *  and nothing more is written of it. */
    suspend fun keepPlace()

    /** Puts [input] on the TV, its session opened to take [from] over; no
     *  warning where that fails, and casting goes on. */
    suspend fun put(input: CastMediaInput, from: String?): CastLoadResult

    /** The cast's session. */
    fun session(): PlaySession?

    /** The TV has the title, with links it can play on. */
    fun hasIt(itemId: String, extraId: String?): Boolean

    /** The title's audio tracks; [more]: with those a device with 5.1 is told
     *  of besides. */
    suspend fun audioTracks(itemId: String, extraId: String?, more: Boolean): List<TrackInfo>

    /** The TV is told to go to [ms]: short of it nothing was played. */
    fun goesTo(ms: Long)

    /** Saves [ms] as the title's place; a second waited for at most. */
    suspend fun save(ms: Long)

    /** Nothing came of it: the TV plays [former] again, or nothing. */
    fun back(former: Stands?)
}

/** The commands a start gives the TV, one after another. */
private class CastCommands(private val scope: CoroutineScope) {
    private var last: Job? = null
    val idle: Boolean get() = last?.isActive != true

    fun add(command: suspend () -> Unit) {
        val before = last
        last = scope.launch {
            before?.join()
            withTimeoutOrNull(TV_ANSWER_MS) { command() }
        }
    }

    suspend fun done() {
        last?.join()
    }
}

/** Carries [order] out on the TV: [tv] is the cast as asks work it. Ends the
 *  order. */
internal suspend fun startOnTv(order: StartOrder, phone: CastStarter, tv: CastControls) {
    val wish = order.wish
    if (!phone.connected()) return order.fail("not_now")
    var former: Stands? = null
    var touched = false
    coroutineScope {
        var loaded: CastLoadResult? = null
        var tracks = emptyList<TrackInfo>()
        var thereForMs = 0L
        val commands = CastCommands(this)

        fun hasIt() = loaded == CastLoadResult.Playing && phone.hasIt(wish.itemId, wish.extraId)

        val controls = object : AskedControls {
            override fun state() = tv.now()?.state ?: "loading"
            override fun ended() = tv.now()?.ended == true
            override fun positionMs() = tv.now()?.positionMs ?: 0L
            override fun durationMs() = tv.now()?.durationMs
            override fun play() = commands.add { tv.play() }
            override fun pause() = commands.add { tv.pause() }
            override fun seekTo(ms: Long) {
                phone.goesTo(ms)
                commands.add { tv.seek(ms) }
            }

            override fun part(): String? = null
            override fun skip() = Unit
            override fun open(next: Boolean): String? = null
            override fun tracksKnown() =
                (wish.audio == null && !wish.subtitleSaid) || tv.namesRead() || thereForMs >= NAMES_WAIT_MS

            // The ids are found as the command goes out: they name the other
            // kind's track as well, which the one before may have changed.
            override fun audio(track: String): Boolean {
                if (tv.audio(track) == null) return false
                commands.add { tv.audio(track)?.let { tv.tracks(it) } }
                return true
            }

            override fun subtitles(track: String?): Boolean {
                if (tv.subtitles(track) == null) return false
                commands.add { tv.subtitles(track)?.let { tv.tracks(it) } }
                return true
            }

            override fun volume(level: Int?, muted: Boolean?) = Unit
            override fun asked(from: AskedBy) = Unit
        }

        val player = object : StartedPlayer {
            override fun failure(): String? {
                val held = phone.session()
                return when {
                    !phone.connected() -> "not_now"
                    held?.state?.value is SessionState.Busy -> "too_many_streams"
                    held?.state?.value == SessionState.Missing -> "title_not_found"
                    held?.state?.value is SessionState.Stopped || held?.state?.value == SessionState.Moved -> "not_now"
                    held?.cannotTake == true -> "not_now"
                    loaded is CastLoadResult.Failed -> "cannot_play"
                    loaded == CastLoadResult.Ended -> "not_now"
                    else -> null
                }
            }

            override fun controls() = controls.takeIf { hasIt() }
            override fun loaded() = hasIt() && commands.idle && tv.now()?.state == "paused"
            override fun audioTracks() = tracks
            override suspend fun moreAudioTracks() = phone.audioTracks(wish.itemId, wish.extraId, more = true)
            override suspend fun save(positionMs: Long) {
                commands.done()
                phone.save(positionMs)
            }
        }

        val loading = launch {
            val input = phone.read(wish.itemId, wish.extraId, wish.positionSec?.let { it * 1000L }, paused = true)
                ?: return@launch order.fail("not_now")
            if (wish.audio != null) tracks = phone.audioTracks(wish.itemId, wish.extraId, more = false)
            former = phone.stands()
            phone.keepPlace()
            touched = true
            loaded = phone.put(input, wish.session)
        }
        // Until the title may go on, whatever has the TV play it - its own
        // remote, too - has it stand again.
        val held = launch {
            while (!order.going) {
                if (hasIt()) {
                    thereForMs += START_LOOK_MS
                    if (tv.now()?.state == "playing") withTimeoutOrNull(TV_ANSWER_MS) { tv.pause() }
                }
                delay(START_LOOK_MS)
            }
        }
        val work = launch { carryOut(order, player, phone::session) }
        order.result()
        held.cancelAndJoin()
        work.cancelAndJoin()
        loading.cancelAndJoin()
    }
    if (!touched || order.over?.done == true) return
    // Another device's stop is a stop of the cast, as at any other time.
    if (order.stopped) tv.stop() else phone.back(former)
}
