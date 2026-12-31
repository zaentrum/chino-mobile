package cloud.nalet.chino.mobile.data.play

import cloud.nalet.chino.mobile.currentTimeMillis
import cloud.nalet.chino.mobile.sinceBootMillis
import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.auth.streamTokenOf
import cloud.nalet.chino.mobile.data.auth.withStreamToken
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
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

/** The longest a player waits for an opening before it plays without; a beat
 *  and a closing are given up after as long. */
internal const val PLAY_OPEN_LIMIT_MS = 5_000L

/** A beat without an answer is sent again after this, and a lost session
 *  asked for again, then after twice as long each time. */
internal const val PLAY_RETRY_MS = 5_000L

/** The longest a lost session waits to be asked for again. */
internal const val PLAY_LOST_RETRY_MAX_MS = 60_000L

/** A beat that keeps failing is sent again soon this often, then at its
 *  interval. */
internal const val PLAY_QUICK_RETRIES = 3

/** A session that timed out this soon after it opened did not last: two in a
 *  row, and the player plays without one for a while. */
internal const val PLAY_SHORT_LIVED_MS = 10_000L

/** How long a take is waited for: the server is done with it by then. */
internal const val TAKE_LIMIT_MS = 10_000L

/** The shortest time between two beats of changes: two a second at most. */
internal const val CHANGE_BEAT_GAP_MS = 500L

/** A player is said to load once it has for this long: the moment after a
 *  seek is none. */
internal const val LOADING_SAID_MS = 500L

/** A position this far from where it would be by now was moved to. */
private const val MOVED_SEC = 2.0

/** A track's or a part's name as a server takes it: one of another form makes
 *  it refuse the whole beat. */
private val BEAT_NAME = Regex("[A-Za-z0-9._:/-]{1,64}")

/** What the player says of itself in a beat. [shows]: what the person's other
 *  devices are shown besides; null where the player shows them nothing
 *  (Zap, a cast that says nothing of it). */
data class PlayReport(
    val paused: Boolean = false,
    val positionSec: Int? = null,
    val height: Int? = null,
    val shows: PlayerShows? = null,
)

/** A name as a beat says it: [name], or none. */
data class Shown(val name: String?)

/** What a server with devices is told of a player besides. Null: not known,
 *  and not said - a track that is on and has no name too. */
data class PlayerShows(
    val loading: Boolean = false,
    val durationSec: Int? = null,
    val rate: Double? = null,
    val audio: String? = null,
    /** The subtitle on, or none. */
    val subtitle: Shown? = null,
    /** 0 to 100, and whether it is mute: the player's own. */
    val volume: Int? = null,
    val muted: Boolean? = null,
    /** The part on screen that can be skipped, or none. */
    val part: Shown? = null,
)

/** Where a play session stands. */
sealed interface SessionState {
    data object Opening : SessionState

    /** Open: [pass] is the `?stream=` of everything played. */
    data class Open(val id: String, val pass: String, val openedAtMs: Long) : SessionState

    /** No session: a server from before sessions, one that could not say, or
     *  a session lost and asked for again ([PlaySession.seeking]). The player
     *  plays with the account's stream token. */
    data object None : SessionState

    /** The account may not see the title. */
    data object Missing : SessionState

    /** As many streams play as the account may. */
    data class Busy(val maxStreams: Int, val sessions: List<OtherPlaySession>) : SessionState

    /** Stopped, [by] "admin" (whose [name], where the server says it) or
     *  "self"; nothing restarts it. */
    data class Stopped(val by: String, val name: String? = null) : SessionState

    data object Closed : SessionState

    /** Another device of the person's took it over: the player leaves without
     *  a word, and nothing is opened anew. */
    data object Moved : SessionState
}

/** The requests of one account's sessions. */
interface PlaySessionPort {
    suspend fun open(body: OpenPlaySession): OpenedPlaySession
    suspend fun beat(id: String, body: PlayBeat)
    suspend fun end(id: String)
    suspend fun take(old: String, session: String): TookPlaySession = error("nothing is taken over")
}

/** The openings of this process, counted per device, so that a session the
 *  server says another one replaced is told apart from one this app replaced
 *  itself. */
internal class PlayOpenings {
    private val counts = MutableStateFlow<Map<String, Int>>(emptyMap())

    fun next(device: String): Int = counts.updateAndGet { it + (device to (it[device] ?: 0) + 1) }.getValue(device)

