package cloud.nalet.chino.mobile.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.roundToLong

/*
 * How many times a title was watched, and when (change 6.C27, specification
 * chino, title actions). chino-api works out the numbers and the days, in the
 * viewer's time zone; the app only writes them. The total of every account
 * (change 6.C29) comes with them.
 */

/** A movie's or an episode's viewings, the days (YYYY-MM-DD) newest first; a
 *  show's full run-throughs and the day each was completed. */
@Serializable
data class Viewings(val count: Int = 0, val days: List<String> = emptyList())

/** GET /v1/me/items/{id}/viewings: the title's own [count] and [days], and for
 *  a show the viewings of its [episodes], by episode id. [allAccounts] is how
 *  often every account watched the title, a show's episodes' viewings divided
 *  by their number, and [episodesAllAccounts] the same of each episode any
 *  account watched; absent with no viewing, and from an older server. */
@Serializable
data class TitleViewings(
    val count: Int = 0,
    val days: List<String> = emptyList(),
    val episodes: Map<String, Viewings> = emptyMap(),
    @SerialName("all_accounts") val allAccounts: Double? = null,
    @SerialName("episodes_all_accounts") val episodesAllAccounts: Map<String, Int> = emptyMap(),
)

/** "watched once", "watched 3 times"; [runThroughs], a show's: "watched
 *  through once". Null with nothing watched: nothing is said. */
fun watchedWords(count: Int, runThroughs: Boolean = false): String? {
    if (count <= 0) return null
    val watched = if (runThroughs) "watched through" else "watched"
    return if (count == 1) "$watched once" else "$watched $count times"
}

/** "all accounts: 1 time", "all accounts: 5 times"; [show], a show's number,
 *  always to one decimal: "all accounts: 1.0 times". Null where the server
 *  sent none; 0 is a number it sends. */
fun allAccountsWords(count: Double?, show: Boolean = false): String? {
    if (count == null) return null
    if (show) {
        val tenths = (count * 10).roundToLong()
        return "all accounts: ${tenths / 10}.${tenths % 10} times"
    }
    val times = count.roundToLong()
    return if (times == 1L) "all accounts: 1 time" else "all accounts: $times times"
}

private val SHORT_MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

/** A day of a viewing as the specification writes it, "5 nov 2026"; null for
 *  what is no full day. */
fun viewingDay(iso: String): String? {
    val date = parseCatalogDate(iso) ?: return null
    val month = date.month ?: return null
    val day = date.day ?: return null
    return "$day ${SHORT_MONTHS[month - 1]} ${date.year}"
}
