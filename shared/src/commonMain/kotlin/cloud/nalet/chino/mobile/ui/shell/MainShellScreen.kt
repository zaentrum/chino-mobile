package cloud.nalet.chino.mobile.ui.shell

import androidx.compose.ui.graphics.RectangleShape

import cloud.nalet.chino.mobile.ui.theme.ChinoBg
import cloud.nalet.chino.mobile.ui.theme.ChinoBg2
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder2
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoDim
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoFg2
import cloud.nalet.chino.mobile.ui.theme.ChinoGreen
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import cloud.nalet.chino.mobile.ui.theme.ChinoRed
import cloud.nalet.chino.mobile.ui.theme.ChinoSurface
import cloud.nalet.chino.mobile.ui.theme.ChinoSurfaceHi

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import com.composables.icons.lucide.Bookmark
import com.composables.icons.lucide.Download
import com.composables.icons.lucide.Film
import com.composables.icons.lucide.House
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Search
import com.composables.icons.lucide.X
import com.composables.icons.lucide.Settings
import com.composables.icons.lucide.Tv
import com.composables.icons.lucide.User
import com.composables.icons.lucide.Zap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.repeatOnLifecycle
import cloud.nalet.chino.mobile.data.downloads.keepLooking
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.core.screen.ScreenKey
import cafe.adriel.voyager.core.screen.uniqueScreenKey
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.ui.devices.CloseControlsWhere
import cloud.nalet.chino.mobile.ui.devices.DevicesList
import cloud.nalet.chino.mobile.ui.devices.FootBar
import cloud.nalet.chino.mobile.ui.devices.closeDeviceList
import cloud.nalet.chino.mobile.ui.devices.deviceListOpen
import cloud.nalet.chino.mobile.data.addons.pagesInMenu
import cloud.nalet.chino.mobile.ui.addons.AddonPageScreen
import cloud.nalet.chino.mobile.ui.addons.contributionsView
import cloud.nalet.chino.mobile.ui.auth.SignOutQuestion
import cloud.nalet.chino.mobile.ui.auth.rememberSignOut
import cloud.nalet.chino.mobile.ui.detail.DetailScreen
import cloud.nalet.chino.mobile.ui.home.HomeSection
import cloud.nalet.chino.mobile.ui.notices.NoticesBell
import cloud.nalet.chino.mobile.ui.notices.NoticesScreen
import cloud.nalet.chino.mobile.ui.player.PlayerScreen
import cloud.nalet.chino.mobile.ui.profile.ProfileScreen
import cloud.nalet.chino.mobile.ui.profile.WatchHistoryScreen
import cloud.nalet.chino.mobile.ui.settings.SettingsSection
import cloud.nalet.chino.mobile.ui.zap.InstallZapPrefetcher
import cloud.nalet.chino.mobile.ui.zap.ZapSection
import cloud.nalet.chino.mobile.ui.zap.ZapAppStartWarm
import cloud.nalet.chino.mobile.ui.components.SystemBackHandler
import cloud.nalet.chino.mobile.ui.theme.ChinoMono
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.composables.icons.lucide.ArrowLeft
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics

/**
 * Main signed-in shell. Responsive split mirrors chino-web's tablet-vs-
 * phone breakpoint (Tailwind `md` ≈ 768px / ~600dp):
 *
 *   width >= 600dp  → vertical NavigationRail on the left + Header up top
 *                     (matches the web tablet/desktop layout the user
 *                     showed on the 5559 emulator).
 *   width <  600dp  → bottom NavigationBar + Header up top (matches the
 *                     web mobile layout the user showed on the 5555
 *                     emulator). Hero collapses to image-then-text
 *                     stack — driven by HeroBanner's own breakpoint.
 *
 * Icon family is the lucide-extended subset of Material outlined icons
 * (Home / Film / Tv / Settings / Bell / User) so the glyphs match
 * chino-web's lucide-react set as closely as the Material set allows.
 */
