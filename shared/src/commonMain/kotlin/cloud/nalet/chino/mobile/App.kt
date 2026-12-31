package cloud.nalet.chino.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import cafe.adriel.voyager.navigator.CurrentScreen
import cafe.adriel.voyager.navigator.Navigator
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.semantics.clearAndSetSemantics
import cloud.nalet.chino.mobile.ui.devices.CloseControlsWhere
import cloud.nalet.chino.mobile.ui.devices.DevicesConnection
import cloud.nalet.chino.mobile.ui.devices.DevicesList
import cloud.nalet.chino.mobile.ui.devices.FootBar
import cloud.nalet.chino.mobile.ui.devices.RemoteControlsOverlay
import cloud.nalet.chino.mobile.ui.devices.closeDeviceList
import cloud.nalet.chino.mobile.ui.devices.deviceControlsOpen
import cloud.nalet.chino.mobile.ui.devices.deviceListOpen
import cloud.nalet.chino.mobile.ui.devices.devicesBarThere
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.auth.LocalSignInLauncher
import cloud.nalet.chino.mobile.data.auth.SignInLauncher
import cloud.nalet.chino.mobile.data.downloads.Reach
import cloud.nalet.chino.mobile.data.downloads.StartScreen
import cloud.nalet.chino.mobile.data.downloads.startScreen
import cloud.nalet.chino.mobile.ui.auth.AccountPickerScreen
import cloud.nalet.chino.mobile.ui.auth.AuthScreen
import cloud.nalet.chino.mobile.ui.auth.StartOverWhenAccountDeleted
import cloud.nalet.chino.mobile.ui.auth.WITHOUT_THE_SERVER_THE_OPEN_ACCOUNT_STAYS
import cloud.nalet.chino.mobile.ui.auth.WhosWatchingAfterAWhile
import cloud.nalet.chino.mobile.ui.auth.WhosWatchingOnceTheServerAnswers
import cloud.nalet.chino.mobile.ui.auth.keepOpenedWithoutTheServer
import cloud.nalet.chino.mobile.ui.auth.lockHolds
import cloud.nalet.chino.mobile.ui.settings.PlaybackSettingsReading
import cloud.nalet.chino.mobile.ui.components.personPresses
import cloud.nalet.chino.mobile.ui.downloads.ProvideDeviceKind
import cloud.nalet.chino.mobile.ui.shell.Section
import cloud.nalet.chino.mobile.ui.notices.NoticesPolling
import cloud.nalet.chino.mobile.ui.addons.AddonPageScreen
import cloud.nalet.chino.mobile.ui.addons.ContributionsReading
import cloud.nalet.chino.mobile.ui.addons.LocalAddonGo
import cloud.nalet.chino.mobile.ui.addons.NavigatorGo
import cloud.nalet.chino.mobile.ui.onboarding.AddServerScreen
import cloud.nalet.chino.mobile.ui.player.AutoCloseGuard
import cloud.nalet.chino.mobile.ui.player.HoldInputAfterAutoClose
import cloud.nalet.chino.mobile.ui.player.LocalAutoCloseGuard
import cloud.nalet.chino.mobile.ui.player.PlayerScreen
import cloud.nalet.chino.mobile.ui.player.StartsHere
import cloud.nalet.chino.mobile.ui.shell.LogoMark
import cloud.nalet.chino.mobile.ui.shell.MainShellScreen
import cloud.nalet.chino.mobile.ui.theme.ChinoTheme
import cloud.nalet.chino.mobile.ui.theme.SignedAppImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** App-scoped DI handle. Screens access this via [current] rather than
 *  receiving AppContainer in their constructors, because Voyager preserves
 *  screens across configuration change / process death by writing them into
 *  a Bundle — AppContainer isn't Serializable (it owns HTTP clients,
 *  coroutine scopes, native handles) and putting it into a Bundle would
 *  throw NotSerializableException, exactly the crash observed on the first
 *  auth-redirect handoff. */
val LocalAppContainer = staticCompositionLocalOf<AppContainer> {
    error("LocalAppContainer not provided — wire it in App() before the Navigator.")
}

/**
 * Host-supplied "rebuild the app graph" hook. After the user connects to (or
 * changes) a server, the AppContainer's lazy clients (OIDC / Ktor / config)
 * may already have been materialised from the previous (build-default) server
 * config; `save()` doesn't rebuild them. Mirroring chino-androidtv's
 * process-restart-on-connect, the host recreates the AppContainer + remounts
 * the App so the graph re-reads the just-saved server. Android backs this with
 * Activity.recreate() (+ a fresh AppContainer); iOS with a fresh AppContainer
 * and a remount (MainViewController).
 */
val LocalAppRestart = staticCompositionLocalOf<() -> Unit> {
    {} // default no-op; Android MainActivity provides the real recreate.
}

