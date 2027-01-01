package cloud.nalet.chino.mobile.data.downloads

import cloud.nalet.chino.mobile.currentTimeMillis
import cloud.nalet.chino.mobile.data.MarkOrder
import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.api.ProgressBody
import cloud.nalet.chino.mobile.data.api.TrackPicks
import cloud.nalet.chino.mobile.data.api.callsOf
import cloud.nalet.chino.mobile.data.play.SessionEnded
import cloud.nalet.chino.mobile.data.play.playAnswer
import cloud.nalet.chino.mobile.ui.player.RESUME_FLOOR_SEC
import cloud.nalet.chino.mobile.ui.player.over
import cloud.nalet.chino.mobile.ui.player.picksAtPlace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A position played on this phone, for one account on one server: what
 * POST /items/{id}/progress sends, and when it was played.
 */
@Serializable
data class PlayedPosition(
    /** The API base of the server it goes to. */
    val server: String,
    @SerialName("account_id") val accountId: String,
    @SerialName("item_id") val itemId: String,
    @SerialName("position_sec") val positionSec: Int,
    @SerialName("duration_sec") val durationSec: Int,
    /** When it was played, ms since the epoch. */
    @SerialName("at") val atMs: Long,
    /** How many times sending it has failed so far. */
    val attempts: Int = 0,
    /** The play session it was played in, where there was one. */
    val session: String? = null,
    /** The picks it was played with (change 11.C56). */
    val tracks: TrackPicks? = null,
) {
    fun sameTitle(other: PlayedPosition): Boolean =
        lowerHost(server) == lowerHost(other.server) && accountId == other.accountId && itemId == other.itemId
}

/** A title the player marked watched (in its credits, or past 95 %) while
 *  the server could not be reached: POST /me/items/{id}/watched, later. */
@Serializable
data class WatchedMark(
    val server: String,
    @SerialName("account_id") val accountId: String,
    @SerialName("item_id") val itemId: String,
    @SerialName("at") val atMs: Long,
    val attempts: Int = 0,
    /** An episode's show: the mark is sent in turn with the show's. */
    @SerialName("show_id") val showId: String? = null,
) {
    fun sameTitle(other: WatchedMark): Boolean =
        lowerHost(server) == lowerHost(other.server) && accountId == other.accountId && itemId == other.itemId
}

/** What the phone keeps of positions: the ones still to send, in the order
 *  they were played, the watched marks still to send, and the last position
 *  played of each title on the phone - where a download resumes without the
 *  server. */
@Serializable
data class ProgressBook(
    val queue: List<PlayedPosition> = emptyList(),
    val last: List<PlayedPosition> = emptyList(),
    val watched: List<WatchedMark> = emptyList(),
)

/** Where the [ProgressBook] is kept: a file on Android, memory elsewhere. */
interface ProgressBookStore {
    suspend fun read(): ProgressBook
    suspend fun write(book: ProgressBook)
}

/** A store that keeps the book for as long as the process runs. */
class MemoryProgressBookStore : ProgressBookStore {
    private var book = ProgressBook()
    override suspend fun read(): ProgressBook = book
    override suspend fun write(book: ProgressBook) {
        this.book = book
    }
}

/** What sending one position came to. */
enum class SendOutcome {
    /** The server has it. */
    Sent,

    /** The server cannot take any now: no answer came (no connection, the
     *  server down behind its proxy) or the sign-in was not accepted. Kept,
     *  with the ones after it, for when it can - however long that takes. */
    Wait,

    /** The server answered that it could not take this one now (a server
     *  error, a timeout, too many requests): kept and sent again later, up
     *  to [MAX_ATTEMPTS] times; the ones after it go on. */
    Retry,

    /** The server refused it for good (the title is gone, not the viewer's
     *  to see, not a position it takes): dropped. */
    Drop,
}

/** How many times a position the server answers for but does not take is
 *  sent before it is dropped. */
const val MAX_ATTEMPTS = 10

/** What a flush did: [sent] and [dropped] positions and marks, [left] still
 *  queued. */