class MainShellScreen(
    /** The tab it opens on: Home, or the downloads when the server cannot
     *  be reached. */
    private val startSection: Section = Section.Home,
) : Screen {
    override val key: ScreenKey = uniqueScreenKey

    @Composable
    override fun Content() {
        val container = LocalAppContainer.current

        // Install the Zap client-side segment prefetcher at app-shell scope so
        // its on-disk cache + bridge handler exist BEFORE the user opens Zap
        // (Android = Media3 SimpleCache + CacheWriter; iOS = no-op). The Zap
        // ScreenModel drives it via ZapPrefetchBridge on feed-fill / settle; the
        // app-start warm below uses it too.
        InstallZapPrefetcher()
        // App-start warm: kick a lightweight prefetch of just the FIRST upcoming
        // Zap card once per process, so opening Zap is instant.
        androidx.compose.runtime.LaunchedEffect(Unit) { ZapAppStartWarm.warmOnce(container) }
        // Beside it, what the server offers and the account's Separate movies
        // and shows: settings and the watchlist draw them from their first
        // frame.
        androidx.compose.runtime.LaunchedEffect(Unit) { container.warmListsByKind() }
        // Drain crash reports a previous process wrote on its way down. Fired
        // here (not Application.onCreate) because the shell only composes once
        // signed in — POST /v1/feedback needs the bearer. Once per process;
        // files that fail to submit survive for the next launch.
        androidx.compose.runtime.LaunchedEffect(Unit) { container.bugReporter.flushPending() }
        // The server looked at every SERVER_LOOK_MS while the shell shows
        // and the app is in front: stopped, Home, Movies and Shows put the
        // banner over what they show and the bell goes; back, they ask again.
        val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
        androidx.compose.runtime.LaunchedEffect(lifecycle) {
            lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { container.serverReach.keepLooking() }
        }

        // Saveable: a title opened from Movies or Series covers the shell,
        // and Back lands on that tab again, not on Home. Voyager keeps a
        // screen's saveable state while it is in the stack, and the activity
        // keeps it through a recreation or the process being killed. Home
        // (replaceAll) starts a new shell, on Home.
        var section by rememberSaveable { mutableStateOf(startSection) }
        // Lifted search state — drives both the TopBar SearchField and
        // the SearchResultsSection. Non-empty query hides the active
        // section and shows results inline (mirroring chino-web, where
        // the search bar in the header overlays the page with results).
        // Saveable, as the tab is: back from a title opened from the
        // results, the search is as it was.
        var searchQuery by rememberSaveable { mutableStateOf("") }
        // Where settings and the downloads go back to: the screen they were
        // opened from (2.C3, 13.4), and where that one goes back to in turn
        // when it is the other of the two.
        var returnTo by rememberSaveable { mutableStateOf(Section.Home) }
        var under by rememberSaveable { mutableStateOf<Section?>(null) }
        // The field opened with the search icon on a phone (2.C3).
        var searching by rememberSaveable { mutableStateOf(false) }
        // A tap on a tab, a tap on × and typing, by the one rule (shellStep,
        // change 9.C11): a tab closes the search and the keyboard, × empties
        // the field and gives it the focus and the keyboard.
        val view = ShellView(section, searchQuery, returnTo, under, searching)
        val focus = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        val searchFocus = remember { FocusRequester() }
        val searchIconFocus = remember { FocusRequester() }
        val onInput: (ShellInput) -> Unit = { input ->
            // Zap is offered while the server can be reached (10.C21): back
            // doesn't offer it anew without it.
            val zapOffered = container.serverReach.state.value != cloud.nalet.chino.mobile.data.downloads.Reach.Unreachable
            val step = shellStep(ShellView(section, searchQuery, returnTo, under, searching), input, zapOffered)
            section = step.view.section
            searchQuery = step.view.query
            returnTo = step.view.returnTo
            under = step.view.under
            searching = step.view.searching
            when (step.keyboard) {
                Keyboard.Closes -> {
                    focus.clearFocus()
                    keyboard?.hide()
                }
                // In the press itself, so that a phone brings up its keyboard.
                Keyboard.Opens -> {
                    searchFocus.focusIfThere()
                    keyboard?.show()
                }
                Keyboard.ClosesToSearchIcon -> {
                    keyboard?.hide()
                    focus.clearFocus()
                    searchIconFocus.focusIfThere()
                }
                Keyboard.AsItIs -> Unit
            }
        }
        // Each tab's own saveable state - its scroll, a grid's filters - kept
        // while another tab or the search results show: back on a tab, it is
        // where it was left. The grids' models are the shell's
        // (BrowseSection), so their titles are there at once; Home and
        // Watchlist load theirs again and scroll back once they are in.
        // A tab pressed on a screen that keeps the frame over the shell - an
        // addon's page: that screen went, and the tab opens here.
        val tabs = LocalShellTabs.current
        androidx.compose.runtime.LaunchedEffect(tabs) {
            tabs.asked.collect { asked ->
                if (asked != null) {
                    tabs.asked.value = null
                    onInput(ShellInput.Tab(asked))
                }
            }
        }
        val tabStates = rememberSaveableStateHolder()
        BoxWithConstraints(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            val isWide = maxWidth >= 600.dp
            // A phone held sideways: wide, but its short side a phone's. A
            // tablet's short side is 600 dp or more (the computer's frame).
            val phoneSideways = isWide && minOf(maxWidth, maxHeight) < 600.dp
            // #150: lets a Home rail's "See all" tile switch the active
            // section (same path the bottom-nav / side-rail use).
            val onNavigateToSection: (String) -> Unit = { target ->
                when (target) {
                    "movies" -> section = Section.Movies
                    "series" -> section = Section.Series
                    // "manage home" of an empty home (change 4.C26).
                    "settings-home" -> {
                        container.settingsAtHome.value = true
                        section = Section.Settings
                    }
                    else -> section = Section.Home
                }
            }
            // Settings and the downloads on a phone: a screen in the frame,
            // with a back arrow and its name in place of the bar, the tabs
            // staying with none of them current (2.C3, 13.4); held sideways,
            // in the slimmer bar beside the rail (2.4.2, 13.4.2). The back
            // arrow goes back to where it was opened. On a tablet the bar
            // stays over them, settings is the rail's gear, and no back arrow
            // shows.
            val openedFromAView = view.section in OPENED_FROM_A_VIEW && !view.showsResults
            val backBarTitle = when (view.section) {
                Section.Settings -> SETTINGS_TITLE
                Section.Downloads -> DOWNLOADS_TITLE
                else -> null
            }?.takeIf { openedFromAView && (!isWide || phoneSideways) }
            // The field open across a phone's bar: its back arrow and the
            // phone's Back close it (2.C3, figure 9.6).
            val fieldOpen = !isWide && view.fieldOpen
            // The device's Back on settings or the downloads goes back to
            // where they were opened, at every width: it never leaves the app
            // from there.
            SystemBackHandler(enabled = openedFromAView || fieldOpen) { onInput(ShellInput.Back) }
            ShellLayout(
                isWide = isWide,
                currentTab = view.currentTab,
                onChange = { onInput(ShellInput.Tab(it)) },
                searchQuery = searchQuery,
                onSearchChange = { onInput(ShellInput.Typed(it)) },
                onSearchClear = { onInput(ShellInput.Clear) },
                searchFocus = searchFocus,
                onSettings = { onInput(ShellInput.Tab(Section.Settings)) },
                onDownloads = { onInput(ShellInput.Tab(Section.Downloads)) },
                backBar = backBarTitle?.let { it to { onInput(ShellInput.Back) } },
                slimBar = phoneSideways,
                fieldOpen = fieldOpen,
                // The field's state as it is at the moment it is asked: in the
                // press that opens or closes it, before the bar is drawn again.
                fieldOpenNow = { !isWide && (searching || searchQuery.isNotEmpty()) },
                onSearch = { onInput(ShellInput.Search) },
                onCloseSearch = { onInput(ShellInput.Back) },
                onHome = { onInput(ShellInput.Tab(Section.Home)) },
                searchIconFocus = searchIconFocus,
                zapShows = view.section == Section.Zap && !view.showsResults,
            ) {
                SectionContent(this@MainShellScreen, view, tabStates, container, onNavigateToSection, titled = backBarTitle == null, overTheTabs = !isWide)
            }
        }
    }
}

