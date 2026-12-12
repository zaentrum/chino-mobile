package cloud.nalet.chino.mobile.ui.search

import cloud.nalet.chino.mobile.ui.components.CardStatusMarks
import androidx.compose.ui.graphics.RectangleShape

import cloud.nalet.chino.mobile.ui.theme.ChinoBg
import cloud.nalet.chino.mobile.ui.theme.ChinoOnFill
import cloud.nalet.chino.mobile.ui.theme.ChinoBg2
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder2
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoDim
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoFg2
import cloud.nalet.chino.mobile.ui.theme.ChinoGreen
import cloud.nalet.chino.mobile.ui.theme.ChinoHeading
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import cloud.nalet.chino.mobile.ui.theme.ChinoRed
import cloud.nalet.chino.mobile.ui.theme.ChinoSurface
import cloud.nalet.chino.mobile.ui.theme.ChinoSurfaceHi
import cloud.nalet.chino.mobile.ui.theme.PosterImage

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.api.Person
import cloud.nalet.chino.mobile.data.api.artworkUrl
import cloud.nalet.chino.mobile.data.api.LoadFailure
import cloud.nalet.chino.mobile.data.api.loadFailure
import cloud.nalet.chino.mobile.data.api.loadDetails
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.data.addons.SEARCH_POSTER_GAP_DP
import cloud.nalet.chino.mobile.data.addons.SEARCH_POSTER_MIN_DP
import cloud.nalet.chino.mobile.data.slots.SLOT_SEARCH_EMPTY
import cloud.nalet.chino.mobile.ui.addons.SaidPolitely
import cloud.nalet.chino.mobile.ui.addons.AddonSearchGroup
import cloud.nalet.chino.mobile.ui.addons.rememberSearchGroups
import cloud.nalet.chino.mobile.ui.person.PersonAvatar
import cloud.nalet.chino.mobile.ui.person.titleCount
import cloud.nalet.chino.mobile.ui.slots.ExtensionSlot
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.Lucide
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Inline search results — rendered inside the main shell when the user
 * has typed something in the TopBar search field. Mirrors chino-web's
 * SearchPage layout exactly:
 *   - Big header: `${N} results for "${query}"`
 *   - Responsive grid of poster cards (same look as Movies / Shows)
 *
 * One call searches the catalogue ([searchCatalogue]): GET /v1/search?q=…
 * for films and series ([SEARCH_TYPES]), which the server ranks together,
 * best first. The grid renders that order as-is — no client-side re-ranking,
 * no grouping by type. A server older than the search (404) is searched as
 * before: the films, then the series, of /v1/items?q=…. Queries are debounced
 * 250 ms so typing doesn't fire a request per keystroke.
 *
 * A "Cast & crew" people section — the people of the same answer, ranked
 * apart (GET /v1/people?q=… on an older server) — renders under the title
 * grid, and at the top where only people match ([searchGroupOrder]): name +
 * "· N titles" + their portrait (initials without one). Tapping a person
 * opens the Person / Filmography surface.
 *
 * After the library's own results stand the groups of the server's addons
 * (docs/chino, addons in the apps, 19.5.1; [rememberSearchGroups]): asked
 * with the same words, and shown when they are answered, never holding the
 * library's back. A search that finds no titles and no people then shows
 * what addons contribute to the `search.empty` slot, the query carried as
 * {q} ([ExtensionSlot]).
 */