/**
 * Pick the initial screen from an AccountStore snapshot resolved off the
 * main thread — AppContainer's accountStore is `by lazy` so its first
 * access materialises the EncryptedSharedPreferences master key, which
 * round-trips through AndroidKeyStore / iOS Keychain and can stall multiple
 * seconds. Doing that work on the main thread used to fire
 * "failed to complete startup" ANRs on emulators reliably. While the
 * snapshot resolves the [BootSplash] (`>c` logo on the dark canvas) is
 * shown, then Navigator composes with the correct initial screen — Voyager
 * doesn't re-pick the start destination on recomposition, so we have to
 * wait for the real value before mounting it.
 *
 * Host platforms (Android MainActivity, iOS MainViewController) pass their
 * platform-specific [SignInLauncher] via [signInLauncher]; AuthScreen pulls
 * it from [LocalSignInLauncher] when the user taps Sign in.
 */
@Composable
fun App(
    container: AppContainer,
    signInLauncher: SignInLauncher,
    /** Host hook to rebuild the app graph after a server connect/change:
     *  Android recreates its activity with a fresh container, iOS remounts
     *  with one. */
    restart: () -> Unit = {},
) {
    // Boot snapshot: account state PLUS whether a server is configured,
    // resolved together off the main thread (accountStore + serverConfigStore
    // are `by lazy`; their first access round-trips through platform storage).
    // Mirrors chino-androidtv's ChinoTvNavHost BootState, including the
    // upgrade-migration seed: an existing user (has accounts) with no stored
    // server is seeded from the build-flavor default so they land in the shell,
    // not the Add-Server screen. Fresh installs (no accounts, no server) fall
    // through to AddServerScreen.
    val boot by produceState<BootState?>(initialValue = null) {
        value = withContext(Dispatchers.Default) {
            val accts = container.accountStore.snapshotBlocking()
            var configured = container.serverConfigStore.current()?.isConfigured == true
            if (!configured && accts.accounts.isNotEmpty()) {
                container.serverConfigStore.save(container.buildDefaultServerConfig())
                configured = true
            }
            // Whether the server answers, where the phone keeps downloads:
            // without it the app opens on them (startScreen).
            val reach = if (configured && container.downloadsSupported) container.serverReach.check() else Reach.Unknown
            if (reach == Reach.Reachable) {
                container.appScope.launch {
                    runCatching { container.progressSync.flush() }
                    // Only the titles on the phone keep their last position.
                    runCatching { container.progressSync.forgetLastOfTitlesNotOnThePhone() }
                }
            }
            val start = startScreen(
                serverConfigured = configured,
                accounts = accts.accounts.size,
                hasActiveAccount = accts.activeAccount != null,
                reach = reach,
                downloadsSupported = container.downloadsSupported,
                offlineOpensTheOpenAccount = WITHOUT_THE_SERVER_THE_OPEN_ACCOUNT_STAYS,
            )
            // Open on its downloads without the server, the account open last
            // is open without its code where it has one (3.C16): the
            // server's next answer sends the app to who's watching.
            if (start == StartScreen.Downloads) keepOpenedWithoutTheServer(container)
            BootState(start = start, lockHolds = lockHolds(accts.accounts))
        }
    }
    // The player tells it how it closed; after it closed by itself, the
    // screen it returns to holds off Back and taps for a moment
    // (AutoCloseGuard).
    val autoCloseGuard = remember { AutoCloseGuard() }
    CompositionLocalProvider(
        LocalAppContainer provides container,
        LocalSignInLauncher provides signInLauncher,
        LocalAppRestart provides restart,
        LocalAutoCloseGuard provides autoCloseGuard,
    ) {
        // Images signed with a stream token valid as they are fetched.
        SignedAppImages(container)
        ChinoTheme {
          ProvideDeviceKind {
            val snapshot = boot
            // Every tap: a press never waits out a pause between renewals.
            Box(modifier = Modifier.fillMaxSize().personPresses()) {
                if (snapshot == null) {
                    BootSplash()
                } else {
                    // Start-destination gate (mirrors the TV NavHost):
                    //  - no server configured              -> Add-Server (neutral first run)
                    //  - server it cannot reach             -> the account's downloads,
                    //                                          after the picker for several
                    //  - server, no active account          -> Auth (sign in)
                    //  - server + >=2 accounts              -> "Who's watching?" picker
                    //  - server + exactly one active account -> MainShell
                    val initialScreen = when (snapshot.start) {
                        StartScreen.AddServer -> AddServerScreen()
                        StartScreen.SignIn -> AuthScreen()
                        StartScreen.AccountPicker -> AccountPickerScreen()
                        StartScreen.Home -> MainShellScreen()
                        StartScreen.Downloads -> MainShellScreen(startSection = Section.Downloads)
                        StartScreen.AccountPickerThenDownloads -> AccountPickerScreen(startSection = Section.Downloads)
                    }
                    // Around the navigator: a Back, a tap or an accessibility
                    // action meant for the player as it closed by itself does
                    // nothing to the screen it returned to.
                    HoldInputAfterAutoClose(autoCloseGuard) {
                        // Where an account on the phone has a code (3.C16),
                        // every start opens where startScreen says: the
                        // screens of an app the system ended - in an
                        // account, perhaps, its code given an hour ago - are
                        // not brought back.
                        Navigator(initialScreen, key = navigatorKey(snapshot.lockHolds, container.process)) { navigator ->
                            // An account the server deleted: the app starts
                            // over, whichever screen is open.
                            StartOverWhenAccountDeleted(navigator)
                            // Back after 15 minutes away, where an account
                            // has a code: who's watching (3.C16).
                            WhosWatchingAfterAWhile(navigator)
                            // An account opened without the server's word on
                            // its code: who's watching as the server answers
                            // again (3.C16).
                            WhosWatchingOnceTheServerAnswers(navigator)
                            // The bar of what plays elsewhere, or while
                            // casting, part of the screen's layout at its foot
                            // - a title's page, a person's, the notices. The
                            // shell draws its own above its bottom navigation,
                            // and the player none.
                            val top = navigator.lastItem
                            val ownBar = top is MainShellScreen || top is PlayerScreen ||
                                top is AddonPageScreen
                            // The connection to the account's other devices,
                            // once an account is in use (14.C19).
                            DevicesConnection(
                                signedInScreen = top !is AddServerScreen && top !is AuthScreen && top !is AccountPickerScreen,
                            )
                            // A title another device starts here (14.C27).
                            StartsHere(navigator)
                            val closeList = closeDeviceList()
                            LaunchedEffect(top) { closeList() }
                            // Where a card or a row of an addon leads: a title
                            // page or an addon's page, over the screen it is on.
                            val addonGo = remember(navigator) { NavigatorGo(navigator) }
                            CompositionLocalProvider(LocalAddonGo provides addonGo) {
                                // With the devices' bar at the foot, the page
                                // over it keeps no room of its own for the
                                // system's navigation bar.
                                val barThere = !ownBar && devicesBarThere()
                                // Under the full controls, or under the list,
                                // a screen reader reads nothing.
                                val covered = !ownBar && deviceListOpen() || deviceControlsOpen()
                                CloseControlsWhere(playsHere = top is PlayerScreen)
                                Box(modifier = Modifier.fillMaxSize()) {
                                    Column(modifier = Modifier.fillMaxSize().then(if (covered) Modifier.clearAndSetSemantics {} else Modifier)) {
                                        val room = if (barThere) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier
                                        Box(modifier = Modifier.fillMaxWidth().weight(1f).then(room)) { CurrentScreen() }
                                        if (!ownBar) FootBar(padNavigationBar = true)
                                    }
                                    if (!ownBar) DevicesList(padNavigationBar = true)
                                    // The full controls, over whichever page
                                    // has the bar (14.C21).
                                    if (top !is PlayerScreen) RemoteControlsOverlay()
                                }
                            }
                        }
                    }
                    // What addons told the signed-in person, asked for beside
                    // the navigator — whichever screen it shows — while the
                    // app is in the foreground.
                    NoticesPolling()
                    // What the server's addons add, asked for the same way
                    // (19.8): once signed in, in front again, and every five
                    // minutes while in front.
                    ContributionsReading()
                    // The account's playback settings, read the same way.
                    PlaybackSettingsReading()
                    // Short confirmations, over whichever screen shows.
                    cloud.nalet.chino.mobile.ui.components.ToastHost(container.toasts)
                }
                // M3 status-bar accent strip — scrims the system-status-
                // bar inset zone with #161B22 (one step lighter than the
                // canvas). Visually separates the system clock/icons from
                // the app's canvas without adding a hard divider line on
                // the chrome below. Renders on top of every screen because
                // it's the outermost Box's last child.
                StatusBarAccent()
            }
          }
        }
    }
}

