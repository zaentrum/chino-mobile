package cloud.nalet.chino.mobile.ui.detail

import cloud.nalet.chino.mobile.ui.components.CardPlace
import cloud.nalet.chino.mobile.ui.components.cardWords
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.style.TextAlign
import cloud.nalet.chino.mobile.data.addons.sectionTitleId
import cloud.nalet.chino.mobile.ui.addons.TitleSections
import cloud.nalet.chino.mobile.data.downloads.hasDownloadControl
import cloud.nalet.chino.mobile.data.WrongShown
import cloud.nalet.chino.mobile.data.model.episodeCode
import cloud.nalet.chino.mobile.data.model.fileEntries
import cloud.nalet.chino.mobile.ui.components.CouldntLoad
import cloud.nalet.chino.mobile.ui.downloads.EpisodeDownloadControl
import cloud.nalet.chino.mobile.ui.downloads.SeasonDownloadControl
import cloud.nalet.chino.mobile.ui.components.AddToListControl
import cloud.nalet.chino.mobile.ui.components.LikedButton
import cloud.nalet.chino.mobile.ui.components.MarkAgainButton
import cloud.nalet.chino.mobile.ui.components.TITLE_ACTION_GAP
import cloud.nalet.chino.mobile.ui.components.TitleActionButton
import cloud.nalet.chino.mobile.ui.components.TRAILER_ICON
import cloud.nalet.chino.mobile.ui.components.WatchedButton
import cloud.nalet.chino.mobile.ui.components.YearAndRating
import cloud.nalet.chino.mobile.ui.downloads.OfflineSeriesSummary
import cloud.nalet.chino.mobile.ui.downloads.SeriesDownloadSummary
import cloud.nalet.chino.mobile.ui.downloads.InformationBanner
import cloud.nalet.chino.mobile.data.downloads.Reach
import cloud.nalet.chino.mobile.data.downloads.UNREACHABLE_BANNER
import cloud.nalet.chino.mobile.data.downloads.UNREACHABLE_BANNER_NOTHING
import cloud.nalet.chino.mobile.data.api.LoadFailure
import cloud.nalet.chino.mobile.data.api.sentence
import cloud.nalet.chino.mobile.ui.auth.AuthScreen
import androidx.compose.ui.draw.alpha
import cloud.nalet.chino.mobile.ui.downloads.TitleDownloadControl

import cloud.nalet.chino.mobile.ui.theme.ChinoBg
import cloud.nalet.chino.mobile.ui.theme.ChinoBg2
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder2
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoDim
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoFg2
import cloud.nalet.chino.mobile.ui.theme.ChinoGreen
import cloud.nalet.chino.mobile.ui.theme.ChinoOnFill
import cloud.nalet.chino.mobile.ui.theme.ChinoHeading
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import cloud.nalet.chino.mobile.ui.theme.ChinoRed
import cloud.nalet.chino.mobile.ui.theme.ChinoSurface
import cloud.nalet.chino.mobile.ui.theme.ChinoSurfaceHi
import cloud.nalet.chino.mobile.ui.theme.PosterImage
import cloud.nalet.chino.mobile.ui.theme.contentOn

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.core.screen.ScreenKey
import cafe.adriel.voyager.core.screen.uniqueScreenKey
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.cast.CastButton
import cloud.nalet.chino.mobile.cast.CastEvents
import cloud.nalet.chino.mobile.data.devices.PagePress
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.data.model.TitleViewings
import cloud.nalet.chino.mobile.data.model.Viewings
import cloud.nalet.chino.mobile.ui.player.LocalAutoCloseGuard
import cloud.nalet.chino.mobile.ui.player.PlayerScreen
import cloud.nalet.chino.mobile.ui.devices.ownTracks
import cloud.nalet.chino.mobile.ui.devices.pagePress
import cloud.nalet.chino.mobile.ui.trailer.TrailerChoice
import cloud.nalet.chino.mobile.ui.trailer.trailerChoice
import coil3.compose.AsyncImage
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.Eye
import com.composables.icons.lucide.Heart
import com.composables.icons.lucide.House
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Play
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.Star
import kotlinx.coroutines.delay

/**
 * Item detail page. Mirrors chino-web's DetailPage.tsx: full-bleed backdrop
 * hero, poster + content row overlapping the backdrop, title +
 * year • runtime • rating • type chip meta row, Resume/Start over +
 * Watchlist/Watched/Like circular toggles, overview, and the meta strip
 * ([MetaStrip]): Starring with characters, the crew by role, Subtitles /
 * Analyzed.
 */
class DetailScreen(private val itemId: String) : Screen {
    override val key: ScreenKey = uniqueScreenKey

