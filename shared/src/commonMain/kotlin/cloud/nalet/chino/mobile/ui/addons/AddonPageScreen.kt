package cloud.nalet.chino.mobile.ui.addons

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.core.screen.ScreenKey
import cafe.adriel.voyager.core.screen.uniqueScreenKey
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.addons.AddonRoute
import cloud.nalet.chino.mobile.data.addons.BLOCKS_AFTER_MS
import cloud.nalet.chino.mobile.data.addons.BarName
import cloud.nalet.chino.mobile.data.addons.Contribution
import cloud.nalet.chino.mobile.data.addons.ContributionContent
import cloud.nalet.chino.mobile.data.addons.HEADING_DOT
import cloud.nalet.chino.mobile.data.addons.PageLookup
import cloud.nalet.chino.mobile.data.addons.Place
import cloud.nalet.chino.mobile.data.addons.ScopeTimers
import cloud.nalet.chino.mobile.data.addons.Shown
import cloud.nalet.chino.mobile.data.addons.Slot
import cloud.nalet.chino.mobile.data.addons.Timers
import cloud.nalet.chino.mobile.data.addons.barName
import cloud.nalet.chino.mobile.data.addons.blocksAfter
import cloud.nalet.chino.mobile.data.addons.pageLookup
import cloud.nalet.chino.mobile.ui.shell.FrameLayout
import cloud.nalet.chino.mobile.ui.shell.LocalShellTabs
import cloud.nalet.chino.mobile.ui.shell.MainShellScreen
import cloud.nalet.chino.mobile.ui.shell.Section
import cloud.nalet.chino.mobile.ui.theme.ChinoBg2
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoMono
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.Lucide
import kotlinx.coroutines.launch

/*
 * An addon's page on a phone (docs/chino, addons in the apps, 19.5.3 to
 * 19.5.5): a page of the addon's own - rows of cards, or a list - or a page
 * for one thing, in the frame. The tabs or the rail stay, none of them
 * current; the back arrow and the page's name take the bar's place - the
 * addon's name and the page's title, or the addon's name over a page for one
 * thing (figures 19.8, 19.9, 19.12 and 19.15). A tab goes back to the shell
 * and opens there. A list's rows and a page for one thing offer the addon's
 * actions (19.7, figures 19.19 and 19.20; AddonActions.kt).
 *
 * The page is looked up in the person's list of the connected server. While
 * the list is still asked for, it waits as a page loads; where the list
 * couldn't be read, it couldn't load. Once the list is known without it, or
 * its read answers that it is gone - switched off, or the addon removed - the
 * app goes back one step, and the list is asked again, so the page leaves
 * the avatar's menu (19.12).
 */

/** An addon's page over the screen that opened it: [pageAddon]'s
 *  contribution [pageKey], and for a page for one thing the [pageValues]
 *  that opened it. */
class AddonPageScreen(
    private val pageAddon: String,
    private val pageKey: String,
    private val pageValues: Map<String, String> = emptyMap(),
) : Screen {
    override val key: ScreenKey = uniqueScreenKey

    @Composable
    override fun Content() {
        val nav = LocalNavigator.currentOrThrow
        val tabs = LocalShellTabs.current
        AddonPage(
            route = AddonRoute(pageAddon, pageKey, pageValues),
            onBack = { nav.pop() },
            onTab = { section ->
                tabs.asked.value = section
                nav.popUntil { it is MainShellScreen }
            },
        )
    }
}

/** The timers a page waits on for its list, and a group of search for its
 *  answer: the app's, or a test's clock. */
internal val LocalPageTimers = staticCompositionLocalOf<Timers?> { null }

/** A page's room on each side. */
private val PAGE_PADDING = 16.dp

/** A page's cards, as wide as a title page's rows'. */
private val PAGE_CARD_WIDTH = 168.dp

/**
 * The page of [route] in the frame: [onBack] goes one step back - the back
 * arrow, and the page once it is gone - and [onTab] opens a tab of the
 * shell. Once gone, the page leaves once, however often it is told.
 */
@Composable
fun AddonPage(route: AddonRoute, onBack: () -> Unit, onTab: (Section) -> Unit) {
    val container = LocalAppContainer.current
    val view = contributionsView()
    val lookup = pageLookup(view.contributions, route, view.known)
    val back by rememberUpdatedState(onBack)
    var left by remember { mutableStateOf(false) }
    val gone: () -> Unit = {
        if (!left) {
            left = true
            // Asked again beyond the page, so that it leaves the avatar's
            // menu.
            container.appScope.launch { runCatching { container.contributions.read() } }
            back()
        }
    }
    LaunchedEffect(lookup is PageLookup.Gone) { if (lookup is PageLookup.Gone) gone() }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        FrameLayout(
            isWide = maxWidth >= 600.dp,
            currentTab = null,
            onChange = onTab,
            topBar = { PageBar((lookup as? PageLookup.Page)?.contribution?.let(::barName), detail = (lookup as? PageLookup.Page)?.contribution?.slot == Slot.Detail, onBack = onBack) },
        ) {
            when (lookup) {
                is PageLookup.Page -> {
                    val c = lookup.contribution
                    key("${c.addon}/${c.key}") { PageShown(c, lookup.values, onGone = gone) }
                }
                PageLookup.Waiting -> Box(modifier = Modifier.padding(PAGE_PADDING)) { ListWaited(detail = route.values.isNotEmpty()) }
                is PageLookup.Failed -> {
                    val scope = rememberCoroutineScope()
                    Box(modifier = Modifier.padding(PAGE_PADDING)) {
                        AddonFailed(lookup.reason, onRetry = { scope.launch { runCatching { container.contributions.read() } } })
                    }
                }
                PageLookup.Gone -> Unit
            }
        }
    }
}

