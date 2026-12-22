package cloud.nalet.chino.mobile.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.pullToRefreshIndicator
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import cloud.nalet.chino.mobile.data.auth.RenewalPauses
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.api.ContinueWatchingItem
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.ui.components.CouldntLoad
import cloud.nalet.chino.mobile.ui.auth.AccountPickerScreen
import cloud.nalet.chino.mobile.ui.auth.AuthScreen
import cloud.nalet.chino.mobile.ui.components.EpisodeBadge
import cloud.nalet.chino.mobile.ui.components.HeroBanner
import cloud.nalet.chino.mobile.ui.components.MediaCard
import cloud.nalet.chino.mobile.ui.components.MediaRow
import cloud.nalet.chino.mobile.ui.components.SystemBackHandler
import cloud.nalet.chino.mobile.ui.downloads.signInAgain
import cloud.nalet.chino.mobile.ui.onboarding.AddServerScreen
import cloud.nalet.chino.mobile.ui.theme.ChinoHeading
import cloud.nalet.chino.mobile.ui.trailer.TrailerChoice
import cloud.nalet.chino.mobile.ui.downloads.InformationBanner
import cloud.nalet.chino.mobile.ui.downloads.unreachableBanner
import cloud.nalet.chino.mobile.data.downloads.Reach
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoSurfaceHi
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.launch

/**
 * Home tab content. Mirrors chino-web's HomeSection.tsx layout: hero banner
 * up top with a slow rotation, then Continue Watching, Next Up, Recently
 * Added (movies + series interleaved by year), Top Rated. Each row scrolls
 * horizontally; the whole page scrolls vertically.
 *
 * Lives inside MainShellScreen so the NavigationBar at the bottom doesn't
 * scroll with the content.
 */