    @Composable
    override fun Content() {
        val nav = LocalNavigator.currentOrThrow
        val container = LocalAppContainer.current
        val closeGuard = LocalAutoCloseGuard.current
        // The screen's own, for as long as the page is in the stack: the
        // player over it takes the page out of the composition, and back on
        // it the page is as it was, no spinner, no load again.
        val model = rememberScreenModel { DetailScreenModel(container, itemId) }
        // Back on the page — from the player above all, which may have marked
        // the title or an episode watched or moved where it resumes: refreshed
        // quietly (DetailScreenModel.refresh). Not on the way in, which loads.
        // A moment first, for the player's last progress save, sent as it
        // closed, to land.
        var shownBefore by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(model) {
            if (!shownBefore) {
                shownBefore = true
            } else {
                model.shownAgain()
                delay(REFRESH_ON_RETURN_DELAY_MS)
                model.refresh()
            }
        }
        // Casting stopped, or the title ended on the TV: the position the TV
        // played is the one kept, and the page's play button reads it again.
        LaunchedEffect(model) {
            CastEvents.positionKept.collect { id ->
                val shown = model.state.value as? DetailUiState.Ready ?: return@collect
                if (shown.item.id == id || shown.seasons.any { s -> s.episodes.any { it.id == id } }) model.refresh()
            }
        }
        val state by model.state.collectAsState()
        // The page from the phone, and the server answers again: its own
        // page. While it doesn't, a look at it now and then.
        val reach by container.serverReach.state.collectAsState()
        val fromThePhone = (state as? DetailUiState.Ready)?.offline != null
        LaunchedEffect(reach, fromThePhone) {
            if (!fromThePhone) return@LaunchedEffect
            if (reach == Reach.Reachable) {
                model.retry()
                return@LaunchedEffect
            }
            while (true) {
                delay(OFFLINE_RECHECK_MS)
                if (container.serverReach.check() == Reach.Reachable) break
            }
        }
        // Which downloads wait for their check with the server, as it stands
        // now: they don't play from the phone's page.
        val downloadEntries by remember(container) {
            container.downloads?.entries ?: kotlinx.coroutines.flow.MutableStateFlow(emptyList())
        }.collectAsState()
        val waitingForCheck = remember(downloadEntries) {
            downloadEntries.filter { it.status is cloud.nalet.chino.mobile.data.downloads.DownloadStatus.CheckNeeded }
                .map { it.itemId }
                .toSet()
        }
        val watchlist by container.userFlags.watchlist.collectAsState()
        val likes by container.userFlags.likes.collectAsState()
        val watchedOverride by model.watchedOverride.collectAsState()
        val episodeWatched by model.episodeWatched.collectAsState()
        val markAsk by model.markAsk.collectAsState()
        val viewings by model.viewings.collectAsState()
        // "mark again" only where the server keeps dated viewings: another one
        // would replace the date.
        val dated by container.datedViewings.kept.collectAsState()
        // Lists-aware "saved" signal: in the DEFAULT list (back-compat set) OR
        // in any named list (membership cache). Drives the filled watchlist
        // icon + seeds the add-to-list picker checkmarks.
        val lists by container.watchlists.lists.collectAsState()
        val memberships by container.watchlists.memberships.collectAsState()
        val addToListError by model.addToListError.collectAsState()
        val features by container.serverReach.features.collectAsState()
        val wrongShown by container.wrongTitles.shown.collectAsState()
        // The id the page actually renders — normally [itemId], but the SERIES
        // id when an episode target redirected to its parent. The action-row
        // watchlist / like / add-to-list controls operate on THIS id so they
        // reflect (and mutate) the shown item, not the source episode.
        val effectiveId = (state as? DetailUiState.Ready)?.item?.id ?: itemId
        // Add to list's main part shows and toggles the Watchlist alone (the
        // default list); the picker holds the others.
        val listState = TitleListState(
            inWatchlistOf = { id -> id in watchlist },
            // As it is now, for the account signed in now: not as last drawn.
            toggleWatchlist = { id -> container.userFlags.setWatchlist(id, id !in container.userFlags.watchlist.value) },
        )
        // Controls the add-to-list picker (long-press / caret on the action-
        // row toggle, or an episode row's "+"). Holds the TARGET id the sheet
        // mutates — the displayed item for the action row, the EPISODE id for
        // a row's "+". null = sheet closed.
        var addToListTargetId by remember(itemId) { mutableStateOf<String?>(null) }
        // Marking as watched asks the day first (16.C30).
        markAsk?.let { ask ->
            MarkWatchedQuestion(
                today = cloud.nalet.chino.mobile.todayCatalogDate(),
                refused = ask.refused,
                busy = ask.busy,
                onMark = model::markWatched,
                onDismiss = model::cancelMark,
            )
        }

        Scaffold(containerColor = MaterialTheme.colorScheme.background) { _ ->
            when (val s = state) {
                DetailUiState.Loading -> Center { CircularProgressIndicator() }
                // The design system's "couldn't load" screen, by its case: what
                // was removed or is not the viewer's offers the way back - trying
                // again cannot bring it back; a sign-in that no longer holds is
                // no empty state, but the sign-in.
                is DetailUiState.Error -> when (s.failure) {
                    LoadFailure.Removed -> CouldntLoad(
                        title = "this title isn't in the library anymore",
                        sentence = null,
                        action = "back",
                        onAction = { if (!closeGuard.holdsInput()) nav.pop() },
                        details = s.details,
                    )
                    LoadFailure.NoAccess -> CouldntLoad(
                        title = "you don't have access to this",
                        sentence = null,
                        action = "back",
                        onAction = { if (!closeGuard.holdsInput()) nav.pop() },
                        details = s.details,
                    )
                    LoadFailure.SignedOut -> LaunchedEffect(Unit) { nav.replaceAll(AuthScreen()) }
                    // Signed out, the app starting over by itself.
                    LoadFailure.AccountDeleted -> Unit
                    else -> CouldntLoad(
                        title = "couldn't load this title",
                        sentence = s.failure.sentence(),
                        action = "try again",
                        onAction = { model.retry() },
                        details = s.details,
                    )
                }
                is DetailUiState.Ready -> {
                    // Effective watched state: the user's optimistic flip this
                    // session wins; otherwise follow the server-stamped
                    // watched_at. Mirrors chino-web's `watchedOverride ?? !!watched_at`.
                    val watched = watchedOverride ?: (s.item.watchedAt != null)
                    // play, resume and start over, of the title or an episode:
                    // on the chosen device, else here. From the phone, and a
                    // trailer, always here.
                    val waiting by container.deviceBar.waiting.collectAsState()
                    // A press that waits for the server's list ends with the page.
                    DisposableEffect(container) { onDispose { container.deviceBar.stopWaiting() } }
                    val start: (button: String, id: String, fromStart: Boolean) -> Unit = { button, id, fromStart ->
                        val press = pagePress(s.item, s.seasons.flatMap { it.episodes }, button, id, over = button == START_OVER, resumeSec = s.resumesAt(id))
                        val here = { nav.push(PlayerScreen(itemId = id, fromStart = fromStart)) }
                        if (s.offline != null || !container.deviceBar.startsOnChosen(press, { ownTracks(container, it) }, here)) here()
                    }
                    // "wrong movie" (6.C31): where the server takes the word,
                    // never on the page from the phone, and not for a title on
                    // the phone while the server can't be reached.
                    val wrong = if (features?.wrongTitle == true && s.offline == null) {
                        WrongActions(
                            offered = { id -> reach != Reach.Unreachable || downloadEntries.none { it.holds(id) } },
                            shown = { id -> wrongShown[id] ?: WrongShown() },
                            press = container.wrongTitles::press,
                        )
                    } else {
                        null
                    }
                    ReadyContent(
                        wrong = wrong,
                        ready = s.offline?.let { o -> s.copy(offline = o.copy(waitingForCheck = waitingForCheck)) } ?: s,
                        listState = listState,
                        liked = effectiveId in likes,
                        watched = watched,
                        episodeWatched = episodeWatched,
                        episodeResume = s.episodeResume,
                        viewings = viewings.takeIf { s.offline == null },
                        // Not the moment after the player closed by itself
                        // over this page: its Back sat where this one is, and
                        // the press was meant for it. A tap or a TalkBack
                        // action then is held off before it gets here
                        // (AutoCloseGuard); this is for one from a keyboard.
                        onBack = {
                            if (!closeGuard.holdsInput()) {
                                container.deviceBar.stopWaiting()
                                nav.pop()
                            }
                        },
                        // Home: reset the stack to the signed-in shell root — the
                        // same idiom the auth/profile flows use. Lands on Home no
                        // matter how deep the detail stack is.
                        onHome = { nav.replaceAll(cloud.nalet.chino.mobile.ui.shell.MainShellScreen()) },
                        onPlay = { fromStart -> start(if (fromStart) START_OVER else PLAY, effectiveId, fromStart) },
                        waiting = waiting,
                        // The shown title's trailer from this server — the
                        // series' when an episode redirected here — in the
                        // player's extra mode.
                        onPlayTrailer = { extraId ->
                            nav.push(PlayerScreen(itemId = effectiveId, extraId = extraId))
                        },
                        // Plain tap: when the item is in NO list, add it to the
                        // default list (casual users never see the picker); when
                        // it's already saved somewhere, a plain tap removes it
                        // from the default list. The caret / long-press opens the
                        // full add-to-list picker.
                        onToggleWatchlist = { model.toggleDefaultWatchlist() },
                        onOpenAddToList = { addToListTargetId = effectiveId },
                        onToggleLike = { container.userFlags.setLike(effectiveId, effectiveId !in container.userFlags.likes.value) },
                        onToggleWatched = { model.toggleWatched(watched) },
                        onMarkAgain = if (dated == true) model::markAgain else null,
                        onMarkEpisodeAgain = if (dated == true) model::markEpisodeAgain else null,
                        onToggleEpisodeWatched = { epId, epWatched -> model.toggleEpisodeWatched(epId, epWatched) },
                        onItemNavigate = { id -> nav.push(DetailScreen(id)) },
                        onPersonNavigate = { personId ->
                            nav.push(cloud.nalet.chino.mobile.ui.person.PersonScreen(personId))
                        },
                        onEpisodePlay = { episodeId -> start(EPISODE, episodeId, false) },
                        // A series' first button: its episode, resumed or
                        // from its start.
                        onSeriesPlay = { episodeId, over, fromStart -> start(if (over) START_OVER else PLAY, episodeId, fromStart) },
                        onEpisodeAddToList = { episodeId ->
                            // Warm the episode's memberships so the sheet's
                            // checkmarks seed correctly (only the displayed
                            // item is warmed at load time), then open the
                            // picker targeting the EPISODE.
                            model.warmMemberships(episodeId)
                            addToListTargetId = episodeId
                        },
                    )
                    addToListTargetId?.let { targetId ->
                        // Seed checkmarks from BOTH the membership cache and the
                        // back-compat default-list set for the sheet's TARGET
                        // (the displayed item, or an EPISODE opened from a
                        // row's "+"): the default list's id lives in [lists],
                        // and an item the user added via the plain-tap path is
                        // in `watchlist` but might not be in the membership
                        // cache yet.
                        val defaultListId = lists.firstOrNull { it.isDefault }?.id
                        val checked = buildSet {
                            addAll(memberships[targetId] ?: emptySet())
                            if (targetId in watchlist && defaultListId != null) add(defaultListId)
                        }
                        AddToListSheet(
                            lists = lists,
                            checkedListIds = checked,
                            createError = addToListError,
                            // The default list's goes by the watchlist flag,
                            // so Zap + card badges follow.
                            onToggle = { listId, isChecked -> model.toggleListMembership(targetId, listId, isChecked) },
                            onCreateAndAdd = { name -> model.createListAndAdd(targetId, name) },
                            onDismiss = {
                                model.clearAddToListError()
                                addToListTargetId = null
                            },
                        )
                    }
                }
            }
        }
    }
}