@Composable
private fun SectionContent(
    /** The shell itself: the screen its sections' models belong to. */
    screen: Screen,
    /** The tab that is open and the search's words. */
    view: ShellView,
    /** Keeps each tab's saveable state while it is not showing. */
    tabStates: SaveableStateHolder,
    container: cloud.nalet.chino.mobile.data.AppContainer,
    onNavigateToSection: (String) -> Unit,
    /** Settings and the downloads show their name over their page: false
     *  where the back bar has it (13.4.1). */
    titled: Boolean,
    /** The page sits over the tabs, which keep clear of the system's
     *  navigation bar themselves. */
    overTheTabs: Boolean,
) {
    val nav = LocalNavigator.currentOrThrow
    val onItemSelected: (String) -> Unit = { id -> nav.push(DetailScreen(id)) }
    val onPlay: (String) -> Unit = { id -> nav.push(PlayerScreen(itemId = id, fromStart = false)) }
    // When the search field has text, results take over the content
    // area, until a tab closes the search or the field is emptied.
    if (view.showsResults) {
        cloud.nalet.chino.mobile.ui.search.SearchResultsSection(
            container = container,
            query = view.query,
            onItemSelected = onItemSelected,
            onPersonSelected = { person ->
                nav.push(cloud.nalet.chino.mobile.ui.person.PersonScreen(person.id, person.name))
            },
        )
        return
    }
    when (view.section) {
        Section.Home -> tabStates.SaveableStateProvider(Section.Home.name) {
            HomeSection(
                container,
                onItemSelected = onItemSelected,
                onPlay = { id, fromStart -> nav.push(PlayerScreen(itemId = id, fromStart = fromStart)) },
                onNavigateToSection = onNavigateToSection,
                // The hero title's trailer, in the player's extra mode.
                onPlayTrailer = { id, extraId -> nav.push(PlayerScreen(itemId = id, extraId = extraId)) },
            )
        }
        // Zap in the frame, under the bar and over the tabs or beside the
        // rail (10.C1); not kept as the others are: it starts a new session
        // each time it shows.
        // Its foot keeps clear of the system's navigation bar, as it did
        // over the frame; over the tabs, they already do.
        Section.Zap -> Box(if (overTheTabs) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier) { ZapSection(onLeave = { onNavigateToSection("home") }) }
        Section.Movies -> tabStates.SaveableStateProvider(Section.Movies.name) {
            cloud.nalet.chino.mobile.ui.browse.BrowseSection(
                container = container,
                screen = screen,
                type = "movie",
                // The tab's own word.
                pageTitle = Section.Movies.label,
                onItemSelected = onItemSelected,
                onPlay = onPlay,
            )
        }
        Section.Series -> tabStates.SaveableStateProvider(Section.Series.name) {
            cloud.nalet.chino.mobile.ui.browse.BrowseSection(
                container = container,
                screen = screen,
                type = "series",
                pageTitle = Section.Series.label,
                onItemSelected = onItemSelected,
                onPlay = onPlay,
            )
        }
        Section.Watchlist -> tabStates.SaveableStateProvider(Section.Watchlist.name) {
            cloud.nalet.chino.mobile.ui.watchlist.WatchlistSection()
        }
        Section.Settings -> tabStates.SaveableStateProvider(Section.Settings.name) {
            SettingsSection(titled = titled)
        }
        Section.Downloads -> tabStates.SaveableStateProvider(Section.Downloads.name) {
            cloud.nalet.chino.mobile.ui.downloads.DownloadsSection(onPlay = onPlay, titled = titled)
        }
    }
}

/** A tab of the shell. The nav draws its [icon] alone, in the side rail and
 *  the bottom bar alike. [label] is the view's title on its page, and the
 *  rail's name for it for TalkBack and VoiceOver; [said] is the name the
 *  phone's tabs give it, lowercase (2.C3, section 2.8): neither is drawn
 *  in the nav. */
enum class Section(val label: String, val icon: ImageVector, val said: String) {
    // The views of the frame, then the two screens opened from the avatar's
    // menu. The tabs' order is [shellTabs]'s, as chino-web's nav and the
    // TV's rail: Home, Movies, Shows, Watchlist, Zap.
    Home("Home", Lucide.House, "home"),
    Movies("Movies", Lucide.Film, "movies"),
    // The word its screen uses (docs/chino words: one word for one thing):
    // "Shows", as chino-web's screen says it.
    Series("Shows", Lucide.Tv, "shows"),
    // Watchlist — the cross-platform hub of per-list poster shelves.
    Watchlist("Watchlist", Lucide.Bookmark, "watchlist"),
    // Zap — the vertical reels. Lucide Zap glyph matches chino-web's
    // ZapSection icon. The fifth tab and the rail's fifth item, while the
    // server can be reached (10.C1, 10.C21).
    Zap("Zap", Lucide.Zap, "zap"),
    // What is on the phone, to play without a connection: opened from the
    // avatar's menu where the platform keeps downloads ([downloadsOffered]),
    // never a tab.
    Downloads("Downloads", Lucide.Download, "downloads"),
    Settings("Settings", Lucide.Settings, "settings"),
}

/** The tabs, and the rail's items over its gear, in their order: home,
 *  movies, shows, watchlist and zap, as the web has them (2.C3). Zap while
 *  the server can be reached (10.C21), and while it is the [current] view:
 *  it doesn't go from under the person. */