@Composable
fun HomeSection(
    container: AppContainer,
    onItemSelected: (String) -> Unit = {},
    /** Plays a title or an episode: from its start, or where the player
     *  resumes it. */
    onPlay: (itemId: String, fromStart: Boolean) -> Unit = { id, _ -> onItemSelected(id) },
    // #150: jump to a full overview section ("movies" or "series") from a
    // rail's trailing "See all" tile. Wired by MainShellScreen to the
    // bottom-nav / side-rail section switch. Mirrors chino-web's
    // HomeSection onNavigate('movies'|'series').
    onNavigateToSection: ((String) -> Unit)? = null,
    /** Plays the extra extraId of the hero title itemId: its trailer from
     *  this server. */
    onPlayTrailer: (itemId: String, extraId: String) -> Unit = { _, _ -> },
) {
    val model = remember { HomeSectionModel(container) }
    val state by model.state.collectAsState()
    val uriHandler = LocalUriHandler.current
    // The server as the app last found it - the shell's look at it every
    // SERVER_LOOK_MS, or any other request: gone, the banner over the rows
    // Home shows, without a tab change; back, Home from the server again.
    val reach by container.serverReach.state.collectAsState()
    val offline = (state as? HomeUiState.Ready)?.offline == true
    LaunchedEffect(reach, offline) {
        when {
            offline && reach == Reach.Reachable -> model.refresh()
            !offline && reach == Reach.Unreachable -> model.serverGone()
        }
    }
    // A pull-down asks the server at once ([HomeSectionModel.pullDown]).
    var pulling by remember { mutableStateOf(false) }
    val pullScope = rememberCoroutineScope()
    val onPullDown: () -> Unit = {
        if (!pulling) {
            pulling = true
            pullScope.launch {
                try {
                    model.pullDown()
                } finally {
                    pulling = false
                }
            }
        }
    }
    // "Your downloads still play" only where one does, as on the downloads.
    val banner = unreachableBanner(container, offline)
    // The rows the account switched off in settings (change 16.C28), left out
    // as soon as that changes, without a reload.
    val account by container.accountSettings.setting.collectAsState()
    // Only where the server says it keeps them (features.home_rows): else
    // home shows every row.
    val features by container.serverReach.features.collectAsState()
    val hiddenRows = if (features?.homeRows == true) account?.homeRowsHidden.orEmpty().toSet() else emptySet()
    // Another device may have changed it: read again as home opens and when
    // the app comes back to the front (section 16.4.8).
    var wentAway by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { wentAway = true }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (wentAway && container.serverReach.features.value?.homeRows == true) {
            wentAway = false
            pullScope.launch { container.accountSettings.read() }
        }
    }
    LaunchedEffect(features?.homeRows) {
        if (features?.homeRows == true) container.accountSettings.read()
    }

    when (val s = state) {
        HomeUiState.Loading -> Center { CircularProgressIndicator() }
        // The design system's "couldn't load" screen, with "try again"; a
        // sign-in the server refuses has its own ways on, below.
        is HomeUiState.Error -> if (!s.signInRefused) {
            CouldntLoad(
                title = "couldn't load the library",
                sentence = s.message,
                action = "try again",
                onAction = { model.retry() },
                details = s.details,
            )
        } else Center {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.padding(horizontal = 24.dp),
            ) {
                Text(s.message, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                // A sign-in the server refuses: the page is a dead end
                // without a way on. Sign in again signs the account out and
                // opens the sign-in screen, which asks the server for its
                // sign-in anew; Change server is the way to another one.
                // While the account casts, casting stops first, its last
                // position written - the TV never plays on under whoever
                // signs in next - and a toast says so.
                if (s.signInRefused) {
                    val nav = LocalNavigator.currentOrThrow
                    val scope = rememberCoroutineScope()
                    var leaving by remember { mutableStateOf(false) }
                    // Up to a few seconds while the TV's position is
                    // written: busy, one tap, and Back can't leave it halfway.
                    SystemBackHandler(enabled = leaving) {}
                    Button(
                        onClick = {
                            if (!leaving) {
                                leaving = true
                                scope.launch {
                                    val accounts = container.accountStore
                                    accounts.snapshotBlocking().activeAccount?.id?.let { signInAgain(container, it) }
                                    nav.replaceAll(
                                        if (accounts.snapshotBlocking().accounts.isEmpty()) AuthScreen() else AccountPickerScreen(),
                                    )
                                }
                            }
                        },
                        enabled = !leaving,
                        shape = RectangleShape,
                    ) { Text("Sign in again") }
                    TextButton(onClick = { nav.push(AddServerScreen(changeServer = true)) }, enabled = !leaving) {
                        Text("Change server")
                    }
                }
            }
        }
        is HomeUiState.Ready -> ReadyContent(
            s,
            onItemSelected,
            banner = banner,
            refreshing = pulling,
            onPullDown = onPullDown,
            onRetry = { model.retry() },
            hiddenRows = hiddenRows,
            onManageHome = { onNavigateToSection?.invoke("settings-home") },
            // The hero's first button as the title's page has it: a movie
            // resumed or played, a series' episode by its code; "start over"
            // plays it from its start. A series whose episode isn't known
            // yet finds it now, else opens its page (chino-web's
            // usePlayTitle).
            // A card's menu "play": a movie or an episode plays where the
            // player resumes it; a series its episode, else its page.
            onPlayCard = { id, series ->
                if (series) {
                    model.seriesEpisode(id) { episode -> if (episode != null) onPlay(episode, false) else onItemSelected(id) }
                } else {
                    onPlay(id, false)
                }
            },
            onPlayHero = { id, startOver ->
                val play = s.heroPlays[id]
                when {
                    play != null -> onPlay(play.playId, startOver || play.fromStart)
                    s.heroPool.firstOrNull { it.id == id }?.kind == "series" ->
                        model.seriesEpisode(id) { episode -> if (episode != null) onPlay(episode, false) else onItemSelected(id) }
                    else -> onPlay(id, startOver)
                }
            },
            // The hero title's Trailer does what its page's does: this
            // server's trailer plays in the app, a link opens outside it.
            onTrailerHero = { id, choice ->
                when (choice) {
                    is TrailerChoice.Local -> onPlayTrailer(id, choice.extra.id)
                    is TrailerChoice.Link -> uriHandler.openUri(choice.trailer.url)
                }
            },
            onRemoveFromContinueWatching = model::removeFromContinueWatching,
            onToggleWatched = model::toggleWatched,
            onNavigateToSection = onNavigateToSection,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReadyContent(
    s: HomeUiState.Ready,
    onItemSelected: (String) -> Unit,
    /** The server can't be reached: the information banner on top, as on
     *  the other screens - fixed under the top bar, as on a title's page,
     *  the rows scrolling under it; null while it answers. */
    banner: String? = null,
    /** A pull-down's ask is on its way. */
    refreshing: Boolean = false,
    /** Pulled down from the top: the server asked at once. */
    onPullDown: () -> Unit = {},
    /** "try again" where Continue watching couldn't load. */
    onRetry: () -> Unit = {},
    /** The ids ([HomeRow.id]) of the rows the account switched off: left out
     *  as a row with nothing in it is; the hero is not a row (change 4.C26). */
    hiddenRows: Set<String> = emptySet(),
    /** "manage home" of the empty state: settings at the group home. */
    onManageHome: () -> Unit = {},
    onPlayCard: (itemId: String, series: Boolean) -> Unit,
    onPlayHero: (itemId: String, startOver: Boolean) -> Unit,
    onTrailerHero: (String, TrailerChoice) -> Unit,
    onRemoveFromContinueWatching: (String) -> Unit,
    onToggleWatched: (String) -> Unit,
    onNavigateToSection: ((String) -> Unit)? = null,
) {
    // Nothing to show: no hero, and every row that has titles switched off
    // (the library has titles, else it is empty and says nothing here).
    val populated = buildList {
        if (s.continueWatching.isNotEmpty()) add(HomeRow.ContinueWatching)
        if (s.nextUp.isNotEmpty()) add(HomeRow.NextUp)
        if (s.recentMovies.isNotEmpty()) add(HomeRow.RecentlyAddedMovies)
        if (s.recentSeries.isNotEmpty()) add(HomeRow.RecentlyAddedShows)
        if (s.topRated.isNotEmpty()) add(HomeRow.TopRated)
    }
    val everyRowSwitchedOff = s.heroPool.isEmpty() && populated.isNotEmpty() && populated.all { it.id in hiddenRows } &&
        (s.continueWatchingFailed == null || HomeRow.ContinueWatching.id in hiddenRows)
    if (everyRowSwitchedOff) {
        Column(modifier = Modifier.fillMaxSize()) {
            banner?.let { InformationBanner(it, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp)) }
            CouldntLoad(
                title = NOTHING_ON_HOME,
                sentence = EVERY_ROW_SWITCHED_OFF,
                action = MANAGE_HOME,
                onAction = onManageHome,
                modifier = Modifier.weight(1f),
            )
        }
        return
    }
    // CDP-verified: web has `space-y-8` (32px) between hero and shelves
    // and between shelves; `<main p-4>` puts the hero at y=80 (64
    // header + 16 top padding). Previous 20dp + 0dp top padding read
    // tighter than the reference.
    Column(modifier = Modifier.fillMaxSize()) {
        banner?.let { InformationBanner(it, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp)) }
        val pull = rememberPullToRefreshState()
        PullToRefreshBox(
            isRefreshing = refreshing,
            // A pull is a person's press: it waits out no pause between
            // sign-in renewals.
            onRefresh = {
                RenewalPauses.personPressed()
                onPullDown()
            },
            state = pull,
            modifier = Modifier.fillMaxWidth().weight(1f),
            indicator = { PullDownIndicator(pull, refreshing, Modifier.align(Alignment.TopCenter)) },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 16.dp),
                verticalArrangement = Arrangement.spacedBy(32.dp),
            ) {
                if (s.heroPool.isNotEmpty()) {
                    HeroBanner(
                        pool = s.heroPool,
                        baseUrl = s.baseUrl,
                        streamToken = s.streamToken,
                        plays = s.heroPlays,
                        onMoreInfo = onItemSelected,
                        onPlay = onPlayHero,
                        onTrailer = onTrailerHero,
                    )
                }
                if (HomeRow.ContinueWatching.id in hiddenRows) {
                    // Switched off: nothing of it, nor its couldn't-load line.
                } else if (s.continueWatching.isNotEmpty()) {
                    ContinueWatchingShelf(
                        items = s.continueWatching,
                        baseUrl = s.baseUrl,
                        streamToken = s.streamToken,
                        showProgress = true,
                        onItemClick = onItemSelected,
                        // Only the in-progress CW rail surfaces the dismiss
                        // affordance — web gates it the same way (HomeSection.tsx
                        // L43-44: `onRemove && !it.up_next`).
                        onRemoveFromContinueWatching = onRemoveFromContinueWatching,
                        // #188: the watched toggle is ADDITIONAL to dismiss; both
                        // live in the same overflow menu.
                        onToggleWatched = onToggleWatched,
                        onPlay = { id -> onPlayCard(id, false) },
                    )
                } else {
                    // Never gone without a word: where it couldn't load and the
                    // phone knows none of it, it says so in its place.
                    s.continueWatchingFailed?.let { failure -> ContinueWatchingCouldntLoad(failure, onRetry) }
                }
                if (s.nextUp.isNotEmpty() && HomeRow.NextUp.id !in hiddenRows) {
                    ContinueWatchingShelf(
                        items = s.nextUp,
                        baseUrl = s.baseUrl,
                        streamToken = s.streamToken,
                        title = NEXT_UP,
                        // Next Up is server-substituted next episodes with
                        // position=0 — web hides the progress bar on these
                        // (HomeSection.tsx L18-19, "no progress bar").
                        showProgress = false,
                        onItemClick = onItemSelected,
                        // No dismiss on Next Up cards (web parity).
                        onRemoveFromContinueWatching = null,
                        // #188: but the watched toggle is on every card surface.
                        onToggleWatched = onToggleWatched,
                        onPlay = { id -> onPlayCard(id, false) },
                    )
                }
                if (s.recentMovies.isNotEmpty() && HomeRow.RecentlyAddedMovies.id !in hiddenRows) {
                    MediaRow(
                        title = RECENTLY_ADDED_MOVIES,
                        items = s.recentMovies,
                        baseUrl = s.baseUrl,
                        streamToken = s.streamToken,
                        onItemClick = onItemSelected,
                        onSeeAll = onNavigateToSection?.let { nav -> { nav("movies") } },
                        onToggleWatched = onToggleWatched,
                        onPlay = { id -> onPlayCard(id, false) },
                    )
                }
                if (s.recentSeries.isNotEmpty() && HomeRow.RecentlyAddedShows.id !in hiddenRows) {
                    MediaRow(
                        title = RECENTLY_ADDED_SHOWS,
                        items = s.recentSeries,
                        baseUrl = s.baseUrl,
                        streamToken = s.streamToken,
                        onItemClick = onItemSelected,
                        onSeeAll = onNavigateToSection?.let { nav -> { nav("series") } },
                        onToggleWatched = onToggleWatched,
                        onPlay = { id -> onPlayCard(id, true) },
                    )
                }
                if (s.topRated.isNotEmpty() && HomeRow.TopRated.id !in hiddenRows) {
                    MediaRow(
                        title = TOP_RATED,
                        items = s.topRated,
                        baseUrl = s.baseUrl,
                        streamToken = s.streamToken,
                        onItemClick = onItemSelected,
                        onSeeAll = onNavigateToSection?.let { nav -> { nav("movies") } },
                        onToggleWatched = onToggleWatched,
                        onPlay = { id -> onPlayCard(id, false) },
                    )
                }
                Box(modifier = Modifier.padding(bottom = 16.dp))
            }
        }
    }
}