/** Where this page resumes the title [id], its own or an episode; null where it
 *  says no place. */
private fun DetailUiState.Ready.resumesAt(id: String): Int? = when (id) {
    item.id -> (playAction as? PlayAction.Resume)?.sec
    seriesPlay?.episodeId -> seriesPlay?.resumeSec
    else -> episodeResume[id]?.positionSec
}

/** Whether this download is the title [id] on the phone, or one of the
 *  episodes of the show [id]. */
private fun cloud.nalet.chino.mobile.data.downloads.DownloadEntry.holds(id: String): Boolean =
    (status is cloud.nalet.chino.mobile.data.downloads.DownloadStatus.Downloaded ||
        status is cloud.nalet.chino.mobile.data.downloads.DownloadStatus.CheckNeeded) &&
        (itemId == id || title.item.parentId == id)

/** The page's buttons that start its title. */
private const val PLAY = "play"
private const val START_OVER = "start over"
private const val EPISODE = "episode"

@Composable
internal fun ReadyContent(
    ready: DetailUiState.Ready,
    /** The viewer's lists, for the title's and its episodes' add to list. */
    listState: TitleListState,
    liked: Boolean,
    watched: Boolean,
    episodeWatched: Map<String, Boolean>,
    episodeResume: Map<String, EpisodeResume>,
    onBack: () -> Unit,
    onHome: () -> Unit,
    /** fromStart: "Start over" — the head, whatever was saved. Otherwise
     *  the player starts by its resume rule, as the button said. */
    onPlay: (fromStart: Boolean) -> Unit,
    /** Plays the shown title's extra extraId: its trailer from this server. */
    onPlayTrailer: (extraId: String) -> Unit,
    onToggleWatchlist: () -> Unit,
    onOpenAddToList: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleWatched: () -> Unit,
    onMarkAgain: (() -> Unit)?,
    onToggleEpisodeWatched: (episodeId: String, currentlyWatched: Boolean) -> Unit,
    onMarkEpisodeAgain: ((episodeId: String) -> Unit)?,
    onItemNavigate: ((String) -> Unit)? = null,
    onPersonNavigate: ((String) -> Unit)? = null,
    onEpisodePlay: ((String) -> Unit)? = null,
    onEpisodeAddToList: ((String) -> Unit)? = null,
    /** A series' first button: the episode it names, from its start or not;
     *  over: start over was pressed. */
    onSeriesPlay: (episodeId: String, over: Boolean, fromStart: Boolean) -> Unit = { _, _, _ -> },
    /** The press that waits for the chosen device: its button has a loader. */
    waiting: PagePress? = null,
    /** The Cast button in the page's top bar; a test draws the page without. */
    cast: @Composable (Modifier) -> Unit = { PageCastButton(it) },
    /** How often and when the title and its episodes were watched (6.C27). */
    viewings: TitleViewings? = null,
    /** "wrong movie" (6.C31); null: no menu on the page. */
    wrong: WrongActions? = null,
) {
    val item = ready.item
    // The one menu open, by its title: kept here, above what a turned phone
    // draws anew, so that it stays open and is placed anew.
    var menuFor by rememberSaveable { mutableStateOf<String?>(null) }
    // A button that went takes its menu with it.
    menuFor?.let { id -> if (wrong?.offered?.invoke(id) != true) SideEffect { menuFor = null } }
    // The menu of the title or episode [id] of the [kind], named for [name].
    val more: @Composable (String, String?, String) -> Unit = { id, kind, name ->
        val words = wrongKind(kind)
        if (words != null && wrong != null && wrong.offered(id)) {
            WrongButton(
                kind = words,
                name = name,
                shown = wrong.shown(id),
                open = menuFor == id,
                onOpenChange = { open -> menuFor = id.takeIf { open } },
                onPress = { wrong.press(id) },
            )
        }
    }
    val uriHandler = LocalUriHandler.current
    // The Trailer pill (null: none): a trailer this server plays, else the
    // title's link — every client's rule (trailerChoice).
    val trailer = trailerChoice(item)
    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(ChinoBg2)) {
        // Backdrop = 21:9 but capped at 60vh (web `max-h-[60vh]`) so in
        // landscape the action row stays near the fold instead of the tall
        // 21:9 image eating the whole screen.
        val backdropH = minOf(maxWidth * 9f / 21f, maxHeight * 0.6f)
        // The page has a top bar of its own - Back / Home, and on the page
        // from the phone the banner under them - that never scrolls (docs/
        // chino downloads: the banner on top, under the top bar): the page
        // scrolls under it, never under buttons floating over its text.
        // How far the poster and content ride up over the backdrop: web's
        // 128dp where the backdrop is tall enough (heroOverlap); nothing is
        // over the backdrop.
        val overlap = heroOverlap(
            backdropHeight = backdropH,
            topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
            buttonsOver = false,
        )
        // A phone's episode rows where the hero stacks (the page under 600dp,
        // isWideDetail below); a tablet's stay as they are.
        val compactEpisodes = maxWidth < 600.dp
        TitlePageFrame(
            banner = ready.offline?.let { offline ->
                offlineBanner(
                    onThePhone = if (ready.seasons.isNotEmpty()) ready.seasons.flatMap { s -> s.episodes.map { it.id } } else listOf(item.id),
                    waitingForCheck = offline.waitingForCheck,
                )
            },
            onBack = onBack,
            onHome = onHome,
            cast = cast,
        ) {
            // Backdrop hero — web uses `aspect-[21/9] max-h-[60vh]`.
            Box(modifier = Modifier.fillMaxWidth().height(backdropH)) {
                AsyncImage(
                    model = ready.offline?.backdropUrl ?: "${ready.baseUrl}/v1/items/${item.id}/backdrop?stream=${ready.streamToken}",
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                // Web: `bg-gradient-to-t from-[#0d1117] via-[#0d1117]/40
                // to-transparent`. The 70% backdrop opacity is already
                // baked into the AsyncImage by darkening via this overlay.
                Box(
                    modifier = Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.5f to Color(0x66000000),
                            1.0f to ChinoBg2,
                        ),
                    ),
                )
            }
            // Content overlaps the backdrop by up to 128dp (web: -mt-32 = -128px).
            // Responsive: side-by-side poster | content on wide (tablet /
            // phone-landscape), STACKED poster-then-content on a narrow phone —
            // matching chino-web (CDP-verified at 411px: poster 192x288 top-
            // left, then full-width title/meta/actions below). The old layout
            // forced the Row even on a phone, cramping the content column to
            // ~200dp so the title wrapped mid-word and the rating overflowed.
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val isWideDetail = maxWidth >= 600.dp
                val poster: @Composable () -> Unit = {
                    PosterImage(
                        model = ready.offline?.posterUrl ?: "${ready.baseUrl}/v1/items/${item.id}/poster?stream=${ready.streamToken}",
                        title = item.title,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .width(192.dp)
                            .aspectRatio(2f / 3f)
                            .clip(RectangleShape)
                            .background(ChinoSurface),
                    )
                }
                val content: @Composable (Modifier, androidx.compose.ui.unit.TextUnit) -> Unit = { mod, titleSize ->
                    Column(modifier = mod, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        // The web's h1: the heading face.
                        Text(
                            text = item.title,
                            color = Color.White,
                            fontSize = titleSize,
                            lineHeight = (titleSize.value * 1.12f).sp,
                            fontWeight = FontWeight.Bold,
                            style = ChinoHeading,
                        )
                        item.tagline?.takeIf { it.isNotBlank() }?.let {
                            Text(
                                text = it,
                                color = ChinoMuted,
                                fontSize = 16.sp,
                                fontStyle = FontStyle.Italic,
                            )
                        }
                        MetaRow(item)
                        if (item.genres.isNotEmpty()) {
                            GenreChips(item.genres)
                        }
                        ActionRow(
                            playAction = ready.playAction,
                            inWatchlist = listState.inWatchlistOf(item.id),
                            liked = liked,
                            watched = watched,
                            isSeries = item.kind == "series",
                            seriesPlay = ready.seriesPlay,
                            // What needs the server is not there from the phone.
                            trailer = trailer.takeIf { ready.offline == null },
                            serverActions = ready.offline == null,
                            // A download waiting for its check does not play;
                            // its control says why.
                            playEnabled = ready.offline?.waitingForCheck?.contains(item.id) != true,
                            // A movie's download, last; a series' row has
                            // none (title actions, "On a series"): its
                            // episodes download from their rows and their
                            // season.
                            download = if (hasDownloadControl(item.kind)) {
                                { TitleDownloadControl(item.id, item.durationMs) }
                            } else {
                                null
                            },
                            more = { more(item.id, item.kind, item.title) },
                            onResume = { onPlay(false) },
                            onPlay = { onPlay(false) },
                            onStartOver = { onPlay(true) },
                            onSeriesPlay = onSeriesPlay,
                            // This page's own press, not another page's.
                            waiting = waiting?.takeIf { it.itemId == item.id || it.itemId == ready.seriesPlay?.episodeId },
                            // This server's trailer plays in the app; a link
                            // opens outside it, as before.
                            onTrailer = { choice ->
                                when (choice) {
                                    is TrailerChoice.Local -> onPlayTrailer(choice.extra.id)
                                    is TrailerChoice.Link -> uriHandler.openUri(choice.trailer.url)
                                }
                            },
                            onToggleWatchlist = onToggleWatchlist,
                            onOpenAddToList = onOpenAddToList,
                            onToggleWatched = onToggleWatched,
                            onMarkAgain = onMarkAgain,
                            onToggleLike = onToggleLike,
                        )
                        // How far a series is on the phone - a status under
                        // the row, never a control in it: from the phone how
                        // many of its episodes are on it, else "3 of 8
                        // downloaded" of those that can be downloaded.
                        if (item.kind == "series" && ready.seasons.isNotEmpty()) {
                            val offline = ready.offline
                            if (offline != null) {
                                val episodes = ready.seasons.flatMap { it.episodes }
                                OfflineSeriesSummary(
                                    episodes = episodesOnThePhone(episodes),
                                    anyWaitsForCheck = episodes.any { it.id in offline.waitingForCheck },
                                )
                            } else {
                                SeriesDownloadSummary(ready.seasons.flatMap { fileEntries(it.episodes) })
                            }
                        }
                        // How often the title was watched, a show's run-
                        // throughs, after the row and before the description.
                        viewings?.let {
                            ViewedLines(
                                it.count, it.days, size = 14.sp,
                                runThroughs = item.kind == "series", allAccounts = it.allAccounts,
                                opens = true,
                            )
                        }
                        item.overview?.takeIf { it.isNotBlank() }?.let { overview ->
                            Text(
                                text = overview,
                                color = ChinoFg2,
                                fontSize = 16.sp,
                                lineHeight = 24.sp,
                            )
                        }
                        // Starring (billing order, with characters), the crew
                        // by role, Subtitles / Analyzed — chino-web's strip;
                        // not from the phone, whose people go to the server.
                        if (ready.offline == null) MetaStrip(item, onPersonNavigate)
                    }
                }
                if (isWideDetail) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .offset(y = -overlap)
                            .padding(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(32.dp),
                    ) {
                        poster()
                        content(Modifier.padding(top = 16.dp).widthIn(max = 768.dp), 36.sp)
                    }
                } else {
                    // Phone: stack. Poster top-left over the backdrop, then the
                    // full-width content below (title text-2xl ~28sp like web).
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .offset(y = -overlap)
                            .padding(horizontal = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        poster()
                        content(Modifier.fillMaxWidth(), 28.sp)
                    }
                }
            }
            // Sections below the hero — sit OUTSIDE the offset-overlap
            // Row so they don't get clipped. Same horizontal padding so
            // headings line up with the content column above, and 32dp
            // under it however far the hero rode up.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .offset(y = -(overlap - 32.dp).coerceAtLeast(0.dp)),
                verticalArrangement = Arrangement.spacedBy(32.dp),
            ) {
                if (ready.seasons.isNotEmpty()) {
                    EpisodesSection(
                        listState = listState,
                        seasons = ready.seasons,
                        baseUrl = ready.baseUrl,
                        streamToken = ready.streamToken,
                        offline = ready.offline,
                        episodeWatched = episodeWatched,
                        episodeResume = episodeResume,
                        episodeViewings = viewings?.episodes.orEmpty(),
                        episodeAllAccounts = viewings?.episodesAllAccounts.orEmpty(),
                        focusEpisodeId = ready.focusEpisodeId,
                        compact = compactEpisodes,
                        waitingFor = waiting?.takeIf { it.button == EPISODE }?.itemId,
                        onEpisodePlay = { id -> onEpisodePlay?.invoke(id) },
                        onToggleEpisodeWatched = onToggleEpisodeWatched,
                        onMarkEpisodeAgain = onMarkEpisodeAgain,
                        onEpisodeAddToList = { id -> onEpisodeAddToList?.invoke(id) },
                        more = { id, name -> more(id, "episode", name) },
                    )
                }
                if (ready.similar.isNotEmpty()) {
                    MoreLikeThisSection(
                        items = ready.similar,
                        baseUrl = ready.baseUrl,
                        streamToken = ready.streamToken,
                        onItemClick = { id -> onItemNavigate?.invoke(id) },
                    )
                }
                // The sections of the server's addons, after "More like
                // this" or last: asked once the page's own parts show - a
                // page is Ready with them - for the title, or an episode's
                // show (docs/chino, addons in the apps, 19.5.2). Not on the
                // page from the phone: the server can't be reached.
                if (ready.offline == null) {
                    sectionTitleId(item.kind, item.parentId, item.id)?.let { TitleSections(it) }
                }
                Box(modifier = Modifier.height(32.dp))
            }
        }
    }
}

