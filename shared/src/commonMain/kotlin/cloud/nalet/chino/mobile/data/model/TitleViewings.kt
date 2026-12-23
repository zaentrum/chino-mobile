package cloud.nalet.chino.mobile.data.model

import kotlinx.serialization.Serializable

/*
 * How many times a title was watched, and when (change 6.C27, specification
 * chino, title actions). chino-api works out the numbers and the days, in the
 * viewer's time zone; the app only writes them.
 */

/** A movie's or an episode's viewings, the days (YYYY-MM-DD) newest first; a
 *  show's full run-throughs and the day each was completed. */
@Serializable
data class Viewings(val count: Int = 0, val days: List<String> = emptyList())

/** GET /v1/me/items/{id}/viewings: the title's own [count] and [days], and for
 *  a show the viewings of its [episodes], by episode id. */
@Serializable
data class TitleViewings(
    val count: Int = 0,
    val days: List<String> = emptyList(),
    val episodes: Map<String, Viewings> = emptyMap(),
)

/** "watched once", "watched 3 times"; [runThroughs], a show's: "watched
 *  through once". Null with nothing watched: nothing is said. */
fun watchedWords(count: Int, runThroughs: Boolean = false): String? {
    if (count <= 0) return null
    val watched = if (runThroughs) "watched through" else "watched"
    return if (count == 1) "$watched once" else "$watched $count times"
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