/** What a pull-down shows at the top: square, as every frame in the design
 *  system, in the surface colour - the ring filling as it is pulled, then
 *  turning while its ask is on its way. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PullDownIndicator(state: PullToRefreshState, refreshing: Boolean, modifier: Modifier) {
    Box(
        modifier = modifier.pullToRefreshIndicator(
            state = state,
            isRefreshing = refreshing,
            shape = RectangleShape,
            containerColor = ChinoSurfaceHi,
        ),
        contentAlignment = Alignment.Center,
    ) {
        if (refreshing) {
            CircularProgressIndicator(modifier = Modifier.size(22.dp), color = ChinoCloudBlue, strokeWidth = 2.dp)
        } else {
            CircularProgressIndicator(
                progress = { state.distanceFraction.coerceIn(0f, 1f) },
                modifier = Modifier.size(22.dp),
                color = ChinoCloudBlue,
                strokeWidth = 2.dp,
            )
        }
    }
}

/**
 * Continue Watching / Next Up shelf. Mirrors chino-web's
 * HomeSection.tsx cwToCard mapping (L14-46):
 *   - Episodes show seriesTitle as the card title (not episode title),
 *     with `SxxExx · episodeTitle` as the subtitle in #58a6ff/#8b949e.
 *   - Movies show year • rating as the subtitle.
 *   - Continue Watching surfaces a blue progress bar overlay on the
 *     poster; Next Up hides it (server stamps position=0 there).
 *
 * Built ad-hoc rather than going through [MediaRow] because the per-
 * card extras (progress, episodeBadge, swapped title) don't fit through
 * the Item shape.
 */