/**
 * The page of [c], opened with [values], once the list names it: its
 * content, read for as long as the page shows and again while something is
 * on its way (19.8), with its actions (19.7) - the warning banner at its
 * head, or under a page for one thing's name; the toasts at its foot, in the
 * middle, above the tabs; the question over it.
 * [onGone] hears that the contribution is gone.
 */
@Composable
private fun PageShown(c: Contribution, values: Map<String, String>, onGone: () -> Unit) {
    val timers = LocalPageTimers.current
    val reads = rememberContentPlace(c, Place.Page, values, timers)
    val shown by reads.shown.collectAsState()
    val told by reads.told.collectAsState()
    LaunchedEffect(shown is Shown.Gone) { if (shown is Shown.Gone) onGone() }
    val actions = rememberPageActions(c, reads, timers)
    // Runs once the read is drawn: the list knows its rows by then.
    LaunchedEffect(shown) { actions.closeGoneQuestion() }
    // A page for one thing has the banner under its name, in the template;
    // any other page, and one for one thing not drawn yet, at its head.
    val within = (shown as? Shown.Drawn)?.content is ContributionContent.OneThing
    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PAGE_PADDING)) {
            if (!within) AddonWarning(actions.failure)
            AddonShown(
                contribution = c,
                shown = shown,
                onRetry = reads::retry,
                cardWidth = PAGE_CARD_WIDTH,
                cardGap = 12.dp,
                headingSize = 24,
                opens = rememberAddonOpens(c.addon),
                onAction = actions::onAction,
                busy = actions::busy,
                notice = { AddonWarning(actions.failure) },
            )
        }
        AddonToaster(actions.shownToasts, modifier = Modifier.align(Alignment.BottomCenter))
        AddonTold(told)
    }
    actions.asking?.let { AddonQuestion(it, onCancel = actions::cancel, onConfirm = actions::confirm) }
}

/** A page whose list is still asked for: nothing for 0.4 seconds, then the
 *  blocks of a page loading - of a page for one thing where it was opened
 *  with values, else of rows. */
@Composable
private fun ListWaited(detail: Boolean) {
    var waited by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val timers = LocalPageTimers.current ?: remember(scope) { ScopeTimers(scope) }
    DisposableEffect(timers) {
        val stop = blocksAfter(timers, BLOCKS_AFTER_MS) { waited = true }
        onDispose { stop() }
    }
    if (waited) AddonBlocks(of = if (detail) BlocksOf.Detail else BlocksOf.Rows, cardWidth = PAGE_CARD_WIDTH)
}

/** What the bar says of a page, and what a screen reader hears: "Sample
 *  addon · discover", or the addon's name alone over a page for one thing. */
fun barSaid(name: BarName): String = if (name.title.isEmpty()) name.addon else "${name.addon}$HEADING_DOT${name.title}"

/**
 * The bar in place of the shell's while a page shows: the back arrow, and
 * [name] - the addon's name, cut first where the bar is narrow, and the
 * page's title, which wraps on a second line before it is cut. Nothing but
 * the arrow while the page isn't known yet.
 */
@Composable
internal fun PageBar(name: BarName?, detail: Boolean, onBack: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().background(ChinoBg2)) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .heightIn(min = 63.dp)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            val titleMax = maxWidth * 0.6f
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clickable(onClick = onBack)
                        .semantics {
                            contentDescription = "Back"
                            role = Role.Button
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(imageVector = Lucide.ArrowLeft, contentDescription = null, tint = ChinoFg, modifier = Modifier.size(20.dp))
                }
                if (name != null) {
                    // One heading for a screen reader; a page for one thing is
                    // named by what it shows, so its bar is no heading.
                    Row(
                        modifier = Modifier.clearAndSetSemantics {
                            contentDescription = barSaid(name)
                            if (!detail) heading()
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            name.addon,
                            color = ChinoFg,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = ChinoMono,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (name.title.isNotEmpty()) {
                            Text(HEADING_DOT, color = ChinoFg, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, style = ChinoMono, maxLines = 1)
                            Text(
                                name.title,
                                color = ChinoFg,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = ChinoMono,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = titleMax),
                            )
                        }
                    }
                }
            }
        }
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(ChinoBorder))
    }
}
