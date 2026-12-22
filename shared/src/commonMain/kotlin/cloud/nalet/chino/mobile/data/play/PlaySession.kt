package cloud.nalet.chino.mobile.data.play

import cloud.nalet.chino.mobile.currentTimeMillis
import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.auth.streamTokenOf
import cloud.nalet.chino.mobile.data.auth.withStreamToken
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** How often a session says it is alive, where the server doesn't say. */
internal const val PLAY_BEAT_SECONDS = 30

/** The longest a player waits for an opening before it plays without. */
internal const val PLAY_OPEN_LIMIT_MS = 5_000L

/** A beat without an answer is sent again after this. */
internal const val PLAY_RETRY_MS = 5_000L

/** A session that timed out this soon after it opened did not last: two in a
 *  row, and the player plays without one. */
internal const val PLAY_SHORT_LIVED_MS = 10_000L

/** What the player says of itself in a beat. */
data class PlayReport(val paused: Boolean = false, val positionSec: Int? = null, val height: Int? = null)

/** Where a play session stands. */
sealed interface SessionState {
    data object Opening : SessionState

    /** Open: [pass] is the `?stream=` of everything played. */
    data class Open(val id: String, val pass: String, val openedAtMs: Long) : SessionState

    /** No session: a server from before sessions, or one that could not say.
     *  The player plays with the account's stream token, as before. */
    data object None : SessionState

    /** The account may not see the title. */
    data object Missing : SessionState

    /** As many streams play as the account may. */
    data class Busy(val maxStreams: Int, val sessions: List<OtherPlaySession>) : SessionState

    /** Stopped, [by] "admin" (whose [name], where the server says it) or
     *  "self"; nothing restarts it. */
    data class Stopped(val by: String, val name: String? = null) : SessionState

    data object Closed : SessionState
}

/** The requests of one account's sessions. */
interface PlaySessionPort {
    suspend fun open(body: OpenPlaySession): OpenedPlaySession
    suspend fun beat(id: String, body: PlayBeat)
    suspend fun end(id: String)
}

/** The openings of this process, counted per device, so that a session the
 *  server says another one replaced is told apart from one this app replaced
 *  itself. */
internal class PlayOpenings {
    private val counts = MutableStateFlow<Map<String, Int>>(emptyMap())

    fun next(device: String): Int = counts.updateAndGet { it + (device to (it[device] ?: 0) + 1) }.getValue(device)

    fun latest(device: String): Int = counts.value[device] ?: 0
}

/**
 * One play session: what a player opens before it asks for a stream, keeps
 * alive while it is there - playing or paused - and ends as it is left (the
 * specification's "A play session"). Its requests run in [scope], the app's:
 * a screen that goes away waits for none of them and cuts none off.
 */
