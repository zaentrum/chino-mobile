package cloud.nalet.chino.mobile.ui.auth

import androidx.compose.ui.graphics.RectangleShape

import cloud.nalet.chino.mobile.ui.theme.ChinoBg
import cloud.nalet.chino.mobile.ui.theme.ChinoBg2
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoDim
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoFg2
import cloud.nalet.chino.mobile.ui.theme.ChinoGreen
import cloud.nalet.chino.mobile.ui.theme.ChinoHeading
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.core.screen.ScreenKey
import cafe.adriel.voyager.core.screen.uniqueScreenKey
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.LocalSignInLauncher
import cloud.nalet.chino.mobile.data.auth.keptOnThePhone
import cloud.nalet.chino.mobile.data.auth.learnLockAndCap
import cloud.nalet.chino.mobile.ui.components.Avatar
import cloud.nalet.chino.mobile.ui.shell.MainShellScreen
import cloud.nalet.chino.mobile.ui.shell.Section
import cloud.nalet.chino.mobile.ui.downloads.LocalDeviceKind
import cloud.nalet.chino.mobile.data.downloads.DownloadsSummary
import cloud.nalet.chino.mobile.data.downloads.Owner
import cloud.nalet.chino.mobile.data.downloads.REMOVE_ACCOUNT_LABEL
import cloud.nalet.chino.mobile.data.downloads.REMOVE_ACCOUNT_TITLE
import cloud.nalet.chino.mobile.data.downloads.accountDownloadsGoSentence
import cloud.nalet.chino.mobile.data.downloads.accountRemovedSentence
import cloud.nalet.chino.mobile.data.downloads.castingStopsSentence
import cloud.nalet.chino.mobile.data.downloads.pickerHintLine
import cloud.nalet.chino.mobile.ui.downloads.removeFromThisPhone
import cloud.nalet.chino.mobile.ui.components.QuestionDialog
import cloud.nalet.chino.mobile.ui.components.SystemBackHandler
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.X
import kotlinx.coroutines.launch

/**
 * "Who's watching?" account picker — phone/tablet touch adaptation of
 * chino-androidtv's AccountPickerScreen. Lists every saved account (avatar +
 * name, the active one highlighted), an "Add account" tile that re-runs the
 * AppAuth sign-in flow and persists a new account, and a per-account remove.
 *
 * Tapping an account makes it active and lands on the main shell. The
 * AppContainer's activeAccountId watcher invalidates the stream token on the
 * switch so the new user's poster/player URLs are signed for them
 * ([StreamTokenManager.invalidate]); the authenticated Ktor client also reads
 * the new account's bearer on its next call, so data refreshes for the new
 * user automatically.
 *
 * Accounts arrive pre-sorted lastUsedAt DESC from [AccountStore.accounts], so
 * the tile order matches the TV's last-used-first layout. We seed the cold-
 * emitting flow with [AccountStore.snapshotBlocking] so the grid renders its
 * real tiles on the first frame rather than flashing the Add-account tile
 * alone.
 *
 * Reached from: the boot gate / sign-out (≥1 account remaining), and the
 * Profile screen's Sign out (it routes here when other accounts remain).
 */
