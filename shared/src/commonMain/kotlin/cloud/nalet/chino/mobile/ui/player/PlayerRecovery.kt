package cloud.nalet.chino.mobile.ui.player

import cloud.nalet.chino.mobile.data.play.SessionState

/*
 * What a player that cannot sign each request as it goes out does when its
 * media stops: AVPlayer is given a link and keeps it, so a new pass or a new
 * token means the title is loaded again where it was.
 */

/** A request the server couldn't hold against its session (503) is asked
 *  again after this. */
internal const val UNCHECKED_RETRY_MS = 1_000L

/** Between two loads for a link refused while its session stands. */
internal const val SESSION_REBUILD_GAP_MS = 5_000L

/** A link refused while the server says its session stands: the first load is
 *  made at once, each one after at least [SESSION_REBUILD_GAP_MS] after the
 *  one before. */
internal class RebuildSpacing(private val now: () -> Long) {
    private var last: Long? = null

    /** How long the load asked for now waits. */
    fun next(): Long {
        val at = now()
        val wait = last?.let { (it + SESSION_REBUILD_GAP_MS - at).coerceAtLeast(0L) } ?: 0L
        last = at + wait
        return wait
    }
}

/**
 * Which troubles of its item a player has answered, so that each gets one
 * answer: a link turned down once an item, the item's own failure once an
 * item - also after one of its links was turned down - and a new pass once.
 */
internal class ItemTroubles {
    private var linkOf: Int? = null
    private var failureOf: Int? = null
    private var pass: String? = null

    /** Whether item [load] is to be recovered from now. [status]: what a link
     *  of it was answered; [failed]: the item stopped; [newPass]: a pass it
     *  was not loaded with. */
    fun take(load: Int, status: Int?, failed: Boolean, newPass: String? = null): Boolean {
        val opened = newPass != null && newPass != pass
        val stopped = failed && failureOf != load
        val refused = status != null && linkOf != load && failureOf != load
        if (!opened && !stopped && !refused) return false
        // A new pass answers what the old one's links are refused.
        if (opened || status != null) linkOf = load
        if (failed) failureOf = load
        if (newPass != null) pass = newPass
        return true
    }
}

/** Where a player built again starts: where it was, if it got there, else
 *  where it was going. An item just built says 0 until its seek lands. */
internal fun placeKept(startSeekDone: Boolean, positionMs: Long, goingToMs: Long): Long =
    if (startSeekDone && positionMs > 500) positionMs else goingToMs

internal sealed interface Recovery {
    /** Loaded again, with the links signed as they are now. */
    data class Reload(val afterMs: Long = 0) : Recovery

    /** A stream token minted anew, then loaded again. */
    data object SignAnew : Recovery

    /** It stops, and says [failure]. */
    data class Stop(val failure: PlaybackFailure) : Recovery

    /** Not about a link: the player says what stopped it. */
    data object Fail : Recovery

    /** Nothing: the screen says what became of the session, or the dialog at
     *  the limit of streams asks. */
    data object Wait : Recovery
}

internal class PlayerRecovery(private val now: () -> Long) {
    private var reloads = 0
    private var signedAnewAt: Long? = null

    private val spacing = RebuildSpacing(now)

    /**
     * [status]: what the server answered the player, null where it isn't
     * known. [session]: where the session stands, asked just now; null with
     * none. [passChanged]: its pass is not the one the player was loaded
     * with. [unchecked]: the server only couldn't check the session.
     */
    fun of(status: Int?, session: SessionState?, passChanged: Boolean, unchecked: Boolean = false): Recovery {
        if (session != null && session !is SessionState.Open && session != SessionState.None) return Recovery.Wait
        if (passChanged) return reload()
        // Nothing failed: loaded again for as long as it takes, not counted.
        if (unchecked) return Recovery.Reload(spacing.next())
        return when (status) {
            401 -> when (val refusal = mediaRefusalOf(status, signedAnewAt?.let { now() - it })) {
                is MediaRefusal.Stop -> Recovery.Stop(refusal.failure)
                else -> {
                    signedAnewAt = now()
                    Recovery.SignAnew
                }
            }
            // Refused as ended though the session stands.
            410 -> reload(spaced = true)
            503 -> reload()
            else -> Recovery.Fail
        }
    }

    private fun reload(spaced: Boolean = false): Recovery =
        if (reloads++ < SESSION_RELOADS) Recovery.Reload(if (spaced) spacing.next() else 0L) else Recovery.Fail

    /** It plays: the next refusal counts from the start. */
    fun played() {
        reloads = 0
    }

    /** The viewer asks to try again: the links may be signed anew once more. */
    fun again() {
        reloads = 0
        signedAnewAt = null
    }
}
