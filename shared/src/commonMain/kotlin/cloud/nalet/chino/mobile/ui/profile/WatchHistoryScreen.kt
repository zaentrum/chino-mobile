package cloud.nalet.chino.mobile.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.core.screen.ScreenKey
import cafe.adriel.voyager.core.screen.uniqueScreenKey
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.currentTimeMillis
import cloud.nalet.chino.mobile.data.api.LoadFailure
import cloud.nalet.chino.mobile.data.api.loadFailure
import cloud.nalet.chino.mobile.data.model.CatalogDate
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.data.model.episodeCode
import cloud.nalet.chino.mobile.formatDeviceDate
import cloud.nalet.chino.mobile.timeZoneId
import cloud.nalet.chino.mobile.ui.components.CouldntLoad
import cloud.nalet.chino.mobile.ui.components.ListCouldntLoad
import cloud.nalet.chino.mobile.ui.detail.DetailScreen
import cloud.nalet.chino.mobile.ui.theme.ChinoBg2
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder2
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoFg2
import cloud.nalet.chino.mobile.ui.theme.ChinoHeading
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import cloud.nalet.chino.mobile.ui.theme.ChinoOnFill
import cloud.nalet.chino.mobile.ui.theme.ChinoSurface
import cloud.nalet.chino.mobile.utcOffsetMillis
import coil3.compose.AsyncImage
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.Lucide
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/** The words of the page (section 16.9; 16.C29). */
internal const val WATCH_HISTORY = "watch history"
internal const val NOTHING_MATCHES = "nothing matches this choice"
internal const val NOTHING_WATCHED = "nothing watched yet"
internal const val NOTHING_WATCHED_SENTENCE = "A movie or an episode shows here once you finish it, or mark it as watched."
internal const val HISTORY_COULDNT_LOAD = "couldn't load your watch history"
internal const val MONTH_COULDNT_LOAD = "couldn't load this month"

/** What a screen reader hears of a collapsible heading's state. */
internal const val HEADING_EXPANDED = "expanded"
internal const val HEADING_COLLAPSED = "collapsed"

/**
 * The watch history (16.C29, 16.5.1), a page of its own opened from "watch
 * history" in the avatar's menu. The choice above it - all, movies, shows -
 * sets the counts; under it a collapsible heading for each year with its
 * total and in each year one for each month with its count. It opens with
 * the current month of the current year expanded (else the newest year's
 * newest month) and the rest collapsed. A month's viewings are read, in
 * pages, only once it is expanded and as far as the person scrolls.
 *
 * The months and the viewings come from chino-api under the choice and the
 * device's time zone, which each request carries: the month of a viewing and
 * the day on its row are the viewer's, never UTC. Each row: that day in a
 * box, the picture, and the title with its year; a tap on the row opens the
 * title's page. Episode rows lead with the series title, resolved from the
 * parent item.
 */
class WatchHistoryScreen : Screen {
    override val key: ScreenKey = uniqueScreenKey

