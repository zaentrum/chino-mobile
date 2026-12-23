package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.data.api.ChinoApi
import cloud.nalet.chino.mobile.data.api.Watchlist
import cloud.nalet.chino.mobile.data.api.callsOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Lists-aware companion to [UserFlagsRepository] for multiple named
 * watchlists. Holds the user's list overview (default first) and a per-item
 * membership cache (itemId -> set of listId the item is in). Mirrors the
 * UserFlags pattern: one fetch on first access, optimistic write-through,
 * server reconciliation on failure.
 *
 * The legacy single-flag [UserFlagsRepository.watchlist] set stays the
 * "in the DEFAULT list" signal (back-compat /me/watchlist route). The
 * "saved" signal the app surfaces — detail toggle fill + card badge — now
 * means "in AT LEAST ONE list", which callers compute by OR-ing the default
 * set with [membershipsFor].
 *
 * A write - a list made, renamed or deleted, a title put in a list or taken
 * out - is the account's signed in as it is made: it goes with that
 * account's own token, and is not sent once another account is signed in,
 * or nobody is. What is cached is one account's ([KeptPerAccount]): another
 * one signed in sees none of it, from the first moment.
 */
class WatchlistsRepository(
    private val api: ChinoApi,
    /** Application-lifetime scope so optimistic write-throughs survive the
     *  screen-model that initiated them — same backing scope as UserFlags. */
    private val scope: CoroutineScope,
    /** The account signed in now; null for nobody. */
    private val accountNow: StateFlow<String?>,
    /** [accountId]'s own token while it is the account signed in; null once
     *  it is not. */
    private val bearerOf: suspend (accountId: String) -> String?,
) {
    /** One account's lists ([listsLoaded]: the server gave them) and what
     *  is known of which title is in which. */
    private data class Lists(
        val lists: List<Watchlist> = emptyList(),
        val listsLoaded: Boolean = false,
        val memberships: Map<String, Set<String>> = emptyMap(),
    )

    private val mutex = Mutex()
    private val kept = KeptPerAccount(Lists(), accountNow)

    val lists: StateFlow<List<Watchlist>> = kept.now { it.lists }

    /** itemId -> the set of list ids the item currently belongs to (caller's
     *  lists only). Absent keys are simply "unknown / not yet fetched"; an
     *  empty set means "in no list". Seeded lazily by [warmMemberships]. */
    val memberships: StateFlow<Map<String, Set<String>>> = kept.now { it.memberships }

    /** Loads the list overview once. Idempotent. Why it didn't load, where
     *  it didn't - the lists kept as they were; null where they are in. */
    suspend fun warmLists(force: Boolean = false): Throwable? {
        mutex.withLock {
            val account = accountNow.value
            if (kept.of(account).listsLoaded && !force) return null
            return try {
                val lists = withContext(callsOf(account)) { api.listWatchlists().lists }
                kept.change(account) { it.copy(lists = lists, listsLoaded = true) }
                // An answer for an account no longer signed in is none for
                // the one that is: the next load asks for that one.
                if (accountNow.value != account) NotSignedInNow() else null
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                e
            }
        }
    }

    /** Forgets the cached lists and memberships: the account they belong to
     *  is signed out. The next [warmLists] loads them for whoever is signed
     *  in then. */
    suspend fun clear() {
        mutex.withLock { kept.clear() }
    }

    /** Re-fetches the list overview (item counts shift as items are added /
     *  removed). Best-effort. */
    fun refreshLists() {
        scope.launch { warmLists(force = true) }
    }

    /** True when [itemId]'s memberships are present in the cache. */
    fun isMembershipKnown(itemId: String): Boolean = memberships.value.containsKey(itemId)

    /** The set of list ids [itemId] is in, or null when unknown. */
    fun membershipsFor(itemId: String): Set<String>? = memberships.value[itemId]

    /** Fetches memberships for [ids] not already cached and folds them into
     *  the cache. Items the server omits map to the empty set so the "saved"
     *  badge can resolve to false without a second round-trip.
     *
     *  The fold is NON-clobbering: an optimistic [setMembership] made while
     *  the fetch was in flight (open the sheet → tap a list fast) writes the
     *  id into the cache, so at fold time only ids still ABSENT are written
     *  — the fetched (stale) set never overwrites the user's toggle. */
    suspend fun warmMemberships(ids: List<String>) {
        val account = accountNow.value
        val known = kept.of(account).memberships
        val missing = ids.filter { it !in known }
        if (missing.isEmpty()) return
        runCatching { withContext(callsOf(account)) { api.getMemberships(missing).memberships } }.onSuccess { fetched ->
            kept.change(account) { now ->
                now.copy(memberships = missing.associateWith { fetched[it]?.toSet() ?: emptySet() } + now.memberships)
            }
        }
    }

    /** Optimistically toggles [itemId]'s membership in [listId], updating both
     *  the membership cache and the list's item count, then writes through.
     *  Rolls back on failure. */
    fun setMembership(itemId: String, listId: String, present: Boolean) {
        val account = accountNow.value ?: return
        applyMembership(account, itemId, listId, present)
        scope.launch {
            runCatching {
                val bearer = bearerOf(account) ?: throw NotSignedInNow()
                if (present) api.addItemToList(listId, itemId, bearer)
                else api.removeItemFromList(listId, itemId, bearer)
            }.onFailure {
                // Undone in the cache of the account it was made for alone.
                applyMembership(account, itemId, listId, !present)
            }
        }
    }

    /** The account signed in now and its own token, for a write it makes
     *  now; [NotSignedInNow] where nobody is signed in. */
    private suspend fun writerNow(): Pair<String, String> {
        val account = accountNow.value ?: throw NotSignedInNow()
        return account to (bearerOf(account) ?: throw NotSignedInNow())
    }

    private fun applyMembership(account: String, itemId: String, listId: String, present: Boolean) = kept.change(account) { now ->
        val current = now.memberships[itemId] ?: emptySet()
        if (listId in current == present) return@change now
        now.copy(
            memberships = now.memberships + (itemId to if (present) current + listId else current - listId),
            // Keep the per-list item count in sync so the lists overview
            // chips don't go stale until the next refresh.
            lists = now.lists.map { list ->
                if (list.id == listId) list.copy(itemCount = (list.itemCount + if (present) 1 else -1).coerceAtLeast(0)) else list
            },
        )
    }

    /** Creates a list, prepends-or-appends it into the cached overview
     *  (default stays first), and returns it. Throws on a server rejection
     *  (duplicate / too many / empty) so the dialog can surface the error. */
    suspend fun create(name: String): Watchlist {
        val (account, bearer) = writerNow()
        val created = api.createWatchlist(name, bearer)
        // Insert after the default list (which sorts first), matching the
        // server's "default first, then createdAt asc" order. Under the lock:
        // not between a load's question and its answer.
        mutex.withLock {
            kept.change(account) { now ->
                now.copy(lists = (now.lists + created).sortedWith(compareByDescending<Watchlist> { it.isDefault }.thenBy { it.createdAt ?: "" }))
            }
        }
        return created
    }

    /** Renames a list and updates the cached overview. Throws on rejection. */
    suspend fun rename(listId: String, name: String): Watchlist {
        val (account, bearer) = writerNow()
        val updated = api.renameWatchlist(listId, name, bearer)
        kept.change(account) { now -> now.copy(lists = now.lists.map { if (it.id == listId) updated else it }) }
        return updated
    }

    /** Deletes a list (cascades its items) and drops it from the cache +
     *  prunes its id from every cached membership set. Throws on rejection
     *  (e.g. deleting the default list -> 409). */
    suspend fun delete(listId: String) {
        val (account, bearer) = writerNow()
        api.deleteWatchlist(listId, bearer)
        kept.change(account) { now ->
            now.copy(lists = now.lists.filterNot { it.id == listId }, memberships = now.memberships.mapValues { (_, set) -> set - listId })
        }
    }
}
