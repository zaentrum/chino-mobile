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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.semantics.contentDescription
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
import cafe.adriel.voyager.core.model.rememberScreenModel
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
import cloud.nalet.chino.mobile.data.model.viewingDay
import cloud.nalet.chino.mobile.ui.browse.timesWatchedLabel
import cloud.nalet.chino.mobile.formatDeviceDate
import cloud.nalet.chino.mobile.timeZoneId
import cloud.nalet.chino.mobile.ui.components.CouldntLoad
import cloud.nalet.chino.mobile.ui.components.ListCouldntLoad
import cloud.nalet.chino.mobile.ui.components.personPresses
import cloud.nalet.chino.mobile.ui.components.QuestionDialog
import cloud.nalet.chino.mobile.ui.detail.MarkWatchedQuestion
import cloud.nalet.chino.mobile.todayCatalogDate
import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.ui.theme.ChinoMono
import cloud.nalet.chino.mobile.ui.theme.ChinoWarning
import com.composables.icons.lucide.EllipsisVertical
import com.composables.icons.lucide.Pencil
import com.composables.icons.lucide.Trash2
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

/** The words of a viewing's actions (section 16.9; 16.C31). */
internal const val CHANGE_DAY = "change day"
internal const val DELETE_VIEWING = "delete"
internal const val DELETE_VIEWING_TITLE = "Delete this viewing?"
internal const val DELETE_VIEWING_BODY = "It is taken off your watch history."
internal const val COULDNT_CHANGE_DAY = "Couldn't change the day."
internal const val COULDNT_DELETE_VIEWING = "Couldn't delete the viewing."