    @Composable
    override fun Content() {
        val nav = LocalNavigator.currentOrThrow
        val container = LocalAppContainer.current
        val scope = rememberCoroutineScope()
        val activeAccount by container.accountStore.activeAccount.collectAsState(initial = null)

        var kind by remember { mutableStateOf(HistoryKind.All) }
        // null == the month list is being read
        var months by remember { mutableStateOf<List<HistoryMonth>?>(null) }
        var failure by remember { mutableStateOf<LoadFailure?>(null) }
        var open by remember { mutableStateOf(HistoryOpen()) }
        var reload by remember { mutableStateOf(0) }
        // parent_id -> series title, resolved after a page paints.
        var seriesTitles by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
        // Minted here: the account-switch path invalidates the cached token.
        var token by remember { mutableStateOf("") }
        val zone = remember { timeZoneId() }

        LaunchedEffect(activeAccount?.id) {
            token = runCatching { container.streamTokenManager.valid() }.getOrDefault("")
        }

        // The months for the choice; the counts follow it, and the page opens
        // as the rule says.
        val account = activeAccount
        // Which list the answers are for; it moves on each time the months are read.
        val generation = remember { intArrayOf(0) }
        LaunchedEffect(account?.id, kind, reload) {
            // The account is read from its store a moment after the page opens;
            // nothing is asked of the server for it before it is.
            if (account == null) return@LaunchedEffect
            // A new list: what was being read for the old one is not for it.
            generation[0]++
            months = null
            failure = null
            seriesTitles = emptyMap()
            val got = try {
                container.chinoApi.viewingMonths(kind.param, zone).months
                    .filter { it.count > 0 }
                    .map { HistoryMonth(it.month, it.count) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failure = e.loadFailure(singleThing = false)
                null
            }
            if (got != null) {
                val now = currentTimeMillis()
                open = defaultOpen(got, monthOf(now, utcOffsetMillis(now)))
            }
            months = got
        }

        /** Reads [month]'s next page for [k]; a failure marks that month alone. */
        suspend fun loadPage(g: Int, k: HistoryKind, month: String, from: Int) {
            val page = try {
                container.chinoApi.viewings(month, k.param, zone, HISTORY_PAGE, from).items
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                null
            }
            // The list was read anew while this page was on its way (the choice
            // changed, even back to this one): its answer is not for this list.
            if (g != generation[0] || months?.firstOrNull { it.month == month }?.read != from) return
            months = months?.let { if (page == null) it.withFailed(month) else it.withPage(month, page) }
            if (page == null) return
            val parents = page.filter { it.kind == "episode" }
                .mapNotNull { it.parentId }
                .distinct()
                .filter { it !in seriesTitles }
            if (parents.isNotEmpty()) {
                val got = coroutineScope {
                    parents.map { pid ->
                        async { runCatching { container.chinoApi.getItem(pid) }.getOrNull()?.let { pid to it.title } }
                    }.awaitAll().filterNotNull().toMap()
                }
                seriesTitles = seriesTitles + got
            }
        }

        // The pages being read, one at a time for each month and choice: a page
        // goes on while its place in the list is scrolled out of sight and
        // back, and is not asked for twice.
        val reading = remember { mutableSetOf<String>() }

        /** Starts [month]'s page at [from] unless it is under way or already in. */
        fun readNext(k: HistoryKind, month: String, from: Int) {
            if (months?.firstOrNull { it.month == month }?.read != from) return
            val g = generation[0]
            val key = "$g:${k.param}:$month"
            if (!reading.add(key)) return
            scope.launch {
                try {
                    loadPage(g, k, month, from)
                } finally {
                    reading.remove(key)
                }
            }
        }

        val baseUrl = container.config.apiBaseUrl.trimEnd('/')

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            val outerPad = if (maxWidth >= 600.dp) 24.dp else 16.dp

            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(start = outerPad, end = outerPad, top = 0.dp, bottom = outerPad),
                modifier = Modifier.fillMaxSize().statusBarsPadding(),
            ) {
                item {
                    Column {
                        ProfileHeader(onBack = { nav.pop() }, title = WATCH_HISTORY)
                        HistoryKindChoice(value = kind, onChange = { kind = it })
                    }
                }

                val list = months
                val failed = failure
                when {
                    failed != null -> item {
                        ListCouldntLoad(
                            title = HISTORY_COULDNT_LOAD,
                            failure = failed,
                            details = null,
                            onTryAgain = { reload++ },
                            modifier = Modifier.height(280.dp),
                        )
                    }

                    list == null -> item {
                        Box(modifier = Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }

                    list.isEmpty() -> item {
                        // The choice stays above; a choice that matches nothing
                        // is not "nothing watched yet".
                        Column(modifier = Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (kind != HistoryKind.All) {
                                Text(text = NOTHING_MATCHES, color = ChinoMuted, fontSize = 14.sp)
                            } else {
                                Text(text = NOTHING_WATCHED, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                Text(text = NOTHING_WATCHED_SENTENCE, color = ChinoMuted, fontSize = 14.sp)
                            }
                        }
                    }

                    else -> list.byYear().forEach { y ->
                        val yearOpen = open.isYearOpen(y.year)
                        item(key = "year:${y.year}") {
                            CollapsibleHeading(
                                title = yearHeading(y),
                                expanded = yearOpen,
                                level = 1,
                                onToggle = { open = open.toggleYear(y.year) },
                            )
                        }
                        if (yearOpen) y.months.forEach { m ->
                            val monthOpen = open.isMonthOpen(m.month)
                            item(key = "month:${m.month}") {
                                CollapsibleHeading(
                                    title = monthHeading(monthName(m.month), m.count),
                                    expanded = monthOpen,
                                    level = 2,
                                    onToggle = { open = open.toggleMonth(m.month) },
                                )
                            }
                            if (!monthOpen) return@forEach
                            val rows = m.items.orEmpty()
                            itemsIndexed(rows, key = { i, _ -> "${m.month}:$i" }) { index, item ->
                                Column(modifier = Modifier.fillMaxWidth().background(ChinoSurface)) {
                                    if (index > 0) Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(ChinoBorder2))
                                    HistoryRow(
                                        item = item,
                                        seriesTitle = item.parentId?.let { seriesTitles[it] },
                                        baseUrl = baseUrl,
                                        token = token,
                                        onClick = { nav.push(DetailScreen(item.id)) },
                                    )
                                }
                            }
                            if (m.failed) {
                                item(key = "failed:${m.month}") {
                                    CouldntLoad(
                                        title = MONTH_COULDNT_LOAD,
                                        sentence = null,
                                        action = "try again",
                                        onAction = { months = months?.withRetry(m.month) },
                                        modifier = Modifier.height(160.dp),
                                    )
                                }
                            } else if (!m.complete) {
                                // A month's first page is read as it opens, even when
                                // this place is still below the screen's edge. Each
                                // page after it is read once this place is on screen:
                                // composed is not enough, as it still is for a moment
                                // after a page came in, when the rows it brought have
                                // moved it out of sight.
                                item(key = "more:${m.month}") {
                                    LaunchedEffect(kind, m.month, m.read) {
                                        if (m.read > 0) snapshotFlow { listState.layoutInfo.visibleItemsInfo.any { it.key == "more:${m.month}" } }.first { it }
                                        readNext(kind, m.month, m.read)
                                    }
                                    Box(modifier = Modifier.fillMaxWidth().height(96.dp), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** "2026-11" as "November 2026", in the device's language. */
internal fun monthName(month: String): String {
    val (y, m) = parseMonth(month) ?: return month
    return formatDeviceDate(CatalogDate(y, m))
}

/**
 * A heading that opens and closes what is under it: [title] and a chevron, a
 * finger high (48 dp), heard as a button that is expanded or collapsed, which
 * "expand" and "collapse" act on. [level] 1 is a year, 2 a month.
 */
@Composable
internal fun CollapsibleHeading(title: String, expanded: Boolean, level: Int, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = if (level == 1) 8.dp else 0.dp)
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics(mergeDescendants = true) {
                stateDescription = if (expanded) HEADING_EXPANDED else HEADING_COLLAPSED
                if (expanded) collapse { onToggle(); true } else expand { onToggle(); true }
            }
            .padding(start = if (level == 1) 0.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = if (expanded) Lucide.ChevronDown else Lucide.ChevronRight,
            contentDescription = null,
            tint = ChinoMuted,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = title,
            color = Color.White,
            fontSize = if (level == 1) 18.sp else 16.sp,
            fontWeight = FontWeight.SemiBold,
            style = ChinoHeading,
        )
    }
}

/** The choice above the history: all, movies, shows. */
@Composable
internal fun HistoryKindChoice(value: HistoryKind, onChange: (HistoryKind) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 4.dp)) {
        HistoryKind.entries.forEach { k ->
            val active = k == value
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.RadioButton, onClick = { onChange(k) })
                    .semantics { selected = active },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .clip(RectangleShape)
                        .background(if (active) ChinoCloudBlue else ChinoSurface)
                        .border(1.dp, if (active) ChinoCloudBlue else ChinoBorder, RectangleShape)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = k.label,
                        color = if (active) ChinoOnFill else ChinoFg2,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

/** The box of the day of the month on a row's left. */
internal val DAY_BOX = 44.dp

/**
 * One viewing in the history: the day of the month, the viewer's, in a box;
 * the picture (the landscape still for an episode, the 2:3 poster otherwise);
 * the title with its year, an episode its show, then its code and its name;
 * The whole row clicks through to the title's page, where the watched toggle is.
 */
@Composable
internal fun HistoryRow(
    item: Item,
    seriesTitle: String?,
    baseUrl: String,
    token: String,
    onClick: () -> Unit,
) {
    val isEpisode = item.kind == "episode"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier.size(DAY_BOX).border(1.dp, ChinoBorder, RectangleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = watchedDay(item.watchedAt)?.toString().orEmpty(),
                color = ChinoFg2,
                fontSize = 20.sp,
                maxLines = 1,
            )
        }
        Box(
            modifier = Modifier
                .height(56.dp)
                .aspectRatio(if (isEpisode) 16f / 9f else 2f / 3f)
                .clip(RectangleShape)
                .background(ChinoBg2),
        ) {
            AsyncImage(
                model = if (isEpisode) {
                    "$baseUrl/v1/items/${item.id}/backdrop?stream=$token"
                } else {
                    "$baseUrl/v1/items/${item.id}/poster?stream=$token"
                },
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (isEpisode) {
                Text(
                    text = seriesTitle ?: item.title,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val code = episodeCode(item.seasonNumber, item.episodeNumber, item.episodeEnd)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (code.isNotEmpty()) {
                        Text(text = code, color = ChinoCloudBlue, fontSize = 12.sp)
                        Text(text = "·", color = ChinoMuted, fontSize = 12.sp)
                    }
                    Text(
                        text = item.title,
                        color = ChinoMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Text(
                    text = buildAnnotatedString {
                        append(item.title)
                        item.year?.let {
                            withStyle(SpanStyle(color = ChinoMuted, fontWeight = FontWeight.Normal, fontSize = 12.sp)) { append(" $it") }
                        }
                    },
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
