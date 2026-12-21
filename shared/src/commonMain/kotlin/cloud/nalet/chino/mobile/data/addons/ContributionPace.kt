package cloud.nalet.chino.mobile.data.addons

/*
 * Reading a page again while something is on its way (19.8, 19.C21), as
 * chino-web does (src/lib/contributionProgress.ts): every 5 seconds while a
 * progress is active, every 30 while all of them wait, and no more once none
 * is on its way. [ContentPlace] keeps the pace and the reads.
 */

/** How often a page reads again while one of its progresses moves, and while
 *  all of them wait. */
const val READ_AGAIN_MOVING_MS = 5_000L
const val READ_AGAIN_WAITING_MS = 30_000L

/** What a page reads again for: its progresses, each with its row's or the
 *  page's title and status, and a key that stays with it from read to read. */
data class ProgressThing(val key: String, val title: String, val status: String, val progress: Progress?)

/**
 * Each row of a list, as a key of its own that stays with it while rows
 * before it come and go: where it leads, else its title and its actions'
 * values; one the same as an earlier row's is told apart by its count.
 */
fun rowKeys(items: List<ListItem>): List<String> {
    val seen = mutableMapOf<String, Int>()
    return items.map { item ->
        val base = item.open?.let { "open $it" } ?: "row ${item.title} ${item.actions.joinToString(" ") { actionId(it) }}"
        val n = (seen[base] ?: 0) + 1
        seen[base] = n
        if (n == 1) base else "$base #$n"
    }
}

/** The rows of a list, or the page for one thing, of [content]; none for any
 *  other template, or no content. */
fun thingsOf(content: ContributionContent?): List<ProgressThing> = when (content) {
    is ContributionContent.ListOf -> rowKeys(content.items).zip(content.items) { key, item ->
        ProgressThing(key, item.title, item.status?.text.orEmpty(), item.progress)
    }
    is ContributionContent.OneThing -> content.detail.let {
        listOf(ProgressThing("page", it.title, it.status?.text.orEmpty(), it.progress))
    }
    else -> emptyList()
}

/**
 * When a page that shows these reads again: in 5 seconds where one is on its
 * way, in 30 where every one that hasn't failed waits, and never (null) where
 * none shows or every one failed - nothing would change by itself.
 */
fun readAgainIn(things: List<ProgressThing>): Long? {
    val states = things.mapNotNull { it.progress?.state }
    return when {
        ProgressState.Active in states -> READ_AGAIN_MOVING_MS
        ProgressState.Waiting in states -> READ_AGAIN_WAITING_MS
        else -> null
    }
}