class AccountPickerScreen(
    /** Where the shell opens once an account is picked: its downloads, for
     *  an offline start ("Who's watching?" works without the server). */
    private val startSection: Section = Section.Home,
) : Screen {
    override val key: ScreenKey = uniqueScreenKey

    @Composable
    override fun Content() {
        val nav = LocalNavigator.currentOrThrow
        val container = LocalAppContainer.current
        val launcher = LocalSignInLauncher.current
        val scope = rememberCoroutineScope()
        val store = container.accountStore

        val seed = remember { store.snapshotBlocking().accounts }
        val accounts by store.accounts.collectAsState(initial = seed)
        val activeId by store.activeAccountId.collectAsState(initial = store.snapshotBlocking().activeAccount?.id)

        // Drives the "Add account" sign-in. Reuses AuthScreenModel so the
        // userinfo lookup + Account persist is identical to first-run sign-in.
        val authModel = remember { AuthScreenModel(container) }
        val authState by authModel.state.collectAsState()
        var pendingRemoval by remember { mutableStateOf<Account?>(null) }
        // A switch or a removal on its way - it waits for the TV's last
        // position while the account casts: the account it is for, its tile
        // busy, no tile takes a tap, and Back waits for it.
        var leaving by remember { mutableStateOf<String?>(null) }
        SystemBackHandler(enabled = leaving != null) { }
        // The account whose code is asked (3.C16): kept while the screen is,
        // never saved with it - a screen brought back after the app was
        // ended asks nothing until an account is chosen again.
        var asking by remember { mutableStateOf<String?>(null) }
        // The accounts with a code, or that may have one, the server didn't
        // answer for: dimmed, "needs the server".
        // One entry for each account, each written only by its own answer:
        // the answers come in any order, and none may undo another's.
        val needsServer = remember { mutableStateMapOf<String, Boolean>() }
        // Alone, with no account's screen under it, nobody is open: the
        // account that stays the active one too, also where it is the only
        // one left after the other was removed here.
        LaunchedEffect(Unit) {
            if (nav.size == 1) keptOnThePhone { store.keepBehindWhosWatching() }
        }
        // Whether each account has a code, asked as it as the screen opens
        // and kept with it for when the server can't be reached. The account
        // open now, where it may stay without the server, isn't dimmed.
        LaunchedEffect(Unit) {
            store.snapshotBlocking().accounts.forEach { acct ->
                launch {
                    val learned = container.learnLockAndCap(acct.id)
                    needsServer[acct.id] = needsTheServer(acct.id, learned, store.snapshotBlocking())
                }
            }
        }

        val shell: () -> Unit = { nav.replaceAll(MainShellScreen(startSection = startSection)) }
        // The request to set a code (3.C17), once, before home: the account
        // opened, and the accounts with an age limit beside it; then the
        // dialog set a code, where the person chose it.
        var requesting by remember { mutableStateOf<Pair<Account, List<Account>>?>(null) }
        var settingCode by remember { mutableStateOf<Account?>(null) }
        val opened: (String) -> Unit = { id ->
            scope.launch {
                val limited = askOnceForCode(container, id)
                val acct = store.snapshotBlocking().accounts.firstOrNull { it.id == id }
                if (limited != null && acct != null) requesting = acct to limited else shell()
            }
        }

        // When the Add-account sign-in completes, the new account is already
        // persisted + set active by AuthScreenModel; the request, then the
        // shell.
        LaunchedEffect(authState) {
            if (authState is AuthUiState.Authenticated) {
                val id = store.snapshotBlocking().activeAccount?.id
                if (id != null) opened(id) else nav.replaceAll(MainShellScreen())
            }
        }

        val signing = authState is AuthUiState.Signing
        val busy = signing || leaving != null || asking != null || requesting != null || settingCode != null

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            val isWide = maxWidth >= 600.dp
            // Tablet shows wider tiles in more columns; phone packs ~3-up.
            val minTile = if (isWide) 160.dp else 110.dp
            val outerPad = if (isWide) 48.dp else 24.dp

            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = minTile),
                contentPadding = PaddingValues(outerPad),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
                // Edge to edge, the heading starts below the status bar (and
                // App's accent strip over it), as on Profile.
                modifier = Modifier.fillMaxSize().statusBarsPadding(),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        // A page title, in the heading face.
                        Text(
                            text = "Who's watching?",
                            color = Color.White,
                            fontSize = if (isWide) 34.sp else 26.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = ChinoHeading,
                        )
                        Text(
                            text = pickerHintLine(LocalDeviceKind.current),
                            color = ChinoMuted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(top = 6.dp, bottom = 8.dp),
                        )
                    }
                }

                // The blue frame: the account open now, or, where none is -
                // the one open went (3.C20) - the one used last.
                val framed = activeId ?: accounts.firstOrNull()?.id
                items(accounts, key = { it.id }) { account ->
                    AccountTile(
                        account = account,
                        isActive = account.id == framed,
                        enabled = !busy,
                        switching = leaving == account.id && pendingRemoval == null,
                        needsServer = needsServer[account.id] == true,
                        onSelect = {
                            if (leaving == null && asking == null) {
                                leaving = account.id
                                scope.launch {
                                    // Opened where every account opens
                                    // (3.C16, 3.C20): with a code, nothing
                                    // opens until the server takes it.
                                    when (val opening = openAccount(container, account.id, OpenedBy.Pick)) {
                                        Opening.Opened -> opened(account.id)
                                        // Without the server it can't be
                                        // chosen: dimmed, and nothing opens,
                                        // no dialog either.
                                        is Opening.CodeAsked -> {
                                            needsServer[account.id] = !opening.reachable
                                            if (opening.reachable) asking = account.id
                                        }
                                        // It signs in again, asked for its
                                        // password; nothing opens meanwhile.
                                        Opening.SignInRefused -> authModel.signIn(launcher)
                                        // Gone, or the phone couldn't keep
                                        // it as the open one: nothing opens.
                                        Opening.NotHere, Opening.NotKept -> Unit
                                    }
                                    leaving = null
                                }
                            }
                        },
                        onRemove = { pendingRemoval = account },
                    )
                }

                item(key = "__add_account__") {
                    AddAccountTile(
                        signing = signing,
                        enabled = !busy,
                        onClick = { if (!busy) scope.launch { authModel.signIn(launcher) } },
                    )
                }
            }
        }

        asking?.let { id ->
            val acct = accounts.firstOrNull { it.id == id }
            if (acct == null) {
                asking = null
            } else {
                EnterCodeDialog(
                    account = acct,
                    onOpened = {
                        asking = null
                        opened(acct.id)
                    },
                    onSignInRefused = {
                        asking = null
                        authModel.signIn(launcher)
                    },
                    onDismiss = { asking = null },
                )
            }
        }

        requesting?.let { (acct, limited) ->
            CodeRequestDialog(
                limited = limited,
                device = LocalDeviceKind.current,
                onNotNow = {
                    requesting = null
                    shell()
                },
                onSetACode = {
                    requesting = null
                    settingCode = acct
                },
            )
        }
        settingCode?.let { acct ->
            cloud.nalet.chino.mobile.ui.profile.LockCodeDialog(
                account = acct,
                kind = cloud.nalet.chino.mobile.ui.profile.LockDialogKind.Set,
                onDone = {
                    settingCode = null
                    shell()
                },
                onKeepsNoCodes = {
                    settingCode = null
                    shell()
                },
                onDismiss = {
                    settingCode = null
                    shell()
                },
            )
        }

        pendingRemoval?.let { acct ->
            // The account's downloads on this phone, which go with it.
            val owner = Owner(container.serverBase, acct.id)
            val summary = remember(acct.id) { container.downloads?.summaryOf(owner) ?: DownloadsSummary(0, 0L) }
            // While it casts: casting stops too, the question says.
            val castingTo = remember(acct.id) { container.castingDeviceOf(acct.id) }
            ConfirmRemoveDialog(
                account = acct,
                downloads = summary,
                castingTo = castingTo,
                busy = leaving == acct.id,
                onConfirm = {
                    if (leaving == null) {
                        leaving = acct.id
                        scope.launch {
                            // Alone on who's watching, the account left is
                            // not to count as open: kept before the other
                            // goes, or nothing is removed.
                            if (nav.size == 1 && !keptOnThePhone { store.keepBehindWhosWatching() }) {
                                pendingRemoval = null
                                leaving = null
                                return@launch
                            }
                            // An explicit removal on this phone: casting
                            // stops, its downloads go, as the question said.
                            val wasOpen = acct.id == store.snapshotBlocking().activeAccount?.id
                            removeFromThisPhone(container, acct.id, castingSaid = castingTo != null)
                            val remaining = store.snapshotBlocking().accounts
                            pendingRemoval = null
                            leaving = null
                            // Removing the last account leaves nobody to
                            // pick — fall through to Auth, matching App.kt's
                            // boot gate. The account open removed, nobody is
                            // open (3.C20): who's watching alone, with no
                            // screen of it under to go back to.
                            if (remaining.isEmpty()) nav.replaceAll(AuthScreen())
                            else if (wasOpen && nav.size > 1) nav.replaceAll(AccountPickerScreen(startSection))
                        }
                    }
                },
                onDismiss = { pendingRemoval = null },
            )
        }
    }
}

