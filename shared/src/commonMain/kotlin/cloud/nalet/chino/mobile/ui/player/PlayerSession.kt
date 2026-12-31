package cloud.nalet.chino.mobile.ui.player

import cloud.nalet.chino.mobile.data.play.PLAY_OPEN_LIMIT_MS
import cloud.nalet.chino.mobile.data.play.PlaySession
import cloud.nalet.chino.mobile.data.play.SessionState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.withTimeoutOrNull

/** A player that stopped on a link refused as its session's end is loaded
 *  again this often in a row; then it gives up. */
internal const val SESSION_RELOADS = 2

/** What such a player does once its session was asked. */
internal enum class AfterRefusal {
    /** Loads again: its links are signed anew as they are asked for. */
    Reload,

    /** Says it couldn't play, as for any failed load. */
    GiveUp,

    /** Nothing: the screen says what became of the session, or the dialog
     *  asks, and the player is loaded once a stream was stopped. */
    Leave,
}

/** [state]: the session as it was found; [reloads]: how often the player was
 *  loaded again for this since it last played. */
internal fun afterRefusal(state: SessionState, reloads: Int): AfterRefusal = when (state) {
    is SessionState.Open, SessionState.None -> if (reloads < SESSION_RELOADS) AfterRefusal.Reload else AfterRefusal.GiveUp
    else -> AfterRefusal.Leave
}

/** A player's session on its way to the screen that takes its place, for the
 *  title that screen plays. */
internal class HandedSession {
    private var held: Pair<String, PlaySession>? = null

    fun hand(itemId: String, session: PlaySession?) {
        held?.second?.close()
        held = session?.let { itemId to it }
    }

    /** The one meant for [itemId]; one meant for another title ends here. */
    fun take(itemId: String): PlaySession? {
        val (meant, session) = held ?: return null
        held = null
        if (meant == itemId) return session
        session.close()
        return null
    }
}

/** The play session of one player screen. [handed]: the one of the player
 *  that went on to this one. */
internal class PlayerSession(
    /** [hidden]: the app is not in front, and the session opens once it is. */
    private val open: (itemId: String, extraId: String?, hidden: Boolean) -> PlaySession,
    handed: PlaySession? = null,
) {
    private val _session = MutableStateFlow(handed)
    val session: StateFlow<PlaySession?> = _session.asStateFlow()

    /** The app is not in front. */
    private var away = false

    /** The session [itemId] plays in: the one held while it can still play,
     *  told of the title; else a new one. One lost and asked for again is kept
     *  for its own title alone: another title is opened, and the limit asked
     *  about. */
    fun of(
        itemId: String,
        extraId: String?,
        /** Opens it otherwise than [open]: to take another device's over. */
        opens: (hidden: Boolean) -> PlaySession = { open(itemId, extraId, it) },
    ): PlaySession {
        val held = _session.value
        if (held != null && held.lasts(itemId, extraId)) {
            held.show(itemId, extraId)
            return held
        }
        held?.close()
        return opens(away).also { _session.value = it }
    }

    private fun PlaySession.lasts(itemId: String, extraId: String?): Boolean =
        if (seeking) {
            isOf(itemId, extraId)
        } else {
            when (state.value) {
                SessionState.Opening, is SessionState.Open, is SessionState.Busy -> true
                else -> false
            }
        }

    /** The player is left, goes to a TV or plays from the phone: ends the
     *  session. The job is done once the server was told; null with none. */
    fun end(): Job? = _session.getAndUpdate { null }?.close()?.also { ending = it }

    /** Another device takes it over: let go of, for the server to end. */
    fun letGo() {
        _session.getAndUpdate { null }?.drop()
    }

    /** The app left the front, or is back ([PlaySession.away]). */
    fun away(isAway: Boolean) {
        away = isAway
        _session.value?.away(isAway)
    }

    private var ending: Job? = null

    /** Once the server was told of the last [end], or after a while without
     *  an answer: a cast opens its session only then. */
    suspend fun awaitEnded() {
        withTimeoutOrNull(PLAY_OPEN_LIMIT_MS) { ending?.join() }
    }

    /** For the next player screen, which plays on in it; this one no longer
     *  ends it. Null where there is no open session to hand on. */
    fun handOn(): PlaySession? =
        _session.value?.takeIf { it.state.value is SessionState.Open }?.also { _session.value = null }
}
