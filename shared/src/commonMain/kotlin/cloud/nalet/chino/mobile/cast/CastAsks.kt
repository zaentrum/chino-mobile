package cloud.nalet.chino.mobile.cast

import cloud.nalet.chino.mobile.data.api.Segment
import cloud.nalet.chino.mobile.data.devices.AskedBy
import cloud.nalet.chino.mobile.data.devices.AskedCast
import cloud.nalet.chino.mobile.data.devices.DeviceAnswer
import cloud.nalet.chino.mobile.data.devices.DeviceAsked
import cloud.nalet.chino.mobile.data.devices.LEFT_MS
import cloud.nalet.chino.mobile.data.devices.StartOrder
import cloud.nalet.chino.mobile.ui.player.skippableSegmentAt
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/** How long the TV is given to do what another device asks: this at most, and
 *  never so long that the answer comes after the ask's end. */
internal const val TV_ANSWER_MS = 2_500L
private const val ANSWER_MARGIN_MS = 300L

/** How long the TV's pause is waited for as another device takes its title
 *  over: the server waits two seconds in all. */
internal const val HANDOVER_PAUSE_MS = 1_200L

/** back and forward are this far. */
private const val STEP_MS = 10_000L

/** What the TV plays of this phone's, as an ask finds it. */
internal data class CastNow(
    val itemId: String,
    val extraId: String?,
    /** "playing", "paused" or "loading". */
    val state: String,
    val ended: Boolean,
    val positionMs: Long,
    /** Null while it isn't known. */
    val durationMs: Long?,
)

/** What is found of a title once the TV plays it: what next, previous and
 *  skip need. */
internal data class CastTitle(val previousId: String?, val nextId: String?, val segments: List<Segment>?)

/** The cast as another device's asks work it: each command what the phone's
 *  own controls send the TV, saying whether the TV did it. */
internal interface CastControls {
    /** Whether this phone casts something, or a load of it is on its way. */
    fun casting(): Boolean

    /** What the TV plays of it; null while it plays nothing, or doesn't
     *  answer. */
    fun now(): CastNow?

    /** What was found of [itemId] so far; null before any of it is. */
    fun title(itemId: String): CastTitle?

    /** Whether [itemId], asked for, is still on its way to the TV. */
    fun coming(itemId: String): Boolean

    suspend fun play(): Boolean

    suspend fun pause(): Boolean

    suspend fun seek(ms: Long): Boolean

    /** The tracks to have on for the audio [track]; null where the TV's media
     *  has none of that name. */
    fun audio(track: String): List<Long>?

    /** The tracks to have on for the subtitle [track], null: none. */
    fun subtitles(track: String?): List<Long>?

    suspend fun tracks(ids: List<Long>): Boolean

    /** The viewer picked the audio, or the subtitle (null: none), asked for by
     *  [track], and the TV has it (change 11.C56). A start's tracks are no
     *  pick and don't come here. */
    fun pickedAudio(track: String) = Unit

    fun pickedSubtitle(track: String?) = Unit

    /** The TV's level, from 0 to 100, or whether it is mute. */
    suspend fun volume(level: Int?, muted: Boolean?): Boolean

    /** Casting stops, a load on its way too. */
    fun stop()

    /** Puts [itemId] on the TV from its head; the load goes on by itself. */
    fun load(itemId: String)

    /** Has the TV play the title of [order], and ends it. */
    suspend fun start(order: StartOrder) = order.fail("cannot_play")

    /** Where the title stands, as a place to go on from. */
    fun placeMs(): Long? = now()?.positionMs

    /** Another device takes the title over from [atMs]: that place is
     *  saved, nothing is said or saved of it after that, and casting stops. */
    fun handOver(atMs: Long) = stop()

    /** The server is asked soon whether the title was taken over all the
     *  same. */
    fun askSoon() = Unit

    /** Whether every track the TV's media has can be named by now. */
    fun namesRead(): Boolean = true

    /** The cast as this phone's own controls work it: whoever's title the TV
     *  plays, and it stops whatever that is. */
    fun own(): CastControls = this
}

/** What another device asks of what this phone casts (14.C15): passed to the
 *  TV, and answered when the TV did it, or said no, within the ask's time.
 *  [now]: the clock [DeviceAsked.endsAtMs] is said by, in milliseconds. */
internal class CastAsked(private val cast: CastControls, private val now: () -> Long) : AskedCast {
    /** The title asked for that the TV doesn't play yet, and when. */
    private var opening: Pair<String, Long>? = null

    override suspend fun take(ask: DeviceAsked, from: AskedBy, holds: () -> Boolean): DeviceAnswer? {
        if (!holds()) return null
        // Without a known end the TV gets all the time it may have.
        return take(ask) { ask.endsAtMs?.let { it - now() } ?: (TV_ANSWER_MS + ANSWER_MARGIN_MS) }
    }

    override suspend fun takeOwn(ask: DeviceAsked): DeviceAnswer? {
        // A press here ends what another device starts, and does no more.
        starting?.takeIf { it.over == null && ask.what != "stop" }?.let {
            it.press()
            return DeviceAnswer.notNow
        }
        return take(cast.own(), ask, own = true) { ask.endsAtMs?.let { it - now() } ?: TV_ANSWER_MS }
    }

    /** The start under way on the TV. */
    private var starting: StartOrder? = null

    override suspend fun start(order: StartOrder) {
        starting = order
        opening = null
        try {
            cast.start(order)
        } finally {
            starting = null
        }
    }

