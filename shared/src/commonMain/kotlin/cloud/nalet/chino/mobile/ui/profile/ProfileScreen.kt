package cloud.nalet.chino.mobile.ui.profile

import cloud.nalet.chino.mobile.data.model.episodeCode
import cloud.nalet.chino.mobile.data.model.oneRowPerFile
import cloud.nalet.chino.mobile.ui.addons.AddonPageScreen
import cloud.nalet.chino.mobile.ui.addons.AddonPagesGroup
import cloud.nalet.chino.mobile.ui.theme.ChinoBg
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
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
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.ui.auth.AccountPickerScreen
import cloud.nalet.chino.mobile.ui.auth.AuthScreen
import cloud.nalet.chino.mobile.ui.downloads.DownloadsGoQuestion
import cloud.nalet.chino.mobile.ui.downloads.LocalDeviceKind
import cloud.nalet.chino.mobile.ui.downloads.downloadsOf
import cloud.nalet.chino.mobile.ui.downloads.signOutOfThisPhone
import cloud.nalet.chino.mobile.ui.downloads.asksBeforeLeaving
import cloud.nalet.chino.mobile.ui.downloads.withCastingSentence
import cloud.nalet.chino.mobile.data.downloads.DownloadsSummary
import cloud.nalet.chino.mobile.data.downloads.SIGN_OUT_TITLE
import cloud.nalet.chino.mobile.data.downloads.yourDownloadsGoSentence
import cloud.nalet.chino.mobile.ui.components.Avatar
import cloud.nalet.chino.mobile.ui.components.WatchedButton
import cloud.nalet.chino.mobile.ui.detail.DetailScreen
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.LogOut
import com.composables.icons.lucide.Lucide
import coil3.compose.AsyncImage
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Profile screen reached from the TopBar avatar. Mirrors chino-web's
 * ProfilePage (/me): the active account's identity (avatar + name + email
 * from the OIDC userinfo claims persisted on the Account), a Sign out
 * action, and the watch history — newest first — read from the same
 * `GET /v1/me/watched?limit=60` endpoint the web + TV clients call
 * ([ChinoApi.watched]).
 *
 * The history renders as a COMPACT ROW LIST in the spirit of the detail
 * page's episodes list (same card surface + #21262D dividers), but denser:
 * each row is a small thumbnail (landscape still for episodes, poster
 * otherwise), title + meta line, then a right-aligned watched date and the
 * title actions' watched toggle, on - a dark check on green, named
 * "watched" - whose press takes the title off, through the DELETE
 * /me/items/{id}/watched contract ([ChinoApi.deleteWatched]). Tapping a
 * row pushes Detail (same as Watchlist).
 *
 * Episode rows show the SERIES title as the row title with `SxxExx ·
 * episode title` beneath; /me/watched embeds plain catalogue Items (no
 * series_title field), so the parent titles are resolved with follow-up
 * GET /v1/items/{parent_id} calls, deduped per series, after the list
 * paints.
 *
 * Sign out removes the active account from the [AccountStore]. The
 * AppContainer's activeAccountId watcher invalidates the stream token on the
 * resulting active-account change. Where we land after removal depends on how
 * many accounts remain: ≥1 → the "Who's watching?" picker; 0 → Auth. This
 * matches the boot-gate heuristic in App.kt.
 */
class ProfileScreen : Screen {
    override val key: ScreenKey = uniqueScreenKey

