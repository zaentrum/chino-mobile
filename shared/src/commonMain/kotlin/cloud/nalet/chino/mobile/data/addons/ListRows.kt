package cloud.nalet.chino.mobile.data.addons

/*
 * Which row of a list is which across a read (19.8): what keeps an open menu
 * and a screen reader's place with their row, and what says which row's status
 * changed. A list's rows have no id of their own, so:
 *
 * - A row is the same row after a read when where it leads and the set of its
 *   actions' values are the same; a row with neither is known by its title.
 * - Rows the same in that are paired by their titles only while every one of
 *   them that was there is still there; once one left, none of them is a row
 *   from before.
 * - A row that no row of the other read is the same as is the one that leads
 *   to the same place, or nowhere, under the same title, where each read has
 *   one row of that title.
 */

/** What a row is known by: where it leads and its actions' values, or with
 *  neither its title. */
private data class RowIdentity(val open: ContentOpen?, val values: Set<String>, val title: String)

private fun identityOf(item: ListItem): RowIdentity {
    val values = item.actions.map { actionValues(it) }.filter { it.isNotEmpty() }.toSet()
    return RowIdentity(item.open, values, if (item.open == null && values.isEmpty()) item.title else "")
}

/** For each row of [after], the place in [before] of the row it is; null for a
 *  row that is new. */
fun matchRows(before: List<ListItem>, after: List<ListItem>): List<Int?> {
    val was = before.map(::identityOf)
    val now = after.map(::identityOf)
    val found = MutableList<Int?>(after.size) { null }
    for ((identity, olds) in was.indices.groupBy { was[it] }) {
        val news = now.indices.filter { now[it] == identity }
        if (olds.size == 1 && news.size == 1) {
            found[news.single()] = olds.single()
            continue
        }
        // Rows alike: each to one of its own title, and only if none left.
        val waiting = news.groupBy { after[it].title }.mapValues { it.value.toMutableList() }
        val pairs = olds.map { old -> old to waiting[before[old].title]?.removeFirstOrNull() }
        if (pairs.all { it.second != null }) pairs.forEach { (old, new) -> found[new!!] = old }
    }
    // Known by something else now - its buttons changed: by its title.
    val known = was.toSet()
    val still = now.toSet()
    val titled = after.groupingBy { it.title }.eachCount()
    for (new in after.indices) {
        val title = after[new].title
        if (now[new] in known || titled[title] != 1) continue
        val old = before.indices.singleOrNull { before[it].title == title } ?: continue
        if (was[old] !in still && before[old].open == after[new].open) found[new] = old
    }
    return found
}

/**
 * A key for each row of a list, kept from read to read ([matchRows]): a row
 * that is one from before has its key, a new one a key never used. Used from
 * one thread.
 */
class RowKeys {
    private var rows: List<ListItem> = emptyList()
    private var keys: List<Int> = emptyList()
    private var next = 0

    /** The keys of [items], the list as it is now. */
    fun of(items: List<ListItem>): List<Int> {
        keys = matchRows(rows, items).map { old -> if (old == null) next++ else keys[old] }
        rows = items
        return keys
    }

    /** Whether the row of [key] is still in the list. */
    fun has(key: Int): Boolean = key in keys

    /** The list isn't drawn any more: none of its rows is there. */
    fun clear() {
        rows = emptyList()
        keys = emptyList()
    }
}