@Composable
fun SearchResultsSection(
    container: AppContainer,
    query: String,
    onItemSelected: (String) -> Unit,
    onPersonSelected: (Person) -> Unit = {},
) {
    val state = remember { MutableStateFlow<SearchState>(SearchState.Idle) }
    val ui by state.asStateFlow().collectAsState()
    val peopleState = remember { MutableStateFlow<List<Person>>(emptyList()) }
    val people by peopleState.asStateFlow().collectAsState()
    val streamToken by container.streamTokenManager.current.collectAsState()

    // "try again" asks once more for the same words.
    var attempt by remember { mutableStateOf(0) }
    // The words the library's search answered for last.
    var searchedFor by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(query, attempt) {
        if (query.isBlank()) {
            state.value = SearchState.Idle
            peopleState.value = emptyList()
            return@LaunchedEffect
        }
        delay(250)
        state.value = SearchState.Loading
        searchedFor = null
        // Titles and people in one answer, the titles in the server's order.
        // People stay a best-effort sidebar: none when they could not be had,
        // and never a reason to blank the titles.
        val found = searchCatalogue(container.chinoApi, query)
        peopleState.value = found.people
        state.value = found.titles.fold(
            onSuccess = { SearchState.Ready(it) },
            onFailure = { SearchState.Error(it.loadFailure(singleThing = false), it.loadDetails()) },
        )
        searchedFor = query
    }

    // The groups of the server's addons for the same words; a screen reader
    // hears them once the library's search is done for the words.
    val libraryDone = (ui is SearchState.Ready || ui is SearchState.Error) && searchedFor == query
    val addonGroups = rememberSearchGroups(query, libraryDone)

    val baseUrl = container.config.apiBaseUrl.trimEnd('/')
    val token = streamToken ?: ""
    // Where cast & crew stands: under the titles, at the top where only
    // people match, nowhere while nobody does (searchGroupOrder).
    val castAndCrewAt = searchGroupOrder(titlesFound = (ui as? SearchState.Ready)?.items?.size, peopleFound = people.size)
        .indexOf(SearchGroup.CastAndCrew)

    Box(modifier = Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            // The posters' width is the one a group's cards take (searchPosterWidth).
            columns = GridCells.Adaptive(minSize = SEARCH_POSTER_MIN_DP.dp),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(SEARCH_POSTER_GAP_DP.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            // Cast & crew — the matching people, across the grid's width.
            val castAndCrew = {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    PeopleSection(
                        people = people,
                        portraitUrl = { person ->
                            if (person.hasProfile) artworkUrl(baseUrl, person.profileUrl, token) else null
                        },
                        onPersonClick = onPersonSelected,
                    )
                }
            }
            if (castAndCrewAt == 0) castAndCrew()

            item(span = { GridItemSpan(maxLineSpan) }) {
                val count = (ui as? SearchState.Ready)?.items?.size ?: 0
                // SearchPage.tsx's headline: `h1.text-2xl font-semibold`.
                Text(
                    text = when (ui) {
                        SearchState.Idle -> "Search the chino catalogue…"
                        SearchState.Loading -> "Searching for \"$query\"…"
                        is SearchState.Ready -> when (count) {
                            0 -> "No results for \"$query\""
                            1 -> "1 result for \"$query\""
                            else -> "$count results for \"$query\""
                        }
                        is SearchState.Error -> "Results for \"$query\""
                    },
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = ChinoHeading,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }

            when (val s = ui) {
                SearchState.Idle -> {}
                SearchState.Loading -> item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator(color = ChinoCloudBlue) }
                }
                // The design system's "couldn't load": what, why - the reason
                // only - and "try again"; the status under details. A refused
                // sign-in is the sign-in, no access its own heading.
                is SearchState.Error -> item(span = { GridItemSpan(maxLineSpan) }) {
                    cloud.nalet.chino.mobile.ui.components.ListCouldntLoad(
                        title = "couldn't load the results",
                        failure = s.failure,
                        details = s.details,
                        onTryAgain = { attempt += 1 },
                        modifier = Modifier.padding(vertical = 32.dp),
                    )
                }
                is SearchState.Ready -> {
                    // As the server ranked them, best first: films and series together.
                    items(s.items, key = { it.id }) { item ->
                        SearchCard(
                            item = item,
                            baseUrl = baseUrl,
                            streamToken = token,
                            onClick = { onItemSelected(item.id) },
                        )
                    }
                }
            }
            if (castAndCrewAt > 0) castAndCrew()

            // The groups of the server's addons, after the library's own
            // results and before an addon's buttons: each that shows, across
            // the grid's width.
            addonGroups.groups.forEach { group ->
                item(key = "addon-group ${group.key}", span = { GridItemSpan(maxLineSpan) }) {
                    AddonSearchGroup(group)
                }
            }

            // No titles and no people: what addons offer for a search that
            // found nothing — nothing on a server without them. Not after a
            // failed search: a catalogue that could not be asked is not one
            // without the title.
            val found = ui as? SearchState.Ready
            if (found != null && found.items.isEmpty() && people.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ExtensionSlot(slot = SLOT_SEARCH_EMPTY, vars = mapOf("q" to query))
                }
            }
        }
        // Said after the library's results, as the groups are answered.
        SaidPolitely(addonGroups.said)
    }
}

private sealed interface SearchState {
    data object Idle : SearchState
    data object Loading : SearchState
    data class Ready(val items: List<Item>) : SearchState
    data class Error(val failure: LoadFailure, val details: String? = null) : SearchState
}

/** "Cast & crew" — matching people, rendered under the title grid, or at the
 *  top where only people match. Each row is the person's portrait (initials
 *  without one) + name + "· N titles", tappable to the Person surface. Server
 *  order is rendered as-is. */
@Composable
private fun PeopleSection(
    people: List<Person>,
    portraitUrl: (Person) -> String?,
    onPersonClick: (Person) -> Unit,
) {
    Column(
        modifier = Modifier.padding(bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // An h2 on the web: the heading face.
        Text(
            text = "Cast & crew",
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            style = ChinoHeading,
        )
        people.forEach { person ->
            PersonRow(person = person, portraitUrl = portraitUrl(person), onClick = { onPersonClick(person) })
        }
    }
}

@Composable
private fun PersonRow(person: Person, portraitUrl: String?, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RectangleShape)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PersonAvatar(name = person.name, portraitUrl = portraitUrl, width = 40.dp)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = person.name,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "· ${titleCount(person.credits)}",
                color = ChinoMuted,
                fontSize = 12.sp,
            )
        }
    }
}

/** A library title's card in search; internal for the test that holds an
 *  addon's cards as high as it (19.C20). */
@Composable
internal fun SearchCard(
    item: Item,
    baseUrl: String,
    streamToken: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .clip(RectangleShape)
            .background(ChinoSurface)
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f),
        ) {
            PosterImage(
                model = "$baseUrl/v1/items/${item.id}/poster?stream=$streamToken",
                title = item.title,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .background(ChinoBg2),
            )
            // Its status marks: in the Watchlist, watched.
            CardStatusMarks(itemId = item.id, watched = item.watchedAt != null)
        }
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // MediaCard's h3 on the web: the heading face.
            Text(
                text = item.title,
                color = ChinoFg2,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = ChinoHeading,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item.year?.let {
                    Text(it.toString(), color = ChinoMuted, fontSize = 12.sp)
                }
                item.rating?.let { r ->
                    if (item.year != null) {
                        Text("•", color = ChinoMuted, fontSize = 12.sp)
                    }
                    Text(
                        text = ((r * 10).toInt() / 10.0).toString(),
                        color = ChinoCloudBlue,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}
