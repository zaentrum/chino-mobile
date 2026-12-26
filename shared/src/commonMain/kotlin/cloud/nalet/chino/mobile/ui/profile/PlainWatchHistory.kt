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
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.api.LoadFailure
import cloud.nalet.chino.mobile.data.api.loadFailure
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.data.model.oneRowPerFile
import cloud.nalet.chino.mobile.ui.components.ListCouldntLoad
import cloud.nalet.chino.mobile.ui.detail.DetailScreen
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder2
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import cloud.nalet.chino.mobile.ui.theme.ChinoSurface
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.coroutines.cancellation.CancellationException

/** The titles asked of GET /me/watched, the newest first. */
private const val WATCHED_ROWS = 60

/**
 * The watch history of a server without dated viewings: the titles of
 * GET /me/watched, each once, newest first, as the server lists them. It has
 * no viewing to count, group, move or delete, so the page has no choice, no
 * year or month heading and no row menu; each row says its month itself. A
 * tap opens the title's page, where the watched control is.
 */
@Composable
internal fun PlainWatchHistory() {
    val nav = LocalNavigator.currentOrThrow
    val container = LocalAppContainer.current
    val account by container.accountStore.activeAccount.collectAsState(initial = null)

    // null == the list is being read
    var rows by remember { mutableStateOf<List<Item>?>(null) }
    var failure by remember { mutableStateOf<LoadFailure?>(null) }
    var reload by remember { mutableStateOf(0) }
    // parent_id -> series title, resolved after the list paints.
    var seriesTitles by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var token by remember { mutableStateOf("") }

    // Read here, not inside the effect: the list is read once per account.
    val accountId = account?.id
    LaunchedEffect(accountId, reload) {
        if (accountId == null) return@LaunchedEffect
        rows = null
        failure = null
        seriesTitles = emptyMap()
        token = runCatching { container.streamTokenManager.valid() }.getOrDefault("")
        val got = try {
            oneRowPerFile(container.chinoApi.watched(limit = WATCHED_ROWS).items)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            failure = e.loadFailure(singleThing = false)
            return@LaunchedEffect
        }
        rows = got
        val parents = got.filter { it.kind == "episode" }.mapNotNull { it.parentId }.distinct()
        seriesTitles = coroutineScope {
            parents.map { pid ->
                async { runCatching { container.chinoApi.getItem(pid) }.getOrNull()?.let { pid to it.title } }
            }.awaitAll().filterNotNull().toMap()
        }
    }

    val baseUrl = container.config.apiBaseUrl.trimEnd('/')

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val outerPad = if (maxWidth >= 600.dp) 24.dp else 16.dp
        LazyColumn(
            contentPadding = PaddingValues(start = outerPad, end = outerPad, top = 0.dp, bottom = outerPad),
            modifier = Modifier.fillMaxSize().statusBarsPadding(),
        ) {
            item { ProfileHeader(onBack = { nav.pop() }, title = WATCH_HISTORY) }

            val list = rows
            val why = failure
            when {
                why != null -> item {
                    ListCouldntLoad(
                        title = HISTORY_COULDNT_LOAD,
                        failure = why,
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
                            seriesTitle = item.parentId?.let { seriesTitles[it] },
                            baseUrl = baseUrl,
                            token = token,
                            onClick = { nav.push(DetailScreen(item.id)) },
                            month = item.watchedAt?.takeIf { it.length >= 10 }?.let { monthName(it.take(7)) },
                        )
                    }
                }
            }
        }
    }
}
