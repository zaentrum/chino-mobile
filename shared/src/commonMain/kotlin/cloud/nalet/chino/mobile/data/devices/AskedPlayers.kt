package cloud.nalet.chino.mobile.data.devices

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.math.roundToInt

/** back and forward are this far. */
private const val STEP_MS = 10_000L

/** How long after next, previous or stop nothing is done by the player that
 *  was left, where no other takes its place. */
internal const val LEFT_MS = 20_000L

/** How long the next title's player takes over who asked for it. */
internal const val FROM_CARRIED_MS = 20_000L

/** Who asked: the device's [name], "" where it gave none, and its [kind] where
 *  the list of the devices says which it is. */
data class AskedBy(val name: String, val kind: String? = null)

/** The player of a title as another device's asks work it: each the same as a
 *  control of its own. */
interface AskedControls {
    /** "playing", "paused" or "loading". */
    fun state(): String

    /** The title played to its end. */
    fun ended(): Boolean

    fun positionMs(): Long

    /** The title's length; null while it isn't known. */
    fun durationMs(): Long?

    fun play()

    fun pause()

    fun seekTo(ms: Long)

    /** The part on screen that can be skipped: "intro", "recap" or
     *  "credits". */
    fun part(): String?

    /** Skips it. */
    fun skip()

    /** Opens the episode after ([next]) or before; its id, or null where
     *  there is none or it can't be opened now. */
    fun open(next: Boolean): String?

    /** Whether the player knows which tracks it has. */
    fun tracksKnown(): Boolean

    /** Plays [track]; false where it has none of that name it can play. */
    fun audio(track: String): Boolean

    /** Shows [track], null: no subtitles; false where it has none of that
     *  name. */
    fun subtitles(track: String?): Boolean

    /** The level (0 to 100) and whether it is mute. */
    fun volume(level: Int?, muted: Boolean?)

    /** An ask of [from] was done: the controls show, saying so. */
    fun asked(from: AskedBy)
}

/** A player's screen that is up. */
interface AskedPlayer {
    /** The account it plays for. */
    val account: String?

    /** Something lies over it, or it isn't the screen on top. */
    fun covered(): Boolean

    /** It plays from a download, which has no session: it takes no asks. */
    fun download(): Boolean

    /** Its player's; null where it shows none. */
    fun controls(): AskedControls?

    /** Why it shows none. */
    fun whyNone(): String

    /** The player is left, whatever it shows; where it stood, in seconds. */
    fun stop(): Int?
}

/** What this phone casts, as another device's asks reach it. */
fun interface AskedCast {
    suspend fun take(ask: DeviceAsked, from: AskedBy, holds: () -> Boolean): DeviceAnswer?

    /** What this phone's own controls ask of it (14.9): whoever's title the TV
     *  plays, by [DeviceAsked.endsAtMs]; null where the TV says nothing. */
    suspend fun takeOwn(ask: DeviceAsked): DeviceAnswer? = null
}

private class Carried(val from: AskedBy, val itemId: String, val account: String?, val atMs: Long)

/**
 * Where the asks of the person's other devices are done: by the player that is
 * up when an ask's turn comes, on [main], or by what this phone casts. An ask
 * that is no longer in time is neither done nor answered.
 *
 * [now]: a clock in milliseconds. [kindOf]: the kind of the device named so,
 * where the list says one.
 */
