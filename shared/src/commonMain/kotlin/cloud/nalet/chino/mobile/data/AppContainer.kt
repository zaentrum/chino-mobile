package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.data.account.ACCOUNT_DELETED_TOAST
import cloud.nalet.chino.mobile.data.account.AccountDeletion
import cloud.nalet.chino.mobile.data.account.ACCOUNT_DELETION_NOT_REACHED
import cloud.nalet.chino.mobile.data.account.AccountLeft
import cloud.nalet.chino.mobile.data.account.accountDeletionAnswer
import cloud.nalet.chino.mobile.data.account.deleteAccountThenSignOut
import cloud.nalet.chino.mobile.data.addons.ContributionsHttp
import cloud.nalet.chino.mobile.data.addons.ContributionsParts
import cloud.nalet.chino.mobile.data.addons.ContributionsStore
import cloud.nalet.chino.mobile.data.addons.KeptList
import cloud.nalet.chino.mobile.data.addons.KeptLists
import cloud.nalet.chino.mobile.data.addons.ListAnswer
import cloud.nalet.chino.mobile.data.addons.ListSubject
import cloud.nalet.chino.mobile.data.addons.Renewal
import cloud.nalet.chino.mobile.data.downloads.Reach
import cloud.nalet.chino.mobile.data.model.acceptLanguage
import cloud.nalet.chino.mobile.preferredLanguageTags
import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.api.ChinoApi
import cloud.nalet.chino.mobile.data.api.HttpClientFactory
import cloud.nalet.chino.mobile.data.api.callAccountOr
import cloud.nalet.chino.mobile.data.auth.AccountStore
import cloud.nalet.chino.mobile.data.auth.OidcDeviceClient
import cloud.nalet.chino.mobile.data.auth.OidcDiscovery
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.data.auth.RemovedAccount
import cloud.nalet.chino.mobile.data.auth.StreamTokenManager
import cloud.nalet.chino.mobile.data.auth.TokenManager
import cloud.nalet.chino.mobile.data.auth.TokenStore
import cloud.nalet.chino.mobile.currentTimeMillis
import cloud.nalet.chino.mobile.sinceBootMillis
import cloud.nalet.chino.mobile.data.devices.AskedPlayers
import cloud.nalet.chino.mobile.data.devices.BackgroundTasks
import cloud.nalet.chino.mobile.data.devices.CastHere
import cloud.nalet.chino.mobile.data.devices.CastPlays
import cloud.nalet.chino.mobile.data.devices.DeviceAnswer
import cloud.nalet.chino.mobile.data.devices.DeviceBar
import cloud.nalet.chino.mobile.data.devices.DevicesServer
import cloud.nalet.chino.mobile.data.devices.DevicesWhen
import cloud.nalet.chino.mobile.data.devices.OwnDevices
import cloud.nalet.chino.mobile.data.devices.PAUSED_KEPT_MS
import cloud.nalet.chino.mobile.data.devices.PLAYED_LATELY_MS
import cloud.nalet.chino.mobile.data.devices.PauseTask
import cloud.nalet.chino.mobile.data.devices.SignIn
import cloud.nalet.chino.mobile.data.devices.StartWish
import cloud.nalet.chino.mobile.data.devices.askOwnCast
import cloud.nalet.chino.mobile.data.devices.deviceCan
import cloud.nalet.chino.mobile.data.devices.followDevices
import cloud.nalet.chino.mobile.data.play.PlayDevice
import cloud.nalet.chino.mobile.data.downloads.DownloadPlanner
import cloud.nalet.chino.mobile.data.downloads.DownloadStarts
import cloud.nalet.chino.mobile.data.downloads.Downloads
import cloud.nalet.chino.mobile.data.downloads.DownloadsPlatform
import cloud.nalet.chino.mobile.data.downloads.MemoryProgressBookStore
import cloud.nalet.chino.mobile.data.downloads.Owner
import cloud.nalet.chino.mobile.data.downloads.PlanResult
import cloud.nalet.chino.mobile.data.downloads.ProgressQueue
import cloud.nalet.chino.mobile.data.downloads.ProgressSync
import cloud.nalet.chino.mobile.data.downloads.ServerReach
import cloud.nalet.chino.mobile.data.notices.NoticesRepository
import cloud.nalet.chino.mobile.data.play.PlayScreenName
import cloud.nalet.chino.mobile.data.play.PlaySessions
import cloud.nalet.chino.mobile.data.play.SessionsKept
import cloud.nalet.chino.mobile.data.telemetry.Telemetry
import cloud.nalet.chino.mobile.feedback.BugReporter
import cloud.nalet.chino.mobile.feedback.backgroundFailures
import cloud.nalet.chino.mobile.feedback.PendingReportStore
import cloud.nalet.chino.mobile.ui.components.Toast
import cloud.nalet.chino.mobile.ui.player.PlayChoice
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.flow.Flow

/**
 * Hand-rolled DI graph for the mobile client. Mirrors chino-androidtv's
 * AppContainer in shape so the two clients are easy to compare — the
 * difference is platform abstractions (expect/actual factories) and that
 * everything composed here is multiplatform-safe.
 */