data class FlushResult(val sent: Int, val dropped: Int, val left: Int)

/**
 * The positions played on this phone that the server does not have yet,
 * kept across restarts ([ProgressBookStore]) and sent in the order they
 * were played once the server can be reached ([flush]). One per title: a
 * later position of the same title takes its place, with its time, as the
 * server keeps one per title. Each goes with its age, so the server writes
 * it only over an older one. The watched marks the player could not send go
 * after them.
 */
class ProgressQueue(
    private val store: ProgressBookStore,
) {
    /** Guards the book; never held over a request. */
    private val mutex = Mutex()

    /** One flush at a time: two would send the same positions twice. */
    private val flushing = Mutex()

    /** The book as kept, each server in the form the app keeps it in (host
     *  in lowercase, #69): one kept before that change under an address
     *  with capitals is found again under the lowercase one. */
    private suspend fun book(): ProgressBook = store.read().let { b ->
        ProgressBook(
            queue = b.queue.map { it.copy(server = lowerHost(it.server)) },
            last = b.last.map { it.copy(server = lowerHost(it.server)) },
            watched = b.watched.map { it.copy(server = lowerHost(it.server)) },
        )
    }

    /** Keeps [p] as the last position played of its title. */
    suspend fun remember(p: PlayedPosition, carryPicks: Boolean = true) = edit { book ->
        val kept = if (carryPicks) p.carrying(book.last.firstOrNull { it.sameTitle(p) }) else p
        book.copy(last = book.last.filterNot { it.sameTitle(p) } + kept)
    }

    /** [p] with the picks of an earlier position of its title still to send
     *  that it doesn't say itself. */
    suspend fun carried(p: PlayedPosition): PlayedPosition = mutex.withLock {
        p.carrying(book().queue.firstOrNull { it.sameTitle(p) })
    }

    /** Forgets the last positions of the titles [keep] does not keep: only
     *  the titles on the phone need theirs. */
    suspend fun forgetLastExcept(keep: (PlayedPosition) -> Boolean) = edit { book ->
        book.copy(last = book.last.filter(keep))
    }

    /** Forgets everything kept for [accountId] on [server] - its positions
     *  and watched marks still to send, its last positions played: an
     *  account that left this phone for good. Other accounts' stay. */
    suspend fun forgetAccount(server: String, accountId: String) = edit { book ->
        fun of(s: String, a: String) = s == lowerHost(server) && a == accountId
        book.copy(
            queue = book.queue.filterNot { of(it.server, it.accountId) },
            last = book.last.filterNot { of(it.server, it.accountId) },
            watched = book.watched.filterNot { of(it.server, it.accountId) },
        )
    }

    /** Forgets the watched marks of [accountId] on [server] still to send
     *  for [itemId] and, where [episodes], for the episodes of that show. */
    suspend fun forgetWatched(server: String, accountId: String, itemId: String, episodes: Boolean) = edit { book ->
        book.copy(
            watched = book.watched.filterNot {
                it.server == lowerHost(server) && it.accountId == accountId &&
                    (it.itemId == itemId || (episodes && it.showId == itemId))
            },
        )
    }

    /** Queues [p] to be sent; it takes the place of an earlier one of the
     *  same title. True when it is the first one waiting for its account on
     *  its server: nothing was queued for them before. */
    suspend fun enqueue(p: PlayedPosition): Boolean = mutex.withLock {
        val book = book()
        val first = book.queue.none { it.server == lowerHost(p.server) && it.accountId == p.accountId } &&
            book.watched.none { it.server == lowerHost(p.server) && it.accountId == p.accountId }
        store.write(book.copy(queue = (book.queue.filterNot { it.sameTitle(p) } + p).sortedBy { it.atMs }))
        first
    }

    /** Queues a watched mark; true when it is the first thing waiting for
     *  its account on its server. */
    suspend fun enqueueWatched(m: WatchedMark): Boolean = mutex.withLock {
        val book = book()
        val first = book.queue.none { it.server == lowerHost(m.server) && it.accountId == m.accountId } &&
            book.watched.none { it.server == lowerHost(m.server) && it.accountId == m.accountId }
        store.write(book.copy(watched = book.watched.filterNot { it.sameTitle(m) } + m))
        first
    }

    /** Takes a queued position of [p]'s title off the queue: [p], newer,
     *  reached the server. Writes nothing when none was queued. */
    suspend fun supersede(p: PlayedPosition) = edit { book ->
        book.copy(queue = book.queue.filterNot { it.sameTitle(p) && it.atMs <= p.atMs })
    }

    /** The last position played on this phone of [itemId], for [accountId]
     *  on [server]; null when none was. */
    suspend fun lastPlayed(server: String, accountId: String, itemId: String): PlayedPosition? = mutex.withLock {
        book().last.firstOrNull { it.server == lowerHost(server) && it.accountId == accountId && it.itemId == itemId }
    }

    /** The positions still to send for [accountId] on [server], oldest first. */
    suspend fun pending(server: String, accountId: String): List<PlayedPosition> = mutex.withLock {
        book().queue.filter { it.server == lowerHost(server) && it.accountId == accountId }
    }

    /** The watched marks still to send for [accountId] on [server]. */
    suspend fun pendingWatched(server: String, accountId: String): List<WatchedMark> = mutex.withLock {
        book().watched.filter { it.server == lowerHost(server) && it.accountId == accountId }
    }

    /**
     * Sends [accountId]'s queued positions for [server] through [send], the
     * oldest first, then its watched marks through [sendWatched]. One sent
     * or refused for good leaves the queue; one the server cannot take now
     * stays, counted, and the ones after it go on - dropped once it has
     * failed [MAX_ATTEMPTS] times; when the server can take none
     * ([SendOutcome.Wait]) the flush stops with the rest kept, uncounted.
     * The queue is not locked while a position is on its way: the player
     * keeps saving, and a position played again meanwhile stays for the next
     * flush. Other accounts' and servers' positions stay: they go with their
     * own sign-in. One that is [held] back stays for a later flush.
     */
    suspend fun flush(
        server: String,
        accountId: String,
        held: (PlayedPosition) -> Boolean = { false },
        sendWatched: suspend (WatchedMark) -> SendOutcome = { SendOutcome.Wait },
        send: suspend (PlayedPosition) -> SendOutcome,
    ): FlushResult = flushing.withLock {
        var sent = 0
        var dropped = 0
        var stopped = false
        for (p in pending(server, accountId)) {
            if (held(p)) continue
            when (send(p)) {
                SendOutcome.Sent -> {
                    sent++
                    edit { book -> book.copy(queue = book.queue.filterNot { it == p }) }
                }
                SendOutcome.Drop -> {
                    dropped++
                    edit { book -> book.copy(queue = book.queue.filterNot { it == p }) }
                }
                SendOutcome.Retry -> {
                    val gaveUp = p.attempts + 1 >= MAX_ATTEMPTS
                    if (gaveUp) dropped++
                    edit { book ->
                        book.copy(
                            queue = if (gaveUp) {
                                book.queue.filterNot { it == p }
                            } else {
                                book.queue.map { if (it == p) it.copy(attempts = it.attempts + 1) else it }
                            },
                        )
                    }
                }
                SendOutcome.Wait -> {
                    stopped = true
                    break
                }
            }
        }
        if (!stopped) {
            for (m in pendingWatched(server, accountId)) {
                when (sendWatched(m)) {
                    SendOutcome.Sent -> {
                        sent++
                        edit { book -> book.copy(watched = book.watched.filterNot { it == m }) }
                    }
                    SendOutcome.Drop -> {
                        dropped++
                        edit { book -> book.copy(watched = book.watched.filterNot { it == m }) }
                    }
                    SendOutcome.Retry -> {
                        val gaveUp = m.attempts + 1 >= MAX_ATTEMPTS
                        if (gaveUp) dropped++
                        edit { book ->
                            book.copy(
                                watched = if (gaveUp) {
                                    book.watched.filterNot { it == m }
                                } else {
                                    book.watched.map { if (it == m) it.copy(attempts = it.attempts + 1) else it }
                                },
                            )
                        }
                    }
                    SendOutcome.Wait -> break
                }
            }
        }
        FlushResult(sent, dropped, left = pending(server, accountId).size + pendingWatched(server, accountId).size)
    }

    /** Writes the book changed by [change] - nothing when it did not
     *  change it: a save of a title streamed writes no file. */
    private suspend fun edit(change: (ProgressBook) -> ProgressBook) = mutex.withLock {
        val book = book()
        val next = change(book)
        if (next != book) store.write(next)
    }
}

