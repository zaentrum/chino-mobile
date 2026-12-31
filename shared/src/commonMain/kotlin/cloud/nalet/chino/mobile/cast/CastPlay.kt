package cloud.nalet.chino.mobile.cast

import cloud.nalet.chino.mobile.data.auth.StreamTokenManager
import cloud.nalet.chino.mobile.data.auth.streamTokenOf
import cloud.nalet.chino.mobile.data.play.PlayReport
import cloud.nalet.chino.mobile.data.play.PlaySession
import cloud.nalet.chino.mobile.data.play.PlayerShows
import cloud.nalet.chino.mobile.data.play.SessionState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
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
import kotlinx.coroutines.flow.merge

/*
 * The play session of what the phone casts. The TV plays the stream by
 * itself, so it is a screen of its own beside the phone: the phone opens the
 * session for it and signs the TV's links with its pass (specification, "A
 * play session").
 */

/** What a token for the TV's links is asked for. [fresh]: the current one was
 *  turned down. [byViewer]: the viewer asked for this load - it is not one
 *  the phone does by itself. [again]: a load that asked before asks once
 *  more, the TV or the server having turned down what it got. */
internal data class CastAsk(
    val itemId: String,
    val extraId: String?,
    val fresh: Boolean,
    val byViewer: Boolean,
    val again: Boolean = false,
) {
    /** It is for the title that is being loaded or plays, not a new load. */
    val repeats: Boolean get() = again || fresh || !byViewer
}

/** The cast's stream was stopped, or nobody chose to free one for it: nothing
 *  is loaded, and nothing says the TV failed. */
internal class CastGivenUp : Exception()

/** How long the links signed with a session's pass are counted on. */
private const val PASS_LIFE_MS = StreamTokenManager.TOKEN_LIFE_MS - StreamTokenManager.SLACK_MS