/**
 * A title's page around its [content], which scrolls ([scroll]): a top bar
 * of its own, Back / Home and the Cast button on the page's colour, and from
 * the phone - a [banner] to show - the banner under it (docs/chino downloads:
 * the banner on top, under the top bar). Neither scrolls, so the page never
 * passes under the buttons or the banner: the server's page as the one from
 * the phone, never Back / Home floating over its text. Home resets to the
 * app root (chino-web parity).
 */
@Composable
internal fun TitlePageFrame(
    banner: String?,
    onBack: () -> Unit,
    onHome: () -> Unit,
    scroll: androidx.compose.foundation.ScrollState = rememberScrollState(),
    cast: @Composable (Modifier) -> Unit = { PageCastButton(it) },
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // Under the status bar (clock + battery), edge to edge.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(ChinoBg2)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(top = HERO_BUTTONS_TOP, bottom = if (banner == null) TOP_BAR_BOTTOM else 0.dp),
        ) {
            BackAndHome(onBack = onBack, onHome = onHome, modifier = Modifier.padding(start = 16.dp))
            cast(Modifier.align(Alignment.TopEnd).padding(end = 16.dp))
        }
        if (banner != null) {
            InformationBanner(banner, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp))
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(scroll),
            content = content,
        )
    }
}

/** Under the top bar's buttons where no banner follows them. */
private val TOP_BAR_BOTTOM = 8.dp

/**
 * Back and Home, side by side on one solid surface with a 1 dp divider
 * between them: whatever scrolls under the pair shows neither through the
 * buttons nor through a gap between them. Home resets to the app root.
 */
@Composable
internal fun BackAndHome(onBack: () -> Unit, onHome: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier = modifier.height(HERO_BUTTON_SIZE).background(ChinoSurfaceHi)) {
        OverlayIconButton(icon = Lucide.ArrowLeft, contentDescription = "Back", onClick = onBack)
        Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(ChinoBorder))
        OverlayIconButton(icon = Lucide.House, contentDescription = "Home", onClick = onHome)
    }
}