/** What a failed POST of a position means for it: no answer, the server
 *  down behind its proxy (502-504; a write that waited out an account's
 *  deletion still open, 503 `account busy`, too) or a sign-in it did not
 *  accept (401) wait for the server; another server error, a timeout or too
 *  many requests (408, 429) is tried again, counted; any other refusal - the
 *  title gone, not the viewer's, not a position the server takes, an account
 *  the server deleted (401 `account_deleted`) - drops it. */
fun sendOutcomeOf(e: Throwable): SendOutcome = when {
    e !is ApiStatusException -> SendOutcome.Wait
    (e.status == 401 && !e.accountDeleted) || e.status in SERVER_DOWN -> SendOutcome.Wait
    e.status >= 500 || e.status == 408 || e.status == 429 -> SendOutcome.Retry
    else -> SendOutcome.Drop
}

/** What a proxy answers for a server behind it that is down. */
internal val SERVER_DOWN = 502..504

/**
 * Sends the player's positions and watched marks, and keeps the ones the
 * server does not get. A position goes to the server at once ([post]); one
 * that cannot - no connection, the server down - is queued ([ProgressQueue])
 * and sent later by [flush], when the server can be reached again, with its
 * age and with the account's own bearer, so a change of account meanwhile
 * sends none of it as another. A position of a title on the phone
 * ([onPhone]) is also that title's last one played here.
 */
