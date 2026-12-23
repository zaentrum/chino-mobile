package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.data.api.ChinoApi
import cloud.nalet.chino.mobile.data.api.callsOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * In-memory cache of the user's watchlist + likes sets shared across the
 * whole app. Mirrors chino-androidtv's UserFlagsRepository + chino-web's
 * hooks/useUserFlags pattern: one fetch per kind on first access,
 * optimistic toggle, server reconciliation on failure. A toggle is the
 * account's signed in as it is pressed: its write goes with that account's
 * own token, and is not sent once another account is signed in, or nobody
 * is. What is cached is one account's ([KeptPerAccount]): another one signed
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
    /** One account's flags; [watchlistLoaded], [likesLoaded]: the server
     *  gave them. */
    private data class Flags(
        val watchlist: Set<String> = emptySet(),
        val watchlistLoaded: Boolean = false,
        val likes: Set<String> = emptySet(),
        val likesLoaded: Boolean = false,
    )

    private val mutex = Mutex()
    private val kept = KeptPerAccount(Flags(), accountNow)

    val watchlist: StateFlow<Set<String>> = kept.now { it.watchlist }
    val likes: StateFlow<Set<String>> = kept.now { it.likes }

    /** Idempotent — call from screens that need the flags. Returns when
     *  cache is warm. An answer for an account no longer signed in is never
     *  shown for the one that is: the next [warm] asks for that one. */
    suspend fun warm() {
        mutex.withLock {
            val account = accountNow.value
            withContext(callsOf(account)) {
                if (!kept.of(account).watchlistLoaded) {
                    runCatching { api.getWatchlist().items }.onSuccess { items ->
                        kept.change(account) { it.copy(watchlist = items.toSet(), watchlistLoaded = true) }
                    }
                }
                if (!kept.of(account).likesLoaded) {
                    runCatching { api.getLikes().items }.onSuccess { items ->
                        kept.change(account) { it.copy(likes = items.toSet(), likesLoaded = true) }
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

    fun setWatchlist(itemId: String, present: Boolean) {
        val account = accountNow.value ?: return
        fun put(on: Boolean) = kept.change(account) { it.copy(watchlist = if (on) it.watchlist + itemId else it.watchlist - itemId) }
        put(present)
        scope.launch {
            runCatching {
                val bearer = bearerOf(account) ?: throw NotSignedInNow()
                if (present) api.addToWatchlist(itemId, bearer) else api.removeFromWatchlist(itemId, bearer)
            }.onFailure {
                // Undone in the cache of the account it was pressed for alone.
                put(!present)
            }
        }
    }

    fun setLike(itemId: String, present: Boolean) {
        val account = accountNow.value ?: return
        fun put(on: Boolean) = kept.change(account) { it.copy(likes = if (on) it.likes + itemId else it.likes - itemId) }
        put(present)
        scope.launch {
            runCatching {
                val bearer = bearerOf(account) ?: throw NotSignedInNow()
                if (present) api.addLike(itemId, bearer) else api.removeLike(itemId, bearer)
            }.onFailure { put(!present) }
        }
    }
}

/** A write made for an account that is no longer the one signed in, by the
 *  time it would go: not sent. */
class NotSignedInNow : Exception("That account is no longer the one signed in.")