/** The Cast button of a title's page: Google's icon in the Back / Home
 *  buttons' square, there while a device is on the network. */
@Composable
private fun PageCastButton(modifier: Modifier = Modifier) {
    CastButton(
        modifier = modifier
            .size(HERO_BUTTON_SIZE)
            .clip(RectangleShape)
            .background(ChinoSurfaceHi),
    )
}

/**
 * The banner on top of the page from the phone: "Your downloads still play"
 * only where this title plays - the movie, or one of the series' episodes
 * [onThePhone] - and not while all of it waits for its check with the
 * server ([waitingForCheck]), its Play dimmed below; else only that the
 * server can't be reached.
 */
internal fun offlineBanner(onThePhone: List<String>, waitingForCheck: Set<String>): String =
    if (onThePhone.any { it !in waitingForCheck }) UNREACHABLE_BANNER else UNREACHABLE_BANNER_NOTHING

/** How many episodes the files on the phone hold, as the season's offer
 *  counts them: a file of S03E18–19 counts two, though the page from the
 *  phone lists only its holder. */
internal fun episodesOnThePhone(episodes: List<cloud.nalet.chino.mobile.data.api.Episode>): Int =
    fileEntries(episodes).sumOf { maxOf(it.held.size, it.last - it.first + 1) }

/** How long the page waits, back on it, before it refreshes quietly: the
 *  player sends its last progress save as it closes. */
private const val REFRESH_ON_RETURN_DELAY_MS = 500L

/** How often the page from the phone asks the server again. */
private const val OFFLINE_RECHECK_MS = 15_000L

/** Where the Back / Home row starts under the status bar, and how big its
 *  buttons are: the poster starts below them (heroOverlap). */
private val HERO_BUTTONS_TOP = 16.dp
private val HERO_BUTTON_SIZE = 40.dp

/**
 * How far the poster and content ride up over a backdrop [backdropHeight]
 * tall: web's 128dp, or less where that would put the poster under the Back /
 * Home row — [topInset] (the status bar), the row's 16dp, its 40dp buttons
 * and a 12dp gap. A phone's 21:9 backdrop is short, so there the poster
 * starts below the buttons instead of under them; never below 0.
 */
internal fun heroOverlap(backdropHeight: Dp, topInset: Dp, buttonsOver: Boolean = true): Dp {
    val belowButtons = if (buttonsOver) topInset + HERO_BUTTONS_TOP + HERO_BUTTON_SIZE + 12.dp else 0.dp
    return (backdropHeight - belowButtons).coerceIn(0.dp, 128.dp)
}

/** The square icon chip of the detail backdrop's overlay affordances (Back
 *  / Home): nothing translucent over a picture - the surface colour, solid,
 *  with the app's square-corner tokens. */
@Composable
private fun OverlayIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(HERO_BUTTON_SIZE)
            .clip(RectangleShape)
            .background(ChinoSurfaceHi)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** year • runtime • ⭐ rating • TYPE chip — matches DetailPage.tsx L136-158.
 *  It wraps, as the web's `flex flex-wrap items-center gap-3` does, where a
 *  phone is too narrow for it at a large font size: one line gave the last
 *  of it no room, the type chip a letter a line. A bullet stays with the
 *  fact after it, so a line never ends on one. */
@Composable
private fun MetaRow(item: Item) {
    val runtimeMin = item.durationMs?.let { (it / 60_000L).toInt() } ?: 0
    val runtimeText = when {
        runtimeMin <= 0 -> null
        runtimeMin >= 60 -> "${runtimeMin / 60}h ${runtimeMin % 60}m"
        else -> "${runtimeMin}m"
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item.year?.let {
            Text(it.toString(), color = ChinoFg2, fontSize = 14.sp, modifier = Modifier.align(Alignment.CenterVertically))
        }
        runtimeText?.let {
            Row(
                modifier = Modifier.align(Alignment.CenterVertically),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (item.year != null) Bullet()
                Text(it, color = ChinoFg2, fontSize = 14.sp)
            }
        }
        item.rating?.let { r ->
            Row(
                modifier = Modifier.align(Alignment.CenterVertically),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (item.year != null || runtimeText != null) Bullet()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Lucide.Star,
                        contentDescription = null,
                        tint = ChinoCloudBlue,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = ((r * 10).toInt() / 10.0).toString(),
                        color = ChinoFg2,
                        fontSize = 14.sp,
                    )
                }
            }
        }
        item.kind?.takeIf { it.isNotBlank() }?.let {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterVertically)
                    .clip(RectangleShape)
                    .background(Color.White.copy(alpha = 0.1f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = it.uppercase(),
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun Bullet() {
    Text("•", color = ChinoMuted, fontSize = 14.sp)
}

@Composable
private fun ActionRow(
    playAction: PlayAction,
    /** Whether the title is in the Watchlist ([AddToListControl]). */
    inWatchlist: Boolean,
    liked: Boolean,
    watched: Boolean,
    isSeries: Boolean = false,
    /** A series' first button: the episode it plays; null: none. */
    seriesPlay: SeriesPlayTarget? = null,
    /** The Trailer pill's choice; null: no pill. */
    trailer: TrailerChoice? = null,
    /** The download control (ui/downloads), last but the menu; null: none. */
    download: (@Composable () -> Unit)? = null,
    /** The page's menu, last: what it draws, nothing where there is none. */
    more: @Composable () -> Unit = {},
    /** Watchlist, lists, watched, like: false from the phone, where they
     *  would need the server. */
    serverActions: Boolean = true,
    /** Play: false for a download waiting for its check with the server. */
    playEnabled: Boolean = true,
    onResume: () -> Unit,
    onPlay: () -> Unit,
    onStartOver: () -> Unit,
    onSeriesPlay: (episodeId: String, over: Boolean, fromStart: Boolean) -> Unit = { _, _, _ -> },
    /** The press that waits for the chosen device. */
    waiting: PagePress? = null,
    onTrailer: (TrailerChoice) -> Unit = {},
    onToggleWatchlist: () -> Unit,
    onOpenAddToList: () -> Unit,
    onToggleWatched: () -> Unit,
    onMarkAgain: (() -> Unit)?,
    onToggleLike: () -> Unit,
) {
    // The design system's title actions, in its order - play (or resume) ·
    // start over · trailer, then add to list · watched · liked · download -
    // each one action tall, 8 dp apart, the labels as docs/chino writes
    // them; where a phone is too narrow for them, the row wraps between
    // controls, never inside one.
    fun waits(button: String) = waiting?.button == button
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(TITLE_ACTION_GAP),
        verticalArrangement = Arrangement.spacedBy(TITLE_ACTION_GAP),
    ) {
        when {
            // A series plays an episode, named by its code: the one the
            // viewer is in ("resume S01E03", and start over, which plays it
            // from its beginning), the next ("play S01E02"), or S01E01. Its
            // position is in its row below, not in the button.
            isSeries -> if (seriesPlay != null) {
                TitleActionButton(
                    label = seriesPlay.label,
                    icon = Lucide.Play,
                    primary = true,
                    onClick = { onSeriesPlay(seriesPlay.episodeId, false, !seriesPlay.resumes) },
                    enabled = playEnabled,
                    busy = waits(PLAY),
                )
                if (seriesPlay.resumes) {
                    TitleActionButton(
                        label = "start over",
                        icon = null,
                        primary = false,
                        onClick = { onSeriesPlay(seriesPlay.episodeId, true, true) },
                        enabled = playEnabled,
                        busy = waits(START_OVER),
                    )
                }
            }
            // "resume" only where the player resumes (playAction, the
            // players' own rule): a finished title starts over, as the
            // player would start it.
            playAction is PlayAction.Resume -> {
                TitleActionButton(
                    label = playAction.label,
                    icon = Lucide.Play,
                    primary = true,
                    onClick = onResume,
                    enabled = playEnabled,
                    busy = waits(PLAY),
                )
                TitleActionButton(label = "start over", icon = null, primary = false, onClick = onStartOver, enabled = playEnabled, busy = waits(START_OVER))
            }
            else -> {
                TitleActionButton(label = "play", icon = Lucide.Play, primary = true, onClick = onPlay, enabled = playEnabled, busy = waits(PLAY))
            }
        }
        // Trailer, for movies and series alike (web: DetailPage.tsx), with
        // the trailer's one icon: this server's trailer plays in the app, a
        // link opens outside it.
        trailer?.let { choice ->
            TitleActionButton(
                label = "trailer",
                icon = TRAILER_ICON,
                primary = false,
                onClick = { onTrailer(choice) },
            )
        }
        // The Watchlist toggled, the lists chosen; watched; liked. None from
        // the phone.
        if (serverActions) {
            AddToListControl(inWatchlist = inWatchlist, onToggle = onToggleWatchlist, onChoose = onOpenAddToList)
            WatchedButton(watched = watched, onToggle = onToggleWatched)
            if (watched && onMarkAgain != null) MarkAgainButton(onClick = onMarkAgain)
            LikedButton(liked = liked, onToggle = onToggleLike)
        }
        download?.invoke()
        more()
    }
}

/** The Watchlist as a page's add-to-list controls read it: whether a title
 *  is in it, and it toggled for one. */
internal class TitleListState(
    val inWatchlistOf: (String) -> Boolean,
    val toggleWatchlist: (String) -> Unit,
)

@Composable
private fun Center(content: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
}

/** Pill chip strip of genre tags. Web: DetailPage.tsx L160-170 —
 *  `px-3 py-1 rounded-full bg-[#21262d] text-[#c9d1d9] text-xs border
 *  border-[#30363d]`. Wraps when the row overflows. */
@Composable
private fun GenreChips(genres: List<String>) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        genres.forEach { g ->
            Box(
                modifier = Modifier
                    .clip(RectangleShape)
                    .background(ChinoBorder2)
                    .border(
                        BorderStroke(1.dp, ChinoBorder),
                        RectangleShape,
                    )
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text(text = g, color = ChinoFg2, fontSize = 12.sp)
            }
        }
    }
}

