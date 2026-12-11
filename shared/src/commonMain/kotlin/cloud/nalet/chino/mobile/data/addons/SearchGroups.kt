package cloud.nalet.chino.mobile.data.addons

import kotlin.math.floor

/*
 * An addon's group in search (docs/chino, addons in the apps, 19.5.1): a
 * group of its own for each contribution to `search.group`, two at the most,
 * after the library's own results - under the titles and cast & crew, and
 * where the library found nothing under its "No results", before an addon's
 * buttons of the slot `search.empty`.
 *
 * The group is asked with the words of the library's search, from the second
 * character on, a quarter of a second after the last key ([WordsPause]), and
 * it never holds the library's results back: it shows when it is answered. It
 * is left out, with its heading, where it holds nothing, where it failed, and
 * where it isn't answered within 3 seconds ([askContent]). A screen reader
 * hears it after the library's search is done: its heading and how many it
 * holds, once for the words.
 *
 * As chino-web's lib/searchGroups.ts has it, apart from the screen so
 * commonTest runs it on a clock of its own.
 */

/** A group is asked from the second character of the words on. */
const val GROUP_FROM_CHARACTERS = 2

/** How long after the last key a group is asked (19.5.1). */
const val GROUP_AFTER_KEY_MS = 250L

/** The words a group is handed are 200 characters at the most (19.3.2). */
const val SEARCH_WORDS_LIMIT = 200

/**
 * The words a group is asked with: the words of the library's search, without
 * the spaces around them, the first 200 characters of them; null where they
 * hold fewer than two characters, and nothing is asked. Characters are
 * counted as people count them ([codePoints]), as the web counts them.
 */
fun groupWords(query: String): String? {
    val chars = codePoints(trimText(query))
    if (chars.size < GROUP_FROM_CHARACTERS) return null
    return chars.take(SEARCH_WORDS_LIMIT).joinToString("")
}

/** The groups search shows: the contributions to `search.group`, in the
 *  order of the list, two at the most. */
fun searchGroupsOf(list: List<Contribution>): List<Contribution> =
    inSlot(list, Slot.SearchGroup).take(SLOT_LIMITS.getValue(Slot.SearchGroup))

/** What a screen reader hears of a group, after the library's search (19.13):
 *  "requests · not in the library, 3 results". */
fun groupSaid(c: Contribution, count: Int): String =
    "${c.addonTitle}$HEADING_DOT${c.title}, $count ${if (count == 1) "result" else "results"}"

/** " · ": between an addon's name and its contribution's title. */
const val HEADING_DOT = " · "

/**
 * What a screen reader hears of the groups once the library's search is
 * done: each group that shows, in the order they stand; "" while the
 * library's search is still under way, and where none shows.
 */
fun groupsSaid(groups: List<Pair<Contribution, Int>>, libraryDone: Boolean): String {
    if (!libraryDone) return ""
    return groups.filter { it.second > 0 }.joinToString(". ") { groupSaid(it.first, it.second) }
}

/** A group's own key: the contribution and the words it is asked with.
 *  Other words are another group, with a count of its own. */
fun groupKey(c: Contribution, words: String): String = "${c.addon}/${c.key} $words"

/**
 * What a screen reader hears of the groups [groups] for [words], with the
 * counts the groups gave, by [groupKey]: only a count of these words' own,
 * so a count given for other words is never said for these; "" until the
 * library's search is done for the words ([done]).
 */
fun saidFor(groups: List<Contribution>, words: String?, counts: Map<String, Int>, done: Boolean): String {
    if (words == null) return ""
    return groupsSaid(groups.map { it to (counts[groupKey(it, words)] ?: 0) }, done)
}

/**
 * The words the library's search is done for, as search keeps it: the
 * words once the library's search for them is done, kept while it searches
 * again for the same words - "try again" - so the groups aren't said once
 * more; none when the words change, until it is done for the new ones.
 * [before] is what it was.
 */
fun libraryDoneFor(before: String?, words: String?, libraryDone: Boolean): String? {
    if (words == null) return null
    if (libraryDone) return words
    return if (before == words) before else null
}

/**
 * The words the groups are asked with, as the person types: new words drop
 * the groups of the words before at once - an answer for other words never
 * shows - and are handed over a quarter of a second after the last key,
 * from the second character on. The same words again keep what shows.
 */
class WordsPause(private val show: (String?) -> Unit, private val timers: Timers) {
    private var shown: String? = null
    private var timer: Any? = null

    private fun set(words: String?) {
        if (words == shown) return
        shown = words
        show(words)
    }

    /** The search's words are now [query]. */
    fun typed(query: String) {
        stop()
        val next = groupWords(query)
        if (next == shown) return
        set(null)
        if (next == null) return
        timer = timers.after(GROUP_AFTER_KEY_MS) {
            timer = null
            set(next)
        }
    }

    /** Search went: no words are handed over after it. */
    fun stop() {
        timer?.let { timers.cancel(it) }
        timer = null
    }
}

// ─── the cards' width ────────────────────────────────────────────────────────

/** The narrowest poster of the library's results in search, in dp: the
 *  phone's grid of them (SearchResultsSection) is laid out with it. */
const val SEARCH_POSTER_MIN_DP = 168

/** The room between two posters of the library's results, in dp. */
const val SEARCH_POSTER_GAP_DP = 16

/**
 * The width of the library's posters in search, in dp, as the phone's grid
 * lays them out in [width] dp: as many of at least 168 dp as fit, 16 dp
 * apart - two to a line on a phone held upright, four or five held sideways.
 * A group's cards are as wide (19.5.1).
 */
fun searchPosterWidth(width: Float): Float {
    if (!(width > 0f)) return 0f
    val gap = SEARCH_POSTER_GAP_DP.toFloat()
    val n = maxOf(1, floor((width + gap) / (SEARCH_POSTER_MIN_DP + gap)).toInt())
    return (width - gap * (n - 1)) / n
}