@Composable
private fun ContinueWatchingShelf(
    items: List<ContinueWatchingItem>,
    baseUrl: String,
    streamToken: String,
    showProgress: Boolean,
    title: String = CONTINUE_WATCHING,
    onItemClick: (String) -> Unit,
    onRemoveFromContinueWatching: ((String) -> Unit)? = null,
    onToggleWatched: ((String) -> Unit)? = null,
    /** A card's menu "play" - "resume" where its bar shows it was stopped
     *  part way. */
    onPlay: ((String) -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // MediaRow's shelf title: the web's h2, in the heading face.
        ShelfHeading(title)
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            // Web mobile poster is 128dp (3-across w/ peek); tablet/wide 208dp.
            val cardWidth = if (maxWidth < 600.dp) 128.dp else 208.dp
            LazyRow(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(items, key = { it.id }) { cw ->
                    val isEpisode = cw.type == "episode"
                    val displayTitle = if (isEpisode && cw.seriesTitle != null) cw.seriesTitle else cw.title
                    val episodeBadge = if (isEpisode && cw.seasonNumber != null && cw.episodeNumber != null) {
                        EpisodeBadge(
                            season = cw.seasonNumber,
                            episode = cw.episodeNumber,
                            episodeTitle = cw.title.takeIf { it.isNotBlank() },
                            episodeEnd = cw.episodeEnd,
                        )
                    } else null
                    val progress = if (showProgress && cw.durationSec > 0) {
                        (cw.positionSec.toFloat() / cw.durationSec.toFloat()) * 100f
                    } else null
                    MediaCard(
                        // year/rating ride through so MediaCard's existing
                        // "year • rating" meta line renders for movies (web
                        // parity); episodes take the episodeBadge path below
                        // and never reach the year/rating branch.
                        item = Item(
                            id = cw.id,
                            title = displayTitle,
                            kind = cw.type,
                            year = cw.year,
                            rating = cw.rating,
                        ),
                        posterUrl = "$baseUrl/v1/items/${cw.id}/poster?stream=$streamToken",
                        progress = progress,
                        episodeBadge = episodeBadge,
                        onClick = { onItemClick(cw.id) },
                        cardWidth = cardWidth,
                        onRemoveFromContinueWatching = onRemoveFromContinueWatching?.let { cb -> { cb(cw.id) } },
                        onToggleWatched = onToggleWatched?.let { cb -> { cb(cw.id) } },
                        onPlay = onPlay?.let { cb -> { cb(cw.id) } },
                        // "resume" where the player resumes it, as its bar shows.
                        resumes = showProgress && !cw.upNext &&
                            cloud.nalet.chino.mobile.ui.detail.resumesAt(cw.positionSec, cw.durationSec.toDouble()),
                    )
                }
            }
        }
    }
}