/** Episodes accordion — one collapsible row per season, expanded into
 *  a vertical list of episodes with poster + title + overview. Mirrors
 *  chino-web's EpisodesList.tsx layout. */
@Composable
private fun EpisodesSection(
    listState: TitleListState,
    seasons: List<cloud.nalet.chino.mobile.data.api.Season>,
    baseUrl: String,
    streamToken: String,
    /** The page from the phone: its episodes' stills, and no server-only
     *  controls. */
    offline: OfflineDetail? = null,
    episodeWatched: Map<String, Boolean>,
    episodeResume: Map<String, EpisodeResume>,
    episodeViewings: Map<String, Viewings>,
    episodeAllAccounts: Map<String, Int>,
    /** When set, the season containing this episode is auto-expanded and the
     *  row is scrolled into view + highlighted (episode-detail redirect). */
    focusEpisodeId: String?,
    /** A phone's rows ([EpisodeRow]'s compact). */
    compact: Boolean,
    /** The episode whose press waits for the chosen device. */
    waitingFor: String? = null,
    onEpisodePlay: (String) -> Unit,
    onToggleEpisodeWatched: (episodeId: String, currentlyWatched: Boolean) -> Unit,
    onMarkEpisodeAgain: ((episodeId: String) -> Unit)?,
    onEpisodeAddToList: (String) -> Unit,
    /** An episode's menu, by its id and its code. */
    more: @Composable (id: String, name: String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // EpisodesList.tsx: `h2.text-2xl font-semibold`.
        Text(
            text = "Episodes",
            color = Color.White,
            fontSize = 24.sp,
            fontWeight = FontWeight.SemiBold,
            style = ChinoHeading,
        )
        seasons.forEach { season ->
            val containsFocus = focusEpisodeId != null && season.episodes.any { it.id == focusEpisodeId }
            // By its number, so what each season keeps (open or not) stays
            // its own when a refresh brings another season.
            key(season.season) {
                SeasonRow(
                    listState = listState,
                    season = season,
                    baseUrl = baseUrl,
                    streamToken = streamToken,
                    offline = offline,
                    episodeWatched = episodeWatched,
                    episodeResume = episodeResume,
                    episodeViewings = episodeViewings,
                    episodeAllAccounts = episodeAllAccounts,
                    focusEpisodeId = if (containsFocus) focusEpisodeId else null,
                    initiallyExpanded = containsFocus,
                    compact = compact,
                    waitingFor = waitingFor,
                    onEpisodePlay = onEpisodePlay,
                    onToggleEpisodeWatched = onToggleEpisodeWatched,
                    onMarkEpisodeAgain = onMarkEpisodeAgain,
                    onEpisodeAddToList = onEpisodeAddToList,
                    more = more,
                )
            }
        }
    }
}