@Composable
private fun shellTabs(current: Section?): List<Section> {
    val container = LocalAppContainer.current
    val reach by container.serverReach.state.collectAsState()
    val zap = reach != cloud.nalet.chino.mobile.data.downloads.Reach.Unreachable || current == Section.Zap
    return listOf(Section.Home, Section.Movies, Section.Series, Section.Watchlist) + listOfNotNull(Section.Zap.takeIf { zap })
}

/** Whether the avatar's menu offers the downloads ([downloadsInTheMenu]),
 *  as the app stands. */
@Composable
internal fun downloadsOffered(): Boolean {
    val container = LocalAppContainer.current
    val downloads = container.downloads ?: return false
    val onPhone by downloads.entries.collectAsState()
    val features by container.serverReach.features.collectAsState()
    return downloadsInTheMenu(phoneKeepsDownloads = true, serverOffers = features?.downloads, onThePhone = onPhone.size)
}

/** The rule the downloads' tab had, now the avatar's menu's (2.C3): where
 *  the platform keeps downloads, while the server offers them - or hasn't
 *  said yet - or something is on the phone. */
internal fun downloadsInTheMenu(phoneKeepsDownloads: Boolean, serverOffers: Boolean?, onThePhone: Int): Boolean =
    phoneKeepsDownloads && (serverOffers != false || onThePhone > 0)

/* ────────────────────────────  Layout  ──────────────────────────── */

/**
 * The shell's chrome around [content]: wide, the side rail at the left;
 * narrow, the bottom bar at the foot; the top bar over the content either
 * way. [content] has the same place in the composition in both, so a change
 * of width - a phone turned, the bottom bar giving way to the side rail -
 * keeps the section as it was: a grid its pages, filters and scroll. Two
 * layouts, each with the content in its own place, made it new on every
 * turn.
 */
@Composable
private fun ShellLayout(
    isWide: Boolean,
    /** The tab marked as the current one: none while the results show. */
    currentTab: Section?,
    onChange: (Section) -> Unit,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onSearchClear: () -> Unit,
    searchFocus: FocusRequester,
    onSettings: () -> Unit,
    onDownloads: () -> Unit,
    /** Settings or the downloads show as a screen in the frame: its bar's
     *  name and its back arrow. */
    backBar: Pair<String, () -> Unit>?,
    /** The back bar is a phone's held sideways: slimmer (2.4.2). */
    slimBar: Boolean,
    /** A phone's field is open across its bar. */
    fieldOpen: Boolean,
    fieldOpenNow: () -> Boolean,
    onSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onHome: () -> Unit,
    searchIconFocus: FocusRequester,
    /** Zap is what shows: no devices' bar over it. */
    zapShows: Boolean,
    content: @Composable () -> Unit,
) {
    // The avatar's menu, open or not, kept as the phone turns and the bar
    // changes (section 2.4.3).
    val menuOpen = remember { mutableStateOf(false) }
    FrameLayout(
        isWide = isWide,
        currentTab = currentTab,
        onChange = onChange,
        zapShows = zapShows,
        topBar = {
            when {
                backBar != null -> BackBar(title = backBar.first, onBack = backBar.second, slim = slimBar)
                isWide -> TopBar(
                    searchQuery = searchQuery,
                    onSearchChange = onSearchChange,
                    onSearchClear = onSearchClear,
                    searchFocus = searchFocus,
                    onSettings = onSettings,
                    onDownloads = onDownloads,
                    menuOpen = menuOpen,
                )
                else -> PhoneBar(
                    fieldOpen = fieldOpen,
                    fieldOpenNow = fieldOpenNow,
                    menuOpen = menuOpen,
                    searchQuery = searchQuery,
                    onSearchChange = onSearchChange,
                    onSearchClear = onSearchClear,
                    searchFocus = searchFocus,
                    searchIconFocus = searchIconFocus,
                    onSearch = onSearch,
                    onCloseSearch = onCloseSearch,
                    onHome = onHome,
                    onSettings = onSettings,
                    onDownloads = onDownloads,
                )
            }
        },
        content = content,
    )
}

/**
 * The frame around [content], with [topBar] over it: the shell's, or a
 * screen that keeps the frame and puts its own bar in place of the shell's -
 * an addon's page, with its back arrow and its name (19.5.3). Wide, the side
 * rail at the left; narrow, the tabs at the foot.
 */
@Composable
internal fun FrameLayout(
    isWide: Boolean,
    /** The tab marked as the current one: none while the results or a page show. */
    currentTab: Section?,
    onChange: (Section) -> Unit,
    topBar: @Composable () -> Unit,
    zapShows: Boolean = false,
    content: @Composable () -> Unit,
) {
    // While the list of devices lies over the page, a screen reader reads the
    // list, not what is under it.
    val covered = deviceListOpen()
    val closeList = closeDeviceList()
    // Zap plays here: asked for from outside the app's pages, the controls
    // can be opened over it too.
    CloseControlsWhere(playsHere = zapShows)
    // A tab pressed beside the list closes it.
    val change: (Section) -> Unit = {
        closeList()
        onChange(it)
    }
    Row(modifier = Modifier.fillMaxSize()) {
        if (isWide) SideRail(active = currentTab, onChange = change)
        Column(modifier = Modifier.fillMaxHeight().weight(1f)) {
            // The list of devices lies over the page and its bar, above the
            // tabs and beside the rail.
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                Column(modifier = Modifier.fillMaxSize().then(if (covered) Modifier.clearAndSetSemantics {} else Modifier)) {
                    topBar()
                    Box(modifier = Modifier.fillMaxWidth().weight(1f)) { content() }
                    // The bar of what plays elsewhere, or while casting:
                    // above the bottom navigation, never over it; wide, at
                    // the foot of the content.
                    FootBar(padNavigationBar = isWide, onZap = zapShows)
                }
                DevicesList(padNavigationBar = isWide)
            }
            if (!isWide) BottomNav(active = currentTab, onChange = change)
        }
    }
}

