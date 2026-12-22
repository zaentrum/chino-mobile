package cloud.nalet.chino.mobile.cast

import cloud.nalet.chino.mobile.data.auth.StreamTokenManager
import cloud.nalet.chino.mobile.data.play.PlayReport
import cloud.nalet.chino.mobile.data.play.PlaySession
import cloud.nalet.chino.mobile.data.play.SessionState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map

/*
 * The play session of what the phone casts. The TV plays the stream by
 * itself, so it is a screen of its own beside the phone: the phone opens the
 * session for it and signs the TV's links with its pass (specification, "A
 * play session").
 */

/** What a token for the TV's links is asked for. [fresh]: the current one was
 *  turned down. [byViewer]: the viewer asked for this load - it is not one
 *  the phone does by itself. */
internal data class CastAsk(val itemId: String, val extraId: String?, val fresh: Boolean, val byViewer: Boolean)

/** The cast's stream was stopped, or nobody chose to free one for it: nothing
 *  is loaded, and nothing says the TV failed. */
internal class CastGivenUp : Exception()

/** How long the links signed with a session's pass are counted on. */
private const val PASS_LIFE_MS = StreamTokenManager.TOKEN_LIFE_MS - StreamTokenManager.SLACK_MS

internal class CastPlay(
    private val open: (itemId: String, extraId: String?, screen: String, takesOver: Boolean) -> PlaySession,
    private val now: () -> Long,
) {
    private val _session = MutableStateFlow<PlaySession?>(null)

    /** The cast's session; null while nothing of this phone's is cast. */
    val session: StateFlow<PlaySession?> = _session.asStateFlow()

    /** What the TV's links are signed with: a session's pass, or "" for the
     *  account's stream token; null while a load still asks. */
    private val handed = MutableStateFlow<String?>(null)

    /** Each pass of the cast's session that the TV's links don't carry: it
     *  opened by itself, late or anew. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val newPasses: Flow<String> = _session.flatMapLatest { held ->
        held?.state?.filterIsInstance<SessionState.Open>()?.map { it.pass }
            ?.combine(handed) { pass, carried -> pass.takeIf { carried != null && it != carried } }
            ?.filterNotNull()?.distinctUntilChanged()
            ?: emptyFlow()
    }

    private var endedStopped: SessionState.Stopped? = null

    /** How the cast's stream was stopped, where someone stopped it, also once
     *  the cast has ended: nothing plays it on by itself, on the phone either. */
    val stopped: SessionState.Stopped?
        get() = _session.value?.state?.value as? SessionState.Stopped ?: endedStopped

    /** A load is asked for: what was stopped before is past. */
    fun forgetStopped() {
        endedStopped = null
    }

    /**
     * The pass for the links of a load on [screen]; null where there is no
     * session to sign with - the account's stream token does, as before.
     * The viewer's load opens a session, or goes on in a recent one, and
     * waits at the limit of streams until one is stopped. A load the phone
     * does by itself never starts a stopped stream again, and waits for
     * nobody. [CastGivenUp] where nothing is to be loaded.
     */
    suspend fun pass(ask: CastAsk, screen: String): CastToken? {
        val held = _session.value
        if (!ask.byViewer) {
            if (ask.fresh) held?.check()
            if (held?.state?.value is SessionState.Stopped) throw CastGivenUp()
        }
        // One that is asked for again stays for its title: another in its
        // place would give that up.
        val session = held?.takeIf {
            (it.seeking && (!ask.byViewer || it.isOf(ask.itemId, ask.extraId))) ||
                (!it.seeking && !ask.fresh && playsOn(it.state.value))
        }
            ?.also { it.show(ask.itemId, ask.extraId) }
            ?: run {
                held?.close()
                handed.value = null
                // A load the phone does by itself is of a title the TV plays
                // already: the limit is not asked about.
                open(ask.itemId, ask.extraId, screen, !ask.byViewer).also { _session.value = it }
            }
        val state = if (ask.byViewer) session.settled() else session.state.first { it != SessionState.Opening }
        return when (state) {
            is SessionState.Open -> CastToken(state.pass, state.openedAtMs + PASS_LIFE_MS).also { handed.value = state.pass }
            SessionState.None, SessionState.Missing -> null.also { handed.value = "" }
            is SessionState.Busy -> error("as many devices play as the account may")
            else -> throw CastGivenUp()
        }
    }

    /** Whether a load goes on in a session that stands at [state]: one that
     *  is older is opened anew, so that the TV's links last. */
    private fun playsOn(state: SessionState): Boolean = when (state) {
        SessionState.Opening, is SessionState.Busy -> true
        is SessionState.Open -> now() - state.openedAtMs < CAST_RENEWAL_MIN_GAIN_MS
        else -> false
    }

    private var paused = false

    /** What the TV plays, as its status says it: the next beat says it. */
    fun seen(itemId: String, extraId: String?, paused: Boolean, positionSec: Int) {
        this.paused = paused
        val held = _session.value ?: return
        held.show(itemId, extraId)
        held.report(PlayReport(paused = paused, positionSec = positionSec))
    }

    /** Where the TV is, as it ticks while it plays. */
    fun at(positionSec: Int) {
        _session.value?.report(PlayReport(paused = paused, positionSec = positionSec))
    }

    /** Nothing of this phone's is cast any more. The job is done once the
     *  server was told; null with no session. */
    fun end(): Job? = letGo()?.close()

    /**
     * The connection to the TV is over, [error] the framework's status of it,
     * 0 where the viewer or the app ended it. An error is no one's end of the
     * stream: the TV may play on and the connection may come back, so the
     * session is not ended. It is said no more of, and runs out by itself.
     */
    fun disconnected(error: Int) {
        if (error == 0) end() else letGo()?.drop()
    }

    /** The session, no longer the cast's, with how it was stopped kept. */
    private fun letGo(): PlaySession? = _session.getAndUpdate { null }?.also { held ->
        (held.state.value as? SessionState.Stopped)?.let { endedStopped = it }
    }
}