    /** Another device takes the title over: only the one it names. The state
     *  from before the pause, and the place the TV stands at then. A TV that
     *  doesn't say it paused is taken to have played on, and casting stops
     *  all the same; one out of reach can't be stopped, so it goes on. */
    private suspend fun handOver(ask: DeviceAsked, leftMs: () -> Long): DeviceAnswer {
        val playing = cast.now()
        if (playing == null) {
            cast.askSoon()
            return DeviceAnswer.notNow
        }
        if (playing.itemId != ask.itemId || playing.extraId != ask.extraId) return DeviceAnswer.notNow
        withTimeoutOrNull(minOf(leftMs() - ANSWER_MARGIN_MS, HANDOVER_PAUSE_MS)) { cast.pause() }
        val at = cast.placeMs()
        if (at == null) {
            cast.askSoon()
            return DeviceAnswer.notNow
        }
        opening = null
        cast.handOver(at)
        return DeviceAnswer.done(if (playing.state == "paused") "paused" else "playing", (at / 1000).toInt())
    }

    /** [ask], with [leftMs] of its time left; null where it gets no answer. */
    suspend fun take(ask: DeviceAsked, leftMs: () -> Long): DeviceAnswer? = take(cast, ask, own = false, leftMs)

    /** [own]: the phone's controls ask. No answer crosses a network then, so
     *  the TV has the whole of the time, and one that says nothing is no
     *  answer rather than "not now". Its level is the exception: a TV takes
     *  the word and, where the level is fixed, never says it moved, so that is
     *  "not now" and says nothing of whether the TV answers. */
    private suspend fun take(cast: CastControls, ask: DeviceAsked, own: Boolean, leftMs: () -> Long): DeviceAnswer? {
        if (ask.what == "stop") {
            if (!cast.casting()) return DeviceAnswer.notNow
            val at = cast.now()?.positionMs
            opening = null
            cast.stop()
            return DeviceAnswer.done(positionSec = at?.let { (it / 1000).toInt() })
        }
        if (ask.what == "handover") return handOver(ask, leftMs)
        val playing = cast.now() ?: return DeviceAnswer.notNow
        opening?.let { (itemId, atMs) ->
            // What was asked of the title before is not for the one it asked
            // for, while that one is on its way.
            if (playing.itemId != itemId && cast.coming(itemId) && now() - atMs < LEFT_MS) return DeviceAnswer.notNow
            opening = null
        }

        suspend fun tv(atMs: Long? = null, level: Boolean = false, command: suspend () -> Boolean): DeviceAnswer? {
            // A command the TV says nothing to is a TV that doesn't answer.
            // A level that doesn't move may be one that can't, so that wait
            // ends before the ask does and is a refusal.
            val silence = own && !level
            val within = if (silence) leftMs() else minOf(leftMs() - ANSWER_MARGIN_MS, TV_ANSWER_MS)
            if (within <= 0) return null
            val did = withTimeoutOrNull(within) { command() } ?: return if (silence) null else DeviceAnswer.notNow
            if (!did) return DeviceAnswer.notNow
            val after = cast.now() ?: playing
            return DeviceAnswer.done(after.state, ((atMs ?: after.positionMs) / 1000).toInt())
        }

        suspend fun seek(toMs: Long): DeviceAnswer? {
            val length = playing.durationMs ?: return DeviceAnswer.notNow
            val target = toMs.coerceIn(0, length)
            return tv(atMs = target) { cast.seek(target) }
        }

        // A track the TV's media has not, unless it is still loading it, or
        // the names of its tracks are still being read.
        suspend fun tracks(ids: List<Long>?, picked: () -> Unit): DeviceAnswer? = when {
            ids != null -> tv { cast.tracks(ids).also { if (it) picked() } }
            playing.state == "loading" || !cast.namesRead() -> DeviceAnswer.notNow
            else -> DeviceAnswer.cannotPlay
        }

        return when (ask.what) {
            "play" -> if (playing.ended) DeviceAnswer.notNow else tv { cast.play() }
            "pause" -> tv { cast.pause() }
            "back" -> seek(playing.positionMs - STEP_MS)
            "forward" -> seek(playing.positionMs + STEP_MS)
            "seek" -> ask.positionSec?.let { seek((it * 1000).toLong()) } ?: DeviceAnswer.notNow
            "skip" -> {
                val part = cast.title(playing.itemId)?.segments?.let { skippableSegmentAt(it, playing.positionMs) }
                if (part == null || part.kind.lowercase() != ask.part) DeviceAnswer.notNow else seek(part.endMs)
            }
            "next", "previous" -> {
                val title = cast.title(playing.itemId).takeIf { playing.extraId == null }
                val other = if (ask.what == "next") title?.nextId else title?.previousId
                if (other == null) {
                    DeviceAnswer.notNow
                } else {
                    opening = other to now()
                    cast.load(other)
                    DeviceAnswer.done("loading", 0)
                }
            }
            "audio" -> ask.track?.let { track -> tracks(cast.audio(track)) { cast.pickedAudio(track) } } ?: DeviceAnswer.cannotPlay
            "subtitles" -> if (ask.trackSaid) {
                tracks(cast.subtitles(ask.track)) { cast.pickedSubtitle(ask.track) }
            } else {
                DeviceAnswer.cannotPlay
            }
            "volume" -> if (ask.level == null && ask.muted == null) {
                DeviceAnswer.cannotPlay
            } else {
                tv(level = true) { cast.volume(ask.level?.roundToInt()?.coerceIn(0, 100), ask.muted) }
            }
            else -> DeviceAnswer.cannotPlay
        }
    }
}