/* ────────────────────────────  Wide: side rail  ──────────────────────────── */

// BringIntoViewRequester is experimental in Compose Foundation 1.7.
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SideRail(active: Section?, onChange: (Section) -> Unit) {
    // Flat canvas chrome with a 1dp #30363D *right-edge-only* divider —
    // matches chino-web exactly (`aside.border-r border-[#30363d]`).
    // The divider is a structural 1dp Box pinned to the right edge of an
    // outer wrapper Row, mirroring the TopBar's structural bottom
    // divider so the corner where rail + topbar meet aligns
    // pixel-perfectly via the layout system (drawBehind on adjacent
    // chrome would land at slightly different float positions).
    val dividerColor = ChinoBorder
    Row(
        modifier = Modifier
            .width(80.dp)
            .fillMaxHeight()
            .background(ChinoBg2),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                // Top inset = statusBars ONLY (matches the sibling TopBar
                // which also uses statusBars). Bottom inset = NONE —
                // chino-web pins the Settings cell at the very bottom
                // of the rail (y=720 in an 800-tall rail = 80dp from
                // bottom = 16 padding + 48 button + 16 padding). Adding
                // navigationBars bottom-padding here pushed Settings up
                // by the gesture-pill height (~24dp), so the gear icon
                // ended up at a higher Y than web. Settings can sit
                // behind the gesture pill — it's still visible and
                // tappable above the system pill.
                .windowInsetsPadding(WindowInsets.statusBars)
                // The tabs, Settings with them, one group of selectable
                // items to TalkBack and VoiceOver.
                .selectableGroup(),
        ) {
        // Logo cell: 64dp tall, matches header height. CDP-verified web
        // structure: `<div class="h-16 flex items-center justify-center
        // border-b border-[#30363d]">` — bottom-edge-only divider.
        // Implemented as a Column with a 63dp content box + a 1dp Box
        // divider rather than drawBehind/border: empirically the
        // drawBehind approach landed the line ~11dp above where the
        // sibling TopBar's drawBehind put its line, even though the
        // modifier math says they should be equal. Structural 1dp Box
        // = layout-system-guaranteed alignment, no float rounding or
        // anti-aliasing drift at the rail/topbar corner.
        Column(modifier = Modifier.fillMaxWidth().height(64.dp)) {
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                // chino-web's logo button is `w-12 h-12` (48px) but the
                // SVG inside renders the `>c` glyph at effective fontSize
                // ~27px (viewBox 64, text fontSize 36 → 36 * 48/64). What
                // the eye reads is the GLYPH size, not the button box.
                // LogoMark's multiplier is 0.72, so to land at a ~26sp
                // glyph (matching web's 27px effective height) we want
                // sizeDp = 36 → fontSize = 25.92sp. Previous sizeDp=48
                // produced ~34.5sp — visibly heavier than web. Previous
                // sizeDp=24 was ~17sp — about half.
                LogoMark(sizeDp = 36)
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(ChinoBorder),
            )
        }
        // Same order as web/TV + the bottom nav: Home, Movies, Series,
        // Watchlist, Zap (Settings is pinned separately below).
        val tabs = shellTabs(active)
        // Where the tabs don't fit the rail's height - a phone on its side
        // leaves the rail some 360 dp, and the logo, the five tabs and
        // Settings take 432 - their column scrolls, each tab still 48 dp,
        // none lost under Settings or squeezed, and the open one is scrolled
        // into view. Where they fit there is nothing to scroll: the scroll
        // is off and the rail is as it was.
        val tabScroll = rememberScrollState()
        val tabInView = remember(tabs) { tabs.associateWith { BringIntoViewRequester() } }
        // maxValue is how far the column overflows, known once it is laid
        // out (Int.MAX_VALUE until then): keyed on it, the open tab comes
        // into view after the layout that shows it short - the phone turned,
        // a window made smaller - and when another tab opens. Scrolled by
        // hand, the column stays where it was left.
        LaunchedEffect(active, tabScroll.maxValue) {
            if (tabScroll.maxValue in 1 until Int.MAX_VALUE) tabInView[active]?.bringIntoView()
        }
        Column(
            // CDP-verified: web nav has `px-4 pt-4 space-y-2` — top + sides
            // padding, NO bottom padding (Settings cell handles bottom).
            // Previous `vertical = 16.dp` added a 16dp gap that doesn't
            // exist on web. The padding is inside the scroll: it scrolls
            // with the tabs.
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(tabScroll, enabled = tabScroll.maxValue > 0)
                .padding(start = 16.dp, end = 16.dp, top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            tabs.forEach { s ->
                RailButton(
                    section = s,
                    isActive = s == active,
                    onClick = { onChange(s) },
                    modifier = Modifier.bringIntoViewRequester(tabInView.getValue(s)),
                )
            }
        }
            Box(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                RailButton(
                    section = Section.Settings,
                    isActive = active == Section.Settings,
                    onClick = { onChange(Section.Settings) },
                )
            }
        }
        // Structural right-edge divider — fillMaxHeight so it spans the
        // full rail (background to background to gesture-pill), 1dp wide.
        // Lays out at the rail Row's right edge automatically; the
        // bottom of TopBar's divider Box terminates exactly where this
        // vertical divider crosses it, forming a clean L corner.
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(1.dp)
                .background(dividerColor),
        )
    }
}

@Composable
private fun RailButton(section: Section, isActive: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    // Active slot uses #161B22 — stands out against the canvas-color rail
    // (#0D1117). The accent strip in App.kt's Content() root uses the same
    // colour, so the whole chrome reads as a single elevation family.
    // Icon only, as the web's rail: the tab's name is its icon's
    // description, and the open tab says it is selected.
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(RectangleShape)
            .background(if (isActive) ChinoSurface else Color.Transparent)
            .selectable(selected = isActive, onClick = onClick, role = Role.Tab),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = section.icon,
            contentDescription = section.label,
            tint = if (isActive) ChinoCloudBlue else ChinoMuted,
            modifier = Modifier.size(24.dp),
        )
    }
}