/** The row's menu button, named for a screen reader. */
internal const val VIEWING_MENU = "More options"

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
 * Where the server ranks a history (16.C32) a choice above switches to "most
 * watched": each title once, for a period, in the server's order and pages.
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

        // A server without dated viewings has no months to count: its list
        // of titles instead. The months asked for below say whether it has.
        val dated by container.datedViewings.kept.collectAsState()
        // Opened on a server that said it has none: asked again, it may have
        // been updated since. Where nothing was said, the months ask.
        LaunchedEffect(Unit) {
            if (container.datedViewings.kept.value == false) container.datedViewings.check()
        }
        if (dated == false) {
            PlainWatchHistory(rememberScreenModel { PlainHistoryModel(container) })
            return
        }

        // The three choices are saved: they hold while a title's page is open.
        var kind by rememberSaveable { mutableStateOf(HistoryKind.All) }
        // 16.C32: by date when the page opens, "most watched" for all time.
        var chosenView by rememberSaveable { mutableStateOf(HistoryView.ByDate) }
        var period by rememberSaveable { mutableStateOf(HistoryPeriod.AllTime) }
        // Offered only where the server says it ranks a history. The history
        // by date is read without waiting for that answer.
        val features by container.serverReach.features.collectAsState()
        // No choice above the page until the server is known to keep dated
        // viewings: the list without them has none.
        val offersMostWatched = dated == true && features?.historyMostWatched == true
        val view = if (offersMostWatched) chosenView else HistoryView.ByDate
        LaunchedEffect(Unit) {
            if (container.serverReach.features.value == null) runCatching { container.serverReach.check() }
        }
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
                container.datedViewings.asked { container.chinoApi.viewingMonths(kind.param, zone) }.months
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

        /** The series titles of the episodes in [page], from their parent items. */
        suspend fun resolveSeries(page: List<Item>) {
            val parents = page.filter { it.kind == "episode" }
                .mapNotNull { it.parentId }
                .distinct()
                .filter { it !in seriesTitles }
            if (parents.isEmpty()) return
            val got = coroutineScope {
                parents.map { pid ->
                    async { runCatching { container.chinoApi.getItem(pid) }.getOrNull()?.let { pid to it.title } }
                }.awaitAll().filterNotNull().toMap()
            }
            seriesTitles = seriesTitles + got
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
            resolveSeries(page)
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

        // A viewing's day or deletion (16.C31): the row asked about, the one
        // being saved, what a failed one says, and the day question's refusal.
        var askDay by remember { mutableStateOf<Item?>(null) }
        var askDelete by remember { mutableStateOf<Item?>(null) }
        var saving by remember { mutableStateOf<Long?>(null) }
        var notes by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }
        var dayRefused by remember { mutableStateOf(false) }

        /** The months and the open months' viewings read again after a change,
         *  as far as they were read, the page staying as it is meanwhile. */
        suspend fun refreshAfterChange(failedNote: Pair<Long, String>) {
            generation[0]++
            val g = generation[0]
            val k = kind
            val before = months.orEmpty()
            try {
                val got = container.chinoApi.viewingMonths(k.param, zone).months
                    .filter { it.count > 0 }
                    .map { HistoryMonth(it.month, it.count) }
                val next = coroutineScope {
                    got.map { m ->
                        val was = before.firstOrNull { it.month == m.month }
                        async {
                            if (was != null && was.read > 0 && open.isMonthOpen(m.month)) {
                                // as many rows as the month had loaded, in pages of 200
                                var month = m
                                while (month.read < was.read && !month.complete) {
                                    val page = container.chinoApi.viewings(m.month, k.param, zone, 200, month.read).items
                                    month = month.withPage(page, 200)
                                }
                                month
                            } else {
                                m
                            }
                        }
                    }.awaitAll()
                }
                if (g != generation[0] || k != kind) return
                months = next
                resolveSeries(next.flatMap { it.items.orEmpty() })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // The change is made but the page can't be read again: it stays as it
                // is, and the row says its action's failure line.
                if (g == generation[0]) notes = notes + failedNote
            }
        }

        /** A viewing the server doesn't have (any more) is gone: read again. */
        fun Throwable.isGone() = this is ApiStatusException && status == 404

        fun changeDay(item: Item, watchedOn: String) {
            val id = item.viewingId ?: return
            if (saving != null) return
            saving = id
            dayRefused = false
            notes = notes - id
            scope.launch {
                val failure = try {
                    container.chinoApi.changeViewingDay(id, watchedOn, zone)
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    e
                }
                when {
                    failure == null || failure.isGone() -> {
                        askDay = null
                        refreshAfterChange(id to COULDNT_CHANGE_DAY)
                    }
                    failure is ApiStatusException && failure.status == 400 && failure.serverMessage == "watched_on_in_future" ->
                        dayRefused = true
                    else -> {
                        askDay = null
                        notes = notes + (id to COULDNT_CHANGE_DAY)
                    }
                }
                saving = null
            }
        }

        fun deleteViewing(item: Item) {
            val id = item.viewingId ?: return
            if (saving != null) return
            saving = id
            notes = notes - id
            scope.launch {
                val failure = try {
                    container.chinoApi.deleteViewing(id)
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    e
                }
                askDelete = null
                if (failure == null || failure.isGone()) {
                    refreshAfterChange(id to COULDNT_DELETE_VIEWING)
                } else {
                    notes = notes + (id to COULDNT_DELETE_VIEWING)
                }
                saving = null
            }
        }

        // "most watched" for this period and choice, read from the top: another
        // of either, or coming back to one, starts a list of its own, so no
        // page of an earlier one is asked for or shown.
        val ranked = remember(account?.id, view, kind, period) { mutableStateOf(RankedHistory()) }

        /** Reads the next page of [list]; a failure keeps what is read. */
        suspend fun readRanked(list: MutableState<RankedHistory>, p: HistoryPeriod, k: HistoryKind) {
            try {
                val page = container.chinoApi.mostWatchedHistory(p.param, k.param, zone, RANKED_PAGE, list.value.read)
                list.value = list.value.withPage(page)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                list.value = list.value.copy(failure = e.loadFailure(singleThing = false))
            }
        }

        LaunchedEffect(ranked, ranked.value.failure) {
            val now = ranked.value
            if (view == HistoryView.MostWatched && account != null && now.count == null && now.failure == null) {
                readRanked(ranked, period, kind)
            }
        }

        askDay?.let { row ->
            MarkWatchedQuestion(
                today = todayCatalogDate(),
                refused = dayRefused,
                busy = saving != null,
                // "Today" is sent as today's day: a viewing is always moved to a day.
                onMark = { day -> changeDay(row, day ?: todayCatalogDate()) },
                onDismiss = { askDay = null; dayRefused = false },
                action = CHANGE_DAY,
            )
        }
        askDelete?.let { row ->
            QuestionDialog(
                title = DELETE_VIEWING_TITLE,
                body = DELETE_VIEWING_BODY,
                action = DELETE_VIEWING,
                onAction = { deleteViewing(row) },
                onDismiss = { askDelete = null },
                busy = saving != null,
            )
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
                        if (offersMostWatched) HistoryViewChoice(value = view, onChange = { chosenView = it })
                        if (dated == true) HistoryKindChoice(value = kind, onChange = { kind = it })
                        if (view == HistoryView.MostWatched) HistoryPeriodChoice(value = period, onChange = { period = it })
                    }
                }

                val list = months
                val failed = failure
                when {
                    view == HistoryView.MostWatched -> {
                        val r = ranked.value
                        val why = r.failure
                        when {
                            r.count == null && why != null -> item(key = "ranked:failed") {
                                ListCouldntLoad(
                                    title = HISTORY_COULDNT_LOAD,
                                    failure = why,
                                    details = null,
                                    onTryAgain = { ranked.value = r.copy(failure = null) },
                                    modifier = Modifier.height(280.dp),
                                )
                            }

                            r.count == null -> item(key = "ranked:reading") {
                                Box(modifier = Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator()
                                }
                            }

                            r.items.isEmpty() -> item(key = "ranked:empty") {
                                Text(text = NOTHING_MATCHES, color = ChinoMuted, fontSize = 14.sp, modifier = Modifier.padding(top = 16.dp))
                            }

                            else -> {
                                itemsIndexed(r.items, key = { _, it -> "ranked:${it.id}" }) { index, item ->
                                    Column(modifier = Modifier.fillMaxWidth().background(ChinoSurface)) {
                                        if (index > 0) Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(ChinoBorder2))
                                        MostWatchedRow(item = item, baseUrl = baseUrl, token = token, onClick = { nav.push(DetailScreen(item.id)) })
                                    }
                                }
                                if (why != null) {
                                    item(key = "ranked:failed") {
                                        CouldntLoad(
                                            title = HISTORY_COULDNT_LOAD,
                                            sentence = null,
                                            action = "try again",
                                            onAction = { ranked.value = r.copy(failure = null) },
                                            modifier = Modifier.height(160.dp),
                                        )
                                    }
                                } else if (!r.complete) {
                                    // The next page, once this place is on screen.
                                    item(key = "ranked:more") {
                                        LaunchedEffect(ranked, r.read) {
                                            snapshotFlow { listState.layoutInfo.visibleItemsInfo.any { it.key == "ranked:more" } }.first { it }
                                            readRanked(ranked, period, kind)
                                        }
                                        Box(modifier = Modifier.fillMaxWidth().height(96.dp), contentAlignment = Alignment.Center) {
                                            CircularProgressIndicator()
                                        }
                                    }
                                }
                            }
                        }
                    }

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
                                        busy = item.viewingId != null && item.viewingId == saving,
                                        note = item.viewingId?.let { notes[it] },
                                        onChangeDay = item.viewingId?.let { { dayRefused = false; askDay = item } },
                                        onDelete = item.viewingId?.let { { askDelete = item } },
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
internal fun HistoryKindChoice(value: HistoryKind, onChange: (HistoryKind) -> Unit) =
    HistoryChoice(HistoryKind.entries, value, { it.label }, onChange)

