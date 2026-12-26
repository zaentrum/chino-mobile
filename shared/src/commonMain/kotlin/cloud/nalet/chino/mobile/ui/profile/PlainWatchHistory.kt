package cloud.nalet.chino.mobile.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cafe.adriel.voyager.core.model.ScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.api.LoadFailure
import cloud.nalet.chino.mobile.data.api.loadFailure
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.data.model.oneRowPerFile
import cloud.nalet.chino.mobile.ui.components.ListCouldntLoad
import cloud.nalet.chino.mobile.ui.detail.DetailScreen
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder2
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import cloud.nalet.chino.mobile.ui.theme.ChinoSurface
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/** The titles asked of GET /me/watched, the newest first. */
private const val WATCHED_ROWS = 60

/**
 * The rows of [PlainWatchHistory], held while the history page is: back from a
 * title's page they are there at once, the list where it was left, and are
 * read again without a word.
 */
internal class PlainHistoryModel(private val container: AppContainer) : ScreenModel {
    data class Listed(
        /** The account the rows are of. */
        val account: String,
        /** Null while they are read the first time. */
        val rows: List<Item>? = null,
        val failure: LoadFailure? = null,
        /** parent_id -> series title, resolved after the list paints. */
        val seriesTitles: Map<String, String> = emptyMap(),
        val token: String = "",
    )

    private val _listed = MutableStateFlow<Listed?>(null)
    val listed: StateFlow<Listed?> = _listed.asStateFlow()
    private var reading: Job? = null

    /** Reads [account]'s list. Rows held for it stay while it is read, and
     *  where it can't be. */
    fun read(account: String) {
        reading?.cancel()
        val before = _listed.value?.takeIf { it.account == account } ?: Listed(account)
        _listed.value = before.copy(failure = null)
        reading = screenModelScope.launch {
            val token = runCatching { container.streamTokenManager.valid() }.getOrDefault("")
            val rows = try {
                oneRowPerFile(container.chinoApi.watched(limit = WATCHED_ROWS).items)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (before.rows == null) _listed.value = before.copy(failure = e.loadFailure(singleThing = false))
                return@launch
            }
            _listed.value = before.copy(failure = null, rows = rows, token = token)
            val parents = rows.filter { it.kind == "episode" }.mapNotNull { it.parentId }.distinct()
                .filterNot { it in before.seriesTitles }
            val titles = coroutineScope {
                parents.map { pid ->
                    async { runCatching { container.chinoApi.getItem(pid) }.getOrNull()?.let { pid to it.title } }
                }.awaitAll().filterNotNull().toMap()
            }
            _listed.value = _listed.value?.let { it.copy(seriesTitles = it.seriesTitles + titles) }
        }
    }
}

/**
 * The watch history of a server without dated viewings: the titles of
 * GET /me/watched, each once, newest first, as the server lists them. It has
 * no viewing to count, group, move or delete, so the page has no choice, no
 * year or month heading and no row menu; each row says its month itself. A
 * tap opens the title's page, where the watched control is.
 */
@Composable
internal fun PlainWatchHistory(model: PlainHistoryModel) {
    val nav = LocalNavigator.currentOrThrow
    val container = LocalAppContainer.current
    // Known at the first frame, so the rows held are there at once and the
    // list stands where it was left.
    val atFirst = remember { container.accountNow() }
    val accountId by container.accountStore.activeAccountId.collectAsState(initial = atFirst)

    // As the page is shown, again on each return to it.
    LaunchedEffect(accountId) { accountId?.let(model::read) }

    val held by model.listed.collectAsState()
    val listed = held?.takeIf { it.account == accountId }
    val baseUrl = container.config.apiBaseUrl.trimEnd('/')
    val listState = rememberLazyListState()

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val outerPad = if (maxWidth >= 600.dp) 24.dp else 16.dp
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(start = outerPad, end = outerPad, top = 0.dp, bottom = outerPad),
            modifier = Modifier.fillMaxSize().statusBarsPadding(),
        ) {
            item { ProfileHeader(onBack = { nav.pop() }, title = WATCH_HISTORY) }

            val list = listed?.rows
            val why = listed?.failure
            when {
                why != null -> item {
                    ListCouldntLoad(
                        title = HISTORY_COULDNT_LOAD,
                        failure = why,
                        details = null,
                        onTryAgain = { accountId?.let(model::read) },
                        modifier = Modifier.height(280.dp),
                    )
                }

                list == null -> item {
                    Box(modifier = Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }

                list.isEmpty() -> item {
                    Column(modifier = Modifier.padding(top = 16.dp)) {
                        Text(text = NOTHING_WATCHED, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text(text = NOTHING_WATCHED_SENTENCE, color = ChinoMuted, fontSize = 14.sp)
                    }
                }

                else -> itemsIndexed(list, key = { _, it -> it.id }) { index, item ->
                    Column(modifier = Modifier.fillMaxWidth().background(ChinoSurface)) {
                        if (index > 0) Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(ChinoBorder2))
                        HistoryRow(
                            item = item,
                            seriesTitle = item.parentId?.let { listed.seriesTitles[it] },
                            baseUrl = baseUrl,
                            token = listed.token,
                            onClick = { nav.push(DetailScreen(item.id)) },
                            month = item.watchedAt?.takeIf { it.length >= 10 }?.let { monthName(it.take(7)) },
                        )
                    }
                }
            }
        }
    }
}