/** Boot-time snapshot: account state plus whether a server is configured
 *  (post-migration), resolved together off the main thread so the Navigator's
 *  initial screen is locked on the first real frame. Mirrors the TV NavHost's
 *  BootState. */
private data class BootState(
    /** Where the app opens ([startScreen]). */
    val start: StartScreen,
    /** Whether the account lock holds on the phone ([lockHolds]). */
    val lockHolds: Boolean = false,
)

/** The navigator's key: where the account lock holds, one of this process's
 *  own, so that nothing saved by an earlier process is brought back. */
private fun navigatorKey(lockHolds: Boolean, process: String): String = if (lockHolds) "navigator-$process" else "navigator"


@Composable
private fun StatusBarAccent() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsTopHeight(WindowInsets.statusBars)
            .background(Color(0xFF161B22)),
    )
}

/** Brand-coloured cold-launch splash. Shows for the duration of the
 *  AccountStore first-access (EncryptedSharedPreferences open + decrypt) —
 *  typically <300 ms on real hardware, 1-3 s on AOSP x86 emulators where
 *  AndroidKeyStore is software-emulated. Same `>c` logo the LibraryScreen
 *  top bar renders, so the transition into the shell feels like the logo
 *  "finds its place" rather than the screen flashing through a blank frame. */
@Composable
private fun BootSplash() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0D1117)),
        contentAlignment = Alignment.Center,
    ) {
        LogoMark(sizeDp = 64)
    }
}