@Composable
private fun AccountTile(
    account: Account,
    isActive: Boolean,
    enabled: Boolean,
    /** The switch to it is on its way: a spinner over its avatar. */
    switching: Boolean,
    /** It has a code, or may have one, and the server can't be reached:
     *  dimmed, "needs the server" under its name. */
    needsServer: Boolean,
    onSelect: () -> Unit,
    onRemove: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RectangleShape)
            .clickable(enabled = enabled, onClick = onSelect)
            .semantics { if (switching) stateDescription = "busy" }
            .padding(8.dp),
    ) {
        Box(contentAlignment = Alignment.TopEnd, modifier = Modifier.alpha(if (needsServer) NEEDS_SERVER_ALPHA else 1f)) {
            Box(
                modifier = Modifier
                    .size(96.dp)
                    .clip(RectangleShape)
                    .then(
                        if (isActive) {
                            Modifier.border(width = 3.dp, color = ChinoCloudBlue, shape = RectangleShape)
                        } else Modifier,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Avatar(displayName = account.displayName, email = account.email, size = 88.dp)
                if (switching) {
                    Box(modifier = Modifier.size(88.dp).background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(36.dp), color = Color.White)
                    }
                }
            }
            // The remove badge: a ✕ on the tile's corner, "remove account"
            // to a screen reader - removing an account, not signing out of
            // it (the TV uses long-press; a phone gets a tap target, with no
            // remote's long press to offer).
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RectangleShape)
                    .background(ChinoBg2)
                    .border(width = 1.dp, color = ChinoBorder, shape = RectangleShape)
                    .clickable(enabled = enabled, onClickLabel = REMOVE_ACCOUNT_LABEL, role = Role.Button, onClick = onRemove)
                    .semantics { contentDescription = REMOVE_ACCOUNT_LABEL },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Lucide.X,
                    contentDescription = null,
                    tint = ChinoFg2,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        Text(
            text = account.displayName,
            color = if (isActive) Color.White else ChinoFg2,
            fontSize = 14.sp,
            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.alpha(if (needsServer) NEEDS_SERVER_ALPHA else 1f),
        )
        if (needsServer) {
            Text(
                text = NEEDS_THE_SERVER,
                color = ChinoDim,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 0.dp),
            )
        }
    }
}

