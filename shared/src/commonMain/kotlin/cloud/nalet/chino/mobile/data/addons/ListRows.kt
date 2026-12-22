package cloud.nalet.chino.mobile.data.addons

/*
 * Which row of a list is which across a read (19.8): what keeps an open menu
 * and a screen reader's place with their row, and what says which row's status
 * changed. A list's rows have no id of their own, so, as chino-web's
 * followRows:
 *
 * - A row is the same row after a read when where it leads and the set of its
 *   actions' values are the same; a row with neither is known by its title.
 * - Rows the same in that are told apart by their titles, where each of those
 *   there before finds its own; where one of them left, no menu of theirs
 *   stays open.
 * - A row not matched so is the one of its title, where that title stands once
 *   in both reads. Any other row is a new one.
 */

/** What a row is known by: where it leads and its actions' values, or with
 *  neither its title. */
private data class RowIdentity(val open: ContentOpen?, val values: Set<String>, val title: String)

private fun identityOf(item: ListItem): RowIdentity {
    val values = item.actions.map { actionValues(it) }.filter { it.isNotEmpty() }.toSet()
    return RowIdentity(item.open, values, if (item.open == null && values.isEmpty()) item.title else "")
}

/** A list's rows followed from the read before: for each row now, the place
 *  before of the row it is, null for a new one ([from]); and the places before
 *  of rows alike of which one left, whose menus close ([parted]). */
class FollowedRows(val from: List<Int?>, val parted: Set<Int>)

fun followRows(before: List<ListItem>, after: List<ListItem>): FollowedRows {
    val was = before.map(::identityOf)
    val now = after.map(::identityOf)
    val from = MutableList<Int?>(after.size) { null }
    val parted = mutableSetOf<Int>()
    for ((identity, olds) in was.indices.groupBy { was[it] }) {
        val news = now.indices.filter { now[it] == identity }
        if (olds.size == 1 && news.size == 1) {
            from[news.single()] = olds.single()
            continue
        }
        // Rows alike: each to one of its own title, if every one finds its own.
        val waiting = news.groupBy { after[it].title }.mapValues { it.value.toMutableList() }
        val pairs = olds.map { old -> old to waiting[before[old].title]?.removeFirstOrNull() }
        if (pairs.all { it.second != null }) {
            pairs.forEach { (old, new) -> from[new!!] = old }
        } else if (olds.size > 1) {
            parted += olds
        }
    }
    // The rest by a title that stands once in both reads.
    val taken = from.filterNotNull().toSet()
    val titled = after.indices.groupBy { after[it].title }
    for ((title, olds) in before.indices.groupBy { before[it].title }) {
        val old = olds.singleOrNull() ?: continue
        val new = titled[title]?.singleOrNull() ?: continue
        if (old !in taken && from[new] == null) from[new] = old
    }
    return FollowedRows(from, parted)
}

/** For each row of [after], the place in [before] of the row it is; null for a
 *  row that is new. */
fun matchRows(before: List<ListItem>, after: List<ListItem>): List<Int?> = followRows(before, after).from

/**
 * A key for each row of a list, kept from read to read ([followRows]): a row
 * that is one from before has its key, a new one a key never used. Used from
 * one thread.
 */
class RowKeys {
    private var rows: List<ListItem> = emptyList()
    private var keys: List<Int> = emptyList()
    private var closes: List<Int> = emptyList()
    private var next = 0

    /** The keys of [items], the list as it is now. */
    fun of(items: List<ListItem>): List<Int> {
        val followed = followRows(rows, items)
        closes = followed.from.map { old -> if (old == null) 0 else closes[old] + if (old in followed.parted) 1 else 0 }
        keys = followed.from.map { old -> if (old == null) next++ else keys[old] }
        rows = items
        return keys
    }

    /** Whether the row of [key] is still in the list. */
    fun has(key: Int): Boolean = key in keys

    /** Whether the row of [key] is in the list and has [action] now. */
    fun offers(key: Int, action: ContentAction): Boolean =
        rows.getOrNull(keys.indexOf(key))?.actions?.any { actionId(it) == actionId(action) } == true

    /** How many reads the open menu of the row of [key] had to close at: it
     *  closes when this grows. */
    fun closes(key: Int): Int = closes[keys.indexOf(key)]

    /** The list isn't drawn any more: none of its rows is there. */
    fun clear() {
        rows = emptyList()
        keys = emptyList()
        closes = emptyList()
    }
}