    fun latest(device: String): Int = counts.value[device] ?: 0
}

/** Whether the server is known to keep sessions: it has answered this app as
 *  one that does. */
internal interface SessionsKept {
    suspend fun isKnown(): Boolean

    suspend fun learn(kept: Boolean)
}

/** Kept for as long as the app runs. */
internal class SessionsKeptInMemory : SessionsKept {
    @Volatile
    private var kept = false

    override suspend fun isKnown(): Boolean = kept

    override suspend fun learn(kept: Boolean) {
        this.kept = kept
    }
}

/**
 * One play session: what a player opens before it asks for a stream, keeps
 * alive while it is there - playing, or paused in front - and ends as it is
 * left (the specification's "A play session"). Its requests run in [scope],
 * the app's: a screen that goes away waits for none of them and cuts none off.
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
    private val server: SessionsKept = SessionsKeptInMemory(),
    /** It stands in for one of a title that plays already, so its first
     *  opening is no opening of the title: the limit is not asked about. */
    private val takesOver: Boolean = false,
    /** The app is not in front as it is made. */
    hidden: Boolean = false,
    /** It was opened before the app was started again, as this: taken up and
     *  beaten, not opened. */
    private val was: SessionState.Open? = null,
    /** The server has devices: beats say what the others are shown, and one
     *  goes at every change of it. An older server takes none of it. */
    private val tellsMore: () -> Boolean = { false },
    /** A clock nobody sets: every gap is measured by it. [now] is for what is
     *  compared with the server's time. */
    private val elapsed: () -> Long = { sinceBootMillis() },
    /** The session of another device this one is opened to take over
     *  ([take]). Until then it says nothing, is not opened anew by itself, and
     *  the limit is not asked about. */
    from: String? = null,
) {
    private val _state = MutableStateFlow<SessionState>(was ?: SessionState.Opening)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    @Volatile
    private var from: String? = from

    /** It waits to take another device's over: there is one to take. */
    @Volatile
    var waits = false
        private set

    /** It is one that takes another over, and has not yet. */
    internal val takes: Boolean get() = from != null

    /** It was to take one over, and could not be opened for it. */
    internal val cannotTake: Boolean get() = from != null && _state.value == SessionState.None

    /** One opening or beat at a time. */
    private val lock = Mutex()
    private val rescheduled = Channel<Unit>(Channel.CONFLATED)

    private data class Title(val itemId: String, val extraId: String?)

    private val title = MutableStateFlow(Title(itemId, extraId))

    @Volatile
    private var reported = PlayReport()

    @Volatile
    private var reportedAtMs = 0L

    /** One loading of the player's, said once it has [lasted]. */
    private class Loading {
        @Volatile
        var lasted = false
    }

    /** The loading the player is in, as it says. */
    @Volatile
    private var loading: Loading? = null

    /** When the open session was opened, by [elapsed]; null for one taken up. */
    @Volatile
    private var openedElapsedMs: Long? = null

    /** The player moved since the last beat. */
    @Volatile
    private var moved = false

    /** What the last beat sent said, but for where it stood: what a change is
     *  measured against. */
    @Volatile
    private var told: PlayBeat? = null

    @Volatile
    private var lastBeatAtMs: Long? = null

    private val changed = Channel<Unit>(Channel.CONFLATED)

    /** Its player has said what it does, at least once. */
    @Volatile
    private var heardOf = false

    /** Only a player that said so counts as playing: one still loading, or
     *  put away during its opening, plays nothing. */
    private val plays: Boolean get() = heardOf && !reported.paused

    @Volatile
    private var closed = false

    /** Ran out while the player rested: it takes its place back once it
     *  plays, or cannot go on without ([check]). */
    @Volatile
    private var parked = false

    private var passRenewed = false

    /** Asked to check while parked: asked once its place is taken back. */
    @Volatile
    private var askOnceBack = false

    /** The session was lost: the account's stream token plays on while another
     *  is asked for. */
    @Volatile
    var seeking = false
        private set

    /** The app is not in front. */
    @Volatile
    private var away = hidden

    /** A first opening held back while the app was hidden. */
    @Volatile
    private var owed = false

    /** It left since the last opening was asked. */
    @Volatile
    private var leftSinceAsked = false

    /** A newer opening of this device took the place of the last one asked. */
    @Volatile
    private var overtaken = false

    private var beatMs = PLAY_BEAT_SECONDS * 1000L
    private var waitMs = beatMs
    private var lostMs = PLAY_RETRY_MS
    private var failedBeats = 0
    private var shortLived = 0
    private var deviceId = ""
    private var opening = 0

    private val beating: Job = scope.launch {
        lock.withLock { if (was == null) openNow() else takeUp() }
        if (was != null) beat()
        while (true) {
            if (withTimeoutOrNull(waitMs) { rescheduled.receive() } != null) continue
            // A player in the background that plays nothing is not heard from,
            // but for a change that got no answer, tried again a few times.
            if (!away || plays || (failedBeats in 1..PLAY_QUICK_RETRIES && tells())) heard()
        }
    }

    /** The beats of changes: the first at once, then two a second at most,
     *  and the last of them always. */
    private val telling: Job = scope.launch {
        for (signal in changed) {
            lastBeatAtMs?.let { at ->
                val wait = at + CHANGE_BEAT_GAP_MS - elapsed()
                if (wait > 0) delay(wait)
            }
            if (unsaid()) beat()
        }
    }

    /** Whether beats say what the other devices are shown. */
    private fun tells(): Boolean = reported.shows != null && tellsMore()

    /** Whether something changed that no beat has said. */
    private fun unsaid(): Boolean = tells() && !closed && !parked && !waits && _state.value is SessionState.Open &&
        (moved || beatOf(title.value, reported).changes() != told)

    private fun PlayBeat.changes(): PlayBeat = copy(positionSec = null, height = null)

    /** The beat of [report] of [playing]: what an older server takes, and for
     *  one with devices what the others are shown. */
    private fun beatOf(playing: Title, report: PlayReport): PlayBeat {
        val more = report.shows?.takeIf { tellsMore() }
        val saidLoading = more?.loading == true && loading?.lasted == true
        return PlayBeat(
            state = when {
                report.paused -> "paused"
                saidLoading -> "loading"
                else -> "playing"
            },
            itemId = playing.itemId,
            extraId = playing.extraId,
            positionSec = report.positionSec,
            height = report.height,
            durationSec = more?.durationSec?.takeIf { it > 0 },
            rate = more?.rate?.takeIf { it > 0 && it <= 16 },
            audio = more?.audio?.takeIf { BEAT_NAME.matches(it) },
            subtitle = more?.subtitle?.let(::said),
            volume = more?.volume?.coerceIn(0, 100),
            muted = more?.muted,
            part = more?.part?.let(::said),
        )
    }

    private fun said(shown: Shown): JsonElement? =
        if (shown.name == null) JsonNull else shown.name.takeIf { BEAT_NAME.matches(it) }?.let(::JsonPrimitive)

    /** Whether the player went elsewhere between [before] and [after], rather
     *  than playing there in [tookMs]. */
    private fun movedBetween(before: PlayReport, after: PlayReport, tookMs: Long): Boolean {
        val from = before.positionSec ?: return false
        val to = after.positionSec ?: return false
        val shows = before.shows ?: return false
        val ran = if (before.paused || shows.loading) 0.0 else tookMs / 1000.0 * (shows.rate ?: 1.0)
        return abs(to - from - ran) > MOVED_SEC
    }

    /** Under [lock]: the session that was there counts as this process's
     *  latest of its device, so that another's opening in its place is told. */
    private suspend fun takeUp() {
        deviceId = device().id
        opening = openings.latest(deviceId)
    }

    /** The server said, by another way than a beat, that it was stopped. */
    fun stoppedBy(stopped: SessionState.Stopped) {
        if (!closed) _state.value = stopped
    }

    /** Another device took it over, as the server said by another way than a
     *  beat. */
    fun movedAway() {
        if (!closed) _state.value = SessionState.Moved
    }

    /** Takes the other device's session over, once. Run in the session's own
     *  scope: a player that goes meanwhile cuts it off no more than a beat. */
    internal suspend fun take(): TakeAnswer = scope.async {
        lock.withLock {
            val old = from
            val open = _state.value as? SessionState.Open
            if (closed || !waits || old == null || open == null) return@withLock TakeAnswer.Refused
            val answer = withTimeoutOrNull(TAKE_LIMIT_MS) { runCatching { port.take(old, open.id) } }
            val refusal = answer?.exceptionOrNull() as? ApiStatusException
            when {
                answer == null -> TakeAnswer.NoAnswer
                answer.isSuccess -> answer.getOrThrow().let { TakeAnswer.Taken(it.positionSec, it.state == "paused") }
                refusal == null -> TakeAnswer.NoAnswer
                refusal.status == 410 ->
                    if (playAnswer<SessionEnded>(refusal.body)?.by == "timeout") TakeAnswer.Again else TakeAnswer.Refused
                // 503 is the server saying not now: the other device was not
                // asked.
                refusal.status >= 500 && refusal.status != 503 -> TakeAnswer.Again
                else -> TakeAnswer.Refused
            }
        }
    }.await()

    /** Another session to take the same one over with; false where none was
     *  opened. */
    internal suspend fun openAgain(): Boolean = scope.async {
        lock.withLock { openNow(again = true) }
        _state.value is SessionState.Open
    }.await()

    /** It has taken over, or there was nothing to take: an ordinary session
     *  from here on, and it says at once what plays. */
    internal fun tookOver() {
        if (from == null) return
        from = null
        waits = false
        scope.launch { beat() }
    }

    /** The next sign of life, the next try for a lost session, or the opening
     *  held back. */
    private suspend fun heard() {
        when {
            owed -> openOwed()
            // Overtaken: asked again only while it plays and is in front,
            // or two that both rest would take the place from each other.
            seeking -> if (!overtaken || (!away && plays)) reopen()
            else -> beat()
        }
    }

    /** The app left the front, or is back. While it is away a player that
     *  plays nothing says nothing, and none opens a session; back, it is
     *  heard from at once. */
    fun away(isAway: Boolean) {
        if (away == isAway) return
        away = isAway
        if (isAway) leftSinceAsked = true else scope.launch { heard() }
    }

    /** Whether it is the title it plays now. */
    fun isOf(itemId: String, extraId: String?): Boolean = title.value == Title(itemId, extraId)

    /** The session's pass while it is open. */
    fun pass(): String? = (_state.value as? SessionState.Open)?.pass

    /** [url] signed as it is asked for now: with the session's pass, and
     *  where there is none with [accountToken], the account's stream token -
     *  it never goes out with the pass of a session that is gone. One that is
     *  not signed stays as it is. */
    fun link(url: String, accountToken: String): String {
        val with = pass() ?: accountToken.takeIf { it.isNotEmpty() } ?: return url
        return if (streamTokenOf(url) == null) url else withStreamToken(url, with)
    }

    /** Once it is known whether the player may start: waits through an
     *  opening, and through the limit until a stream is stopped. */
    suspend fun settled(): SessionState = state.first { it != SessionState.Opening && it !is SessionState.Busy }

    /** What the player plays now; a change of what the other devices are
     *  shown goes at once, else the next beat says it. */
    fun report(report: PlayReport) {
        val rested = !plays
        val atMs = elapsed()
        if (report.shows?.loading == true) {
            // Said once it has lasted, whether or not another report comes.
            if (loading == null) {
                val began = Loading().also { loading = it }
                scope.launch {
                    delay(LOADING_SAID_MS)
                    began.lasted = true
                    changed.trySend(Unit)
                }
            }
        } else {
            loading = null
        }
        if (movedBetween(reported, report, atMs - reportedAtMs)) moved = true
        reported = report
        reportedAtMs = atMs
        heardOf = true
        if (unsaid()) changed.trySend(Unit)
        if (report.paused) return
        if (parked) {
            scope.launch { takeBack() }
        } else if (rested && away) {
            // Playing again in the background: nothing else says so.
            scope.launch { heard() }
        }
    }

    /** Its player stands on a screen that says why nothing plays: the next
     *  beat says paused, and in the background none is sent. */
    fun rest() {
        report(reported.copy(paused = true))
    }

    /** The player went on to another title: named at once, in the same
     *  session. */
    fun show(itemId: String, extraId: String? = null) {
        val next = Title(itemId, extraId)
        if (title.value == next) return
        title.value = next
        reported = PlayReport(paused = reported.paused)
        loading = null
        moved = false
        scope.launch { beat() }
    }

    /** A link signed with its pass was turned down (401): another session in
     *  its place, once. Turned down again, the player says so; no more is
     *  opened for it. */
    suspend fun renewPass() {
        // Run in the session's own scope and only waited for: the old session
        // ends as the new one opens, so its answer must not be lost.
        scope.async {
            lock.withLock {
                if (closed || waits || !mayOpen(again = true) || passRenewed || _state.value !is SessionState.Open) return@withLock
                passRenewed = true
                openNow(again = true)
            }
            rescheduled.trySend(Unit)
        }.await()
    }

    /** Asks now, waiting for no answer: from a thread that loads media, or
     *  as the app comes back to the front. */
    fun checkSoon() {
        if (parked) askOnceBack = true
        scope.launch { beat() }
    }

    /** Asks now whether it is still alive - a link was refused as ended -
     *  and says where it stands then, or after a few seconds as it stood. */
    suspend fun check(): SessionState {
        val asked = scope.async { if (parked) takeBack() else beat(needed = true) }
        withTimeoutOrNull(PLAY_OPEN_LIMIT_MS) { asked.await() }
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
        if (askOnceBack) {
            askOnceBack = false
            beat()
        }
    }

    /** The opening held back, asked for now that the app is in front. */
    private suspend fun openOwed() {
        lock.withLock {
            if (!owed || closed) return
            openNow()
        }
        rescheduled.trySend(Unit)
    }

    /** The next try for a lost session. */
    private suspend fun reopen() {
        lock.withLock {
            if (!seeking || closed) return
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
                    askAgain { inTime { port.end(id) } }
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
                telling.cancel()
                val open = _state.value as? SessionState.Open
                _state.value = SessionState.Closed
                open?.let { runCatching { inTime { port.end(it.id) } } }
            }
        }
    }

    /** Let go of without ending it: nothing more is said of it, and it runs
     *  out by itself. */
    fun drop() {
        closed = true
        beating.cancel()
        telling.cancel()
        _state.value = SessionState.Closed
    }

    /** A beat or a closing: given up where no answer comes. */
    private suspend fun inTime(ask: suspend () -> Unit) {
        checkNotNull(withTimeoutOrNull(PLAY_OPEN_LIMIT_MS) { ask() }) { "no answer" }
    }

    /** Nothing new is opened while the app is hidden. A title that goes on
     *  playing there - sound, picture in picture, AirPlay - keeps or replaces
     *  its session. */
    private fun mayOpen(again: Boolean): Boolean = !away || (again && plays)

    /** Under [lock]. [again]: in place of one that was lost. Where nothing may
     *  be asked ([mayOpen]), a first opening waits for the front, and one in
     *  place of a lost session leaves the player on the stream token until
     *  then. */
    private suspend fun openNow(again: Boolean = false) {
        if (closed) return
        if (!mayOpen(again)) {
            if (again) seeking = true else owed = true
            _state.value = if (again) SessionState.None else SessionState.Opening
            return
        }
        owed = false
        val screen = device()
        val wanted = title.value
        deviceId = screen.id
        opening = openings.next(screen.id)
        leftSinceAsked = away
        val body = OpenPlaySession(kind, wanted.itemId, wanted.extraId, screen, client, from)
        val attempt = scope.async { runCatching { askAgain(mayAsk = { mayOpen(again) && !closed }) { port.open(body) } } }
        val outcome = withTimeoutOrNull(PLAY_OPEN_LIMIT_MS) { attempt.await() }
        if (outcome == null) {
            // Too slow to wait for: ended once it is there.
            scope.launch { attempt.await().onSuccess { late -> runCatching { inTime { port.end(late.id) } } } }
            noAnswer(again)
            return
        }
        outcome.onSuccess { opened ->
            beatMs = opened.beatSeconds.coerceIn(5, 60) * 1000L
            waitMs = beatMs
            failedBeats = 0
            seeking = false
            overtaken = false
            openedElapsedMs = elapsed()
            waits = from != null && opened.from != null
            // Left meanwhile: close() ends it, under the same lock.
            _state.value = SessionState.Open(opened.id, opened.stream, now())
            // What the player said while it opened.
            changed.trySend(Unit)
            learnt(true)
        }.onFailure { e ->
            val refusal = e as? ApiStatusException
            overtaken = refusal?.status == 410 && playAnswer<SessionEnded>(refusal.body)?.by == "self"
            when {
                // Whoever wanted it moved is told, and the title plays on
                // there: neither the limit nor another try is this player's.
                from != null -> cannotOpenToTake(gone = refusal?.status == 404 && refusal.serverMessage == "title_not_found")
                // Shows nothing and ends nothing: asked again after a pause.
                overtaken -> lose()
                refusal?.status == 409 && refusal.serverMessage == "too_many_streams" -> {
                    learnt(true)
                    // The limit is asked about where a title is opened, never
                    // while it plays: that one plays on and is tried again.
                    if (again || takesOver) {
                        lose()
                    } else {
                        val busy = playAnswer<TooManyStreams>(refusal.body) ?: TooManyStreams()
                        seeking = false
                        _state.value = SessionState.Busy(busy.maxStreams, busy.sessions)
                    }
                }
                refusal?.status == 404 && refusal.serverMessage == "title_not_found" -> {
                    // A title that plays already is not ended by it.
                    if (again || takesOver) {
                        lose()
                    } else {
                        seeking = false
                        _state.value = SessionState.Missing
                    }
                }
                refusal == null || refusal.status >= 500 -> noAnswer(again)
                // A server without sessions, or one that opens none for this.
                else -> {
                    if (refusal.status == 404 || refusal.status == 405) learnt(false)
                    if (again) lose() else _state.value = SessionState.None
                }
            }
        }
    }

    private suspend fun learnt(kept: Boolean) {
        runCatching { server.learn(kept) }
    }

    /** No answer to an opening: a first one plays without a session - asked
     *  for again where the server is known to keep sessions, or the app left
     *  meanwhile - and so does one in place of a lost session, which is asked
     *  for again. */
    private suspend fun noAnswer(again: Boolean) {
        if (from != null) return cannotOpenToTake(gone = false)
        val known = runCatching { server.isKnown() }.getOrDefault(false)
        if (again || known || leftSinceAsked) lose() else _state.value = SessionState.None
    }

    private fun cannotOpenToTake(gone: Boolean) {
        waits = false
        seeking = false
        _state.value = if (gone) SessionState.Missing else SessionState.None
    }

    /** No session for now: the stream token plays on, and one is asked for
     *  again, each time after longer. */
    private fun lose() {
        seeking = true
        waitMs = lostMs
        lostMs = (lostMs * 2).coerceAtMost(PLAY_LOST_RETRY_MAX_MS)
        _state.value = SessionState.None
    }

    /** [needed]: a request of the player's was refused, and it asks. */
    private suspend fun beat(needed: Boolean = false) {
        lock.withLock {
            val open = _state.value as? SessionState.Open ?: return
            if (closed || parked || waits) return
            val playing = title.value
            val report = reported
            val body = beatOf(playing, report)
            moved = false
            told = body.changes()
            lastBeatAtMs = elapsed()
            val refusal = runCatching { inTime { port.beat(open.id, body) } }.exceptionOrNull()
            // Left while the beat was out: its answer is of a session that is
            // no longer anyone's, and opens nothing.
            if (closed) return@withLock
            val status = (refusal as? ApiStatusException)?.status
            when {
                refusal == null -> {
                    waitMs = beatMs
                    failedBeats = 0
                    lostMs = PLAY_RETRY_MS
                }
                status == 410 -> ended(open, refusal as ApiStatusException, resting = report.paused && !needed)
                status == 404 -> lose()
                else -> {
                    failedBeats += 1
                    waitMs = if (failedBeats > PLAY_QUICK_RETRIES) beatMs else retryAfterMs(refusal) ?: PLAY_RETRY_MS
                }
            }
        }
        rescheduled.trySend(Unit)
    }

    private fun retryAfterMs(refusal: Throwable): Long? =
        (refusal as? ApiStatusException)?.retryAfter?.toLongOrNull()?.takeIf { it in 1..10 }?.let { it * 1000L }

    /** [ask], and once more after its Retry-After where the server couldn't
     *  check (503 session_unchecked), if it [mayAsk] still. */
    private suspend fun <T> askAgain(mayAsk: () -> Boolean = { true }, ask: suspend () -> T): T = try {
        ask()
    } catch (e: ApiStatusException) {
        val wait = retryAfterMs(e)?.takeIf { e.status == 503 } ?: throw e
        delay(wait)
        if (!mayAsk()) throw e
        ask()
    }

    /** Under [lock]: [open] has ended, and [refusal] says who ended it. */
    private suspend fun ended(open: SessionState.Open, refusal: ApiStatusException, resting: Boolean) {
        val why = playAnswer<SessionEnded>(refusal.body)
        if (why?.moved == true) {
            _state.value = SessionState.Moved
            return
        }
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
                val lived = openedElapsedMs?.let { elapsed() - it }
                shortLived = if (lived != null && lived < PLAY_SHORT_LIVED_MS) shortLived + 1 else 0
                waitMs = beatMs
                if (shortLived >= 2) lose() else openNow(again = true)
            }
        }
    }
}
