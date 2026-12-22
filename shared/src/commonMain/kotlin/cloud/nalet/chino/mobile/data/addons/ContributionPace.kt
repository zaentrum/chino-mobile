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
 *  page's title and status. */
data class ProgressThing(val title: String, val status: String, val progress: Progress?)

/** The rows of a list, or the page for one thing, of [content]; none for any
 *  other template, or no content. */
fun thingsOf(content: ContributionContent?): List<ProgressThing> = when (content) {
    is ContributionContent.ListOf -> content.items.map { ProgressThing(it.title, it.status?.text.orEmpty(), it.progress) }
    is ContributionContent.OneThing -> content.detail.let {
        listOf(ProgressThing(it.title, it.status?.text.orEmpty(), it.progress))
    }
    else -> emptyList()
}

/** What a screen reader is told of a page read again, and the how-many-th
 *  time it is told something, so that the same words are heard again. */
data class Told(val said: String, val at: Int)

/**
 * What a screen reader is told of one row, or of the page, that was [before]
 * and is [now]: where its status changed, or its progress ended - gone, or
 * failed - its title and its status, "Sintel, being prepared". A progress
 * that failed without a status is told with its value. Null for nothing, as
 * for a number that moved.
 */
fun toldOf(before: ProgressThing, now: ProgressThing, numbers: NumberForm): String? {
    val ended = before.progress != null && before.progress.state != ProgressState.Failed &&
        (now.progress == null || now.progress.state == ProgressState.Failed)
    if (before.status == now.status && !ended) return null
    val failed = now.progress?.takeIf { it.state == ProgressState.Failed }
    val what = now.status.ifEmpty { failed?.let { spokenValue(it, numbers) }.orEmpty() }
    return when {
        what.isEmpty() -> null
        now.title.isEmpty() -> what
        else -> "${now.title}, $what"
    }
}

/**
 * What a screen reader is told once a page read again, [before] to [after]:
 * [toldOf] each row that is one from before ([matchRows]), or of the page,
 * once. Nothing of a row that came or left.
 */
fun toldOnRead(before: ContributionContent, after: ContributionContent, numbers: NumberForm): List<String> {
    val same: List<Int?> = when {
        before is ContributionContent.ListOf && after is ContributionContent.ListOf -> matchRows(before.items, after.items)
        before is ContributionContent.OneThing && after is ContributionContent.OneThing -> listOf(0)
        else -> emptyList()
    }
    val was = thingsOf(before)
    val now = thingsOf(after)
    return same.mapIndexedNotNull { i, old -> old?.let { toldOf(was[it], now[i], numbers) } }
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
