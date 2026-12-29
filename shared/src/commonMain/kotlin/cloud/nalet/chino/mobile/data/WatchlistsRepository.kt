package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.data.api.ChinoApi
import cloud.nalet.chino.mobile.data.api.Watchlist
import cloud.nalet.chino.mobile.data.api.callsOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Lists-aware companion to [UserFlagsRepository] for multiple named
 * watchlists. Holds the user's list overview (default first) and a per-item
 * membership cache (itemId -> set of listId the item is in). Mirrors the
 * UserFlags pattern: one fetch on first access, optimistic write-through,
 * after a refused write what the server last had ([OutWrites]).
 *
 * The legacy single-flag [UserFlagsRepository.watchlist] set stays the
 * "in the DEFAULT list" signal (back-compat /me/watchlist route): it is the
 * one [memberships] shows, and writes to the default list and reads of it go
 * into it. The "saved" signal the app surfaces — detail toggle fill + card
 * badge — now means "in AT LEAST ONE list", which callers compute by OR-ing
 * the default set with [membershipsFor].
 *
 * A write - a list made, renamed or deleted, a title put in a list or taken
 * out - is the account's signed in as it is made: it goes with that
 * account's own token, never another's. One that goes at once is not sent
 * once another account is signed in, or nobody is. A title put in a list or
 * taken out that waits behind an earlier write of the same title and list
 * still goes for its account, until that account leaves the phone
 * ([sendPress]). What is cached is one account's ([KeptPerAccount]): another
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
    /** The watchlist flag, which is the default list: that list's writes
     *  are its writes. */
    private val flags: UserFlagsRepository? = null,
) {
    /** One account's lists ([listsLoaded]: the server gave them) and what
     *  is known of which title is in which. */
    private data class Lists(
        val lists: List<Watchlist> = emptyList(),
        val listsLoaded: Boolean = false,
        val memberships: Map<String, Set<String>> = emptyMap(),
        /** The titles in [memberships], or pressed on, whose lists were not
         *  read yet: each with the lists the server took a press for, each
         *  with a mark new for every press taken. What else it has them in
         *  is still to be read. */
        val unread: Map<String, Map<String, Any>> = emptyMap(),
        /** The title and list pairs with writes not answered yet. */
        val out: Map<Pair<String, String>, OutWrites> = emptyMap(),
        /** Those of [out] whose counts were read from the server since. */
        val recounted: Set<Pair<String, String>> = emptySet(),
        /** Titles' lists read while it was not known which list is the
         *  default one, for the watchlist flag once it is. */
        val unplaced: List<Unplaced> = emptyList(),
    )

    /** One such read: the lists of each title, with what
     *  [UserFlagsRepository.watchlistRead] takes and whether the watchlist
     *  was in by then. */
    private class Unplaced(val has: Map<String, Set<String>>, val asked: Map<String, Any>, val loaded: Boolean)

    private val mutex = Mutex()
    private val kept = KeptPerAccount(Lists(), accountNow)
    private val turns = InTurn<Pair<String, Pair<String, String>>>()

    val lists: StateFlow<List<Watchlist>> = kept.now { it.lists }

    /** itemId -> the set of list ids the item currently belongs to (caller's
     *  lists only). Absent keys are simply "unknown / not yet fetched"; an
     *  empty set means "in no list". Seeded lazily by [warmMemberships]. A
     *  title pressed on before that shows the presses alone until then. */
    val memberships: StateFlow<Map<String, Set<String>>> = kept.now { it }.let { now ->
        val watchlist = flags?.watchlist ?: return@let kept.now { it.memberships }
        ValueNow({ shown(now.value, watchlist.value) }, combine(now, watchlist, ::shown))
    }

    init {
        flags?.watchlistPressed = ::watchlistPressed
    }

    private fun Lists.defaultId(): String? = lists.firstOrNull { it.isDefault }?.id

    /** The memberships, the default list's as the [watchlist] has it. */
    private fun shown(now: Lists, watchlist: Set<String>): Map<String, Set<String>> {
        val main = now.defaultId() ?: return now.memberships
        return now.memberships.mapValues { (item, lists) -> if (item in watchlist) lists + main else lists - main }
    }

    /** Loads the list overview once. Idempotent. Why it didn't load, where
     *  it didn't - the lists kept as they were; null where they are in. */
    suspend fun warmLists(force: Boolean = false): Throwable? {
        mutex.withLock {
            val account = accountNow.value
            if (kept.of(account).listsLoaded && !force) return null
            return try {
                val lists = withContext(callsOf(account)) { api.listWatchlists().lists }
                place(account, lists.firstOrNull { it.isDefault }?.id)
                kept.change(account) { it.copy(lists = lists, listsLoaded = true, recounted = it.out.keys) }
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

    /** The reads that waited to know the default list, [main], go into the
     *  watchlist flag. A watchlist read that came in after one stands. */
    private fun place(account: String?, main: String?) {
        val flags = flags ?: return
        if (main == null) return
        kept.of(account).unplaced.forEach { read ->
            if (!read.loaded && flags.watchlistLoaded(account)) return@forEach
            flags.watchlistRead(account, read.has.mapValues { main in it.value }, read.asked)
        }
        kept.change(account) { it.copy(unplaced = emptyList()) }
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

    /** Fetches memberships for [ids] not already read and folds them into
     *  the cache. Items the server omits map to the empty set so the "saved"
     *  badge can resolve to false without a second round-trip.
     *
     *  The fold is NON-clobbering: what a [setMembership] said of a list
     *  before the answer came (open the sheet → tap a list fast) - a write
     *  still out, or one the server took since this was asked - stands over
     *  the fetched (stale) set. Every other list is as fetched. */
    suspend fun warmMemberships(ids: List<String>) {
        val account = accountNow.value
        val known = kept.of(account)
        val missing = ids.filter { it !in known.memberships || it in known.unread }
        if (missing.isEmpty()) return
        val asked = flags?.watchlistTaken(account).orEmpty()
        runCatching { withContext(callsOf(account)) { api.getMemberships(missing).memberships } }.onSuccess { fetched ->
            // Which list is the default one: after a load of them under way.
            mutex.withLock {}
            if (flags != null) {
                val has = missing.associateWith { fetched[it]?.toSet() ?: emptySet() }
                val main = kept.of(account).defaultId()
                if (main != null) {
                    flags.watchlistRead(account, has.mapValues { main in it.value }, asked)
                } else {
                    val read = Unplaced(has, asked, flags.watchlistLoaded(account))
                    kept.change(account) { it.copy(unplaced = it.unplaced + read) }
                }
            }
            kept.change(account) { now ->
                val read = missing.associateWith { fetched[it]?.toSet() ?: emptySet() }
                val folded = read.mapValues { (item, lists) ->
                    val shown = now.memberships[item]
                    // Read by another call meanwhile.
                    if (shown != null && item !in now.unread) return@mapValues shown
                    val pressed = now.takenSince(known, item) + now.out.keys.filter { it.first == item }.map { it.second }
                    lists - pressed + shown.orEmpty().intersect(pressed)
                }
                now.copy(
                    memberships = now.memberships + folded,
                    unread = now.unread - read.keys,
                    out = now.out.read { (item, list) ->
                        read[item]?.contains(list).takeUnless { list in now.takenSince(known, item) }
                    },
                )
            }
        }
    }

    /** The lists of the unread [itemId] the server took a press for since
     *  [asked]: a read asked then may not have them yet. */
    private fun Lists.takenSince(asked: Lists, itemId: String): Set<String> =
        unread[itemId].orEmpty().filter { (list, mark) -> asked.unread[itemId]?.get(list) !== mark }.keys

    /** Optimistically toggles [itemId]'s membership in [listId], updating both
     *  the membership cache and the list's item count, then writes through.
     *  Where refused, back to what the server last had. */
    fun setMembership(itemId: String, listId: String, present: Boolean) {
        val account = accountNow.value ?: return
        // The default list is the watchlist: written as that flag is, once.
        if (flags != null && kept.of(account).defaultId() == listId) return flags.setWatchlist(itemId, present)
        val pair = itemId to listId
        val fresh = Any()
        var entry = fresh
        val send: suspend (Boolean) -> Unit = { waits ->
            val took = runCatching {
                sendPress(account, waits, bearerOf) { bearer ->
                    if (present) api.addItemToList(listId, itemId, bearer)
                    else api.removeItemFromList(listId, itemId, bearer)
                }
            }.isSuccess
            answered(account, pair, entry, present, took)
        }
        val write = turns.queue(scope, account to pair, send)
        kept.change(account) { now ->
            val next = now.pressing(pair, present, fresh)
            entry = next.out.getValue(pair).entry
            next
        }
        write.start()
    }

    /** With one more press on [pair] shown, and counted in [Lists.out]. */
    private fun Lists.pressing(pair: Pair<String, String>, present: Boolean, entry: Any): Lists {
        val (itemId, listId) = pair
        val out = out.pressed(pair, listId in memberships[itemId].orEmpty(), entry)
        val unread = if (itemId in memberships) unread else mapOf(itemId to emptyMap<String, Any>()) + unread
        return copy(out = out, unread = unread).with(itemId, listId, present)
    }

    /** A press of the watchlist flag, by any control, is one of the default
     *  list: its memberships and count follow it, and its answer. */
    private fun watchlistPressed(account: String, itemId: String, had: Boolean, present: Boolean): (Boolean) -> Unit {
        val main = kept.of(account).defaultId() ?: return {}
        val pair = itemId to main
        val fresh = Any()
        var entry = fresh
        kept.change(account) { now ->
            // What the flag showed, where a read of it has not come here: the
            // count has it already.
            val known = if (itemId in now.memberships) now else now.copy(unread = mapOf(itemId to emptyMap<String, Any>()) + now.unread)
            val next = known.with(itemId, main, had, count = false).pressing(pair, present, fresh)
            entry = next.out.getValue(pair).entry
            next
        }
        return { took -> answered(account, pair, entry, present, took) }
    }

    /** A write of [pair] was answered, in the cache of the account it was
     *  made for alone. */
    private fun answered(account: String, pair: Pair<String, String>, entry: Any, present: Boolean, took: Boolean) {
        var recount = false
        kept.change(account) { now ->
            recount = false
            val left = now.out[pair]?.answered(entry, present, took) ?: return@change now
            val before = now.unread[pair.first]
            val unread = if (took && before != null) now.unread + (pair.first to before + (pair.second to Any())) else now.unread
            if (left.count > 0) return@change now.copy(out = now.out + (pair to left), unread = unread)
            recount = pair in now.recounted
            val done = now.copy(out = now.out - pair, recounted = now.recounted - pair, unread = unread)
            // Memberships not known show nothing to put right.
            // A count read since the press stands: it is not taken back here.
            if (pair.first in done.memberships || pair.first in unread) done.with(pair.first, pair.second, left.server, count = !recount) else done
        }
        // A count read while the writes were out is not to be reckoned with
        // here: asked again.
        if (recount && accountNow.value == account) refreshLists()
    }

    /** The account signed in now and its own token, for a write it makes
     *  now; [NotSignedInNow] where nobody is signed in. */
    private suspend fun writerNow(): Pair<String, String> {
        val account = accountNow.value ?: throw NotSignedInNow()
        return account to (bearerOf(account) ?: throw NotSignedInNow())
    }

    private fun Lists.with(itemId: String, listId: String, present: Boolean, count: Boolean = true): Lists {
        val current = memberships[itemId] ?: emptySet()
        if (listId in current == present) return this
        val next = if (present) current + listId else current - listId
        return copy(
            // Not read yet and in none of the lists pressed: not known.
            memberships = if (next.isEmpty() && itemId in unread) memberships - itemId else memberships + (itemId to next),
            // Keep the per-list item count in sync so the lists overview
            // chips don't go stale until the next refresh.
            lists = if (!count) lists else lists.map { list ->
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
            now.copy(
                lists = now.lists.filterNot { it.id == listId },
                memberships = now.memberships.mapValues { (_, set) -> set - listId },
                unread = now.unread.mapValues { (_, taken) -> taken - listId },
                // A write still out for it has nothing left to show.
                out = now.out.filterKeys { it.second != listId },
            )
        }
    }
}