class PlaySession internal constructor(
    private val port: PlaySessionPort,
    private val kind: String,
    private val device: suspend () -> PlayDevice,
    private val client: String,
    private val scope: CoroutineScope,
    private val openings: PlayOpenings,
    private val now: () -> Long = { currentTimeMillis() },
    itemId: String,
    extraId: String? = null,
) {
    private val _state = MutableStateFlow<SessionState>(SessionState.Opening)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    /** One opening or beat at a time. */
    private val lock = Mutex()
    private val rescheduled = Channel<Unit>(Channel.CONFLATED)

    private data class Title(val itemId: String, val extraId: String?)

    private val title = MutableStateFlow(Title(itemId, extraId))

    @Volatile
    private var reported = PlayReport()

    @Volatile
    private var closed = false

    /** Ran out while the player rested: it takes its place back once it
     *  plays, or cannot go on without ([check]). */
    @Volatile
    private var parked = false

    private var beatMs = PLAY_BEAT_SECONDS * 1000L
    private var waitMs = beatMs
    private var shortLived = 0
    private var deviceId = ""
    private var opening = 0

    private val beating: Job = scope.launch {
        lock.withLock { openNow() }
        while (true) {
            if (withTimeoutOrNull(waitMs) { rescheduled.receive() } == null) beat()
        }
    }

    /** The session's pass while it is open. */
    fun pass(): String? = (_state.value as? SessionState.Open)?.pass

    /** [url] signed with the session's pass, where it is signed at all and a
     *  session is open; else as it is. */
    fun link(url: String): String {
        val pass = pass() ?: return url
        return if (streamTokenOf(url) == null) url else withStreamToken(url, pass)
    }

    /** Once it is known whether the player may start: waits through an
     *  opening, and through the limit until a stream is stopped. */
    suspend fun settled(): SessionState = state.first { it != SessionState.Opening && it !is SessionState.Busy }

    /** What the player plays now; the next beat says it. */
    fun report(report: PlayReport) {
        reported = report
        if (parked && !report.paused) scope.launch { takeBack() }
    }

    /** The player went on to another title: named at once, in the same
     *  session. */
    fun show(itemId: String, extraId: String? = null) {
        val next = Title(itemId, extraId)
        if (title.value == next) return
        title.value = next
        reported = PlayReport(paused = reported.paused)
        scope.launch { beat() }
    }

    /** Asks now, waiting for no answer: from a thread that loads media, or
     *  as the app comes back to the front. */
    fun checkSoon() {
        scope.launch { beat() }
    }

    /** Asks now whether it is still alive - a link was refused as ended -
     *  and says where it stands then. */
    suspend fun check(): SessionState {
        scope.async { if (parked) takeBack() else beat(needed = true) }.await()
        return state.value
    }

    /** A session in the place of the one that ran out while the player
     *  rested. */
    private suspend fun takeBack() {
        lock.withLock {
            if (!parked || closed) return
            parked = false
            openNow(again = true)
        }
        rescheduled.trySend(Unit)
    }

    /** **stop** on one of the streams in the way: ends it and opens again.
     *  Throws where it couldn't be stopped. */
    suspend fun stopOther(id: String) {
        scope.async {
            runCatching {
                try {
                    askAgain { port.end(id) }
                } catch (e: ApiStatusException) {
                    // Gone meanwhile: stopped all the same.
                    if (e.status != 404) throw e
                }
                lock.withLock { if (!closed && _state.value is SessionState.Busy) openNow() }
                rescheduled.trySend(Unit)
                Unit
            }
        }.await().getOrThrow()
    }

    /** The player is left: the session ends. The job is done once the server
     *  was told. */
    fun close(): Job {
        closed = true
        return scope.launch {
            lock.withLock {
                beating.cancel()
                val open = _state.value as? SessionState.Open
                _state.value = SessionState.Closed
                open?.let { runCatching { port.end(it.id) } }
            }
        }
    }

    /** Under [lock]. [again]: in place of one that timed out, which stays
     *  until the server answers. */
    private suspend fun openNow(again: Boolean = false) {
        val screen = device()
        val wanted = title.value
        deviceId = screen.id
        opening = openings.next(screen.id)
        val body = OpenPlaySession(kind, wanted.itemId, wanted.extraId, screen, client)
        val attempt = scope.async { runCatching { askAgain { port.open(body) } } }
        val outcome = withTimeoutOrNull(PLAY_OPEN_LIMIT_MS) { attempt.await() }
        if (outcome == null) {
            // Too slow to wait for: ended once it is there.
            scope.launch { attempt.await().onSuccess { late -> runCatching { port.end(late.id) } } }
            noAnswer(again)
            return
        }
        outcome.onSuccess { opened ->
            beatMs = opened.beatSeconds.coerceIn(5, 60) * 1000L
            waitMs = beatMs
            // Left meanwhile: close() ends it, under the same lock.
            _state.value = SessionState.Open(opened.id, opened.stream, now())
        }.onFailure { e ->
            val refusal = e as? ApiStatusException
            when {
                refusal?.status == 409 && refusal.serverMessage == "too_many_streams" -> {
                    val busy = playAnswer<TooManyStreams>(refusal.body) ?: TooManyStreams()
                    _state.value = SessionState.Busy(busy.maxStreams, busy.sessions)
                }
                refusal?.status == 404 && refusal.serverMessage == "title_not_found" -> _state.value = SessionState.Missing
                refusal == null || refusal.status >= 500 -> noAnswer(again)
                // A server without sessions, or one that opens none for this.
                else -> _state.value = SessionState.None
            }
        }
    }

    /** No answer to an opening: a first one plays without a session, one in
     *  place of another is tried again. */
    private fun noAnswer(again: Boolean) {
        if (again) waitMs = PLAY_RETRY_MS else _state.value = SessionState.None
    }

    /** [needed]: a request of the player's was refused, and it asks. */
    private suspend fun beat(needed: Boolean = false) {
        lock.withLock {
            val open = _state.value as? SessionState.Open ?: return
            if (closed || parked) return
            val playing = title.value
            val report = reported
            val body = PlayBeat(
                state = if (report.paused) "paused" else "playing",
                itemId = playing.itemId,
                extraId = playing.extraId,
                positionSec = report.positionSec,
                height = report.height,
            )
            val refusal = runCatching { port.beat(open.id, body) }.exceptionOrNull()
            val status = (refusal as? ApiStatusException)?.status
            when {
                refusal == null -> waitMs = beatMs
                status == 410 -> ended(open, refusal as ApiStatusException, resting = report.paused && !needed)
                status == 404 -> _state.value = SessionState.None
                else -> waitMs = retryAfterMs(refusal) ?: PLAY_RETRY_MS
            }
        }
        rescheduled.trySend(Unit)
    }

    private fun retryAfterMs(refusal: Throwable): Long? =
        (refusal as? ApiStatusException)?.retryAfter?.toLongOrNull()?.takeIf { it in 1..10 }?.let { it * 1000L }

    /** [ask], and once more after its Retry-After where the server couldn't
     *  check (503 session_unchecked). */
    private suspend fun <T> askAgain(ask: suspend () -> T): T = try {
        ask()
    } catch (e: ApiStatusException) {
        val wait = retryAfterMs(e)?.takeIf { e.status == 503 } ?: throw e
        delay(wait)
        ask()
    }

    /** Under [lock]: [open] has ended, and [refusal] says who ended it. */
    private suspend fun ended(open: SessionState.Open, refusal: ApiStatusException, resting: Boolean) {
        val why = playAnswer<SessionEnded>(refusal.body)
        when (why?.by) {
            "admin" -> _state.value = SessionState.Stopped("admin", why.name?.takeIf { it.isNotBlank() })
            // Replaced by this app's own next one: nothing to say.
            "self" -> _state.value =
                if (openings.latest(deviceId) != opening) SessionState.Closed else SessionState.Stopped("self")
            // Its signs of life didn't reach the server: opened again - for
            // a player that rests, only once it plays.
            else -> if (resting) {
                parked = true
            } else {
                shortLived = if (now() - open.openedAtMs < PLAY_SHORT_LIVED_MS) shortLived + 1 else 0
                waitMs = beatMs
                if (shortLived >= 2) _state.value = SessionState.None else openNow(again = true)
            }
        }
    }
}
