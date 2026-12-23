package cloud.nalet.chino.mobile.ui.profile

import cloud.nalet.chino.mobile.data.api.LoadFailure
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.data.model.ViewingsPage
import cloud.nalet.chino.mobile.data.notices.formatInstant

/**
 * The logic of the watch history page (16.C29, section 16.5.1): the choice
 * above it - all, movies, shows - the months chino-api counts under that
 * choice (`GET /v1/me/viewings/months`), their years, which of them are open,
 * and each month's viewings, read in pages once it is open
 * (`GET /v1/me/viewings`). A month and a day are the viewer's, in the zone
 * the app sends with each request.
 */
enum class HistoryKind(val param: String, val label: String) {
    All("all", "all"),
    Movies("movies", "movies"),
    Shows("shows", "shows"),
}

/** How the history is listed (16.C32): each viewing by its date, as the page
 *  opens, or each title once by how often it was watched. */
enum class HistoryView(val label: String) {
    ByDate("by date"),
    MostWatched("most watched"),
}

/** The period "most watched" counts in, in the viewer's zone. */
enum class HistoryPeriod(val param: String, val label: String) {
    ThisYear("this_year", "this year"),
    LastYear("last_year", "last year"),
    AllTime("all_time", "all time"),
}

/** The titles of "most watched" asked for at a time (chino-api takes 1 to 200). */
internal const val RANKED_PAGE = 60

/**
 * "most watched" for one period and choice, as far as it is read: [items] in
 * chino-api's order, [count] its titles across all pages (null until the
 * first page is in), [read] where the next page starts, [failure] why the last
 * page asked for didn't come.
 */
data class RankedHistory(
    val items: List<Item> = emptyList(),
    val count: Int? = null,
    val read: Int = 0,
    val complete: Boolean = false,
    val failure: LoadFailure? = null,
) {
    /** This list with the answer to a request at [read]. A title the ranking
     *  moved onto a later page is listed once. */
    fun withPage(page: ViewingsPage): RankedHistory {
        val next = read + page.items.size
        return RankedHistory(
            items = (items + page.items).distinctBy { it.id },
            count = page.count,
            read = next,
            complete = page.items.isEmpty() || next >= page.count,
        )
    }
}

/** The viewings asked for at a time (chino-api takes 1 to 200). */
internal const val HISTORY_PAGE = 50

/**
 * A month of the history: its heading and count, from the month list, and
 * its viewings as far as they are read. [items] is null until the first page
 * is in; [complete] once the last one is; [failed] when the read of a page
 * failed and waits for "try again" on this month.
 */
data class HistoryMonth(
    val month: String,
    val count: Int,
    val items: List<Item>? = null,
    val complete: Boolean = false,
    val failed: Boolean = false,
) {
    /** The viewings read so far: where the next page starts. */
    val read: Int get() = items?.size ?: 0

    /** This month with [page], the answer to a request for [HISTORY_PAGE]
     *  viewings at [read]: the last page is one that is short or that brings
     *  the month to its count. */
    fun withPage(page: List<Item>, pageSize: Int = HISTORY_PAGE): HistoryMonth {
        val all = items.orEmpty() + page
        return copy(items = all, complete = page.size < pageSize || all.size >= count, failed = false)
    }
}

/** [page] added to [month]'s viewings. */
fun List<HistoryMonth>.withPage(month: String, page: List<Item>): List<HistoryMonth> =
    map { if (it.month == month) it.withPage(page) else it }

fun List<HistoryMonth>.withFailed(month: String): List<HistoryMonth> =
    map { if (it.month == month) it.copy(failed = true) else it }

/** "try again" on a failed month: it is up for loading again, and only it. */
fun List<HistoryMonth>.withRetry(month: String): List<HistoryMonth> =
    map { if (it.month == month) it.copy(failed = false) else it }

/** A year of the history: its months, newest first; its total is theirs added. */
data class HistoryYear(val year: Int, val months: List<HistoryMonth>) {
    val total: Int get() = months.sumOf { it.count }
}

/** "2026 (142)": the year and the number of viewings in it. */
fun yearHeading(year: HistoryYear): String = "${year.year} (${year.total})"

/** A month's heading: its name and year, and its count: "November 2026 (12)". */
fun monthHeading(name: String, count: Int): String = "$name ($count)"

/** The months grouped by their year, newest year first. */
fun List<HistoryMonth>.byYear(): List<HistoryYear> =
    mapNotNull { m -> parseMonth(m.month)?.let { (y, _) -> y to m } }
        .groupBy({ it.first }, { it.second })
        .map { (y, ms) -> HistoryYear(y, ms.sortedByDescending { it.month }) }
        .sortedByDescending { it.year }

/** "2026-11" as its year and month. */
internal fun parseMonth(month: String): Pair<Int, Int>? {
    val parts = month.split('-')
    if (parts.size != 2) return null
    val y = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull() ?: return null
    return if (m in 1..12) y to m else null
}

/** Which years and which months are open; the rest are collapsed. */
data class HistoryOpen(val years: Set<Int> = emptySet(), val months: Set<String> = emptySet()) {
    fun isYearOpen(year: Int) = year in years
    fun isMonthOpen(month: String) = month in months

    fun toggleYear(year: Int) = copy(years = years.toggled(year))
    fun toggleMonth(month: String) = copy(months = months.toggled(month))

    private fun <T> Set<T>.toggled(x: T) = if (x in this) this - x else this + x
}

/** How the page opens: the current month of the current year; with nothing in
 *  it, the newest year and its newest month. Everything else is collapsed. */
fun defaultOpen(months: List<HistoryMonth>, thisMonth: String): HistoryOpen {
    val pick = months.firstOrNull { it.month == thisMonth }?.month
        ?: months.filter { parseMonth(it.month) != null }.maxOfOrNull { it.month }
        ?: return HistoryOpen()
    val (y, _) = parseMonth(pick) ?: return HistoryOpen()
    return HistoryOpen(years = setOf(y), months = setOf(pick))
}

/** The month of [epochMillis] in a zone that is [offsetMillis] ahead of UTC at
 *  that instant: "2026-11". */
fun monthOf(epochMillis: Long, offsetMillis: Long): String =
    formatInstant(epochMillis + offsetMillis).substring(0, 7)

/** The day of the month of a `watched_at` that chino-api wrote in the viewer's
 *  zone ("2026-11-07T23:30:00+01:00" is the 7th): the date as written, never
 *  moved to UTC. */
fun watchedDay(rfc3339: String?): Int? {
    if (rfc3339 == null || rfc3339.length < 10) return null
    return rfc3339.substring(8, 10).toIntOrNull()?.takeIf { it in 1..31 }
}