class ProgressSync(
    private val queue: ProgressQueue,
    /** POSTs a position, with [bearer] - the account's own - where given,
     *  else as the account its coroutine is for (callsOf). */
    private val post: suspend (itemId: String, body: ProgressBody, bearer: String?) -> Unit,
    /** The account signed in now, or null. */
    private val account: suspend () -> String?,
    /** The connected server's API base. */
    private val server: () -> String,
    private val scope: CoroutineScope,
    /** POSTs a watched mark, with [bearer] where given, and - one sent from
     *  the queue - its age ([playedMsAgo]). */
    private val postWatched: suspend (itemId: String, bearer: String?, playedMsAgo: Long?) -> Unit = { _, _, _ -> },
    /** The order a watched mark takes its turn in, with the screens' marks. */
    private val order: MarkOrder = MarkOrder { null },
    /** The bearer of [accountId] while it is the account signed in now; null
     *  once another is (a flush for it then stops). */
    private val bearerOf: suspend (accountId: String) -> String? = { null },
    /** Whether [itemId] is on the phone for [accountId]: only those keep
     *  their last position here. */
    private val onPhone: (accountId: String, itemId: String) -> Boolean = { _, _ -> true },
    /** Called when the server refused a position or watched mark of
     *  [itemId] as not there (404, 410) for [accountId]. */
    private val onRefused: (accountId: String, itemId: String) -> Unit = { _, _ -> },
    /** Called when the first position waiting for the server is queued
     *  (for the account, on the server): the platform sends the queue once
     *  a connection is back, even with the app closed, and again while the
     *  server does not take it. */
    private val onQueued: () -> Unit = {},
    /** Called when the server refused a position as its play session was
     *  taken over by another device. */
    private val onMoved: (session: String) -> Unit = {},
    /** Called with whether the server answered a position. */
    private val onReach: (Boolean) -> Unit = {},
    private val now: () -> Long = { currentTimeMillis() },
) {
    /** The titles whose kept positions are held back ([hold]). */
    private val held = MutableStateFlow<List<String>>(emptyList())

    /** Until the returned function is called, no position kept of [itemId]
     *  is sent: one of this phone's from before would be read as the place
     *  of the device the title is being taken over from. */
    fun hold(itemId: String): () -> Unit {
        held.update { it + itemId }
        return { held.update { it - itemId } }
    }

    /** Saves a position of [itemId], in the app's scope: it outlives the
     *  player that played it. [openedFor]: the account the player opened
     *  for ([saveNow]); [session]: the play session it was played in. The job
     *  is done once the position was sent, or kept. */
    fun save(
        itemId: String,
        positionSec: Int,
        durationSec: Int,
        openedFor: String? = null,
        session: String? = null,
        tracks: TrackPicks? = null,
    ): Job = scope.launch { runCatching { saveNow(itemId, positionSec, durationSec, openedFor, session, tracks) } }

    /** [save], waited for: what became of the position. Given [openedFor],
     *  the account the player opened for, it goes with that account's own
     *  bearer, and nothing is saved once another account is signed in
     *  ([signedIn]); null: for the account signed in now. */
    suspend fun saveNow(
        itemId: String,
        positionSec: Int,
        durationSec: Int,
        openedFor: String? = null,
        session: String? = null,
        tracks: TrackPicks? = null,
    ): SendOutcome? {
        val accountId = account() ?: return null
        if (openedFor != null && accountId != openedFor) return null
        val bearer = openedFor?.let { ownBearer(it) ?: return null }?.value
        val p = queue.carried(PlayedPosition(server(), accountId, itemId, positionSec, durationSec, now(), session = session, tracks = tracks))
        if (onPhone(accountId, itemId)) queue.remember(p)
        val outcome = send(p, bearer = bearer, queued = false)
        when (outcome) {
            SendOutcome.Sent, SendOutcome.Drop -> queue.supersede(p)
            SendOutcome.Retry, SendOutcome.Wait -> if (queue.enqueue(p)) onQueued()
        }
        return outcome
    }

    /** Marks [itemId] watched, in the app's scope: kept and sent later when
     *  the server cannot be reached. [openedFor]: as for [save]; [showId]: an
     *  episode's show. The mark takes its turn ([MarkOrder]) here, as it is
     *  made: a token still to renew does not lose it its place. */
    fun markWatched(itemId: String, openedFor: String? = null, showId: String? = null) {
        val turn = turnOf(itemId, showId)
        // Given up however the job ends, one that never started too.
        scope.launch { runCatching { markInTurn(turn, itemId, openedFor, showId) } }
            .invokeOnCompletion { turn.release() }
    }

    suspend fun markWatchedNow(itemId: String, openedFor: String? = null, showId: String? = null): SendOutcome? {
        val turn = turnOf(itemId, showId)
        return try {
            markInTurn(turn, itemId, openedFor, showId)
        } finally {
            turn.release()
        }
    }

    private fun turnOf(itemId: String, showId: String?) = order.take(itemId, watched = true, show = showId)

    private suspend fun markInTurn(turn: MarkOrder.Turn, itemId: String, openedFor: String?, showId: String?): SendOutcome? {
        val accountId = account() ?: return null
        if (openedFor != null && accountId != openedFor) return null
        val bearer = openedFor?.let { ownBearer(it) ?: return null }?.value
        val m = WatchedMark(server(), accountId, itemId, now(), showId = showId)
        return sendWatched(m, turn, bearer = bearer, queued = false)
    }

    /** The server took an unmark of [itemId] for [accountId]: a watched mark
     *  kept from before it is not sent after it ([MarkOrder]). */
    suspend fun unmarked(accountId: String, itemId: String, episodes: Boolean) {
        queue.forgetWatched(server(), accountId, itemId, episodes)
    }

    /** Sends what is queued for the account signed in now, with its own
     *  bearer. Null when nobody is signed in, or its bearer could not be
     *  had. */
    suspend fun flush(): FlushResult? {
        val accountId = account() ?: return null
        val bearer = bearerOf(accountId) ?: return null
        return queue.flush(
            server(),
            accountId,
            held = { it.itemId in held.value },
            send = { send(it, bearer, queued = true) },
            sendWatched = { sendWatched(it, turnOf(it.itemId, it.showId), bearer, queued = true) },
        )
    }

    /**
     * A position of [itemId] another screen wrote to the server just now for
     * [accountId] - the TV this phone casts to: newer than anything the
     * phone kept of the title, so a queued position of it goes unsent, and
     * for a title on the phone it is where its download resumes here.
     */
    suspend fun keptElsewhere(accountId: String, itemId: String, positionSec: Int, durationSec: Int, tracks: TrackPicks? = null) {
        if (account() != accountId) return
        val p = PlayedPosition(server(), accountId, itemId, positionSec, durationSec, now(), tracks = tracks)
        // What was picked there is the server's to say.
        if (onPhone(accountId, itemId)) queue.remember(p, carryPicks = false)
        queue.supersede(p)
    }

    /**
     * A position of [itemId] another screen played for [accountId] just now
     * - the TV this phone cast to, as casting stopped - that did not reach
     * the server: kept as the phone's own player's are, and sent with its
     * age, with that account's own bearer, once the server can be reached
     * and the account is signed in. For a title on the phone it is where its
     * download resumes here.
     */
    suspend fun keepUnsent(
        accountId: String,
        itemId: String,
        positionSec: Int,
        durationSec: Int,
        session: String? = null,
        tracks: TrackPicks? = null,
    ) {
        val p = queue.carried(PlayedPosition(server(), accountId, itemId, positionSec, durationSec, now(), session = session, tracks = tracks))
        if (onPhone(accountId, itemId)) queue.remember(p)
        if (queue.enqueue(p)) onQueued()
    }

    /** The last position played on this phone of [itemId], in seconds. */
    suspend fun lastPlayedSec(itemId: String): Int? {
        val accountId = account() ?: return null
        return queue.lastPlayed(server(), accountId, itemId)?.positionSec
    }

    /** The picks kept with the last position played on this phone of
     *  [itemId], where it resumes there. */
    suspend fun lastPlayedPicks(itemId: String): TrackPicks? {
        val accountId = account() ?: return null
        val last = queue.lastPlayed(server(), accountId, itemId) ?: return null
        return picksAtPlace(last.tracks, last.positionSec, last.durationSec)
    }

    /** Whether positions or watched marks of the account signed in now are
     *  still to send. */
    suspend fun hasPending(): Boolean {
        val accountId = account() ?: return false
        return queue.pending(server(), accountId).isNotEmpty() || queue.pendingWatched(server(), accountId).isNotEmpty()
    }

    /** Whether positions of [itemId] are still to send: the phone's is newer
     *  than what the server has. */
    suspend fun hasUnsent(itemId: String): Boolean {
        val accountId = account() ?: return false
        return queue.pending(server(), accountId).any { it.itemId == itemId }
    }

    /** Forgets the last positions of titles no longer on the phone. */
    suspend fun forgetLastOfTitlesNotOnThePhone() {
        queue.forgetLastExcept { onPhone(it.accountId, it.itemId) }
    }

    /** The bearer a player's write goes with, for [openedFor]: its own
     *  ([bearerOf]); null - nothing is sent - once another account is signed
     *  in. Where its token could not be had while it is still the one signed
     *  in (no answer to a renewal), the client's, its too: [Bearer.value]
     *  null, and the write fares as it did before. */
    private suspend fun ownBearer(openedFor: String): Bearer? {
        val own = try {
            bearerOf(openedFor)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        return when {
            own != null -> Bearer(own)
            signedIn(openedFor) -> Bearer(null)
            else -> null
        }
    }

    /** A bearer to send with; [value] null: the client's own. */
    private class Bearer(val value: String?)

    /** Whether [accountId] is the account signed in now: a player writes -
     *  its positions, its watched mark - for the account it opened for, and
     *  nothing once another is signed in. */
    suspend fun signedIn(accountId: String?): Boolean = accountId != null && account() == accountId

    /** Forgets what is kept for [accountId] on the connected server, sent
     *  or not ([ProgressQueue.forgetAccount]): an account the server
     *  deleted. */
    suspend fun forgetAccount(accountId: String) {
        queue.forgetAccount(server(), accountId)
    }

    private suspend fun send(p: PlayedPosition, bearer: String?, queued: Boolean): SendOutcome = try {
        // A queued position goes with its age now: the server writes it only
        // over an older one (chino-api's played_ms_ago).
        val age = if (queued) (now() - p.atMs).coerceAtLeast(0L) else null
        // Without a bearer of its own given, the client's - of the account
        // that played it all the same.
        withContext(callsOf(p.accountId)) {
            post(p.itemId, ProgressBody(p.positionSec, p.durationSec, playedMsAgo = age, session = p.session, tracks = p.tracks), bearer)
        }
        onReach(true)
        SendOutcome.Sent
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        reachOf(e)
        // Its session has ended: the title is there all the same.
        val ended = (e as? ApiStatusException)?.takeIf { it.status == 410 }?.let { playAnswer<SessionEnded>(it.body) }?.takeIf { it.by != null }
        if (ended != null) {
            if (ended.moved) p.session?.let(onMoved)
        } else if (e.isNotThere()) {
            onRefused(p.accountId, p.itemId)
        }
        sendOutcomeOf(e)
    }

    private suspend fun sendWatched(m: WatchedMark, turn: MarkOrder.Turn, bearer: String?, queued: Boolean): SendOutcome = try {
        // A queued mark goes with its age, as a queued position does: the
        // server marks it watched when it was finished.
        withContext(callsOf(m.accountId)) {
            turn.run {
                // An unmark it waited for may have taken it off the queue.
                if (queued && m !in queue.pendingWatched(m.server, m.accountId)) throw Unmarked()
                try {
                    postWatched(m.itemId, bearer, if (queued) (now() - m.atMs).coerceAtLeast(0L) else null)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Kept within its turn: an unmark waiting behind it finds it.
                    val outcome = sendOutcomeOf(e)
                    if (!queued && (outcome == SendOutcome.Retry || outcome == SendOutcome.Wait)) {
                        if (queue.enqueueWatched(m)) onQueued()
                    }
                    throw e
                }
            }.getOrThrow()
        }
        onReach(true)
        SendOutcome.Sent
    } catch (e: CancellationException) {
        throw e
    } catch (e: Unmarked) {
        // Not sent: it says nothing about the server.
        SendOutcome.Drop
    } catch (e: Exception) {
        reachOf(e)
        if (e.isNotThere()) onRefused(m.accountId, m.itemId)
        sendOutcomeOf(e)
    } finally {
        // Cancelled before it could run.
        turn.release()
    }

    /** A kept mark an unmark took off the queue before its turn came. */
    private class Unmarked : Exception()

    private fun Exception.isNotThere(): Boolean = this is ApiStatusException && (status == 404 || status == 410)

    /** An answer, even a refusal, is the server reached; a proxy's word that
     *  the server behind it is down is not. A request not sent says neither. */
    private fun reachOf(e: Exception) {
        if (e is ApiStatusException && !e.answered) return
        onReach(e is ApiStatusException && e.status !in SERVER_DOWN)
    }
}

/** This position, with [earlier]'s picks for what it doesn't say: not where
 *  either is no place to resume at (barely started, finished), with which the
 *  picks are forgotten. */
private fun PlayedPosition.carrying(earlier: PlayedPosition?): PlayedPosition =
    if (positionSec <= RESUME_FLOOR_SEC) {
        this
    } else {
        copy(tracks = tracks.over(earlier?.let { picksAtPlace(it.tracks, it.positionSec, it.durationSec) }))
    }

private fun lowerHost(server: String): String = cloud.nalet.chino.mobile.data.ServerBootstrap.lowercaseHost(server)