    @Composable
    override fun Content() {
        val nav = LocalNavigator.currentOrThrow
        val container = LocalAppContainer.current
        val scope = rememberCoroutineScope()
        val activeAccount by container.accountStore.activeAccount.collectAsState(initial = null)

        // null == loading; emptyList == loaded-but-empty (distinct states so we
        // show a spinner before showing "nothing watched yet", same as web).
        var history by remember { mutableStateOf<List<Item>?>(null) }
        // The question before a sign-out that deletes the account's
        // downloads: what goes, non-null while it is open.
        var signOutDownloads by remember { mutableStateOf<DownloadsSummary?>(null) }
        // A sign-out runs to its end once started (the TV's last position
        // written first, up to a few seconds): busy until the screen goes,
        // and no second one meanwhile.
        var signingOut by remember { mutableStateOf(false) }
        val device = LocalDeviceKind.current
        val signOut: (castingSaid: Boolean) -> Unit = { castingSaid ->
            val id = activeAccount?.id
            if (id != null && !signingOut) {
                signingOut = true
                scope.launch {
                    signOutOfThisPhone(container, id, castingSaid)
                    val remaining = container.accountStore.snapshotBlocking().accounts
                    if (remaining.isEmpty()) nav.replaceAll(AuthScreen()) else nav.replaceAll(AccountPickerScreen())
                }
            }
        }
        // parent_id -> series title, resolved after the history paints so
        // episode rows can show the series as the row title. Missing entries
        // fall back to the episode's own title.
        var seriesTitles by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
        // Mint the (account-scoped) stream token here rather than reading the
        // cached `current` — Profile is reachable directly (TopBar avatar /
        // Settings) and the account-switch path invalidates the token, so
        // `current` is often null here and posters would get `?stream=` (empty).
        var token by remember { mutableStateOf("") }

        LaunchedEffect(activeAccount?.id) {
            history = null
            seriesTitles = emptyMap()
            token = runCatching { container.streamTokenManager.valid() }.getOrDefault("")
            val items = runCatching { container.chinoApi.watched(limit = 60).items }
                .getOrElse { emptyList() }
            // One row for a file that holds several episodes: chino-api
            // marks each of them watched together.
            history = items?.let { oneRowPerFile(it) }
            // Resolve the parent series titles for episode rows (deduped, in
            // parallel, each fetch individually fallible). The list is already
            // on screen at this point; rows upgrade in place as titles land.
            val parentIds = items
                .filter { it.kind == "episode" }
                .mapNotNull { it.parentId }
                .distinct()
            if (parentIds.isNotEmpty()) {
                seriesTitles = coroutineScope {
                    parentIds.map { pid ->
                        async {
                            runCatching { container.chinoApi.getItem(pid) }
                                .getOrNull()
                                ?.let { pid to it.title }
                        }
                    }.awaitAll().filterNotNull().toMap()
                }
            }
        }

        val baseUrl = container.config.apiBaseUrl.trimEnd('/')

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            val isWide = maxWidth >= 600.dp
            val outerPad = if (isWide) 24.dp else 16.dp

            LazyColumn(
                contentPadding = PaddingValues(
                    start = outerPad,
                    end = outerPad,
                    top = 0.dp,
                    bottom = outerPad,
                ),
                modifier = Modifier.fillMaxSize().statusBarsPadding(),
            ) {
                item {
                    Column {
                        ProfileHeader(onBack = { nav.pop() })
                        IdentityCard(
                            displayName = activeAccount?.displayName ?: "Account",
                            email = activeAccount?.email.orEmpty(),
                        )
                        // What the avatar's menu holds on a computer, in its
                        // order (19.5.5): the account, the server's addon
                        // pages in a group of their own, and sign out last,
                        // set apart. The watch history is the screen's own.
                        AddonPagesGroup(
                            onOpen = { c -> nav.push(AddonPageScreen(c.addon, c.key)) },
                            modifier = Modifier.padding(top = 16.dp),
                        )
                        SignOutItem(
                            enabled = !signingOut,
                            onClick = {
                                // Its downloads go with it: asked first. None: as before.
                                val summary = activeAccount?.id?.let { downloadsOf(container, it) }
                                if (asksBeforeLeaving(summary, container, activeAccount?.id)) signOutDownloads = summary ?: DownloadsSummary(0, 0L) else signOut(false)
                            },
                            modifier = Modifier.padding(top = 16.dp),
                        )
                        signOutDownloads?.let { summary ->
                            // While it casts: casting stops too, the question says.
                            val id = activeAccount?.id.orEmpty()
                            val casting = container.castingDeviceOf(id) != null
                            DownloadsGoQuestion(
                                title = SIGN_OUT_TITLE,
                                sentence = withCastingSentence(if (summary.isEmpty) "" else yourDownloadsGoSentence(summary, device), container, id),
                                // The question stays, its danger button
                                // busy, until the sign-out is done and the
                                // screen goes.
                                onConfirm = { signOut(casting) },
                                onDismiss = { signOutDownloads = null },
                                busy = signingOut,
                            )
                        }
                        // The web's h2, in the heading face.
                        Text(
                            text = "Watch history",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = ChinoHeading,
                            modifier = Modifier.padding(top = 24.dp, bottom = 12.dp),
                        )
                    }
                }

                val list = history
                when {
                    list == null -> item {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(160.dp),
                            contentAlignment = Alignment.Center,
                        ) { CircularProgressIndicator() }
                    }

                    list.isEmpty() -> item {
                        Text(
                            text = "Nothing watched yet. A movie or an episode shows here once you " +
                                "finish it, or mark it as watched.",
                            color = ChinoMuted,
                            fontSize = 14.sp,
                        )
                    }

                    // Compact row list on one #161B22 card (rounded ends on
                    // the first/last rows, #21262D dividers between — the
                    // detail page's episodes-list idiom, denser).
                    else -> itemsIndexed(list, key = { _, it -> it.id }) { index, item ->
                        val shape = when {
                            list.size == 1 -> RectangleShape
                            index == 0 -> RectangleShape
                            index == list.lastIndex ->
                                RectangleShape
                            else -> RectangleShape
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .background(ChinoSurface),
                        ) {
                            if (index > 0) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(1.dp)
                                        .background(ChinoBorder2),
                                )
                            }
                            HistoryRow(
                                item = item,
                                seriesTitle = item.parentId?.let { seriesTitles[it] },
                                baseUrl = baseUrl,
                                token = token,
                                onClick = { nav.push(DetailScreen(item.id)) },
                                onUnwatch = {
                                    // Optimistic removal; restore the snapshot
                                    // if the DELETE fails (same revert pattern
                                    // as the detail page's watched toggle).
                                    val snapshot = history
                                    history = snapshot?.filterNot { it.id == item.id }
                                    scope.launch {
                                        runCatching { container.chinoApi.deleteWatched(item.id) }
                                            .onFailure { history = snapshot }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileHeader(onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RectangleShape)
                .background(ChinoSurfaceHi)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Lucide.ArrowLeft,
                contentDescription = "Back",
                tint = Color.White,
                modifier = Modifier.size(20.dp),
            )
        }
        // The web's h1, in the heading face.
        Text(
            text = "Account",
            color = Color.White,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            style = ChinoHeading,
        )
    }
}

@Composable
private fun IdentityCard(displayName: String, email: String) {
    // Mirrors web's identity card: #161B22 fill, #30363D hairline, avatar +
    // name/email. On a phone the row stays single-line; the name and the
    // email truncate. Sign out is an item of its own, last ([SignOutItem]).
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RectangleShape)
            .background(ChinoSurface)
            .border(width = 1.dp, color = ChinoBorder, shape = RectangleShape)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Avatar(displayName = displayName, email = email, size = 64.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = displayName,
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (email.isNotBlank() && email != displayName) {
                Text(
                    text = email,
                    color = ChinoMuted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Sign out: last on the screen's items, set apart in a box of its own, as
 * the avatar's menu has it on a computer (19.5.5) - an item as the addon
 * pages' are, its icon and its word. It takes no press while a sign-out runs.
 */
@Composable
private fun SignOutItem(enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(ChinoSurface)
            .border(width = 1.dp, color = ChinoBorder, shape = RectangleShape)
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = Lucide.LogOut,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(20.dp),
        )
        Text(text = "Sign out", color = Color.White, fontSize = 15.sp)
    }
}

/**
 * One watch-history row. The detail page's EpisodeRow idiom, denser: 56dp
 * thumbnail (landscape still for episodes, 2:3 poster otherwise), title +
 * meta line, then a right-aligned watched date and the watched toggle, on:
 * the check on green, one icon for one meaning on every screen (docs/chino
 * title actions), as a title's page draws it. The whole row clicks through
 * to Detail; the toggle's tap is consumed locally so it doesn't also open
 * the row.
 */
@Composable
internal fun HistoryRow(
    item: Item,
    seriesTitle: String?,
    baseUrl: String,
    token: String,
    onClick: () -> Unit,
    onUnwatch: () -> Unit,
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
            Text(
                // Episodes lead with the series title; the episode itself
                // moves to the SxxExx meta line below (web CW-card parity).
                text = if (isEpisode) (seriesTitle ?: item.title) else item.title,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (isEpisode) {
                val epNum = episodeCode(item.seasonNumber, item.episodeNumber, item.episodeEnd)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (epNum.isNotEmpty()) {
                        Text(text = epNum, color = ChinoCloudBlue, fontSize = 12.sp)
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
                // year • rating, rating in accent blue — same meta line the
                // poster cards render (MediaCard / SimilarCard).
                val ratingText = item.rating?.let { ((it * 10).toInt() / 10.0).toString() }
                if (item.year != null || ratingText != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        item.year?.let {
                            Text(it.toString(), color = ChinoMuted, fontSize = 12.sp)
                        }
                        ratingText?.let {
                            if (item.year != null) {
                                Text("•", color = ChinoMuted, fontSize = 12.sp)
                            }
                            Text(it, color = ChinoCloudBlue, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        watchedDateLabel(item.watchedAt)?.let {
            Text(text = it, color = ChinoMuted, fontSize = 12.sp, maxLines = 1)
        }
        WatchedButton(watched = true, onToggle = onUnwatch)
    }
}

private val MonthAbbrev =
    listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** RFC3339 "2026-06-12T18:23:45Z" -> "Jun 12" (no kotlinx-datetime dep;
 *  the watched stamp's calendar date is all the row needs). */
private fun watchedDateLabel(rfc3339: String?): String? {
    if (rfc3339 == null || rfc3339.length < 10) return null
    val month = rfc3339.substring(5, 7).toIntOrNull() ?: return null
    val day = rfc3339.substring(8, 10).toIntOrNull() ?: return null
    if (month !in 1..12) return null
    return "${MonthAbbrev[month - 1]} $day"
}
