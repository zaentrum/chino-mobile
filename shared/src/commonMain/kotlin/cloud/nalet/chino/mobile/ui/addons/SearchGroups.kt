package cloud.nalet.chino.mobile.ui.addons

import cloud.nalet.chino.mobile.ui.components.CardPlace
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.addons.ContentPlace
import cloud.nalet.chino.mobile.data.addons.Contribution
import cloud.nalet.chino.mobile.data.addons.Place
import cloud.nalet.chino.mobile.data.addons.SEARCH_POSTER_GAP_DP
import cloud.nalet.chino.mobile.data.addons.ScopeTimers
import cloud.nalet.chino.mobile.data.addons.Shown
import cloud.nalet.chino.mobile.data.addons.WordsPause
import cloud.nalet.chino.mobile.data.addons.cardsShown
import cloud.nalet.chino.mobile.data.addons.groupKey
import cloud.nalet.chino.mobile.data.addons.groupWords
import cloud.nalet.chino.mobile.data.addons.libraryDoneFor
import cloud.nalet.chino.mobile.data.addons.saidFor
import cloud.nalet.chino.mobile.data.addons.searchGroupsOf
import cloud.nalet.chino.mobile.data.addons.searchPosterWidth

/*
 * An addon's group in search on a phone (docs/chino, addons in the apps,
 * 19.5.1): after the library's own results, a group for each contribution to
 * `search.group`, two at the most, headed by the addon's name and the
 * group's title - one line of up to 20 cards at the width of the library's
 * posters, scrolling sideways. A group shows when it is answered and holds
 * something; one that waits, holds nothing, failed or wasn't answered
 * within 3 seconds is left out with its heading.
 *
 * Its read is held by search, not by the grid's row it is drawn in: the
 * grid lets a row go when it scrolls out of sight, and the group keeps its
 * answer.
 */

/** A group in search as it stands now: its contribution, its read, and
 *  what it shows. */
class SearchGroupNow(val contribution: Contribution, val key: String, val reads: ContentPlace, val shown: Shown)

/** The groups of the search for some words, and what a screen reader hears
 *  of them. */
class SearchGroupsNow(val groups: List<SearchGroupNow>, val said: String)

/**
 * The groups of the server's addons for the search's [query]: asked with its
 * words a quarter of a second after the last key, from the second character
 * on ([WordsPause]); none for other words, at once. [libraryDone] says the
 * library's search is done for [query]: from then on a screen reader hears
 * the groups that show - after the library's results, once for the words.
 */
@Composable
fun rememberSearchGroups(query: String, libraryDone: Boolean): SearchGroupsNow {
    val container = LocalAppContainer.current
    val view by container.contributions.view.collectAsState()
    val groups = remember(view.contributions) { searchGroupsOf(view.contributions) }

    var words by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val pause = remember { WordsPause({ words = it }, ScopeTimers(scope)) }
    LaunchedEffect(query) { pause.typed(query) }
    DisposableEffect(pause) { onDispose { pause.stop() } }

    val asked = words
    val now = if (asked == null) {
        emptyList()
    } else {
        groups.map { c ->
            val k = groupKey(c, asked)
            key(k) {
                val reads = rememberContentPlace(c, Place.Group, mapOf("words" to asked), timers = LocalPageTimers.current)
                val shown by reads.shown.collectAsState()
                SearchGroupNow(c, k, reads, shown)
            }
        }
    }

    // The words the library's search is done for, kept while it searches
    // again for them ("try again"), so the groups aren't said once more.
    var doneFor by remember { mutableStateOf<String?>(null) }
    val nowDoneFor = libraryDoneFor(doneFor, asked, libraryDone && groupWords(query) == asked)
    SideEffect { if (doneFor != nowDoneFor) doneFor = nowDoneFor }
    val counts = now.associate { it.key to cardsShown(it.shown) }
    val said = saidFor(groups, asked, counts, nowDoneFor != null && nowDoneFor == asked)
    return SearchGroupsNow(now.filter { it.shown is Shown.Drawn }, said)
}

/** A group drawn, its cards as wide as the library's posters in the width
 *  it is given; 32 dp under what stands above it. A card opens a library
 *  title's page, or the addon's page for one thing where the list names it. */
@Composable
fun AddonSearchGroup(group: SearchGroupNow, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier = modifier.padding(top = 16.dp)) {
        AddonShown(
            contribution = group.contribution,
            shown = group.shown,
            onRetry = group.reads::retry,
            cardWidth = searchPosterWidth(maxWidth.value).dp,
            cardGap = SEARCH_POSTER_GAP_DP.dp,
            headingSize = 18,
            opens = rememberAddonOpens(group.contribution.addon),
            // The words of search's titles above it.
            place = CardPlace.Search,
        )
    }
}

/** What a screen reader hears, politely, when [said] changes - the web's
 *  role="status": never drawn, as the headings say it. On iOS it is posted
 *  to VoiceOver as well ([announcePolitely]). */
@Composable
fun SaidPolitely(said: String, modifier: Modifier = Modifier) {
    LaunchedEffect(said) { announcePolitely(said) }
    Box(
        modifier = modifier.size(1.dp).semantics {
            liveRegion = LiveRegionMode.Polite
            if (said.isNotEmpty()) contentDescription = said
        },
    )
}