/**
 * Continue watching where it couldn't load and the phone knows none of it:
 * its heading, and the design system's couldn't-load in its place - what
 * couldn't load ("you don't have access to this" for a 403), why where the
 * banner above doesn't say it already, and "try again" where it can help.
 */
@Composable
private fun ContinueWatchingCouldntLoad(failure: ShelfFailure, onRetry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ShelfHeading(CONTINUE_WATCHING)
        CouldntLoad(
            title = failure.title,
            sentence = failure.sentence,
            action = if (failure.tryAgain) "try again" else null,
            onAction = onRetry,
            details = failure.details,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        )
    }
}

/** A shelf's title: the web's h2, in the heading face. */
@Composable
private fun ShelfHeading(title: String) {
    Text(
        text = title,
        color = androidx.compose.ui.graphics.Color.White,
        fontSize = 24.sp,
        lineHeight = 32.sp,
        fontWeight = FontWeight.SemiBold,
        style = ChinoHeading,
        modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() },
    )
}

/** The rows' names, lowercase in the monospace face (4.9). */
internal const val CONTINUE_WATCHING = "continue watching"
internal const val NEXT_UP = "next up"
internal const val RECENTLY_ADDED_MOVIES = "recently added movies"
internal const val RECENTLY_ADDED_SHOWS = "recently added shows"
internal const val TOP_RATED = "top rated"

/** Home with every row switched off and no hero (change 4.C26). */
internal const val NOTHING_ON_HOME = "nothing on home"
internal const val EVERY_ROW_SWITCHED_OFF = "Every row is switched off in settings."
internal const val MANAGE_HOME = "manage home"

/** What couldn't load, in the screen's own words. */
internal const val CONTINUE_WATCHING_COULDNT_LOAD = "couldn't load continue watching"

@Composable
private fun Center(content: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
}