internal class CastPlay(
    /** Suspends so as to read whom the load is for, where the coroutine says
     *  it ([cloud.nalet.chino.mobile.data.api.callsOf]). */
    private val open: suspend (itemId: String, extraId: String?, screen: String, takesOver: Boolean, from: String?) -> PlaySession,
    private val now: () -> Long,
    /** A session opened before the app was started again, as [was]. */
    private val takeUp: (was: SessionState.Open, itemId: String, extraId: String?, screen: String) -> PlaySession,
    private val kept: CastSessionKept,
    /** The account that casts; null while none is known. */
    private val account: () -> String?,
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

    /** A stop the server told of while no session was held. */
    private val told = MutableSharedFlow<SessionState.Stopped>(extraBufferCapacity = 1)

    /** Each stop of the cast's stream. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val stops: Flow<SessionState.Stopped> = merge(
        _session.flatMapLatest { held -> held?.state?.filterIsInstance<SessionState.Stopped>() ?: emptyFlow() },
        told,
    )

    /** Another device of the person's took the cast's session over. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val moves: Flow<SessionState.Moved> =
        _session.flatMapLatest { held -> held?.state?.filterIsInstance<SessionState.Moved>() ?: emptyFlow() }

    /** The session the next load opens, whatever it could go on in. */
    private class Next(val from: String?, val takesOver: Boolean)

    private var next: Next? = null

    /** What the session held was opened as, where a load was to. */
    private var openedAs: Next? = null

    /** The next load opens a session of its own: to take [from] over, where
     *  one is named. [takesOver]: the limit is not asked about. */
    fun opensNext(from: String?, takesOver: Boolean) {
        next = Next(from, takesOver)
    }

    /** Whether the TV's links carry the session's pass as it is now. */
    fun linksHold(): Boolean = handed.value?.let { it == _session.value?.pass().orEmpty() } == true

    /** The server said, by another way than a beat, that the stream was
     *  stopped. */
    fun stoppedBy(by: String, name: String?) {
        val stopped = SessionState.Stopped(by, name)
        val held = _session.value
        if (held != null) {
            held.stoppedBy(stopped)
        } else {
            endedStopped = stopped
            told.tryEmit(stopped)
        }
    }

    /** Whether the cast's session, asked now, says the stream was stopped. */
    suspend fun foundStopped(): Boolean = _session.value?.check() is SessionState.Stopped || stopped != null

    /** Writes down the id of each session the cast is in, for as long as this
     *  runs. */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun keepIds() {
        _session.flatMapLatest { held -> held?.state?.filterIsInstance<SessionState.Open>() ?: emptyFlow() }
            .collect { open -> account()?.let { kept.write(it, open.id) } }
    }

    /**
     * The TV plays a title of this phone's and there is no session here: the
     * app was started again. The one kept is taken up and heard from at once,
     * so that a stop meanwhile is heard. [url] is what the TV was given, with
     * the session's pass in it; its links last until [linksExpireAtMs].
     */
    fun resume(url: String?, itemId: String, extraId: String?, linksExpireAtMs: Long, screen: String) {
        if (_session.value != null) return
        val id = account()?.let(kept::read) ?: return
        val pass = url?.let(::streamTokenOf).orEmpty()
        handed.value = pass
        _session.value = takeUp(SessionState.Open(id, pass, linksExpireAtMs - PASS_LIFE_MS), itemId, extraId, screen)
    }

    /** Nothing kept is taken up again. */
    fun forget() {
        kept.clear()
    }

    /** The viewer's end, or the account leaves: the cast's session ends, also
     *  one kept of a TV that was lost by an error. */
    fun endKept(): Job? {
        resume(url = null, itemId = "", extraId = null, linksExpireAtMs = 0, screen = "")
        return end()
    }

    /** How the cast's stream was stopped,where someone stopped it, also once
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
            if (held?.state?.value is SessionState.Stopped || held?.state?.value == SessionState.Moved) throw CastGivenUp()
        }
        // One that is asked for again stays for its title: another in its
        // place would give that up.
        val wanted = next.takeIf { ask.byViewer }?.also { next = null }
        // One that waits to take another over is asked for again as it was:
        // else the title would play on both.
        val waits = openedAs?.takeIf { ask.repeats && held?.takes == true && held.isOf(ask.itemId, ask.extraId) }
        val session = held?.takeIf { wanted == null && !(ask.byViewer && it.takes && waits == null) }?.takeIf {
            (it.seeking && (!ask.byViewer || it.isOf(ask.itemId, ask.extraId))) ||
                (!it.seeking && !ask.fresh && playsOn(it.state.value))
        }
            ?.also { it.show(ask.itemId, ask.extraId) }
            ?: run {
                held?.close()
                handed.value = null
                kept.clear()
                val opens = wanted ?: waits
                openedAs = opens
                // A load the phone does by itself is of a title the TV plays
                // already: the limit is not asked about.
                open(ask.itemId, ask.extraId, screen, opens?.takesOver ?: !ask.byViewer, opens?.from).also { _session.value = it }
            }
        val state = if (ask.byViewer) session.settled() else session.state.first { it != SessionState.Opening }
        if (session.cannotTake) throw CastGivenUp()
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
        is SessionState.Open -> state.pass.isNotEmpty() && now() - state.openedAtMs < CAST_RENEWAL_MIN_GAIN_MS
        else -> false
    }

    private var paused = false

    /** What the person's other devices were last shown of the TV. */
    private var shows: PlayerShows? = null

    /** What the TV plays, as its status says it: the next beat says it.
     *  [shows]: what the other devices are shown besides. */
    fun seen(itemId: String, extraId: String?, paused: Boolean, positionSec: Int, shows: PlayerShows? = null) {
        this.paused = paused
        this.shows = shows
        val held = _session.value ?: return
        // The title before still plays while the next one's session opens.
        if (held.takes && !held.isOf(itemId, extraId)) return
        held.show(itemId, extraId)
        held.report(PlayReport(paused = paused, positionSec = positionSec, shows = shows))
    }

    /** Where the TV is, as it ticks while it plays. */
    fun at(positionSec: Int, shows: PlayerShows? = null) {
        if (shows != null) this.shows = shows
        _session.value?.report(PlayReport(paused = paused, positionSec = positionSec, shows = this.shows))
    }

    /** Another device takes the cast's title over: the session is said no
     *  more of, and the server ends it. */
    fun drop() {
        letGo()?.drop()
        kept.clear()
    }

    /** The open session that [itemId] is played in; null while it waits to
     *  take another over. */
    fun sessionOf(itemId: String, extraId: String?): String? = _session.value
        ?.takeIf { !it.takes && it.isOf(itemId, extraId) }?.state?.value?.let { it as? SessionState.Open }?.id

    /** Nothing of this phone's is cast any more. The job is done once the
     *  server was told; null with no session. */
    fun end(): Job? = letGo()?.also { kept.clear() }?.close()

    /**
     * The connection to the TV is over, [error] the framework's status of it,
     * 0 where the viewer or the app ended it. An error is no one's end of the
     * stream: the TV may play on and the connection may come back, so the
     * session is not ended. It is said no more of, and runs out by itself.
     */
    fun disconnected(error: Int) {
        if (error == 0) {
            endKept()
            forget()
        } else {
            letGo()?.drop()
        }
    }

    /** The session, no longer the cast's, with how it was stopped kept. */
    private fun letGo(): PlaySession? = _session.getAndUpdate { null }?.also { held ->
        (held.state.value as? SessionState.Stopped)?.let { endedStopped = it }
    }
}