class AppContainer(
    /** Build-flavor defaults supplied by the host (Android BuildConfig / iOS
     *  Info.plist). For the neutral self-host client these are ONLY the
     *  Add-Server prefilled default + a fallback; the live values come from
     *  the persisted [ServerConfig] via [config] below. */
    private val buildConfig: AppConfig,
    private val accountStoreFactory: PlatformAccountStoreFactory,
    private val tokenStoreFactory: PlatformTokenStoreFactory,
    private val settingsStoreFactory: PlatformSettingsStoreFactory,
    private val serverConfigStoreFactory: PlatformServerConfigStoreFactory,
    /** Static device/app fields the host platform supplies — model,
     *  manufacturer, OS version, app flavor, etc. Stamped on every
     *  telemetry event without each call site re-passing the same fields. */
    private val deviceStaticContext: Map<String, String>,
    /** Crash-report files the host's uncaught-exception handler wrote on a
     *  previous process's way down; BugReporter.flushPending drains them
     *  once signed in. Defaults null for hosts without a crash handler
     *  (iOS for now). */
    private val pendingReportStore: PendingReportStore? = null,
    /** Hosts the Add-Server probe may reach over plain http (iOS: localhost
     *  only — see [ServerBootstrap]); every other host is https only. */
    private val allowPlainHttp: (host: String) -> Boolean = { true },
    /** Downloads and playing without the server, where the platform has
     *  them (Android); null: none ([DownloadsPlatform]). */
    private val downloadsPlatform: DownloadsPlatform? = null,
    /** What this screen is called in a play session: the name its owner
     *  gave it, else its model, and whether it is a tablet. */
    private val screenName: () -> PlayScreenName = {
        PlayScreenName(deviceStaticContext["device_model"] ?: "phone", "phone")
    },
) {
    /** The app's version, as its host names it; null where it names none. */
    val appVersion: String? get() = deviceStaticContext["app_version"]?.takeIf { it.isNotBlank() }

    /** Application-lifetime scope for fire-and-forget POSTs (progress,
     *  watched, telemetry) that must outlive a screen-model's onCleared —
     *  terminal saves race against view-model cancellation otherwise. A job
     *  of it that got no answer and did not catch that - a sign-in renewal
     *  the sign-in service did not answer - is reported, and closes nothing
     *  ([backgroundFailures]). */
    val appScope: CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Default + backgroundFailures("AppContainer") { bugReporter })

    /**
     * The graph's end: the app built another one for another server (Change
     * server). Everything it still runs in [appScope] stops - the downloads'
     * watch of the manager and of the server, its checks, its sends - so that
     * only the new graph acts: two of them would each set the manager's stop
     * reasons for their own server and account, each change setting off the
     * other's.
     */
    fun close() {
        appScope.cancel()
    }

    /** Persisted connected-server config (URL + OIDC issuer/client +
     *  discovered endpoints). Plaintext-but-sandboxed — not secret; tokens
     *  stay in [accountStore]. */
    val serverConfigStore: ServerConfigStore by lazy { serverConfigStoreFactory.create() }

    /** The build-flavor server offered as the Add-Server prefill / one-tap
     *  suggestion: the origin from the build's SERVER_PRESET. BLANK for the
     *  neutral store build (no baked operator URL) — beta carries the beta
     *  origin. Sourced from [AppConfig.serverPreset], NOT apiBaseUrl, so the
     *  internal API fallback can stay set while the UI ships neutral. */
    val presetServerUrl: String get() = buildConfig.serverPreset
        .removeSuffix("/")
        .removeSuffix("/api")
        .trim()

    /** Build-flavor [ServerConfig] used to seed an existing install on the
     *  first launch after the Add-Server roll-out (so upgraders aren't bounced
     *  to Add-Server) and as the in-memory fallback. */
    fun buildDefaultServerConfig(): ServerConfig = ServerConfig(
        baseUrl = buildConfig.apiBaseUrl,
        issuer = buildConfig.oidcIssuer,
        clientId = buildConfig.oidcClientId,
    )

    /**
     * The effective app config: the build-flavor defaults overlaid with the
     * persisted (discovered) [ServerConfig] when present. apiBaseUrl + OIDC
     * issuer + OIDC client id come from the connected server; flavor +
     * displayName stay the build's own (and the redirect URI is the app's
     * fixed OAuthRedirect.URI). Resolved
     * once off the main thread (currentBlocking mirrors AccountStore's
     * snapshotBlocking); falls back to [buildConfig] when nothing is stored
     * yet (purely defensive — the boot gate routes fresh installs to
     * Add-Server before any client below is built).
     */
    val config: AppConfig by lazy {
        buildConfig.withServer(serverConfigStore.currentBlocking())
    }

    /** Discovered OIDC endpoints from the connected server (null fields when
     *  no server connected / discovery didn't advertise them). The AppAuth
     *  launcher prefers these over the Keycloak path-layout guess. */
    val serverConfig: ServerConfig? by lazy { serverConfigStore.currentBlocking() }

    // Every dependency below is `by lazy`. The platform factories that
    // produce `tokenStore` + `accountStore` round-trip through Android
    // Keystore / iOS Keychain for the encrypted-preferences master key,
    // which on AOSP x86 emulators (and any cold-start device whose keystore
    // daemon hasn't warmed) stalls multiple seconds. Touching them on the
    // main thread during Application.onCreate used to fire process-startup
    // ANRs reliably. Architecture rule: keep this constructor cheap, let
    // each consumer touch its dependencies from a Dispatchers.IO boundary
    // (see ChinoApp's produceState boot-snapshot wrapper).

    /** Legacy single-token store, kept only so [AccountStore] can migrate
     *  any in-place v0 tokens on first launch. After migration runs nothing
     *  reads from this any more. */
    val tokenStore: TokenStore by lazy { tokenStoreFactory.create() }

    val accountStore: AccountStore by lazy {
        accountStoreFactory.create().also { store ->
            // One-shot legacy migration. Best-effort: if it fails the user
            // signs in again as on first launch.
            appScope.launch {
                runCatching { store.migrateFromTokenStoreIfPresent(tokenStore) }
            }
            // Keep Telemetry's account-id snapshot in sync with the active
            // account so cross-account switches inside the same process
            // show up on every subsequent event.
            appScope.launch {
                store.activeAccountId.collect { id -> telemetry.setActiveAccount(id) }
            }
            // Invalidate the stream token whenever the active user changes
            // so poster/player URLs the next screen renders are signed for
            // the new user — the old token is HMAC-bound to the previous
            // Keycloak sub and chino-stream would reject it.
            appScope.launch {
                var seen: String? = store.snapshotBlocking().activeAccount?.id
                store.activeAccountId.collect { id ->
                    if (id != seen) {
                        streamTokenManager.invalidate()
                        seen = id
                    }
                }
            }
        }
    }

    /** Unauthenticated client for the OIDC token / userinfo endpoints. Can't share the authenticated client because it
     *  would attach a Bearer header to the unauthenticated token
     *  exchange, which Keycloak rejects with `unauthorized_client`. */
    private val unauthHttp: HttpClient by lazy { HttpClientFactory.createUnauthenticated(config) }

    val oidcDeviceClient: OidcDeviceClient by lazy {
        val sc = serverConfig
        // Prefer the endpoints OIDC discovery found on the connected server
        // (token + userinfo back token-refresh + the post-AppAuth userinfo
        // lookup) so the client is neutral against any compliant OIDC provider.
        // Fall back to issuer-derived Keycloak paths when discovery didn't
        // populate them (e.g. a seeded build-default server).
        if (sc?.tokenEndpoint != null && sc.userinfoEndpoint != null) {
            OidcDeviceClient(
                http = unauthHttp,
                tokenEndpoint = sc.tokenEndpoint,
                userinfoEndpoint = sc.userinfoEndpoint,
                clientId = config.oidcClientId,
            )
        } else {
            OidcDeviceClient(
                http = unauthHttp,
                issuer = config.oidcIssuer,
                clientId = config.oidcClientId,
            )
        }
    }

    /** Bare unauthenticated client for the first-run server probe. Separate
     *  from [unauthHttp] because it is built BEFORE any server is configured
     *  (the user-entered URL is the only input). */
    private val probeHttp: HttpClient by lazy { HttpClientFactory.createProbe() }

    /** First-run / change-server probe: healthz -> /api/config -> OIDC
     *  discovery -> [ServerConfig]. Used by the Add-Server flow. */
    val serverBootstrap: ServerBootstrap by lazy {
        ServerBootstrap(http = probeHttp, discovery = OidcDiscovery(probeHttp), allowPlainHttp = allowPlainHttp)
    }

    /** No token is renewed for an account the server answered deleted while
     *  it is signed out ([answeredDeleted]). */
    val tokenManager: TokenManager by lazy {
        TokenManager(accountStore, oidcDeviceClient, appScope, mayRenew = { it !in answeredDeleted.value })
    }

    /** Authenticated client — every chino-api call routes through here, for
     *  the account it was made for. A
     *  401 `account_deleted` signs out the account whose bearer the request
     *  carried ([accountDeletedWith]). */
    val http: HttpClient by lazy {
        HttpClientFactory.create(config, tokenManager, ::accountNow, onAnswered = ::serverAnswered, onAccountDeleted = ::accountDeletedWith)
    }

    /**
     * A call to the server had its answer: the server is reached, at once
     * ([ServerReach.requestAnswered]). Where it was out of reach until now,
     * what it offers is asked for where it hasn't said yet, and what was
     * played here meanwhile goes out, as when its next look finds it.
     */
    private fun serverAnswered() {
        if (!serverReach.requestAnswered()) return
        appScope.launch {
            if (serverReach.features.value == null) runCatching { serverReach.check() }
            runCatching { progressSync.flush() }
        }
    }

    val chinoApi: ChinoApi by lazy { ChinoApi(http) }

    val streamTokenManager: StreamTokenManager by lazy { StreamTokenManager(chinoApi, ::accountNow) }

    /** What the players open before they ask for a stream (a play session),
     *  run in [appScope] so that none is cut off by a screen that goes. */
    val playSessions: PlaySessions by lazy {
        PlaySessions(
            api = chinoApi,
            scope = appScope,
            accountNow = ::accountNow,
            bearerOf = { tokenManager.validAccessTokenOf(it) },
            installationId = { accountStore.installationId() },
            screen = screenName,
            client = deviceStaticContext["client"] ?: "chino-mobile",
            server = sessionsKept,
            tellsMore = { serverReach.features.value?.devices == true },
        )
    }

    /** Kept on the phone: a server that has kept a session is asked again
     *  where an opening gets no answer. */
    private val sessionsKept: SessionsKept by lazy {
        object : SessionsKept {
            override suspend fun isKnown(): Boolean = settings.flow.first().sessionsServer == config.apiBaseUrl

            override suspend fun learn(kept: Boolean) {
                if (kept != isKnown()) settings.setSessionsServer(if (kept) config.apiBaseUrl else null)
            }
        }
    }

    val settings: SettingsStore by lazy { settingsStoreFactory.create() }

    /** Audio, subtitles, auto-skip intros, auto-play next and the countdown
     *  as they apply: the account's where the server keeps them (change
     *  16.C34), else the phone's own ([settings]). */
    val playbackSettings: PlaybackSettings by lazy {
        PlaybackSettings(
            api = chinoApi,
            store = settings,
            server = serverBase,
            scope = appScope,
            said = serverReach.features.map { it?.playbackSettings }
                .stateIn(appScope, SharingStarted.Eagerly, serverReach.features.value?.playbackSettings),
            askServer = { serverReach.check() },
            answers = serverReach.answers,
            accounts = {
                val state = accountStore.snapshotBlocking()
                state.accounts.map { it.id } to state.activeAccount?.id
            },
            activeAccountId = accountStore.activeAccountId,
            bearerOf = ::bearerWhileActive,
            serverLanguages = { subtitleLanguages.heard },
            askServerLanguages = { subtitleLanguages.answered() },
            phoneLanguage = { preferredLanguageTags().firstOrNull() },
            // The flow above follows the server's answer a moment later.
            saidNow = { serverReach.features.value?.playbackSettings },
        )
    }

    /** The clock the account lock's 15 minutes away are measured on: one
     *  that goes on while the phone sleeps and that no change of the phone's
     *  clock moves. A test sets its own. */
    internal var lockClock: () -> Long = { cloud.nalet.chino.mobile.sinceBootMillis() }

    /** Where the limits on the account lock's questions are counted
     *  ([withinTheLimit]): on the asking coroutine's own clock, as it is. A
     *  drawn test, whose screens have a clock of the test's that runs ahead
     *  of the real server they ask, sets a dispatcher that keeps real
     *  time. */
    internal var limitsOn: CoroutineContext = EmptyCoroutineContext

    /** How long the app was away from the front (the account lock, chino
     *  section 3.5.5); the players tell it while a title plays. */
    val awayClock: cloud.nalet.chino.mobile.ui.auth.AwayClock by lazy { cloud.nalet.chino.mobile.ui.auth.AwayClock { lockClock() } }

    /** The server's answers in this process ([ServerReach.answers]) as the
     *  account open now was opened without the server's word on its code:
     *  the next one sends the app to who's watching (3.C16,
     *  [cloud.nalet.chino.mobile.ui.auth.WhosWatchingOnceTheServerAnswers]). */
    @kotlin.concurrent.Volatile
    internal var answersAsOpenedWithoutItsCode: Long = 0L

    /** The players tell it when the title they play is over: played to its
     *  end, or gone to a TV ([cloud.nalet.chino.mobile.ui.auth.TitleOver]). */
    val titleOver: cloud.nalet.chino.mobile.ui.auth.TitleOver = cloud.nalet.chino.mobile.ui.auth.TitleOver()

    /** This process, as no earlier one was: the app's graph is built once
     *  in each (and anew after a change of server). Where the account lock
     *  holds, the navigator's key is this process's own, so that the screens
     *  a process the system ended saved are not brought back into a new one,
     *  while a window made anew in the same process keeps them. */
    internal val process: String by lazy { cloud.nalet.chino.mobile.data.auth.newInstallationId() }

    /** The account signed in now: the one a press made now is for. */
    internal fun accountNow(): String? = accountStore.snapshotBlocking().activeAccount?.id

    /** [accountNow] as a state, for what is kept per account: never behind
     *  the store. */
    private val accountSignedIn: StateFlow<String?> by lazy { ValueNow(::accountNow, accountStore.activeAccountId) }

    /** Who a download worked out here is for: the account it was asked for
     *  ([cloud.nalet.chino.mobile.data.api.callsOf]), else the one signed in
     *  now, on the connected server. Null for nobody, or for an account that
     *  has left the phone since. */
    internal suspend fun callOwner(): Owner? {
        val id = callAccountOr(::accountNow) ?: return null
        return Owner(serverBase, id).takeIf { accountStore.snapshotBlocking().accounts.any { it.id == id } }
    }

    /** Whether the connected server keeps dated viewings: asked of it, by its
     *  months of the history, and kept for this graph. In UTC, a zone every
     *  server knows: the months themselves aren't read here. */
    val datedViewings: DatedViewings by lazy { DatedViewings { chinoApi.viewingMonths("all", "UTC") } }

    /** The order watched marks are written in, and what the server last had
     *  of those on their way: every watched write goes through it. A show's
     *  mark is its episodes' only where the server marks them with it. */
    val markOrder = MarkOrder(
        marksEpisodes = { datedViewings.kept.value == true },
        // Asked where the server hasn't said, as after a start on Home or
        // Browse. Only its no leaves a show's episodes their kept marks: with
        // no answer, a mark is dropped before it undoes the unmark.
        unmarked = { accountId, id ->
            progressSync.unmarked(accountId, id, episodes = datedViewings.checkForAPress() != false)
        },
        account = ::accountNow,
    )

    /** The likes and watchlist flag; what a press writes goes for the
     *  account of the press, with its own token, and nothing once another
     *  account is signed in ([bearerWhileActive]). */
    val userFlags: UserFlagsRepository by lazy { UserFlagsRepository(chinoApi, appScope, accountSignedIn, ::bearerWhileActive) }

    /** Each account's word that a title is the wrong one (6.C31), as the
     *  title pages show and send it. */
    val wrongTitles: WrongTitles by lazy { WrongTitles(chinoApi, appScope, accountSignedIn) { serverReach.check() } }

    /** Lists-aware companion to [userFlags] — backs the multiple-named-
     *  watchlists surface + the detail add-to-list picker. */
    val watchlists: WatchlistsRepository by lazy { WatchlistsRepository(chinoApi, appScope, accountSignedIn, ::bearerWhileActive, userFlags) }

    /**
     * The token of [accountId] - its own, looked up by its id and renewed if
     * it must be - while it is the account signed in, and only then: what a
     * request made for that account goes out with, so that it is never sent,
     * or answered, for another one chosen meanwhile, and never carries
     * another account's token. A renewal that got no answer throws.
     */
    internal suspend fun bearerWhileActive(accountId: String): String? {
        if (accountStore.snapshotBlocking().activeAccount?.id != accountId) return null
        val token = tokenManager.validAccessTokenOf(accountId)
        return token.takeIf { accountStore.snapshotBlocking().activeAccount?.id == accountId }
    }

    /**
     * The sign-in of [accountId] renewed after its token [refused] was
     * refused (401), while it is the account signed in: its first token that
     * isn't the refused one - renewed by another call meanwhile, or now -
     * or why there is none.
     */
    internal suspend fun renewalAfter(accountId: String, refused: String): Renewal {
        if (accountNow() != accountId) return Renewal.OtherAccount
        val token = try {
            tokenManager.renewedAfter(accountId, refused)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Renewal.NotAnswered
        }
        if (accountNow() != accountId) return Renewal.OtherAccount
        return if (token == null) Renewal.Refused else Renewal.Token(token)
    }

    /** The settings the active account keeps on the server - Separate movies
     *  and shows - and nobody else's; with the copy of each account's last
     *  answer the phone keeps with the server it is connected to. */
    /** "manage home" on home opened settings: scroll to the group home once
     *  it shows (change 4.C26); settings clears it. */
    val settingsAtHome = MutableStateFlow(false)

    val accountSettings: AccountSettings by lazy {
        val server = serverBase
        AccountSettings(
            api = chinoApi,
            activeAccountId = accountStore.activeAccountId,
            activeAccountNow = { accountStore.snapshotBlocking().activeAccount?.id },
            bearerOf = ::bearerWhileActive,
            scope = appScope,
            device = object : KnownChoices {
                override fun watchlistByKind(accountId: String): Boolean? =
                    serverConfigStore.watchlistByKindBlocking(server, accountId)

                override suspend fun keepWatchlistByKind(accountId: String, on: Boolean) =
                    serverConfigStore.saveWatchlistByKind(server, accountId, on)

                override suspend fun forgetWatchlistByKind(accountId: String) =
                    serverConfigStore.saveWatchlistByKind(server, accountId, null)

                override fun homeRowsHidden(accountId: String): List<String>? =
                    serverConfigStore.homeRowsHiddenBlocking(server, accountId)

                override suspend fun keepHomeRowsHidden(accountId: String, hidden: List<String>) =
                    serverConfigStore.saveHomeRowsHidden(server, accountId, hidden)

                override suspend fun forgetHomeRowsHidden(accountId: String) =
                    serverConfigStore.saveHomeRowsHidden(server, accountId, null)
            },
        )
    }

    /** Whether the server keeps Separate movies and shows and fills a list by
     *  kind (features.watchlist_kinds): asked where it hasn't said in this
     *  process yet; where that ask isn't answered, as it said before, kept on
     *  the phone ([ServerReach.watchlistKinds]). */
    internal suspend fun watchlistKindsOffered(): Boolean {
        if (serverReach.features.value == null) serverReach.check()
        return serverReach.watchlistKinds.value
    }

    /** Section 8.8.1: for whom every list is split by kind now
     *  ([AccountSettings.split]); [fresh]: the setting read again. */
    internal suspend fun kindSplit(fresh: Boolean): KindSplit? =
        accountSettings.split(offered = watchlistKindsOffered(), fresh = fresh)

    /** [kindSplit] as far as is known now, asking nothing: what the server
     *  said of lists by kind, in this process or before
     *  ([ServerReach.watchlistKinds]), off where it never said. */
    internal fun kindSplitNow(): KindSplit? =
        accountSettings.splitNow(offered = serverReach.watchlistKinds.value)

    /** Home opened: what the server offers, where it hasn't said yet, and the
     *  choice of the account signed in, where it wasn't read in this process
     *  yet - asked now, beside the Zap warm, so that settings and the
     *  watchlist have both from their first frame. Fire-and-forget: they ask
     *  again as they open. */
    fun warmListsByKind() {
        appScope.launch {
            // Where the server keeps lists by kind or the rows of home
            // (features.home_rows, change 16.C28).
            runCatching { if (watchlistKindsOffered() || serverReach.features.value?.homeRows == true) accountSettings.warm() }
        }
    }

    /** What addons told the signed-in person — the bell's count and the list
     *  it opens. Asked for by the poll beside the navigator
     *  (ui/notices/NoticesPolling), which forgets them whenever the
     *  signed-in account changes. */
    val notices: NoticesRepository by lazy { NoticesRepository(chinoApi, appScope, account = ::accountNow) }

    /** portal-api's contribution routes on this server's origin, with the
     *  bearer each call is given and no redirect followed. A 2xx of theirs
     *  is the server reached, as the API's are ([serverAnswered]). */
    val contributionsHttp: ContributionsHttp by lazy {
        ContributionsHttp(HttpClientFactory.createContributions(onAnswered = ::serverAnswered), config.apiBaseUrl) { acceptLanguage(preferredLanguageTags()) }
    }

    /**
     * What the server's addons add, for the account signed in (19.8): the
     * list of this server and that account, kept on the phone with them and
     * dropped when either changes; nothing while the server can't be
     * reached. Asked by [cloud.nalet.chino.mobile.ui.addons.ContributionsReading].
     */
    val contributions: ContributionsStore by lazy {
        val server = serverBase
        ContributionsStore(
            object : ContributionsParts {
                override fun offered(): Boolean? = serverReach.features.value?.extensions

                override suspend fun learnOffered() {
                    if (serverReach.features.value == null) runCatching { serverReach.check() }
                }

                override fun subject(): ListSubject? = accountNow()?.let { ListSubject(server, it) }

                override fun serverUnreachable(): Boolean = serverReach.state.value == Reach.Unreachable

                override suspend fun bearer(account: String): String? = runCatching { bearerWhileActive(account) }.getOrNull()

                override suspend fun fetch(bearer: String, tag: String?): ListAnswer = contributionsHttp.list(bearer, tag)

                override val kept: KeptLists = object : KeptLists {
                    override fun read(): KeptList? =
                        serverConfigStore.contributionsBlocking()?.let { KeptList(ServerBootstrap.lowercaseHost(it.baseUrl), it.accountId, it.tag, it.body) }

                    override suspend fun keep(copy: KeptList) =
                        serverConfigStore.saveContributions(KeptContributions(copy.server, copy.account, copy.tag, copy.body))

                    override suspend fun drop(subject: ListSubject) {
                        if (read()?.subject == subject) serverConfigStore.saveContributions(null)
                    }

                    override suspend fun dropAllBut(subject: ListSubject?) {
                        val kept = read() ?: return
                        if (kept.subject != subject) serverConfigStore.saveContributions(null)
                    }
                }
            },
        ).also { store ->
            // Another account signed in, or none: the other's list goes.
            appScope.launch { accountStore.activeAccountId.collect { store.accountChanged() } }
            // The server out of reach shows none; back, the list is asked again.
            appScope.launch {
                var was = serverReach.state.value
                serverReach.state.collect { reach ->
                    store.reachChanged()
                    if (reach == Reach.Reachable && was == Reach.Unreachable) runCatching { store.read() }
                    was = reach
                }
            }
            // What the server offers, once it said it.
            appScope.launch { serverReach.features.collect { store.reachChanged() } }
        }
    }

    /** The subtitle languages the server is set up for, asked once for the
     *  graph's life - a server, a session - and kept: the subtitles menu's
     *  top level after the viewer's own language. The last answer is kept
     *  on the phone with the server, for a start without it. */
    val subtitleLanguages: ServerSubtitleLanguages by lazy {
        val server = config.apiBaseUrl
        ServerSubtitleLanguages(
            fetch = { chinoApi.subtitleLanguages().languages },
            kept = serverConfigStore.subtitleLanguagesBlocking(server),
            keep = { serverConfigStore.saveSubtitleLanguages(server, it) },
        )
    }

    val telemetry: Telemetry by lazy {
        Telemetry(
            api = chinoApi,
            staticContext = deviceStaticContext,
            appScope = appScope,
        )
    }

    /**
     * Deletes [accountId] - the account signed in - on the server (DELETE
     * /v1/me) and, once the server says it is gone, signs it out here
     * ([forgetDeletedAccount]). While the request is out, nothing the TV
     * plays is written for it: a periodic position sent then would arrive
     * as the server deletes the account's rows, and come back as a row of
     * an account that is gone. The writes are held - one already out waited
     * for first, so it lands before the deletion - and go on as before
     * where the account was not deleted.
     */
    suspend fun deleteAccount(accountId: String): AccountDeletion {
        holdCastWrites(accountId, true)
        try {
            // The deletion goes with [accountId]'s own token, whoever is
            // signed in by the time it is sent: it deletes that account and
            // no other.
            val bearer = try {
                tokenManager.validAccessTokenOf(accountId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return AccountDeletion.Failed(ACCOUNT_DELETION_NOT_REACHED)
            } ?: return accountDeletionAnswer(401, null)
            // Signed out with the toast; Delete account's dialog starts over.
            return chinoApi.deleteAccountThenSignOut(bearer) { signOutDeleted(accountId, startOver = false) }
        } finally {
            holdCastWrites(accountId, false)
        }
    }

    private val _startOver = MutableStateFlow<AccountLeft?>(null)

    /** The account signed in that the server answered deleted, once it is
     *  signed out on this phone, until the app has started over for it
     *  ([startedOver]): on who's watching, or sign in where nobody is left
     *  (App.kt). A state, not an event: where no screen is drawn as it is
     *  signed out, the next one drawn starts over. */
    val startOver: StateFlow<AccountLeft?> = _startOver.asStateFlow()

    /** The app started over for [left]: nothing is left to start over for,
     *  unless another account left since. */
    fun startedOver(left: AccountLeft) {
        _startOver.compareAndSet(left, null)
    }

    /** One deleted account signed out at a time, each once. */
    private val deletedSignOuts = Mutex()

    /** The accounts answered deleted whose sign-out on this phone has not
     *  ended yet: no token of theirs is renewed meanwhile ([tokenManager]). */
    private val answeredDeleted = MutableStateFlow<Set<String>>(emptySet())

    /** chino-api answered a request that went out with [bearer] that its
     *  account is deleted (401 `account_deleted`): that account - the one
     *  whose token it is, or was until it was renewed - while it is on this
     *  phone, is signed out on the app's scope. */
    private fun accountDeletedWith(bearer: String) {
        val accountId = tokenManager.accountOf(bearer) ?: return
        answeredDeleted.update { it + accountId }
        appScope.launch {
            try {
                runCatching { signOutDeleted(accountId, startOver = true) }
            } finally {
                answeredDeleted.update { it - accountId }
            }
        }
    }

    /**
     * [accountId], which the server has deleted, signed out on this phone
     * ([forgetDeletedAccount]) with the toast "Account deleted"; another
     * account stays. [startOver]: where it was the account signed in, the
     * app starts over ([AppContainer.startOver]). Nothing where it is not on
     * the phone (any more): one sign-out for each account however many
     * answers said so.
     */
    internal suspend fun signOutDeleted(accountId: String, startOver: Boolean) {
        val left = deletedSignOuts.withLock {
            if (accountStore.snapshotBlocking().accounts.none { it.id == accountId }) return
            AccountLeft(
                accountId = accountId,
                wasActive = forgetDeletedAccount(accountId),
                othersRemain = accountStore.snapshotBlocking().accounts.isNotEmpty(),
            )
        }
        toasts.tryEmit(Toast(ACCOUNT_DELETED_TOAST))
        if (startOver && left.wasActive) _startOver.value = left
    }

    /**
     * Signs [accountId] out of this device once the server has deleted it:
     * its tokens leave [accountStore], with what the phone keeps of its
     * positions and watched marks, sent or not; where it was the account
     * signed in, nobody is signed in after it - who's watching follows, or
     * sign in where nobody is left - and what the process still holds for it
     * goes as well — the stream token, and the
     * watchlist, likes and lists cached for it. Whether it was the account
     * signed in, as the store says, removing it.
     */
    suspend fun forgetDeletedAccount(accountId: String): Boolean {
        // Casting stops - the TV plays nothing on for whoever comes next -
        // and a toast says so: the question did not. Its last position is
        // not written: the server has just deleted what it kept of the
        // account, and nothing of it comes back.
        runCatching { leaveCasting(accountId, false) }.getOrNull()?.let { device ->
            toasts.tryEmit(Toast(cloud.nalet.chino.mobile.data.downloads.stoppedCastingToast(device)))
        }
        // Its downloads on this phone go too, as Delete Account said.
        runCatching { downloads?.dropOwner(Owner(serverBase, accountId)) }
        // Where it was the account signed in, nobody is now: not the next
        // account, in whose name what its screens still send would go.
        val wasActive = accountStore.removeDeleted(accountId) == RemovedAccount.WasActive
        // Its positions and watched marks still to send go: none is sent for
        // it later, nor if the same account signs in here again.
        runCatching { progressSync.forgetAccount(accountId) }
        // The copy of its choices goes with it, once it is no longer signed
        // in: no read begun meanwhile brings the copy back.
        accountSettings.forget(accountId)
        playbackSettings.forget(accountId, deleted = true)
        // Its list of what the addons add, too (19.8).
        contributions.forget(accountId)
        if (!wasActive) return false
        streamTokenManager.invalidate()
        userFlags.clear()
        watchlists.clear()
        return true
    }

    /** Bug-report funnel (POST /v1/feedback → server-side bug ticket). Same
     *  static-context injection as [telemetry]; auto reports are silent
     *  fire-and-forget, the Settings dialog goes through reportManual. */
    val bugReporter: BugReporter by lazy {
        BugReporter(
            api = chinoApi,
            staticContext = deviceStaticContext,
            pendingStore = pendingReportStore,
            account = { telemetry.activeAccount },
        )
    }

    // ---- Downloads and playing without the server ------------------------

    /** The connected server's API base, without the trailing slash: what
     *  downloads and queued positions belong to. */
    val serverBase: String get() = ServerBootstrap.lowercaseHost(config.apiBaseUrl).trimEnd('/')

    /** Whether this platform keeps downloads - without building them. */
    val downloadsSupported: Boolean get() = downloadsPlatform != null

    /** Titles kept on the phone, where the platform keeps them; null where
     *  it does not (no download control then). */
    val downloads: Downloads? by lazy { downloadsPlatform?.downloads(this) }

    /** Works a download out before it starts: whether the title can come
     *  along, what it keeps and what that comes to. */
    val downloadPlanner: DownloadPlanner by lazy {
        DownloadPlanner(
            api = chinoApi,
            streamToken = { streamTokenManager.valid() },
            apiBase = { serverBase },
            caps = { downloadsPlatform?.downloadCaps().orEmpty() },
            reporter = { bugReporter },
            account = ::accountNow,
        )
    }

    /** What the title opened with [choice] plays by: the settings of the
     *  account signed in, as they were at its first look. */
    suspend fun playSettings(choice: PlayChoice): AppSettings = choice.settings { playbackSettings.of(accountNow()) }

    /** The audio language a download of [accountId] keeps beside the original. */
    suspend fun downloadAudio(accountId: String?): String = playbackSettings.of(accountId).preferredAudioLang

    /** That of the account signed in, as it changes: what the sizes a page
     *  and the settings say are of. */
    val downloadAudioAsItChanges: Flow<String> get() = playbackSettings.current.map { it.preferredAudioLang }

    /** A download of [itemId] worked out for [accountId]: what a page's start
     *  and a queued download both take. */
    suspend fun planDownload(itemId: String, quality: Int, accountId: String?): PlanResult =
        downloadPlanner.plan(itemId = itemId, quality = quality, audioPref = downloadAudio(accountId))

    /** Downloads asked for on a page: worked out and started in the app's
     *  scope, so leaving the page stops none of them. */
    val downloadStarts: DownloadStarts by lazy {
        DownloadStarts(appScope, accountSignedIn) { itemId ->
            val d = downloads ?: return@DownloadStarts null
            when (val r = planDownload(itemId, d.preferences.value.quality, callAccountOr(::accountNow))) {
                is PlanResult.Ready -> {
                    d.start(r.plan)
                    null
                }
                is PlanResult.NotPossible -> r.reason
            }
        }
    }

    /** Whether the server answers, and what its /api/config says it
     *  offers (features.downloads); whether it fills lists by kind known
     *  from the start, from what it said before, kept on the phone with the
     *  server. */
    val serverReach: ServerReach by lazy {
        val server = serverBase
        ServerReach(
            fetch = {
                val resp = probeHttp.get("$server/config") {
                    timeout {
                        connectTimeoutMillis = REACH_CONNECT_TIMEOUT_MS
                        requestTimeoutMillis = REACH_TIMEOUT_MS
                    }
                }
                if (resp.status.isSuccess()) resp.bodyAsText() else null
            },
            networkUp = { downloadsPlatform?.networkUp() },
            keptWatchlistKinds = serverConfigStore.watchlistKindsBlocking(server),
            keepWatchlistKinds = { serverConfigStore.saveWatchlistKinds(server, it) },
        )
    }

    // ---- A person's own devices (14.C19) ---------------------------------

    /** Whether the app is in front, and whether an account is in use: past
     *  sign-in and who's watching. The app says both (ui/devices). */
    val devicesInFront = MutableStateFlow(false)
    val devicesSignedInScreen = MutableStateFlow(false)

    /** What this phone casts, as the platform's cast says it; null where it
     *  casts nothing. */
    val castHere = MutableStateFlow<CastHere?>(null)

    /** The name of the TV this phone is connected to while it plays nothing
     *  there; null where there is none. Set before [castHere] is cleared, and
     *  cleared after that is set: the choice of the TV stays over both. */
    val castIdle = MutableStateFlow<String?>(null)

    /** The same cast as its full controls show it, said by the platform
     *  whenever it says [castHere]. */
    val castPlays = MutableStateFlow<CastPlays?>(null)

    /** The app's connection to the account's other devices: none until it is
     *  first asked for ([followOwnDevices]). */
    val ownDevices: OwnDevices by lazy {
        OwnDevices(
            server = DevicesServer(http),
            scope = appScope,
            device = { screenName().let { PlayDevice(accountStore.installationId(), it.name, it.kind) } },
            client = deviceStaticContext["client"] ?: "chino-mobile",
            signInOf = { id ->
                tokenManager.validAccessTokenOf(id)?.let { token ->
                    val account = accountStore.snapshotBlocking().accounts.firstOrNull { it.id == id }
                    account?.let { SignIn(token, it.expiresAtEpochMillis) }
                }
            },
            sinceBoot = { sinceBootMillis() },
            epochNow = { currentTimeMillis() },
            can = { deviceCan(moves = movesTitles()) },
            take = { ask, account, holds -> askedPlayers.take(ask, account, holds) },
        )
    }

    /** Where the asks of the person's other devices are done: by the player
     *  that is up, or by what this phone casts (14.C15). */
    val askedPlayers: AskedPlayers by lazy {
        AskedPlayers(
            Dispatchers.Main,
            { sinceBootMillis() },
            ::kindOfDevice,
            mayStart = { account -> movesTitles() && devicesInFront.value && accountStore.snapshotBlocking().activeAccount?.id == account },
            look = ::whyNotToStart,
            holdPlaces = progressSync::hold,
            handedOver = { deviceBar.handedOver(it) },
        )
    }

    /** The server starts titles on a person's other devices, and moves them
     *  there (14.C24). */
    fun movesTitles(): Boolean = serverReach.features.value?.let { it.devices && it.deviceMoves } == true

    /** Why the account can't have what is to be started; null where it can. */
    private suspend fun whyNotToStart(wish: StartWish): String? = try {
        val item = chinoApi.getItem(wish.itemId)
        if (wish.extraId == null || item.extras.any { it.id == wish.extraId }) null else "title_not_found"
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if ((e as? ApiStatusException)?.status in listOf(400, 404)) "title_not_found" else "not_now"
    }

    /** The kind of the other device named [name]; null where the list has
     *  none of that name, or of two kinds. */
    private fun kindOfDevice(name: String): String? =
        ownDevices.seen.value.devices.values.map { it.told }.filter { it.name == name }.map { it.kind }.distinct().singleOrNull()

    /** The system's background tasks, on a platform that suspends an app
     *  without one (iOS): a pause from another device holds one. Set by that
     *  platform before anything is followed. */
    var backgroundTasks: BackgroundTasks? = null

    /** The task of such a pause; null on a platform without. */
    val pauseTask: PauseTask? by lazy {
        backgroundTasks?.let { tasks ->
            PauseTask(
                scope = CoroutineScope(appScope.coroutineContext + Dispatchers.Main),
                tasks = tasks,
                inFront = { devicesInFront.value },
                playing = { askedPlayers.playing.value == true },
                close = { ownDevices.want(null) },
            )
        }
    }

    /** The bar, the list and the full controls of the devices, on the main
     *  thread, at once where a press is made on it; their asks are sent off
     *  it. */
    val deviceBar: DeviceBar by lazy {
        DeviceBar(
            ownDevices,
            castHere,
            castPlays,
            { ask -> askOwnCast(askedPlayers.cast, ask, sinceBootMillis()) },
            CoroutineScope(appScope.coroutineContext + Dispatchers.Main.immediate),
            sending = Dispatchers.Default,
            idle = castIdle,
            moves = serverReach.features.map { it?.devices == true && it.deviceMoves }
                .stateIn(appScope, SharingStarted.Eagerly, movesTitles()),
            here = { wish, onCast ->
                val account = accountStore.snapshotBlocking().activeAccount?.id
                // Null of the start itself: the person ended it.
                if (account == null) DeviceAnswer.notNow else askedPlayers.startHere(wish, account, onCast)
            },
        )
    }

    private var devicesFollowed = false

    /** Connects and disconnects from now on as the app's state says, once
     *  for the graph's life. */
    fun followOwnDevices() {
        if (devicesFollowed) return
        devicesFollowed = true
        appScope.launch {
            followDevices(
                DevicesWhen(
                    inFront = devicesInFront,
                    casting = castHere.map { it != null }.distinctUntilChanged(),
                    signedIn = combine(accountStore.activeAccountId, devicesSignedInScreen) { id, past -> id.takeIf { past } },
                    offered = serverReach.features.map { it?.devices == true },
                    shown = settings.flow.map { it.shownOnOtherDevices }.distinctUntilChanged(),
                    player = askedPlayers.playing,
                    held = pauseTask?.held ?: flowOf(false),
                ),
                playing = { awayClock.playedWithin(PLAYED_LATELY_MS) },
                replaced = { ownDevices.replaced },
                want = ownDevices::want,
                front = {
                    ownDevices.cameToFront()
                    appScope.launch(Dispatchers.Main) { pauseTask?.front() }
                },
                // A platform with background tasks suspends the app: it holds
                // one instead of a minute.
                pausedKeptMs = if (backgroundTasks == null) PAUSED_KEPT_MS else 0,
            )
        }
        appScope.launch {
            var was = serverReach.state.value
            serverReach.state.collect { reach ->
                if (reach == Reach.Unreachable && was != Reach.Unreachable) ownDevices.serverReached(false)
                if (reach == Reach.Reachable && was == Reach.Unreachable) ownDevices.serverReached(true)
                was = reach
            }
        }
    }

    /** Who the downloads shown now are for: the account signed in now, by
     *  its subject, on the connected server; null for nobody. */
    val activeOwner: StateFlow<Owner?> by lazy {
        accountStore.activeAccountId
            .map { id -> id?.let { Owner(serverBase, it) } }
            .stateIn(appScope, SharingStarted.Eagerly, accountStore.snapshotBlocking().activeAccount?.let { Owner(serverBase, it.id) })
    }

    /** Item ids the server's word took off the phone just now (POST
     *  /me/available left them out): a player playing one of them from the
     *  phone stops, and says why. */
    val downloadsTaken = MutableSharedFlow<List<String>>(extraBufferCapacity = 8)

    /**
     * Whether playback goes to another screen now - a Cast session: Play on
     * a downloaded title then plays from the server there, and nothing on
     * the phone goes to it. Set by the platform that casts; false without.
     */
    var playsOnAnotherScreen: () -> Boolean = { false }

    /** The device [accountId] casts to now - a session connected while it is
     *  the account signed in - by its name; null where it casts nothing, or
     *  the platform casts nothing. Set by the platform that casts. */
    var castingDeviceOf: (accountId: String) -> String? = { null }

    /** [accountId] leaves the phone while it casts - signed out, removed,
     *  another account in its place: what the TV plays of it is written as
     *  it ([writeLast]; never for an account the server deleted), then
     *  casting stops. The device it stopped casting on; null where it cast
     *  nothing. Set by the platform that casts. */
    var leaveCasting: suspend (accountId: String, writeLast: Boolean) -> String? = { _, _ -> null }

    /** Holds [accountId]'s writes of what the TV plays ([hold]), or lets
     *  them go on (not [hold]): held, none starts for it - a write already
     *  out is waited for, a few seconds at most - while the server deletes
     *  the account. Set by the platform that casts. */
    var holdCastWrites: suspend (accountId: String, hold: Boolean) -> Unit = { _, _ -> }

    /** Short confirmations shown over any screen, the design system's
     *  toasts (ui/components/Toast.kt). */
    val toasts = MutableSharedFlow<Toast>(extraBufferCapacity = 4)

    /** The accounts whose sign-out runs, wherever it was pressed - the
     *  avatar's menu, the account page, settings: one at a time for an
     *  account (ui/auth/SignOut.kt). */
    val signOutsRunning = MutableStateFlow<Set<String>>(emptySet())

    /** The player's positions: sent at once, or kept and sent once the
     *  server can be reached again - with their age, and with the bearer of
     *  the account that played them. */
    val progressSync: ProgressSync by lazy {
        ProgressSync(
            queue = ProgressQueue(downloadsPlatform?.progressBookStore ?: MemoryProgressBookStore()),
            post = { id, body, bearer -> chinoApi.postProgress(id, body, bearer) },
            account = { accountStore.snapshotBlocking().activeAccount?.id },
            server = { serverBase },
            scope = appScope,
            order = markOrder,
            postWatched = { id, bearer, playedMsAgo -> chinoApi.postWatched(id, bearer, playedMsAgo) },
            // The token of the account signed in now, renewed if it must be -
            // and only while it is still the one asked about.
            bearerOf = ::bearerWhileActive,
            onPhone = { accountId, itemId ->
                downloads?.isOnPhone(Owner(serverBase, accountId), itemId) ?: false
            },
            onMoved = { session -> playSessions.movedAway(session) },
            // A title's progress refused as not there (404, 410) for the
            // account, of a title on the phone: the server is asked whether
            // the account may still watch it - and the download goes if not.
            onRefused = { accountId, itemId ->
                val owner = Owner(serverBase, accountId)
                if (downloads?.isOnPhone(owner, itemId) == true && activeOwner.value == owner) {
                    appScope.launch { runCatching { downloads?.checkAvailability(listOf(itemId)) } }
                }
            },
            onQueued = { downloadsPlatform?.scheduleProgressFlush() },
            // A position the server answered is the server reached. One it
            // did not answer is a reason to look, not a verdict: a single
            // failed POST does not make the downloads ignore the server.
            onReach = { answered ->
                if (answered) serverReach.report(true) else appScope.launch { runCatching { serverReach.check() } }
            },
        )
    }

    private companion object {
        /** How long a look at the server waits: the app's start waits for
         *  it before it opens on the downloads. */
        const val REACH_CONNECT_TIMEOUT_MS = 3_000L
        const val REACH_TIMEOUT_MS = 4_000L
    }
}