/** An account that can't be chosen without the server: dimmed as the
 *  design system dims what can't be used now. */
private const val NEEDS_SERVER_ALPHA = 0.45f

/** Whether [id] is dimmed after what the server [learned] of it: where no
 *  answer came and the account has a code, or was never asked - but for the
 *  account open now, where it may stay without the server
 *  ([WITHOUT_THE_SERVER_THE_OPEN_ACCOUNT_STAYS]). */
internal fun needsTheServer(
    id: String,
    learned: cloud.nalet.chino.mobile.data.auth.Learned,
    now: cloud.nalet.chino.mobile.data.auth.AccountStore.Snapshot,
): Boolean {
    if (learned != cloud.nalet.chino.mobile.data.auth.Learned.NoAnswer) return false
    val kept = now.accounts.firstOrNull { it.id == id }?.lockSet
    val stays = WITHOUT_THE_SERVER_THE_OPEN_ACCOUNT_STAYS && now.activeAccount?.id == id
    return kept != false && !stays
}

@Composable
private fun AddAccountTile(signing: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RectangleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(96.dp)
                .clip(RectangleShape)
                .background(Color(0x1AFFFFFF)),
            contentAlignment = Alignment.Center,
        ) {
            if (signing) {
                CircularProgressIndicator(modifier = Modifier.size(36.dp), color = Color.White)
            } else {
                Icon(
                    imageVector = Lucide.Plus,
                    contentDescription = "Add account",
                    tint = Color.White,
                    modifier = Modifier.size(40.dp),
                )
            }
        }
        Text(
            text = if (signing) "Signing in…" else "Add account",
            color = ChinoFg2,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * The question before an account goes from the phone: the one question the
 * app asks before what can't be undone ([QuestionDialog]) - "remove
 * account", what goes ("The 23 downloads of Anna, 12.4 GB, are deleted from
 * this phone.", or with none "This removes Anna from this phone. ..."), that
 * casting stops while it casts, "cancel" and "remove account". [busy]: the
 * removal runs, and the question stays until it is done.
 */
@Composable
private fun ConfirmRemoveDialog(
    account: Account,
    downloads: DownloadsSummary,
    /** The device the account casts to now, if it does: casting stops. */
    castingTo: String?,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val device = LocalDeviceKind.current
    val goes = if (downloads.isEmpty) {
        accountRemovedSentence(account.displayName, device)
    } else {
        accountDownloadsGoSentence(downloads, account.displayName, device)
    }
    QuestionDialog(
        title = REMOVE_ACCOUNT_TITLE,
        body = listOfNotNull(goes, castingTo?.let(::castingStopsSentence)).joinToString(" "),
        action = REMOVE_ACCOUNT_TITLE,
        onAction = onConfirm,
        onDismiss = onDismiss,
        busy = busy,
    )
}
