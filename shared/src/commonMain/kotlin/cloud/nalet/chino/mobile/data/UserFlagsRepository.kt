package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.data.api.ChinoApi
import cloud.nalet.chino.mobile.data.api.callsOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * In-memory cache of the user's watchlist + likes sets shared across the
 * whole app. Mirrors chino-androidtv's UserFlagsRepository + chino-web's
 * hooks/useUserFlags pattern: one fetch per kind on first access,
 * optimistic toggle, after a refused write what the server last had
 * ([OutWrites]). A toggle is the account's signed in as it is pressed: its
 * write goes with that account's own token, never another's. One that goes
 * at once is not sent once another account is signed in, or nobody is; one
 * waiting behind an earlier write of the same flag still goes for its
 * account, until that account leaves the phone ([sendPress]). What is cached is one account's ([KeptPerAccount]): another one signed
 * in sees none of it, from the first moment.
 */
class UserFlagsRepository(
    private val api: ChinoApi,
    /** Application-lifetime scope so optimistic write-throughs survive the
     *  ViewModel that initiated them — backing scope is wired in
     *  AppContainer (Dispatchers.Default + SupervisorJob). */
    private val scope: CoroutineScope,
    /** The account signed in now; null for nobody. */
    private val accountNow: StateFlow<String?>,
    /** [accountId]'s own token while it is the account signed in; null once
     *  it is not. */
    private val bearerOf: suspend (accountId: String) -> String?,
) {
    /** One of the two sets; [loaded]: the server gave it; [out]: the
     *  titles with writes not answered yet; [taken]: a mark for each title
     *  the server took a write for, new for every one. */
    private data class Flag(
        val ids: Set<String> = emptySet(),
        val loaded: Boolean = false,
        val out: Map<String, OutWrites> = emptyMap(),
        val taken: Map<String, Any> = emptyMap(),
    ) {
        fun put(id: String, on: Boolean) = copy(ids = if (on) ids + id else ids - id)

        /** As the server has it, but for the titles with a write still out:
         *  those keep showing their press. One the server took a write for
         *  since the read was asked ([asked]: [taken] as it was then) is left:
         *  the read may not have it. */
        fun read(items: Set<String>, asked: Map<String, Any>): Flag {
            val since = taken.keys.filter { taken[it] !== asked[it] }.toSet()
            val kept = out.keys + since
            return copy(
                ids = items - kept + ids.filter { it in kept },
                loaded = true,
                out = out.read { id -> (id in items).takeUnless { id in since } },
            )
        }

        /** As [read], of the one title [id]: the server has it, or not. */
        fun readOne(id: String, on: Boolean) =
            if (id in out) copy(out = out.read { key -> on.takeIf { key == id } }) else put(id, on)

        fun answered(id: String, entry: Any, present: Boolean, took: Boolean): Flag {
            val now = if (took) copy(taken = taken + (id to Any())) else this
            val left = out[id]?.answered(entry, present, took) ?: return now
            return if (left.count > 0) now.copy(out = out + (id to left)) else now.put(id, left.server).copy(out = out - id)
        }
    }

    /** One account's flags. */
    private data class Flags(val watchlist: Flag = Flag(), val likes: Flag = Flag())

    private val mutex = Mutex()
    private val kept = KeptPerAccount(Flags(), accountNow)
    /** By account and title. */
    private val watchlistTurns = InTurn<Pair<String, String>>()
    private val likeTurns = InTurn<Pair<String, String>>()

    val watchlist: StateFlow<Set<String>> = kept.now { it.watchlist.ids }
    val likes: StateFlow<Set<String>> = kept.now { it.likes.ids }

    /** Idempotent — call from screens that need the flags. Returns when
     *  cache is warm. An answer for an account no longer signed in is never
     *  shown for the one that is: the next [warm] asks for that one. */
    suspend fun warm() {
        mutex.withLock {
            val account = accountNow.value
            withContext(callsOf(account)) {
                if (!kept.of(account).watchlist.loaded) {
                    val asked = kept.of(account).watchlist.taken
                    runCatching { api.getWatchlist().items }.onSuccess { items ->
                        kept.change(account) { it.copy(watchlist = it.watchlist.read(items.toSet(), asked)) }
                    }
                }
                if (!kept.of(account).likes.loaded) {
                    val asked = kept.of(account).likes.taken
                    runCatching { api.getLikes().items }.onSuccess { items ->
                        kept.change(account) { it.copy(likes = it.likes.read(items.toSet(), asked)) }
                    }
                }
            }
        }
    }

    /** Forgets the cached watchlist and likes: the account they belong to is
     *  signed out. The next [warm] loads them for whoever is signed in then. */
    suspend fun clear() {
        mutex.withLock { kept.clear() }
    }

    /** Told of every press of the watchlist flag, and whether it showed the
     *  title before ([had]); what it gives is told whether the server took
     *  it ([WatchlistsRepository]: that flag is the default list). */
    internal var watchlistPressed: ((account: String, itemId: String, had: Boolean, present: Boolean) -> (took: Boolean) -> Unit)? = null

    fun setWatchlist(itemId: String, present: Boolean) =
        press(itemId, present, watchlistTurns, { it.watchlist }, { copy(watchlist = it) }, watchlistPressed) { bearer ->
            if (present) api.addToWatchlist(itemId, bearer) else api.removeFromWatchlist(itemId, bearer)
        }

    /** What to hand to [watchlistRead] with an answer asked for now. */
    internal fun watchlistTaken(account: String?): Map<String, Any> = kept.of(account).watchlist.taken

    /** Whether the server has given the watchlist. */
    internal fun watchlistLoaded(account: String?): Boolean = kept.of(account).watchlist.loaded

    /** The titles' lists were read, and whether each is in the default list
     *  ([has]): that is the watchlist. One the server took a write for since
     *  the read was asked ([asked]) is left: the read may not have it. */
    internal fun watchlistRead(account: String?, has: Map<String, Boolean>, asked: Map<String, Any>) =
        kept.change(account) { now ->
            now.copy(watchlist = has.entries.fold(now.watchlist) { flag, (id, on) ->
                if (flag.taken[id] !== asked[id]) flag else flag.readOne(id, on)
            })
        }

    fun setLike(itemId: String, present: Boolean) =
        press(itemId, present, likeTurns, { it.likes }, { copy(likes = it) }) { bearer ->
            if (present) api.addLike(itemId, bearer) else api.removeLike(itemId, bearer)
        }

    private fun press(
        itemId: String,
        present: Boolean,
        turns: InTurn<Pair<String, String>>,
        flag: (Flags) -> Flag,
        with: Flags.(Flag) -> Flags,
        pressed: ((account: String, itemId: String, had: Boolean, present: Boolean) -> (took: Boolean) -> Unit)? = null,
        send: suspend (bearer: String?) -> Unit,
    ) {
        val account = accountNow.value ?: return
        // In the cache of the account it was pressed for alone.
        fun change(to: (Flag) -> Flag) = kept.change(account) { it.with(to(flag(it))) }
        val fresh = Any()
        var entry = fresh
        var answered: (took: Boolean) -> Unit = {}
        val write = turns.queue(scope, account to itemId) { waits ->
            val took = runCatching { sendPress(account, waits, bearerOf, send) }.isSuccess
            change { it.answered(itemId, entry, present, took) }
            answered(took)
        }
        var had = false
        change {
            had = itemId in it.ids
            val out = it.out.pressed(itemId, had, fresh)
            entry = out.getValue(itemId).entry
            it.put(itemId, present).copy(out = out)
        }
        if (pressed != null) answered = pressed(account, itemId, had, present)
        write.start()
    }
}

/** A write made for an account that is no longer the one signed in, by the
 *  time it would go: not sent. */
class NotSignedInNow : Exception("That account is no longer the one signed in.")