/* ────────────────────────────  Narrow: bottom bar  ──────────────────────────── */

@Composable
private fun BottomNav(active: Section?, onChange: (Section) -> Unit) {
    // Top-edge-only divider — structural 1dp Box (same pattern as the
    // TopBar bottom divider) so layout pins it pixel-perfectly. The
    // outer Column carries the canvas bg + edge-to-edge background; the
    // inner Row holds the icon cluster + navigationBars inset.
    val dividerColor = ChinoBorder
    Column(modifier = Modifier.fillMaxWidth().background(ChinoBg2)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(dividerColor),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .height(PHONE_BAR - 1.dp)
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Settings and the downloads open from the avatar's menu (2.C3).
            shellTabs(active).forEach { s ->
                BottomNavItem(
                    section = s,
                    isActive = s == active,
                    onClick = { onChange(s) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/**
 * One tab of the bottom bar: its icon alone, as the side rail's, no label
 * under it. The tab's name is the icon's description (TalkBack, VoiceOver),
 * lowercase (2.C3); the open tab is blue, with a blue bar on its top edge so
 * that it doesn't show by colour alone, and says it is selected. The cell is
 * the bar's height and an equal share of its width — 72 dp on a 360 dp phone
 * — so a touch anywhere on the bar lands on a tab.
 */
@Composable
private fun BottomNavItem(section: Section, isActive: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(RectangleShape)
            .drawBehind { if (isActive) drawRect(ChinoCloudBlue, size = androidx.compose.ui.geometry.Size(size.width, CURRENT_TAB_BAR.toPx())) }
            .selectable(selected = isActive, onClick = onClick, role = Role.Tab),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = section.icon,
            contentDescription = section.said,
            tint = if (isActive) ChinoCloudBlue else ChinoMuted,
            modifier = Modifier.size(22.dp),
        )
    }
}

/** The current tab's bar along its top edge (figure 2.8). */
private val CURRENT_TAB_BAR = 2.dp

/** Settings' name in its bar on a phone (figure 16.8). */
internal const val SETTINGS_TITLE = "settings"

/** The downloads' name in their bar on a phone, as settings' (figure 16.8). */
internal const val DOWNLOADS_TITLE = "downloads"

/** The back arrow's name for a screen reader. */
internal const val BACK = "back"

/** A phone's bar and its tabs, each with its 1 dp rule (figure 2.8). */
internal val PHONE_BAR = 56.dp

/** The bar of a phone held sideways, slimmer (2.4.2, figure 2.10). */
internal val PHONE_BAR_SIDEWAYS = 48.dp

/** What a finger touches in them, at least (section 2.4.1). */
internal val TOUCH = 48.dp

/** The avatar in a phone's bar (figure 2.8). */
internal val PHONE_AVATAR = 28.dp

/** The words of a phone's bar (2.8, 9.9). */
internal const val PRODUCT_NAME = "chino"
internal const val SEARCH = "search"
internal const val CLOSE_SEARCH = "close search"
internal const val PHONE_PLACEHOLDER = "search…"

/** Gives the focus to what [this] is on, where it is drawn: the field or the
 *  search icon may not be, at another width. */
private fun FocusRequester.focusIfThere() {
    runCatching { requestFocus() }
}

/**
 * What is not [shown] stays drawn and composed, hidden from sight and from a
 * screen reader; what lies over it takes the finger.
 */
private fun Modifier.shownWhen(shown: Boolean): Modifier =
    if (shown) {
        // Every touch on it is its own: none falls through to the layer under it.
        this.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
    } else {
        this.graphicsLayer { alpha = 0f }.clearAndSetSemantics {}
    }

/**
 * Two layers of one size, the higher of the two and at least as high as
 * [modifier] asks: [firstOnTop] puts the first over the second, else the
 * second over the first. The one on top takes every touch on it, so none
 * reaches the one under it.
 */
@Composable
private fun OneOverTheOther(modifier: Modifier, firstOnTop: Boolean, content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content = content, modifier = modifier) { layers, constraints ->
        val width = constraints.maxWidth
        val height = maxOf(constraints.minHeight, layers.maxOf { it.maxIntrinsicHeight(width) })
        val placed = layers.map { it.measure(androidx.compose.ui.unit.Constraints.fixed(width, height)) }
        layout(width, height) {
            val order = if (firstOnTop) placed.reversed() else placed
            order.forEach { it.place(0, 0) }
        }
    }
}

/**
 * A phone's bar held upright (section 2.4.1, figure 2.8; change 2.C3): chino
 * led by the design system's chevron, which leads home; the search icon; the
 * bell; the avatar and its menu. 56 dp high with its rule, everything in it
 * answering on 48 dp. The search icon opens the field across the whole bar
 * with a back arrow (figure 9.6), which closes it.
 */
@Composable
private fun PhoneBar(
    fieldOpen: Boolean,
    fieldOpenNow: () -> Boolean,
    menuOpen: androidx.compose.runtime.MutableState<Boolean>,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onSearchClear: () -> Unit,
    searchFocus: FocusRequester,
    searchIconFocus: FocusRequester,
    onSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onHome: () -> Unit,
    onSettings: () -> Unit,
    onDownloads: () -> Unit,
) {
    val nav = LocalNavigator.currentOrThrow
    val container = LocalAppContainer.current
    val activeAccount by container.accountStore.activeAccount.collectAsState(initial = null)
    val signOut = rememberSignOut()
    SignOutQuestion(signOut)
    var barFoot by remember { mutableFloatStateOf(Float.NaN) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ChinoBg2)
            .onGloballyPositioned { barFoot = it.boundsInRoot().bottom },
    ) {
        // Two layers, both drawn and composed: the field with its back arrow,
        // and chino, the search icon, the bell and the avatar. The one that
        // shows lies over the other, which is hidden from sight, from a
        // screen reader and from a finger; so a press gives the focus to the
        // field, or back to the search icon, at once, in its own handler.
        OneOverTheOther(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .heightIn(min = PHONE_BAR - 1.dp),
            firstOnTop = fieldOpen,
        ) {
            Row(
                modifier = Modifier.shownWhen(fieldOpen).padding(start = 2.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(TOUCH)
                        .focusProperties { canFocus = fieldOpenNow() }
                        .clickable(role = Role.Button, onClick = onCloseSearch)
                        .semantics { contentDescription = CLOSE_SEARCH },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(imageVector = Lucide.ArrowLeft, contentDescription = null, tint = ChinoFg, modifier = Modifier.size(20.dp))
                }
                SearchField(
                    modifier = Modifier.weight(1f),
                    query = searchQuery,
                    onChange = onSearchChange,
                    onClear = onSearchClear,
                    focus = searchFocus,
                    placeholder = PHONE_PLACEHOLDER,
                    canFocus = fieldOpenNow,
                )
            }
            Row(
                modifier = Modifier.shownWhen(!fieldOpen).padding(start = 4.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                // chino takes the room the controls leave: past twice the
                // text size it is cut at its end, never a control.
                ProductName(onClick = onHome, modifier = Modifier.weight(1f, fill = false))
                Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(TOUCH)
                        .focusProperties { canFocus = !fieldOpenNow() }
                        .focusRequester(searchIconFocus)
                        .clickable(role = Role.Button, onClick = onSearch)
                        .semantics { contentDescription = SEARCH },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(imageVector = Lucide.Search, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
                NoticesBell(onClick = { nav.push(NoticesScreen()) }, touch = TOUCH)
                val acct = activeAccount
                if (acct != null) {
                    AvatarMenu(
                        displayName = acct.displayName,
                        email = acct.email,
                        pages = pagesInMenu(contributionsView().contributions),
                        onAccount = { nav.push(ProfileScreen()) },
                        onSettings = onSettings,
                        // Under account, where the platform keeps downloads
                        // and the rule the downloads' tab had holds.
                        onDownloads = onDownloads.takeIf { downloadsOffered() },
                        onWatchHistory = { nav.push(WatchHistoryScreen()) },
                        onPage = { page -> nav.push(AddonPageScreen(page.addon, page.key)) },
                        onSignOut = signOut::press,
                        signOutEnabled = !signOut.running,
                        size = PHONE_AVATAR,
                        touch = TOUCH,
                        barFoot = barFoot,
                        openState = menuOpen,
                    )
                } else {
                    // While the account loads, as the wide bar has it.
                    IconCell(icon = Lucide.User, contentDescription = "Account", size = TOUCH)
                }
                }
            }
        }
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(ChinoBorder))
    }
}

/** chino, led by the design system's chevron, in the monospace face: it leads
 *  home (2.8), as the mark ">c" does on a computer. */
@Composable
private fun ProductName(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .heightIn(min = TOUCH)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        DsChevron(modifier = Modifier.size(16.dp))
        Text(text = PRODUCT_NAME, color = ChinoFg2, fontSize = 18.sp, fontWeight = FontWeight.Bold, style = ChinoMono, maxLines = 1)
    }
}

