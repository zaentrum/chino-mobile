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

internal sealed interface Recovery {
    /** Loaded again, with the links signed as they are now. */
    data object Reload : Recovery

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

    /**
     * [status]: what the server answered the player, null where it isn't
     * known. [session]: where the session stands, asked just now; null with
     * none. [passChanged]: its pass is not the one the player was loaded
     * with.
     */
    fun of(status: Int?, session: SessionState?, passChanged: Boolean): Recovery {
        if (session != null && session !is SessionState.Open && session != SessionState.None) return Recovery.Wait
        if (passChanged) return reload()
        return when (status) {
            401 -> when (val refusal = mediaRefusalOf(status, signedAnewAt?.let { now() - it })) {
                is MediaRefusal.Stop -> Recovery.Stop(refusal.failure)
                else -> {
                    signedAnewAt = now()
                    Recovery.SignAnew
                }
            }
            // 503: the server couldn't check the session just now.
            410, 503 -> reload()
            else -> Recovery.Fail
        }
    }

    private fun reload(): Recovery = if (reloads++ < SESSION_RELOADS) Recovery.Reload else Recovery.Fail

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