/** By date or most watched (16.C32). */
@Composable
private fun HistoryViewChoice(value: HistoryView, onChange: (HistoryView) -> Unit) =
    HistoryChoice(HistoryView.entries, value, { it.label }, onChange)

/** The period "most watched" counts in (16.C32). */
@Composable
private fun HistoryPeriodChoice(value: HistoryPeriod, onChange: (HistoryPeriod) -> Unit) =
    HistoryChoice(HistoryPeriod.entries, value, { it.label }, onChange)

/** A row of chips of which one is chosen. */
@Composable
private fun <T> HistoryChoice(options: List<T>, value: T, label: (T) -> String, onChange: (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 4.dp)) {
        options.forEach { k ->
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
                        text = label(k),
                        color = if (active) ChinoOnFill else ChinoFg2,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

/**
 * One title of "most watched" (16.C32): its poster, its title with its year,
 * how often it was watched in the period - a show's per episode, to one
 * decimal - and the day of the last viewing in it, "last 5 nov 2026". A tap
 * opens the title's page.
 */
@Composable
private fun MostWatchedRow(item: Item, baseUrl: String, token: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier.height(80.dp).aspectRatio(2f / 3f).clip(RectangleShape).background(ChinoBg2),
        ) {
            AsyncImage(
                model = "$baseUrl/v1/items/${item.id}/poster?stream=$token",
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
            item.timesWatched?.let {
                Text(text = timesWatchedLabel(it, show = item.kind == "series"), color = ChinoFg2, fontSize = 12.sp)
            }
            viewingDay(item.lastWatchedAt?.take(10).orEmpty())?.let {
                Text(text = "last $it", color = ChinoMuted, fontSize = 12.sp)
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
 * The whole row clicks through to the title's page, where the watched toggle is;
 * the menu at its end (16.C31) changes the viewing's day or deletes it.
 */
@Composable
internal fun HistoryRow(
    item: Item,
    seriesTitle: String?,
    baseUrl: String,
    token: String,
    onClick: () -> Unit,
    /** The viewing is being changed or deleted (16.C31): its menu is busy. */
    busy: Boolean = false,
    /** Why the last change of this viewing failed; the row stays as it was. */
    note: String? = null,
    /** "change day" and "delete" in the row's menu; null for both: no menu. */
    onChangeDay: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    /** The row's month, where no heading says it ([PlainWatchHistory]). */
    month: String? = null,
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
            if (month != null) {
                Text(text = month, color = ChinoMuted, fontSize = 12.sp)
            }
            if (note != null) {
                Text(text = note, color = ChinoWarning, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
            }
        }
        if (onChangeDay != null && onDelete != null) ViewingMenu(busy = busy, onChangeDay = onChangeDay, onDelete = onDelete)
    }
}

/** The menu at a row's end: "change day" and "delete"; a spinner while the
 *  viewing is being saved. */
@Composable
private fun ViewingMenu(busy: Boolean, onChangeDay: () -> Unit, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(48.dp)) {
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp).semantics { stateDescription = "busy" },
                strokeWidth = 2.dp,
            )
        } else {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clickable(role = Role.Button, onClick = { open = true })
                    .semantics { contentDescription = VIEWING_MENU },
                contentAlignment = Alignment.Center,
            ) {
                Icon(imageVector = Lucide.EllipsisVertical, contentDescription = null, tint = ChinoMuted, modifier = Modifier.size(20.dp))
            }
        }
        // A window of its own: the app's root sees no tap on it.
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.personPresses()) {
            ViewingMenuItem(CHANGE_DAY, Lucide.Pencil) { open = false; onChangeDay() }
            ViewingMenuItem(DELETE_VIEWING, Lucide.Trash2) { open = false; onDelete() }
        }
    }
}

@Composable
private fun ViewingMenuItem(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label, style = ChinoMono, fontSize = 14.sp) },
        leadingIcon = { Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
        onClick = onClick,
    )
}