/** The design system's chevron: a blue stroke, M2 2 L11 9 L2 16 on 14 × 18,
 *  3 wide. */
@Composable
private fun DsChevron(modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier = modifier) {
        val scale = minOf(size.width / 14f, size.height / 18f)
        val dx = (size.width - 14f * scale) / 2f
        val dy = (size.height - 18f * scale) / 2f
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(dx + 2f * scale, dy + 2f * scale)
            lineTo(dx + 11f * scale, dy + 9f * scale)
            lineTo(dx + 2f * scale, dy + 16f * scale)
        }
        drawPath(path, ChinoCloudBlue, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3f * scale))
    }
}

/**
 * The bar of a screen opened from a view on a phone held upright, in place of
 * the top bar (section 2.4.1, figure 16.8): the back arrow, 48 dp to touch,
 * and the screen's [title], in the monospace voice; one heading for a screen
 * reader.
 */
@Composable
private fun BackBar(title: String, onBack: () -> Unit, slim: Boolean = false) {
    Column(modifier = Modifier.fillMaxWidth().background(ChinoBg2)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .heightIn(min = (if (slim) PHONE_BAR_SIDEWAYS else PHONE_BAR) - 1.dp)
                .padding(start = 2.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clickable(role = Role.Button, onClick = onBack)
                    .semantics { contentDescription = BACK },
                contentAlignment = Alignment.Center,
            ) {
                Icon(imageVector = Lucide.ArrowLeft, contentDescription = null, tint = ChinoFg, modifier = Modifier.size(20.dp))
            }
            Text(
                text = title,
                color = ChinoFg,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                style = ChinoMono,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
        }
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(ChinoBorder))
    }
}

/* ───────────────────────────────  Top bar  ─────────────────────────────── */