@Composable
private fun SeasonRow(
    listState: TitleListState,
    season: cloud.nalet.chino.mobile.data.api.Season,
    baseUrl: String,
    streamToken: String,
    offline: OfflineDetail? = null,
    episodeWatched: Map<String, Boolean>,
    episodeResume: Map<String, EpisodeResume>,
    episodeViewings: Map<String, Viewings>,
    episodeAllAccounts: Map<String, Int>,
    focusEpisodeId: String?,
    initiallyExpanded: Boolean,
    compact: Boolean,
    waitingFor: String? = null,
    onEpisodePlay: (String) -> Unit,
    onToggleEpisodeWatched: (episodeId: String, currentlyWatched: Boolean) -> Unit,
    onMarkEpisodeAgain: ((episodeId: String) -> Unit)?,
    onEpisodeAddToList: (String) -> Unit,
    more: @Composable (id: String, name: String) -> Unit,
) {
    // Saveable: back on the page from the player, the season is open as it
    // was, and the page's scroll lands where it was.
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RectangleShape)
            .background(ChinoSurface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The name and the count on one line where they fit. At a large
            // font size the count moves under the name, whole - it never
            // breaks ("6 / episo / des") - and only a name too long for a
            // line of its own is cut short: cut beside the count it would
            // read "S…", whichever season it is.
            FlowRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Season ${season.season}",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
                // From the phone, which has only some of them: how many of
                // the season's are on it.
                val device = cloud.nalet.chino.mobile.ui.downloads.LocalDeviceKind.current
                Text(
                    text = when {
                        offline != null -> cloud.nalet.chino.mobile.data.downloads.episodesOnThePhoneLabel(episodesOnThePhone(season.episodes), device)
                        season.episodes.size == 1 -> "1 episode"
                        else -> "${season.episodes.size} episodes"
                    },
                    color = ChinoMuted,
                    fontSize = 14.sp,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
            }
            Icon(
                imageVector = if (expanded) Lucide.ChevronDown else Lucide.ChevronRight,
                contentDescription = if (expanded) "Collapse" else "Expand",
                tint = ChinoMuted,
                modifier = Modifier.size(20.dp),
            )
        }
        // All of the season's episodes at once, or how far it is on the
        // phone (ui/downloads) - not from the phone, which knows only the
        // episodes it has. Its left edge on the episodes' stills.
        if (offline == null) {
            SeasonDownloadControl(
                season = season.season,
                entries = fileEntries(season.episodes),
                expanded = expanded,
                modifier = Modifier.padding(start = EPISODE_ROW_PADDING, end = EPISODE_ROW_PADDING, bottom = 12.dp),
            )
        }
        if (expanded) {
            Column(modifier = Modifier.padding(bottom = 8.dp)) {
                // One entry per file: a file that holds several episodes is
                // one thing to play, a box around them (EpisodeRow's held).
                fileEntries(season.episodes).forEachIndexed { index, entry ->
                    val ep = entry.episode
                    // By its id, so what a row keeps stays its own.
                    key(ep.id) {
                        // Full-bleed 1dp separator between rows, matching web's
                        // `divide-y divide-[#21262d]` on the episodes card
                        // (EpisodesList.tsx). No divider above the first row.
                        if (index > 0) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(ChinoBorder2),
                            )
                        }
                        // Effective episode watched state: optimistic override
                        // (the user's tap this session) wins over the payload's
                        // watched_at. Mirrors chino-web's EpisodeRow.
                        // Watched and resume are the file's: chino-api keeps
                        // them the same for every episode it holds.
                        val epWatched = entry.ids.firstNotNullOfOrNull { episodeWatched[it] }
                            ?: entry.held.any { it.watchedAt != null }
                        EpisodeRow(
                            episode = ep,
                            held = entry.held,
                            lastEpisodeNumber = entry.last,
                            baseUrl = baseUrl,
                            streamToken = streamToken,
                            offline = offline,
                            watched = epWatched,
                            resume = entry.ids.firstNotNullOfOrNull { episodeResume[it] },
                            // The file's, as watched is: a play of it is a
                            // viewing of each episode it holds.
                            viewings = entry.ids.firstNotNullOfOrNull { episodeViewings[it] },
                            // Apart from this account's: an episode it never
                            // watched has a total too. The highest of the
                            // file's, never under this account's own.
                            allAccounts = entry.ids.mapNotNull { episodeAllAccounts[it] }.maxOrNull(),
                            focused = focusEpisodeId != null && focusEpisodeId in entry.ids,
                            compact = compact,
                            busy = waitingFor in entry.ids,
                            onClick = { onEpisodePlay(ep.id) },
                            onToggleWatched = { onToggleEpisodeWatched(ep.id, epWatched) },
                            onMarkAgain = onMarkEpisodeAgain?.let { again -> { again(ep.id) } },
                            inWatchlist = listState.inWatchlistOf(ep.id),
                            onToggleWatchlist = { listState.toggleWatchlist(ep.id) },
                            onAddToList = { onEpisodeAddToList(ep.id) },
                            // One for the file: its holder's.
                            more = more,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun EpisodeRow(
    episode: cloud.nalet.chino.mobile.data.api.Episode,
    /** The episodes the row's file holds: [episode], the holder, first. More
     *  than one makes the row a box around them - the file is the truth, the
     *  one thing that plays, named for them (S03E18–21) and as long as the
     *  file is; the episodes in it are listed by number and title, and none
     *  of them plays on its own. */
    held: List<cloud.nalet.chino.mobile.data.api.Episode> = listOf(episode),
    /** The last episode number the file holds (the range's end). */
    lastEpisodeNumber: Int? = null,
    baseUrl: String,
    streamToken: String,
    /** The page from the phone: the still from the phone, no watched or
     *  add-to-list chips. */
    offline: OfflineDetail? = null,
    watched: Boolean,
    /** Non-null when the continue-watching feed has this episode in
     *  progress — drives the thumbnail progress bar + "Resume" meta line.
     *  The row's plain tap is unchanged (the player auto-resumes). */
    resume: EpisodeResume? = null,
    /** How often and when the episode was watched, under its length (6.C27). */
    viewings: Viewings? = null,
    /** How often every account watched it (6.C29). */
    allAccounts: Int? = null,
    /** True when this row is the redirect target — highlighted (ChinoAccent
     *  ring + tint) and scrolled into view once per page. */
    focused: Boolean = false,
    /** A phone's row: a smaller still, and the title on a line of its own
     *  under the number and the runtime. The tablet's one line left a 360dp
     *  phone's title no room at all and wrapped a 320dp one's runtime a
     *  letter a line. */
    compact: Boolean = false,
    /** Its press waits for the chosen device: a loader over its still. */
    busy: Boolean = false,
    onClick: () -> Unit,
    onToggleWatched: () -> Unit,
    onMarkAgain: (() -> Unit)?,
    /** Whether the episode is in the Watchlist; the Watchlist toggled for it. */
    inWatchlist: Boolean = false,
    onToggleWatchlist: () -> Unit = {},
    onAddToList: () -> Unit = {},
    /** The row's menu, last in its actions line, by id and code. */
    more: @Composable (id: String, name: String) -> Unit = { _, _ -> },
) {
    // Effective resume duration: the continue-watching feed's duration when
    // it stamped one, else the episode's catalogue runtime (durationMs).
    // Null when neither exists — then the row shows a plain "Resume" line
    // and no bar (nothing to compute a fraction against).
    val several = held.size > 1
    // A file of several episodes is named for them all (S03E18–19), from the
    // phone too, where only its holder is listed.
    val epNum = episodeCode(episode.seasonNumber, episode.episodeNumber, lastEpisodeNumber.takeIf { several || (it ?: 0) > (episode.episodeNumber ?: 0) })
    // A download that waits for its check with the server does not play.
    val waitsForCheck = offline?.waitingForCheck?.contains(episode.id) == true
    // The entry's length is the file's: for a file of several, its measured
    // length where chino-api says it, else what its episodes' runtimes come to.
    val fileDurationMs: Long? = if (several) {
        episode.fileDurationMs ?: held.sumOf { it.durationMs ?: 0L }.takeIf { it > 0 }
    } else {
        episode.durationMs
    }
    val effectiveDurationSec: Int? = resume?.let { r ->
        if (r.durationSec > 0) r.durationSec
        else fileDurationMs?.let { (it / 1000L).toInt() }?.takeIf { it > 0 }
    }
    // Scroll the redirected episode into view within the detail's outer
    // verticalScroll. Once per page, not each time the row is composed: back
    // on the page from the player, it stays where it was scrolled.
    val bringIntoView = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    var broughtIntoView by rememberSaveable { mutableStateOf(false) }
    if (focused && !broughtIntoView) {
        LaunchedEffect(Unit) {
            bringIntoView.bringIntoView()
            broughtIntoView = true
        }
    }
    val rowModifier = Modifier
        .fillMaxWidth()
        .then(if (focused) Modifier.bringIntoViewRequester(bringIntoView) else Modifier)
        // A file of several episodes: a box, with room around it so its
        // border reads as a box and not as a row's divider.
        .then(if (several) Modifier.padding(EPISODE_BOX_INSET) else Modifier)
        .then(
            if (focused) {
                Modifier
                    .background(ChinoCloudBlue.copy(alpha = 0.12f))
                    .border(BorderStroke(1.dp, ChinoCloudBlue), RectangleShape)
            } else if (several) {
                Modifier
                    .background(ChinoBg2.copy(alpha = 0.6f))
                    .border(BorderStroke(1.dp, ChinoCloudBlue.copy(alpha = 0.5f)), RectangleShape)
            } else {
                Modifier
            },
        )
        // A download waiting for its check does not play: its control says why.
        .clickable(enabled = !waitsForCheck, onClick = onClick)
        .padding(
            horizontal = if (several) EPISODE_ROW_PADDING - EPISODE_BOX_INSET else EPISODE_ROW_PADDING,
            vertical = 12.dp,
        )
    // On a phone as wide as a phone's poster card.
    val stillWidth = if (compact) 128.dp else 160.dp
    // The still, with its progress bar: a status mark, nothing to press.
    val still: @Composable () -> Unit = {
        Box {
            Box(
                modifier = Modifier
                    .width(stillWidth)
                    .aspectRatio(16f / 9f)
                    .clip(RectangleShape)
                    .background(ChinoBg2),
            ) {
                AsyncImage(
                    model = if (offline != null) offline.stills[episode.id] else "$baseUrl/v1/items/${episode.id}/backdrop?stream=$streamToken",
                    contentDescription = episode.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                // In-progress rows: thin accent progress bar along the bottom of
                // the thumbnail (same idiom as the Continue Watching card
                // overlay). Canonical cross-client styling: 4dp, ChinoBorder
                // track, accent fill. Only rendered when an effective duration
                // exists to compute a fraction against.
                if (resume != null && effectiveDurationSec != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(4.dp)
                            .background(ChinoBorder),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(
                                    (resume.positionSec.toFloat() / effectiveDurationSec.toFloat())
                                        .coerceIn(0f, 1f),
                                )
                                .height(4.dp)
                                .background(ChinoCloudBlue),
                        )
                    }
                }
            }
            if (busy) {
                Box(modifier = Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), color = ChinoCloudBlue, strokeWidth = 2.dp)
                }
            }
            // Else nothing drawn over the still (the design system's title
            // actions): watched and add to list are in the row's actions line.
        }
    }
    val details: @Composable (Modifier) -> Unit = { modifier ->
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = modifier) {
            val epRuntimeMin = fileDurationMs?.let { ((it + 30_000L) / 60_000L).toInt() } ?: 0
            // What a box holds, in place of a title: so many episodes in one
            // file, each by its number and title. Text, not controls.
            val heldList: @Composable () -> Unit = {
                Text(
                    text = "${held.size} episodes · one file",
                    color = ChinoMuted,
                    fontSize = 12.sp,
                )
                held.forEach { e ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = e.episodeNumber?.toString().orEmpty(),
                            color = ChinoMuted,
                            fontSize = 12.sp,
                            textAlign = TextAlign.End,
                            modifier = Modifier.width(20.dp).alignByBaseline(),
                        )
                        Text(
                            text = e.title,
                            color = if (watched) ChinoMuted else Color.White,
                            fontSize = EPISODE_TITLE_SIZE,
                            fontWeight = FontWeight.Medium,
                            maxLines = if (compact) 2 else 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).alignByBaseline(),
                        )
                    }
                }
            }
            if (compact) {
                // A phone: the number, and the runtime at the trailing edge —
                // under it where even the two do not fit — then the title with
                // the column to itself, on up to two lines.
                if (epNum.isNotEmpty() || epRuntimeMin > 0) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        if (epNum.isNotEmpty()) {
                            Text(
                                text = epNum,
                                color = ChinoCloudBlue,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.align(Alignment.CenterVertically),
                            )
                        }
                        if (epRuntimeMin > 0) {
                            Text(
                                text = "${epRuntimeMin}m",
                                color = ChinoMuted,
                                fontSize = 12.sp,
                                modifier = Modifier.align(Alignment.CenterVertically),
                            )
                        }
                    }
                }
                if (several) {
                    heldList()
                } else {
                    Text(
                        text = episode.title,
                        color = if (watched) ChinoMuted else Color.White,
                        fontSize = EPISODE_TITLE_SIZE,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (epNum.isNotEmpty()) {
                        Text(text = epNum, color = ChinoCloudBlue, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        if (!several) Text(text = "·", color = ChinoMuted, fontSize = 13.sp)
                    }
                    if (several) {
                        Spacer(modifier = Modifier.weight(1f))
                    } else {
                        Text(
                            text = episode.title,
                            // Web dims a watched episode's title to #8b949e.
                            color = if (watched) ChinoMuted else Color.White,
                            fontSize = EPISODE_TITLE_SIZE,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    // Runtime pinned to the trailing edge (web's `ml-auto`); the
                    // title's weight(1f) above eats the slack between them.
                    if (epRuntimeMin > 0) {
                        Text(text = "${epRuntimeMin}m", color = ChinoMuted, fontSize = 12.sp)
                    }
                }
                if (several) heldList()
            }
            ViewedLines(
                viewings?.count ?: 0, viewings?.days.orEmpty(), size = 12.sp,
                allAccounts = allAccounts?.toDouble(),
            )
            // Subtle resume meta line for in-progress rows. Click behaviour
            // is unchanged — the row tap opens the player, which auto-resumes.
            // With a known (or runtime-fallback) duration: "Resume · Xm left"
            // (CEIL of remaining, floored at 1m); without one, a plain
            // "Resume" — there's nothing to compute remaining against.
            if (resume != null) {
                val remainingMin = effectiveDurationSec?.let { dur ->
                    ((dur - resume.positionSec + 59) / 60).coerceAtLeast(1)
                }
                // Dimmed as the film's Play is, for a download waiting for
                // its check: the row does not play.
                Text(
                    text = if (remainingMin != null) "Resume · ${remainingMin}m left" else "Resume",
                    color = ChinoCloudBlue,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.alpha(if (waitsForCheck) 0.4f else 1f),
                )
            }
            // A box lists its episodes; one episode's overview is not the file's.
            episode.overview?.takeIf { it.isNotBlank() && !several }?.let {
                Text(
                    text = it,
                    color = ChinoFg2,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    // The row's actions line, under the still and the text, across the
    // row's width: add to list and watched - the title actions, one action
    // tall, not from the phone - then the episode's own download control,
    // the file's for a box; wrapping between controls where the row is narrow.
    val download: @Composable () -> Unit = {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(TITLE_ACTION_GAP),
            verticalArrangement = Arrangement.spacedBy(TITLE_ACTION_GAP),
        ) {
            if (offline == null) {
                AddToListControl(inWatchlist = inWatchlist, onToggle = onToggleWatchlist, onChoose = onAddToList)
                WatchedButton(watched = watched, onToggle = onToggleWatched)
                if (watched && onMarkAgain != null) MarkAgainButton(onClick = onMarkAgain)
            }
            EpisodeDownloadControl(episode.id, fileDurationMs)
            more(episode.id, epNum.ifEmpty { episode.title })
        }
    }
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        // Large text on a narrow phone: the still above the text, which then
        // has the row's width. Beside the still the column was narrower than
        // a word of the title at 2x on a 320dp phone, and the word broke in
        // two ("Earthfal / l"). It stays beside the still while that leaves
        // the title six ems - a dozen letters or so - at the font size the
        // viewer set: the default on any phone, 1.3x from 360dp.
        val besideStill = maxWidth - EPISODE_ROW_PADDING * 2 - stillWidth - EPISODE_ROW_GAP
        val titleEm = with(LocalDensity.current) { EPISODE_TITLE_SIZE.toDp() }
        if (compact && besideStill < titleEm * 6) {
            Column(modifier = rowModifier, verticalArrangement = Arrangement.spacedBy(EPISODE_ROW_GAP)) {
                still()
                details(Modifier.fillMaxWidth())
                download()
            }
        } else {
            Column(modifier = rowModifier, verticalArrangement = Arrangement.spacedBy(EPISODE_ROW_GAP)) {
                Row(horizontalArrangement = Arrangement.spacedBy(EPISODE_ROW_GAP)) {
                    still()
                    details(Modifier.weight(1f))
                }
                download()
            }
        }
    }
}

/** An episode row's padding at its sides, the gap between its still and its
 *  text, and its title's size: what the text beside the still has room for
 *  (EpisodeRow). */
private val EPISODE_ROW_PADDING = 16.dp

/** The room around the box of a file that holds several episodes. */
private val EPISODE_BOX_INSET = 8.dp
private val EPISODE_ROW_GAP = 12.dp
private val EPISODE_TITLE_SIZE = 14.sp

/** "More like this" — horizontal poster shelf below the episodes
 *  accordion. Mirrors web's MoreLikeThis section. */
@Composable
private fun MoreLikeThisSection(
    items: List<Item>,
    baseUrl: String,
    streamToken: String,
    onItemClick: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // A MediaRow on the web: its `h2.text-2xl font-semibold`.
        Text(
            text = "More like this",
            color = Color.White,
            fontSize = 24.sp,
            fontWeight = FontWeight.SemiBold,
            style = ChinoHeading,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(items, key = { it.id }) { entry ->
                SimilarCard(
                    item = entry,
                    baseUrl = baseUrl,
                    streamToken = streamToken,
                    onClick = { onItemClick(entry.id) },
                )
            }
        }
    }
}

/** A card of "more like this"; internal for the test that holds an addon's
 *  section's cards as high as it, their words level with its (19.C20). */
@Composable
internal fun SimilarCard(
    item: Item,
    baseUrl: String,
    streamToken: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(168.dp)
            .clip(RectangleShape)
            .background(ChinoSurface)
            .clickable(onClick = onClick),
    ) {
        AsyncImage(
            model = "$baseUrl/v1/items/${item.id}/poster?stream=$streamToken",
            contentDescription = item.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .background(ChinoBg2),
        )
        // More like this's words, which an addon's section after it shares
        // (CardWords).
        val words = cardWords(CardPlace.MoreLikeThis)
        Column(modifier = Modifier.padding(words.padding)) {
            // MediaCard's h3 on the web: the heading face.
            Text(
                text = item.title,
                color = ChinoFg2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = words.title,
            )
            // year • rating, rating in blue — matches web MediaCard.tsx
            // L222-230 (the same card "More like this" reuses on web).
            YearAndRating(item.year, item.rating, words.line, gap = 6.dp, modifier = Modifier.padding(top = words.gap))
        }
    }
}
