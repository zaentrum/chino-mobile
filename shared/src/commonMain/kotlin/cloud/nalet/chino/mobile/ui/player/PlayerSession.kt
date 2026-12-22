package cloud.nalet.chino.mobile.ui.player

import cloud.nalet.chino.mobile.data.play.PlaySession
import cloud.nalet.chino.mobile.data.play.SessionState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate

/** The play session of one player screen. [handed]: the one of the player
 *  that went on to this one. */
internal class PlayerSession(
    private val open: (itemId: String, extraId: String?) -> PlaySession,
    handed: PlaySession? = null,
) {
    private val _session = MutableStateFlow(handed)
    val session: StateFlow<PlaySession?> = _session.asStateFlow()

    /** The session [itemId] plays in: the one held while it can still play,
     *  told of the title; else a new one. */
    fun of(itemId: String, extraId: String?): PlaySession {
        val held = _session.value
        when (held?.state?.value) {
            SessionState.Opening, is SessionState.Open, is SessionState.Busy -> {
                held.show(itemId, extraId)
                return held
            }
            else -> held?.close()
        }
        return open(itemId, extraId).also { _session.value = it }
    }

    /** The player is left, goes to a TV or plays from the phone: ends the
     *  session. The job is done once the server was told; null with none. */
    fun end(): Job? = _session.getAndUpdate { null }?.close()

    /** For the next player screen, which plays on in it; this one no longer
     *  ends it. Null where there is no open session to hand on. */
    fun handOn(): PlaySession? =
        _session.value?.takeIf { it.state.value is SessionState.Open }?.also { _session.value = null }
}