class AskedPlayers(
    private val main: CoroutineContext,
    private val now: () -> Long,
    private val kindOf: (name: String) -> String? = { null },
) {
    private val up = mutableListOf<AskedPlayer>()
    private var leftBy: AskedPlayer? = null
    private var leftAtMs = 0L
    private var carried: Carried? = null

    private val _playing = MutableStateFlow<Boolean?>(null)

    /** Whether the player that is up plays; null where none has said. */
    val playing: StateFlow<Boolean?> = _playing.asStateFlow()

    /** Set by the platform that casts. */
    var cast: AskedCast? = null

    /** [player] is up until the returned function is called. */
    fun register(player: AskedPlayer): () -> Unit {
        up.add(player)
        _playing.value = null
        return {
            up.remove(player)
            if (up.isEmpty()) _playing.value = null
        }
    }

    fun says(player: AskedPlayer, playing: Boolean) {
        if (up.lastOrNull() === player) _playing.value = playing
    }

    /** Who asked for [itemId], played for [account]: taken once, and by no
     *  other title or account. */
    fun carriedFrom(itemId: String, account: String?): AskedBy? {
        val held = carried?.takeIf { it.itemId == itemId && it.account == account } ?: return null
        carried = null
        return held.from.takeIf { now() - held.atMs < FROM_CARRIED_MS }
    }

    /** [ask], of a connection of [account]'s: the answer, or null where it
     *  gets none. */
    suspend fun take(ask: DeviceAsked, account: String, holds: () -> Boolean): DeviceAnswer? = withContext(main) {
        if (!holds()) return@withContext null
        val name = ask.from?.takeIf { it.isNotBlank() }.orEmpty()
        val from = AskedBy(name, if (name.isEmpty()) null else kindOf(name))
        // What the phone casts is asked of the TV alone, never of the player
        // on the phone.
        if (ask.cast) {
            val casting = cast ?: return@withContext DeviceAnswer.notNow
            return@withContext casting.take(ask, from, holds)
        }
        val player = up.lastOrNull()
        when {
            player == null || player.account != account -> DeviceAnswer.notNow
            player === leftBy && now() - leftAtMs < LEFT_MS -> DeviceAnswer.notNow
            else -> obey(ask, player, from)
        }
    }

    private fun obey(ask: DeviceAsked, player: AskedPlayer, from: AskedBy): DeviceAnswer {
        if (player.covered() || player.download()) return DeviceAnswer.notNow
        if (ask.what == "stop") {
            val at = player.stop()
            // It is gone, whether or not its screen has closed yet: in the
            // background it closes only once the app is in front again.
            up.remove(player)
            _playing.value = null
            return DeviceAnswer.done(positionSec = at)
        }
        val controls = player.controls() ?: return DeviceAnswer.refused(player.whyNone())

        fun done(): DeviceAnswer {
            controls.asked(from)
            return DeviceAnswer.done(controls.state(), (controls.positionMs() / 1000).toInt())
        }

        fun seek(toMs: Long): DeviceAnswer {
            val length = controls.durationMs() ?: return DeviceAnswer.notNow
            controls.seekTo(toMs.coerceIn(0, length))
            return done()
        }

        // A track the player hasn't got, unless it doesn't know its tracks yet.
        fun noTrack() = if (controls.tracksKnown()) DeviceAnswer.cannotPlay else DeviceAnswer.notNow

        return when (ask.what) {
            // A title at its end has nothing left to play.
            "play" -> if (controls.ended()) {
                DeviceAnswer.notNow
            } else {
                controls.play()
                done()
            }
            "pause" -> {
                controls.pause()
                done()
            }
            "back" -> seek(controls.positionMs() - STEP_MS)
            "forward" -> seek(controls.positionMs() + STEP_MS)
            "seek" -> ask.positionSec?.let { seek((it * 1000).toLong()) } ?: DeviceAnswer.notNow
            // It names its part: a late one skips nothing else.
            "skip" -> if (ask.part == null || controls.part() != ask.part) {
                DeviceAnswer.notNow
            } else {
                controls.skip()
                done()
            }
            "next", "previous" -> {
                val opened = controls.open(next = ask.what == "next")
                if (opened == null) {
                    DeviceAnswer.notNow
                } else {
                    leave(player)
                    carried = Carried(from, opened, player.account, now())
                    DeviceAnswer.done("loading", 0)
                }
            }
            "audio" -> ask.track.let { track ->
                when {
                    track == null -> DeviceAnswer.cannotPlay
                    controls.audio(track) -> done()
                    else -> noTrack()
                }
            }
            "subtitles" -> when {
                !ask.trackSaid -> DeviceAnswer.cannotPlay
                controls.subtitles(ask.track) -> done()
                else -> noTrack()
            }
            "volume" -> if (ask.level == null && ask.muted == null) {
                DeviceAnswer.cannotPlay
            } else {
                controls.volume(ask.level?.roundToInt()?.coerceIn(0, 100), ask.muted)
                done()
            }
            else -> DeviceAnswer.cannotPlay
        }
    }

    private fun leave(player: AskedPlayer) {
        leftBy = player
        leftAtMs = now()
    }
}