@Composable
private fun TopBar(
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onSearchClear: () -> Unit,
    searchFocus: FocusRequester,
    onSettings: () -> Unit,
    onDownloads: () -> Unit,
    menuOpen: androidx.compose.runtime.MutableState<Boolean>,
) {
    val nav = LocalNavigator.currentOrThrow
    // Read the active account hot-flow so the top-right avatar reflects the
    // current user (initial set by an off-main snapshot read at App-root
    // mount time — see App.kt's produceState). collectAsState here is safe
    // because by the time this composable is composed the AppContainer's
    // lazy graph has already materialised on Dispatchers.Default during
    // boot, so the first subscriber doesn't pay a keystore round-trip.
    val container = LocalAppContainer.current
    val activeAccount by container.accountStore.activeAccount.collectAsState(initial = null)
    val signOut = rememberSignOut()
    SignOutQuestion(signOut)
    // Where the bar ends: the avatar's menu opens under it.
    var barFoot by remember { mutableFloatStateOf(Float.NaN) }
    // Edge-to-edge: dark canvas reaches the very top of the screen
    // (background painted on the outer Column so it covers the
    // status-bar inset area too), the visible 64dp content row sits
    // below the inset, and a structural 1dp Box at the column's bottom
    // is the divider. Switched to a structural divider Box (instead of
    // drawBehind on the Row) because the drawBehind approach landed the
    // line ~11dp above the sibling SideRail's logo-cell divider —
    // structural Box-as-divider lets the layout system pin both to the
    // exact same Y so the rail/topbar corner reads as one clean L.
    val dividerColor = ChinoBorder
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ChinoBg2)
            .onGloballyPositioned { barFoot = it.boundsInRoot().bottom },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .heightIn(min = 63.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            // CDP-verified: web TopBar has the SearchField filling the
            // remaining width, then a 24dp gap to the right cluster,
            // then 16dp between bell and avatar inside that cluster
            // (web: `ml-6` + `gap-4`). Previous uniform 12dp gap put bell
            // too close to search and avatar too close to bell.
        ) {
            // Web caps the search pill at max-w-xl (36rem = 576dp). The pill
            // lives in a weight(1f) Box so it (a) shrinks on a narrow phone to
            // leave room for the bell + avatar — a bare fillMaxWidth() here ate
            // the whole row and pushed the icons off the right edge in portrait
            // — and (b) on wide layouts caps at 576dp left-aligned, the Box's
            // leftover space acting as the spacer so the icon cluster hugs the
            // right edge (matches web's ml-auto search + right-aligned actions).
            Box(modifier = Modifier.weight(1f)) {
                SearchField(
                    modifier = Modifier.widthIn(max = 576.dp).fillMaxWidth(),
                    query = searchQuery,
                    onChange = onSearchChange,
                    onClear = onSearchClear,
                    focus = searchFocus,
                )
            }
            Row(
                modifier = Modifier.padding(start = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // What addons told the person, counted — where they look
                // first. No bell on a server whose notices are not available.
                NoticesBell(onClick = { nav.push(NoticesScreen()) })
                val acct = activeAccount
                if (acct != null) {
                    AvatarMenu(
                        displayName = acct.displayName,
                        email = acct.email,
                        pages = pagesInMenu(contributionsView().contributions),
                        onAccount = { nav.push(ProfileScreen()) },
                        onSettings = onSettings,
                        // Under account, where the platform keeps downloads
                        // and the rule the downloads' tab had holds.
                        onDownloads = onDownloads.takeIf { downloadsOffered() },
                        onWatchHistory = { nav.push(WatchHistoryScreen()) },
                        onPage = { page -> nav.push(AddonPageScreen(page.addon, page.key)) },
                        onSignOut = signOut::press,
                        signOutEnabled = !signOut.running,
                        barFoot = barFoot,
                        openState = menuOpen,
                    )
                } else {
                    IconCell(icon = Lucide.User, contentDescription = "Account")
                }
            }
        }
        // Structural divider Box — lays out at exactly the bottom of the
        // 63dp content row, no float drift. Aligns pixel-perfectly with
        // the SideRail's logo-cell divider because both are 1dp Boxes at
        // the bottom of identical-height (64dp total) content columns.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(dividerColor),
        )
    }
}

@Composable
private fun SearchField(
    modifier: Modifier = Modifier,
    query: String,
    onChange: (String) -> Unit,
    onClear: () -> Unit,
    /** Gives the field the focus, and the keyboard with it. */
    focus: FocusRequester,
    placeholder: String = "Search movies, shows…",
    /** Whether it may have the focus, asked as the focus is given. */
    canFocus: () -> Boolean = { true },
) {
    // Real text input — drives SearchResultsSection inline (chino-web's
    // inline-search behaviour). Clearing the query reverts the main
    // content area to the active section (Home/Movies/etc).
    Row(
        modifier = modifier
            .heightIn(min = 42.dp)
            .clip(RectangleShape)
            .background(ChinoSurface)
            .border(width = 1.dp, color = ChinoBorder, shape = RectangleShape)
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Lucide.Search,
            contentDescription = null,
            tint = ChinoFg2,
            modifier = Modifier.size(20.dp),
        )
        androidx.compose.foundation.text.BasicTextField(
            value = query,
            onValueChange = onChange,
            singleLine = true,
            // The style around it, so the query is Inter as its placeholder
            // is: a bare TextStyle drew it in the platform's font.
            textStyle = androidx.compose.material3.LocalTextStyle.current.copy(
                color = ChinoFg2,
                fontSize = 16.sp,
                lineHeight = 24.sp,
            ),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(ChinoCloudBlue),
            decorationBox = { inner ->
                if (query.isEmpty()) {
                    Text(
                        text = placeholder,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        color = ChinoMuted,
                        fontSize = 16.sp,
                        lineHeight = 24.sp,
                    )
                }
                inner()
            },
            modifier = Modifier.weight(1f).focusProperties { this.canFocus = canFocus() }.focusRequester(focus),
        )
        // Clear-X — only when the field has text. Tap clears the query
        // and reverts the content area to the active section; the field
        // stays open, with the keyboard, for other words.
        if (query.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(RectangleShape)
                    .clickable(onClick = onClear),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Lucide.X,
                    contentDescription = "Clear",
                    tint = ChinoMuted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun IconCell(icon: ImageVector, contentDescription: String, onClick: () -> Unit = {}, size: Dp = 36.dp) {
    // CDP-verified: chino-web's header icon button is
    //   `<button class="p-2 text-[#c9d1d9] hover:bg-[#161b22] rounded-lg">`
    // size 36×36 (8px padding around a 20×20 svg), bg transparent
    // (hover-only #161B22), 8px corner radius — NOT a filled circle.
    // Foreground stays white per user direction.
    Box(
        modifier = Modifier
            .size(size)
            .clip(RectangleShape)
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

@Composable
private fun Placeholder(text: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text = text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
