package cloud.nalet.chino.mobile.cast

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import cloud.nalet.chino.mobile.currentTimeMillis
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.api.PlayInfo
import cloud.nalet.chino.mobile.data.api.AudioPick
import cloud.nalet.chino.mobile.data.api.ProgressBody
import cloud.nalet.chino.mobile.data.api.SubtitlePick
import cloud.nalet.chino.mobile.data.api.TrackPicks
import cloud.nalet.chino.mobile.data.api.SidecarSubtitle
import cloud.nalet.chino.mobile.data.api.TrackInfo
import cloud.nalet.chino.mobile.data.api.callAccountOr
import cloud.nalet.chino.mobile.data.api.callsOf
import cloud.nalet.chino.mobile.data.api.readableRetryAfter
import cloud.nalet.chino.mobile.data.devices.CastHere
import cloud.nalet.chino.mobile.data.devices.PlayState
import cloud.nalet.chino.mobile.data.devices.SAVE_WAIT_MS
import cloud.nalet.chino.mobile.data.devices.Stands
import cloud.nalet.chino.mobile.data.devices.StartOrder
import cloud.nalet.chino.mobile.data.devices.castTitle
import cloud.nalet.chino.mobile.data.devices.cutOff
import cloud.nalet.chino.mobile.sinceBootMillis
import com.google.android.gms.cast.MediaMetadata
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import cloud.nalet.chino.mobile.data.auth.StreamTokenManager
import cloud.nalet.chino.mobile.data.play.PlaySession
import cloud.nalet.chino.mobile.data.play.PlayerShows
import cloud.nalet.chino.mobile.data.play.SessionState
import cloud.nalet.chino.mobile.data.play.Shown
import cloud.nalet.chino.mobile.data.play.saysMoved
import cloud.nalet.chino.mobile.feedback.backgroundFailures
import cloud.nalet.chino.mobile.ui.components.Toast
import cloud.nalet.chino.mobile.ui.components.ToastKind
import cloud.nalet.chino.mobile.ui.devices.remoteCaps
import cloud.nalet.chino.mobile.ui.player.AUTO_QUALITY
import cloud.nalet.chino.mobile.ui.player.ExtraPlayback
import cloud.nalet.chino.mobile.ui.player.HlsMaster
import cloud.nalet.chino.mobile.ui.player.PlayChoice
import cloud.nalet.chino.mobile.ui.player.ResumeInput
import cloud.nalet.chino.mobile.ui.player.buildMasterUrl
import cloud.nalet.chino.mobile.ui.player.embeddedSidecars
import cloud.nalet.chino.mobile.ui.player.loadExtraPlayback
import cloud.nalet.chino.mobile.ui.player.mayWriteProgress
import cloud.nalet.chino.mobile.ui.player.parseHlsMaster
import cloud.nalet.chino.mobile.ui.player.resumeStartSec
import cloud.nalet.chino.mobile.ui.player.skippableSegmentAt
import cloud.nalet.chino.mobile.ui.player.stoppedSentence
import com.google.android.gms.cast.Cast
import com.google.android.gms.cast.CastStatusCodes
import com.google.android.gms.cast.MediaError
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.CastState
import com.google.android.gms.cast.framework.CastStateListener
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.api.PendingResult
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import java.security.SecureRandom
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What the screens read of casting. */
internal data class CastSessionState(
    /** A device that can play is on the network. */
    val available: Boolean = false,
    val connecting: Boolean = false,
    val connected: Boolean = false,
    /** The name the connected device goes by ([castDeviceName]); null while
     *  none is connected, or for one that names itself nothing. */
    val device: String? = null,
    /** The TV has media: the bar shows. */
    val hasMedia: Boolean = false,
)

/**
 * Casting's sender, one per process, started with the app
 * ([attachCasting]): the Cast framework's context, the session (started from
 * the Cast button, resumed after the app was restarted, ended by stop
 * casting), the loads of titles on the TV ([CastLoader]), the positions the
 * TV plays written back for the account signed in, a title the TV can't
 * play, and the foreground service that keeps the writes going while the
 * phone is locked or in another app.
 *
 * Everything runs on the main thread, as the framework's callbacks do.
 */
internal object ChinoCast {
    private val main = Handler(Looper.getMainLooper())
    private val scope = MainScope() + backgroundFailures("ChinoCast") { container?.bugReporter }

    private val _state = MutableStateFlow(CastSessionState())
    val state: StateFlow<CastSessionState> = _state.asStateFlow()

    private val _failure = MutableStateFlow<CastFailure?>(null)

    /** The title the TV couldn't play, until the viewer puts the warning
     *  away or casts again. */
    val failure: StateFlow<CastFailure?> = _failure.asStateFlow()

    private val _writing = MutableStateFlow(0)

    private val _keepAlive = MutableStateFlow(false)

    /**
     * Whether casting's foreground service is wanted ([CastPlaybackService]):
     * while a load, a recovery or a signing of the links anew is under way,
     * while the TV's media is this phone's, while a title is tracked, and
     * while a position is on its way to the server ([keepAliveNow]).
     */
    val keepAlive: StateFlow<Boolean> = _keepAlive.asStateFlow()

    /** Loads, recoveries and renewals under way. */
    @Volatile
    private var busy = 0

    /** The TV's media is this phone's, for the account signed in. */
    @Volatile
    private var oursOnTv = false

    /** The service runs (it says so as it starts and as it ends). */
    @Volatile
    var serviceRunning = false
        internal set
    private var appWatched = false

    private var appContext: Context? = null
    private var castContext: CastContext? = null
    private var starting = false
    private var startFailures = 0

    /** The Cast module loads here, off the main thread. */
    private val startExecutor: Executor by lazy { Executors.newSingleThreadExecutor() }
    private var container: AppContainer? = null
    private var ownerWatch: Job? = null

    /** Who writes: the account signed in, and this phone's owner id of it. */
    private val writer = MutableStateFlow<CastWriter?>(null)

    /** The account signed in now, as the account store says it - set the
     *  moment it changes, before anything else hears of it. */
    @Volatile
    private var activeAccountId: String? = null

    private var session: CastSession? = null
    private var lastError: MediaError? = null
    private var pending: PendingLoad? = null
    private var failing = false

    /** A title of this phone's as it last played on the TV: where to load it
     *  again should it fail. */
    private var lastOurs: OursOnTv? = null

    /** The load of the TV's last status, and whether it was meant to play
     *  then, for "playing again". */
    private var lastSeen: Pair<String, Boolean?>? = null

    /** Whether the load is meant to play or wait paused: its last Playing or
     *  Paused; a Buffering is neither (a seek while paused buffers too). */
    private var intent: Pair<String, Boolean>? = null

    /** The load a recovery made: should it fail too, the TV can't. */
    private var recoveryLoad: String? = null
    private var recovering = false

    private val reporter = CastProgressReporter(
        writer = { writer.value },
        now = SystemClock::elapsedRealtime,
        write = ::write,
        askStatus = ::askStatus,
        sessionOf = { itemId -> sessionOf(itemId) },
    )

    /** The phone's own store of what names it to the TV. */
    private var castStore: CastOwnerStore? = null

    /** The cast's play session: the TV's, opened by the phone. */
    private val play = CastPlay(
        open = { itemId, extraId, screen, takesOver, from ->
            val c = container ?: error("casting is not attached")
            // Of the account that casts, as the TV's token is ([callsOf]).
            c.playSessions.cast(itemId, extraId, screen, takesOver, callAccountOr(c::accountNow), from)
        },
        now = ::currentTimeMillis,
        takeUp = { was, itemId, extraId, screen ->
            (container ?: error("casting is not attached")).playSessions.castResume(was, itemId, extraId, screen)
        },
        kept = CastSessionKept(
            object : CastOwnerStore {
                override fun read(key: String): String? = castStore?.read(key)
                override fun write(key: String, value: String) {
                    castStore?.write(key, value)
                }
            },
        ),
        account = { writer.value?.accountId },
    )
    private var playWatch: Job? = null

    /** Only what plays a title writes a place, and no extra does. */
    private fun sessionOf(itemId: String): String? = play.sessionOf(itemId, null)

    /** What the screens read of it: at the limit of streams they ask. */
    val playSession: StateFlow<PlaySession?> get() = play.session

    /** How the last cast's stream was stopped, where someone stopped it. */
    val stoppedStream: SessionState.Stopped? get() = play.stopped

    /** Nothing is cast after all: the viewer cancelled at the limit. */
    fun endPlaySession() {
        dropAsked()
        play.end()
    }

    private val bridge = CastPlaybackBridge(
        reporter,
        statusSeen = ::statusSeen,
        errorSeen = { lastError = it },
        positionSeen = { positionSeen((it / 1000L).toInt()) },
    )
    private val loader = CastLoader(
        writer = ::awaitWriter,
        token = ::tvToken,
        fetchMaster = ::fetchMaster,
        now = ::currentTimeMillis,
        newLoad = ::newLoadId,
        serverHost = ::serverHost,
        loading = { load, itemId, startMs, floorMs -> loading(load, itemId, startMs, floorMs) },
        superseded = { pending?.result?.complete(CastAnswer.Ended) },
        thisDevice = ::thisDevice,
        stopped = { name -> play.stoppedBy("admin", name) },
    )

    /** The TV's master fetched as the TV fetches it: no sign-in, no shared
     *  cookies; long enough for chino-stream to start a live encode. */
    private val masterHttp: HttpClient by lazy {
        HttpClient(OkHttp) {
            engine { readableRetryAfter() }
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = MASTER_CONNECT_TIMEOUT_MS
                socketTimeoutMillis = MASTER_TIMEOUT_MS
                requestTimeoutMillis = MASTER_TIMEOUT_MS
            }
        }
    }

    /**
     * Casting for [container]'s server and signed-in account: the framework
     * started once - retried where it failed - the account followed for as
     * long as the container is the app's. On a device without Google Play
     * services there is no casting, and nothing shows.
     */
    fun attach(context: Context, container: AppContainer) {
        appContext = context.applicationContext
        // While a device is connected, Play on a downloaded title goes to the
        // TV as a streamed title does - the server's master, the TV's own
        // links - and nothing of the phone's download goes to it
        // (downloads/DownloadedPlayback.kt).
        container.playsOnAnotherScreen = ::castingNow
        // The account signed in leaves - signed out, removed, another one in
        // its place - while it casts: the questions say casting stops, and
        // it does, its last position written first (leave).
        container.castingDeviceOf = ::castingDeviceOf
        container.leaveCasting = ::leave
        // The account is being deleted: nothing written for it meanwhile.
        container.holdCastWrites = ::holdWrites
        // Another device's asks of the cast (14.C15), and those of this
        // phone's own bar and controls (14.9).
        container.askedPlayers.cast = castAsked
        if (this.container !== container) {
            this.container = container
            ownerWatch?.cancel()
            val store = PrefsOwnerStore(context.applicationContext)
            castStore = store
            ownerWatch = container.appScope.launch {
                val base = container.config.apiBaseUrl
                container.accountStore.activeAccountId.distinctUntilChanged().collect { id ->
                    activeAccountId = id
                    val next = id?.let { CastWriter(it, castOwnerId(store, base, it, ::newOwnerId)) }
                    main.post { writerIs(next) }
                }
            }
        }
        watchTheAppInFront()
        watchTheStream()
        start()
        // A new graph is told what is cast at once, not at the next report.
        publishHere()
    }

    /** The cast's stream stopped by an admin, or from another device: said,
     *  and casting stops; nothing starts it again. */
    private fun watchTheStream() {
        if (playWatch != null) return
        // Opened anew by itself: the TV's links carry the pass of before.
        scope.launch { play.newPasses.collect { renew(newPass = true) } }
        playWatch = scope.launch {
            play.stops.collect { stopped ->
                container?.toasts?.tryEmit(Toast(stoppedSentence(stopped.by, stopped.name), ToastKind.Information))
                stopCasting()
            }
        }
        // Another device took it over: nothing is said, and casting stops.
        scope.launch {
            play.moves.collect {
                reporter.movedAway()
                stopCasting()
            }
        }
        // Written down, to be heard from again after the app was restarted.
        scope.launch { play.keepIds() }
        // Its session, once open, says which row of the server's it is.
        @OptIn(ExperimentalCoroutinesApi::class)
        scope.launch { play.session.flatMapLatest { it?.state ?: flowOf(null) }.collect { publishHere() } }
    }

    /** The item the TV plays and when it began to, by the phone's clock. */
    private var began: Pair<String, Long>? = null

    /** The TV doesn't answer for now ([connectionCut]). */
    private var cut = false

    /** The connection to the TV is lost for now, or there again: said in the
     *  devices' bar. */
    internal fun connectionCut() {
        cut = true
        publishHere()
    }

    internal fun connectionBack() {
        cut = false
        publishHere()
    }

    /** Counts what was said of the TV, for the full controls: an answer to an
     *  ask counts until the TV is next heard of. */
    private var words = 0L

    /** The part the controls were last told of. */
    private var partShown: String? = null

    /** What this phone casts, as the devices' bar and the full controls show
     *  it: the TV and what it plays, while it has media. */
    private fun publishHere() {
        val c = container ?: return
        // The TV says nothing to read: what it last played, as not connected.
        if (cut) {
            val here = c.castHere.value?.cutOff(sinceBootMillis())
            c.castHere.value = here
            c.castIdle.value = null
            c.castPlays.value = here?.let { c.castPlays.value?.cutOff(it, ++words) }
            return
        }
        val status = bridge.playback?.status()
        val media = tvMedia()
        val state = when (status?.state) {
            RemotePlayerState.Playing -> PlayState.Playing
            RemotePlayerState.Paused -> PlayState.Paused
            RemotePlayerState.Loading -> PlayState.Loading
            // Buffering says neither: what the TV was last meant to do.
            RemotePlayerState.Buffering -> when (intent?.takeIf { it.first == status.tag?.load }?.second) {
                true -> PlayState.Playing
                false -> PlayState.Paused
                null -> PlayState.Loading
            }
            else -> null
        }
        if (status == null || media == null || state == null || !_state.value.connected) {
            began = null
            // Connected, a title can be started on it; said before the cast
            // is gone, so that the choice of the TV stays.
            c.castIdle.value = _state.value.takeIf { it.connected }?.device?.takeIf { it.isNotEmpty() }
            c.castHere.value = null
            c.castPlays.value = null
            return
        }
        val now = sinceBootMillis()
        val what = status.tag?.itemId ?: media.contentId.orEmpty()
        val since = began?.takeIf { it.first == what }?.second ?: now
        began = what to since
        val title = media.metadata?.getString(MediaMetadata.KEY_TITLE)
        val series = media.metadata?.getString(MediaMetadata.KEY_SERIES_TITLE)
        val here = CastHere(
            name = _state.value.device.orEmpty(),
            session = (play.session.value?.state?.value as? SessionState.Open)?.id,
            itemId = status.tag?.itemId,
            title = castTitle(title, series),
            state = state,
            positionMs = status.positionMs,
            durationMs = status.durationMs.takeIf { it > 0 },
            heardAtMs = now,
            startedAtMs = since,
            show = series,
        )
        val tag = status.tag
        val of = kept(tag)?.title
        val tv = connectedSession()
        partShown = partAt(of, status.positionMs)
        c.castHere.value = here
        c.castPlays.value = castPlays(
            here,
            extraId = tag?.extraId,
            title = title,
            series = series,
            tracks = tvTracks(),
            active = Tv.activeTrackIds(),
            rate = client()?.mediaStatus?.playbackRate,
            volume = tv?.let { runCatching { it.volume }.getOrNull() },
            muted = tv?.let { runCatching { it.isMute }.getOrNull() },
            part = partShown,
            hasPrevious = of?.previousId != null,
            hasNext = of?.nextId != null,
            word = ++words,
            tagged = tag != null,
        )
        c.castIdle.value = null
    }

    /** The intro, recap or credits of [title] that plays at [positionMs]. */
    private fun partAt(title: CastTitle?, positionMs: Long): String? =
        title?.segments?.let { skippableSegmentAt(it, positionMs) }?.kind?.lowercase()

    /** The full controls of the cast, asked for from outside the app's pages
     *  ([CastControlsActivity]). */
    fun askForControls() {
        container?.deviceBar?.openCastControls()
    }

    /** The app comes to the front with a title of this phone's on the TV and
     *  no service running - it could not start from the background: now. */
    private fun watchTheAppInFront() {
        if (appWatched) return
        appWatched = true
        runCatching {
            ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    // Beats that the phone slept through are caught up.
                    play.session.value?.checkSoon()
                    if (keepAliveNow()) ensureService()
                }
            })
        }
    }

    private fun inFront(): Boolean =
        runCatching { ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }.getOrDefault(false)

    /** Whether the service is wanted now, as things are ([keepAlive]). */
    fun keepAliveNow(): Boolean = busy > 0 || oursOnTv || reporter.trackedItemId != null || _writing.value > 0

    /** The service is wanted or not now; wanted, with the app in front and
     *  the service not running - a title found on the TV after the app
     *  opened - it starts. */
    private fun keepAliveChanged() {
        val keep = keepAliveNow()
        _keepAlive.value = keep
        if (keep && !serviceRunning && Looper.myLooper() == Looper.getMainLooper() && inFront()) startService()
    }

    /** Casting's foreground service, unless it runs already. Started from
     *  the front: a load the viewer asked for, a session found as the app
     *  opens, the app coming back with a title on the TV. */
    private fun ensureService() {
        if (!serviceRunning) startService()
    }

    private suspend fun <T> busyWith(block: suspend () -> T): T {
        busy++
        keepAliveChanged()
        try {
            return block()
        } finally {
            busy--
            keepAliveChanged()
        }
    }

    /** The Cast button or the bar is drawn: the framework starts, should it
     *  have failed to so far. */
    fun ensureStarted() {
        if (castContext == null && !starting) {
            startFailures = 0
            start()
        }
    }

    private fun start() {
        val app = appContext ?: return
        if (castContext != null || starting) return
        starting = true
        val onMain = ContextCompat.getMainExecutor(app)
        try {
            CastContext.getSharedInstance(app, startExecutor)
                .addOnSuccessListener(onMain) { ready(it) }
                .addOnFailureListener(onMain) { startFailed() }
        } catch (e: RuntimeException) {
            startFailed()
        }
    }

    /** The framework did not start: again a little later, a few times. */
    private fun startFailed() {
        starting = false
        startFailures++
        if (startFailures <= START_RETRIES) main.postDelayed(::start, START_RETRY_MS * startFailures)
    }

    private fun ready(ctx: CastContext) {
        starting = false
        castContext = ctx
        ctx.addCastStateListener(castStates)
        ctx.sessionManager.addSessionManagerListener(sessions, CastSession::class.java)
        castStates.onCastStateChanged(ctx.castState)
        ctx.sessionManager.currentCastSession?.takeIf { it.isConnected }?.let(::attachSession)
    }

    private fun writerIs(next: CastWriter?) {
        if (writer.value == next) return
        writer.value = next
        // What the TV plays is no longer this account's to write; whatever
        // it plays of the one signed in now is.
        reporter.writerChanged()
        forgetFound()
        dropAsked()
        lastSeen = null
        bridge.onStatus()
        keepAliveChanged()
    }

    private val castStates = CastStateListener { s ->
        _state.update { it.copy(available = s != CastState.NO_DEVICES_AVAILABLE, connecting = s == CastState.CONNECTING) }
    }

    private val sessions = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) = _state.update { it.copy(connecting = true) }
        override fun onSessionStarted(session: CastSession, sessionId: String) = attachSession(session)
        override fun onSessionStartFailed(session: CastSession, error: Int) = detachSession(error)

        // Stop casting, or the session lost: the TV's last position is the
        // one the phone keeps - written while the media is still there.
        override fun onSessionEnding(session: CastSession) = bridge.sessionEnding()
        override fun onSessionEnded(session: CastSession, error: Int) = detachSession(error)
        override fun onSessionResuming(session: CastSession, sessionId: String) = _state.update { it.copy(connecting = true) }

        // After the app was restarted, or the connection came back.
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = attachSession(session)
        override fun onSessionResumeFailed(session: CastSession, error: Int) = detachSession(error)

        // The connection is lost for now: the SDK's positions are its guess.
        override fun onSessionSuspended(session: CastSession, reason: Int) {
            bridge.suspended()
            connectionCut()
        }
    }

    private fun attachSession(s: CastSession) {
        session = s
        failing = false
        lastSeen = null
        cut = false
        _state.update { it.copy(connected = true, connecting = false, device = deviceName(s)) }
        val client = s.remoteMediaClient
        if (client != null) {
            bridge.attach(RemoteMediaClientPlayback(SdkMediaClient(client)))
            // A session resumed: ask the TV where it is, not the SDK.
            askStatus()
        } else {
            bridge.detach()
        }
        runCatching { s.addCastListener(volumeListener) }
        // With the app in front, the service may start now; it ends by
        // itself, a little later, when the TV plays nothing of this phone's.
        if (inFront()) ensureService()
        connectionBack()
    }

    internal fun detachSession(error: Int) {
        dropAsked()
        // A session that ended without a word of it ending (its resume
        // failed): what the TV last confirmed is kept all the same.
        bridge.sessionEnding()
        bridge.detach()
        runCatching { session?.removeCastListener(volumeListener) }
        session = null
        forgetFound()
        lastOurs = null
        lastSeen = null
        intent = null
        oursOnTv = false
        play.disconnected(error)
        _state.update { it.copy(connected = false, connecting = false, device = null, hasMedia = false) }
        pending?.result?.complete(CastAnswer.Ended)
        keepAliveChanged()
        connectionBack()
    }

    /** The session to load into or set the volume of, while one is connected. */
    fun connectedSession(): CastSession? =
        (session ?: sharedContext()?.sessionManager?.currentCastSession)?.takeIf { it.isConnected }

    /** Whether there is a session to load into; a test, which has no TV,
     *  says so itself. */
    internal var hasSession: () -> Boolean = { connectedSession() != null }

    /** Whether a device is connected now, from any thread: on the main
     *  thread the framework's own word ([connectedSession]), elsewhere what
     *  it last reported. */
    fun castingNow(): Boolean =
        if (Looper.myLooper() == Looper.getMainLooper()) connectedSession() != null else _state.value.connected

    /** The framework's context: this sender's, or - where the full controls
     *  were opened before the app's start had finished - the one the
     *  framework started for them. */
    private fun sharedContext(): CastContext? =
        castContext ?: runCatching { CastContext.getSharedInstance() }.getOrNull()

    private fun client(): RemoteMediaClient? = connectedSession()?.remoteMediaClient

    /**
     * Plays [input] on the TV of the session that is connected ([CastLoader]).
     * Waits for the TV to answer: [CastLoadResult.Playing], or
     * [CastLoadResult.Failed] - [failure] says why, and where the TV failed
     * at it casting stops; found before the TV was asked, the TV plays on -
     * or [CastLoadResult.Ended]. The load goes on when the caller is gone
     * (the viewer left the player while the TV loaded): a failure is then
     * shown in the bar's place. Asked from a screen, it starts casting's
     * service first: the TV may take long, and the phone be locked meanwhile.
     */
    suspend fun load(input: CastMediaInput): CastLoadResult {
        // What the person casts ends a title another device asked for.
        dropAsked()
        return putOnTv(input)
    }

    /** [asked]: for a start of another device's, which hears how it went
     *  itself: no warning, and casting goes on. */
    private suspend fun putOnTv(input: CastMediaInput, asked: Boolean = false): CastLoadResult = scope.async(callsOf(activeAccountId)) {
        play.forgetStopped()
        if (!hasSession()) return@async CastLoadResult.Ended
        _failure.value = null
        failing = false
        recoveryLoad = null
        if (input.extraId == null) reporter.starts(input.itemId, input.picks)
        val result = busyWith {
            ensureService()
            try {
                loader.load(Tv, input)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The phone's own code: not the TV's error, nor the server's.
                CastLoadResult.Failed(failureOf(CastErrorReport(onThePhone = true), input.itemId), endsCasting = false)
            }
        }
        if (asked) return@async result
        if (result is CastLoadResult.Failed) {
            if (result.endsCasting) fail(result.failure) else _failure.value = result.failure
        }
        // Nothing of this phone's on the TV after all: its stream ends.
        if (result != CastLoadResult.Playing && !oursOnTv && busy == 0) play.end()
        result
    }.await()

    /** The loader is about to tell the TV to play: the position writes'
     *  start guard, and the floor of a takeover; a recovery's load noted as
     *  such. */
    private fun loading(load: String, itemId: String, startMs: Long, floorMs: Long?) {
        reporter.loading(load, itemId, startMs, floorMs)
        if (recovering) recoveryLoad = load
    }

    /** The TV ticked: where it is, with the part it came to. */
    private fun positionSeen(positionSec: Int) {
        val status = bridge.playback?.status()
        val tag = status?.tag?.takeIf { it.owner == writer.value?.owner }
        play.at(positionSec, if (status != null && tag != null && devices()) showsOf(status, tag) else null)
        // The controls' skip button comes and goes with the part.
        val of = kept(tag)?.title
        if (status != null && of != null && partAt(of, status.positionMs) != partShown) publishHere()
    }

    private fun statusSeen(status: RemoteMediaStatus) {
        val client = client()
        _state.update { it.copy(hasMedia = client?.hasMediaSession() == true) }
        val tag = status.tag
        val ours = tag != null && tag.owner == writer.value?.owner
        val load = pending
        if (load != null && load.waitingForStatus && tag?.load == load.load) {
            when (status.state) {
                RemotePlayerState.Playing, RemotePlayerState.Paused, RemotePlayerState.Buffering ->
                    load.result.complete(CastAnswer.Playing)
                RemotePlayerState.Idle -> if (status.idleReason == RemoteIdleReason.Error) {
                    load.result.complete(CastAnswer.Failed(reportOf(lastError, null)))
                }
                else -> Unit
            }
        }
        // What the TV is meant to do: play or wait. Buffering says neither.
        if (ours && tag != null) {
            when (status.state) {
                RemotePlayerState.Playing -> intent = tag.load to true
                RemotePlayerState.Paused -> intent = tag.load to false
                else -> Unit
            }
        }
        val meant = intent?.takeIf { it.first == tag?.load }?.second
        val on = status.state == RemotePlayerState.Playing || status.state == RemotePlayerState.Paused ||
            status.state == RemotePlayerState.Buffering
        oursOnTv = ours && (on || status.state == RemotePlayerState.Loading)
        // A title of this phone's with no session here - the app was started
        // again - takes up the one kept, also where the TV failed meanwhile.
        if (ours && tag != null && load == null && busy == 0) {
            play.resume(Tv.contentUrl(), tag.itemId, tag.extraId, tag.linksExpireAtMs, _state.value.device ?: UNNAMED_CAST_DEVICE)
        }
        if (ours && tag != null && on) {
            lastOurs = OursOnTv(
                load = tag.load,
                itemId = tag.itemId,
                positionMs = status.positionMs,
                playing = meant ?: (status.state == RemotePlayerState.Playing),
                activeTrackIds = Tv.activeTrackIds(),
                media = tvMedia(),
            )
            // The title's first status in this session, or it is meant to
            // play again after a pause: its links are signed anew where they
            // run out before it ends.
            val seen = lastSeen
            val playsAgain = seen != null && seen.first == tag.load && seen.second == false && meant == true
            if (load == null && (seen == null || seen.first != tag.load || playsAgain)) renew()
            tellSession(status)
            // For the person's other devices.
            lookUp(tag)
            // Its audio or subtitle changed on the TV: the parts follow.
            if (load == null) scope.launch(callsOf(activeAccountId)) { runCatching { loader.followParts(Tv) } }
        }
        // Stopped on the TV, or the TV plays what isn't this phone's, while a
        // title asked for is still being read: that one stays away.
        val stopped = status.state == RemotePlayerState.Idle && status.idleReason == RemoteIdleReason.Canceled
        if (opening.isReading && load == null && busy == 0 && (stopped || (on && !ours))) opening.drop()
        // The title played to its end or was stopped on the TV, or the TV
        // plays something else: this phone streams nothing to it now.
        val over = status.state == RemotePlayerState.Idle &&
            (status.idleReason == RemoteIdleReason.Finished || status.idleReason == RemoteIdleReason.Canceled)
        if (load == null && busy == 0 && (over || (on && !ours))) play.end()
        lastSeen = tag?.let { it.load to meant }
        keepAliveChanged()
        publishHere()
        // A title of this phone's stopped on the TV with an error, no load
        // waiting for it: loaded once more, else casting stops. The error
        // itself comes in a message of its own, often just after the status.
        if (load == null && ours && tag != null && status.state == RemotePlayerState.Idle && status.idleReason == RemoteIdleReason.Error) {
            main.postDelayed({ recoverFrom(tag) }, ERROR_SETTLE_MS)
        }
    }

    /** Its links signed anew where they run out ([CastLoader.renewLinks]);
     *  a reload that fails ends as a recovery that does. */
    private fun renew(newPass: Boolean = false) {
        scope.launch(callsOf(activeAccountId)) {
            val renewal = busyWith { runCatching { loader.renewLinks(Tv, newPass = newPass) }.getOrNull() }
            if (renewal is CastRenewal.Failed) fail(renewal.failure)
        }
    }

    private fun recoverFrom(tag: CastTag) {
        if (failing || recovering || pending != null) return
        val report = reportOf(lastError, null)
        val base = lastOurs?.takeIf { it.load == tag.load }
        // Where it stood: the later of the last position the TV confirmed
        // (its ticks) and its last status - never an older one.
        val atMs = castRecoveryAtMs(reporter.lastConfirmedMs(tag.load), base?.positionMs)
        if (atMs == null || tag.load == recoveryLoad) {
            // Not loaded again: a stream that was stopped says so, not that
            // the TV failed at it.
            recovering = true
            scope.launch {
                try {
                    if (!play.foundStopped() && !loader.foundStopped(Tv)) fail(failureOf(report, tag.itemId))
                } finally {
                    recovering = false
                }
            }
            return
        }
        val at = CastStoppedAt(
            itemId = tag.itemId,
            atMs = atMs,
            playing = base?.playing ?: true,
            activeTrackIds = base?.activeTrackIds.orEmpty(),
            extraId = tag.extraId,
        )
        recovering = true
        scope.launch(callsOf(activeAccountId)) {
            val failure = busyWith {
                try {
                    loader.recover(Tv, at, report)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failureOf(report, at.itemId)
                } finally {
                    recovering = false
                }
            }
            failure?.let(::fail)
        }
    }

    private fun failureOf(report: CastErrorReport, itemId: String): CastFailure =
        CastFailure(Tv.device ?: UNNAMED_CAST_DEVICE, castFailureDetails(report, serverHost(), Tv.device, thisDevice()), itemId, report.serverUnreachable)

    /** What the phone is called in a failure's reason: "tablet" from 600 dp
     *  of its shorter side up, as everywhere in the app, else "phone". */
    private fun thisDevice(): String =
        if ((appContext?.resources?.configuration?.smallestScreenWidthDp ?: 0) >= 600) "tablet" else "phone"

    /** The device [accountId] casts to now - a session connected while it
     *  is the account signed in - by the name it goes by ("the device" for
     *  none); null where it casts nothing. */
    fun castingDeviceOf(accountId: String): String? {
        val s = _state.value
        if (!s.connected || activeAccountId != accountId) return null
        return castDeviceInLine(s.device)
    }

    /**
     * [accountId] leaves the phone - signed out, removed, another account
     * signed in instead - while it casts: what the TV plays of it is written
     * as that account first - the last position the TV confirmed, the one
     * the phone keeps - and casting stops, so that the TV does not play on
     * for whoever comes next. Waits for the write, at most
     * [LEAVE_WRITE_WAIT_MS]. Not [writeLast] - the server deleted the
     * account - nothing of what the TV plays is written any more. The device
     * it stopped casting on; null where the account cast nothing.
     */
    suspend fun leave(accountId: String, writeLast: Boolean): String? = withContext(Dispatchers.Main) {
        if (activeAccountId == accountId) dropAsked()
        if (connectedSession() == null || activeAccountId != accountId) {
            // The session kept of a TV that was lost ends with the sign-in.
            if (activeAccountId == accountId) withTimeoutOrNull(LEAVE_WRITE_WAIT_MS) { play.endKept()?.join() }
            return@withContext null
        }
        val device = castDeviceInLine(_state.value.device)
        if (writeLast) {
            bridge.sessionEnding()
            withTimeoutOrNull(LEAVE_WRITE_WAIT_MS) { _writing.first { it == 0 } }
        } else {
            reporter.letGoUnwritten(accountId)
        }
        // Its stream ends with the account's own sign-in, while it has one.
        val ending = play.endKept()
        stopCasting()
        withTimeoutOrNull(LEAVE_WRITE_WAIT_MS) { ending?.join() }
        device
    }

    /** The account whose writes are held ([holdWrites]); null for none. */
    @Volatile
    private var held: String? = null

    /**
     * [accountId]'s writes of what the TV plays held ([hold]) - the server
     * is deleting the account: none starts for it, and one already out is
     * waited for, at most [LEAVE_WRITE_WAIT_MS], so that it lands before the
     * deletion and never after it. Not [hold]: they go on as before, the
     * account was not deleted (once it was, [leave] lets what the TV plays
     * go unwritten, and the account is gone).
     */
    suspend fun holdWrites(accountId: String, hold: Boolean) {
        withContext(Dispatchers.Main) {
            if (hold) {
                held = accountId
                withTimeoutOrNull(LEAVE_WRITE_WAIT_MS) { _writing.first { it == 0 } }
            } else if (held == accountId) {
                held = null
            }
        }
    }

    private fun reportOf(error: MediaError?, senderStatus: Int?): CastErrorReport =
        CastErrorReport(detailedCode = error?.detailedErrorCode, reason = error?.reason, senderStatus = senderStatus)

    /** The TV can't play the title: say so, and stop casting. */
    private fun fail(failure: CastFailure) {
        if (failing) return
        startedOnTv?.order?.takeIf { it.over == null }?.let { return it.fail("cannot_play") }
        failing = true
        _failure.value = failure
        stopCasting()
    }

    /** The viewer put the warning away. */
    fun dismissFailure() {
        _failure.value = null
    }

    /** The TV's tracks, told what the phone knows of them ([CastLoader.known]). */
    internal fun tvTracks(): List<TvTrack> = loader.known(Tv)

    /** Stop casting: the session ends, and the receiver on the TV with it;
     *  the TV's last position is kept (onSessionEnding). */
    fun stopCasting() {
        dropAsked()
        // The app's own end: the stream's session ends with it, whatever the
        // framework says of the connection after.
        play.end()
        sharedContext()?.sessionManager?.endCurrentSession(true)
    }

    /** The foreground service ([keepAlive]), started from the front. Where
     *  the system does not allow it now, the writes go on while the app is
     *  open, and the service starts once it is in front again. */
    private fun startService() {
        val app = appContext ?: return
        try {
            ContextCompat.startForegroundService(app, Intent(app, CastPlaybackService::class.java))
        } catch (e: RuntimeException) {
            Unit
        }
    }

    /** Asks the TV for its status. */
    private fun askStatus() {
        runCatching { client()?.requestStatus() }
    }

    /** One position write, for the account it is of - none is begun once
     *  another is signed in, or while the account's writes are held (it is being
     *  deleted). */
    private fun write(w: CastProgressWrite) {
        val c = container ?: return
        if (w.accountId != activeAccountId || w.accountId == held) return
        _writing.update { it + 1 }
        keepAliveChanged()
        c.appScope.launch {
            try {
                // Once more as it goes out: none goes for an account being
                // deleted, or gone from the phone. One chosen in its place
                // meanwhile changes nothing: the write is still the
                // account's that cast.
                if (w.accountId != held && c.accountStore.snapshotBlocking().accounts.any { it.id == w.accountId }) {
                    // Newer than any position of the title the phone still
                    // keeps from playing it without the server: that one
                    // goes, and a download of it resumes here where the TV
                    // is.
                    val post: suspend (String, ProgressBody, String) -> Unit = { itemId, body, bearer ->
                        try {
                            c.chinoApi.postProgress(itemId, body, bearer)
                        } catch (e: ApiStatusException) {
                            if (e.saysMoved()) w.session?.let(c.playSessions::movedAway)
                            throw e
                        }
                    }
                    val sent = sendCastProgress(w, c.tokenManager::validAccessTokenOf, post, c.progressSync)
                    if (sent && w.final) CastEvents.keptPositionOf(w.itemId)
                }
            } finally {
                _writing.update { it - 1 }
                keepAliveChanged()
            }
        }
    }

    /** The account signed in, once it is known; null when none is in time. */
    private suspend fun awaitWriter(): CastWriter? =
        writer.value ?: withTimeoutOrNull(WRITER_WAIT_MS) { writer.filterNotNull().first() }

    /** A token for the TV's links: the pass of the cast's play session
     *  ([CastPlay]); where there is none, a stream token of the account that
     *  casts ([callsOf], as the load, the renewal or the recovery began) that
     *  lives as long as one is minted for, near enough
     *  ([StreamTokenManager.validFor]) - minted anew where the current one
     *  was turned down. */
    private suspend fun tvToken(ask: CastAsk): CastToken {
        play.pass(ask, _state.value.device ?: UNNAMED_CAST_DEVICE)?.let { return it }
        val tokens = container?.streamTokenManager ?: error("casting is not attached")
        if (ask.fresh) tokens.invalidate()
        val life = StreamTokenManager.TOKEN_LIFE_MS - StreamTokenManager.SLACK_MS
        val token = tokens.validFor(life)
        return CastToken(token, currentTimeMillis() + life)
    }

    private suspend fun fetchMaster(url: String): MasterFetch = try {
        val response = masterHttp.get(url)
        val status = response.status.value
        // The body of a refusal too: it says whether the server only couldn't
        // check the session.
        MasterFetch.Answered(status, response.bodyAsText())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        MasterFetch.NoAnswer
    }

    /** The server's host and port as the app reaches it ("media.example.com"). */
    private fun serverHost(): String =
        container?.config?.apiBaseUrl?.substringAfter("://")?.substringBefore('/').orEmpty()

    private fun deviceName(s: CastSession): String? = castDeviceName(s.castDevice?.friendlyName, s.castDevice?.modelName)

    private fun newLoadId(): String = randomId(LOAD_ID_BYTES)

    private fun newOwnerId(): String = randomId(OWNER_ID_BYTES)

    private fun randomId(bytes: Int): String {
        val b = ByteArray(bytes)
        random.nextBytes(b)
        return b.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    private val random by lazy { SecureRandom() }

    // What another device asks of the cast, and what its beats tell them
    // (14.C15).

    /** What was found of the title the TV plays, for another device: the
     *  master it was given, its sidecars, its parts and its neighbours. */
    private var found: CastLookUp? = null

    /** The reading of what is still missing of it. */
    private var looking: Job? = null

    /** A title another device asked for, on its way to the TV. */
    private val opening = CastOpening(
        scope,
        read = { itemId -> container?.let { inputOf(it, itemId) } },
        put = ::putOnTv,
        // It stayed away: the beat says at once what the TV plays.
        over = {
            tellSession()
            play.session.value?.checkSoon()
        },
    )

    /** A start of another device's on the TV. [overruled]: the person did
     *  something else with the cast meanwhile, or it ended. */
    private class Starting(val order: StartOrder) {
        var overruled = false
    }

    private var startedOnTv: Starting? = null

    /** What other devices asked for and is still on its way ends. */
    private fun dropAsked() {
        opening.drop()
        startedOnTv?.let {
            it.overruled = true
            it.order.left()
        }
    }

    private class Starter(private val of: Starting) : CastStarter {
        override fun connected() = hasSession() && !of.overruled

        override fun stands(): Stands? = controls.now()?.takeUnless { it.ended }?.let {
            Stands(it.itemId, it.extraId, controls.placeMs() ?: it.positionMs, paused = it.state == "paused")
        }

        override suspend fun read(itemId: String, extraId: String?, positionMs: Long?, paused: Boolean): CastMediaInput? =
            container?.let { c -> withContext(callsOf(activeAccountId)) { orNothing { inputOf(c, itemId, extraId, positionMs, paused) } } }

        override suspend fun keepPlace() {
            reporter.letGo()
            written()
        }

        override suspend fun put(input: CastMediaInput, from: String?): CastLoadResult {
            play.opensNext(from, takesOver = false)
            return putOnTv(input, asked = true)
        }

        override fun session() = play.session.value

        override fun hasIt(itemId: String, extraId: String?): Boolean {
            val tag = bridge.playback?.status()?.tag ?: return false
            return busy == 0 && tag.itemId == itemId && tag.extraId == extraId && play.linksHold()
        }

        override suspend fun audioTracks(itemId: String, extraId: String?, more: Boolean): List<TrackInfo> {
            val c = container?.takeIf { extraId == null } ?: return emptyList()
            val caps = if (more) remoteCaps(RECEIVER_CAPS) else RECEIVER_CAPS
            return withContext(callsOf(activeAccountId)) { orNothing { c.chinoApi.playInfo(itemId, caps = caps).audioTracks } }.orEmpty()
        }

        override fun goesTo(ms: Long) = reporter.goesTo(ms)

        override suspend fun save(ms: Long) {
            reporter.saveAt(ms)
            written()
        }

        override fun back(former: Stands?) {
            loader.giveUp()
            pending?.result?.complete(CastAnswer.Ended)
            if (of.overruled) return
            scope.launch(callsOf(activeAccountId)) {
                val input = former?.let { read(it.itemId, it.extraId, it.positionMs, it.paused) }
                // The person, or another start, was quicker.
                if (of.overruled || startedOnTv != null) return@launch
                if (input != null) {
                    // It played already: the limit is not asked about.
                    play.opensNext(from = null, takesOver = true)
                    if (putOnTv(input, asked = true) == CastLoadResult.Playing) return@launch
                    if (of.overruled || startedOnTv != null) return@launch
                }
                play.end()
                runCatching { client()?.stop() }
            }
        }

        private suspend fun written() {
            withTimeoutOrNull(SAVE_WAIT_MS) { _writing.first { it == 0 } }
        }
    }

    /** Whether the server tells the person's devices of each other. */
    private fun devices(): Boolean = container?.serverReach?.features?.value?.devices == true

    /** Reads what next, previous, skip and the tracks' names need, as the
     *  title is seen on the TV; what fails is read again while it is there.
     *  On every server: this phone's own controls need it too. */
    private fun lookUp(tag: CastTag) {
        val c = container ?: return
        val of = found?.takeIf { it.isOf(tag) } ?: CastLookUp(tag.itemId, tag.extraId, sourceOf(c, tag)).also {
            forgetFound()
            found = it
        }
        // One at a time.
        if (of.complete || looking?.isActive == true) return
        looking = scope.launch(callsOf(activeAccountId)) {
            of.read(
                still = { found === of && onTv(of) },
                found = {
                    tellSession()
                    publishHere()
                },
            )
        }
    }

    private fun forgetFound() {
        looking?.cancel()
        looking = null
        found = null
    }

    /** Whether [of]'s title of this phone's is still on the TV. */
    private fun onTv(of: CastLookUp): Boolean {
        val status = bridge.playback?.status() ?: return false
        val tag = status.tag ?: return false
        return status.state != RemotePlayerState.Idle && of.isOf(tag) && tag.owner == writer.value?.owner
    }

    private fun sourceOf(c: AppContainer, tag: CastTag) = object : CastTitleSource {
        private val base = c.config.apiBaseUrl.trimEnd('/')

        override suspend fun master(): Pair<String, HlsMaster?> {
            val url = Tv.contentUrl() ?: error("the TV says no master")
            val answer = fetchMaster(url) as? MasterFetch.Answered ?: error("the master did not come")
            if (answer.status !in 200..299) throw ApiStatusException(answer.status, "the master")
            return url to parseHlsMaster(answer.body)
        }

        override suspend fun info(): PlayInfo = c.chinoApi.playInfo(tag.itemId, caps = RECEIVER_CAPS)

        override suspend fun listed() = sidecarsOnTheServer(base, c.chinoApi.itemSubtitles(tag.itemId).subtitles)

        override fun embedded(info: PlayInfo) = embeddedOf(base, tag.itemId, info)

        override suspend fun segments() = c.chinoApi.itemSegments(tag.itemId).segments

        override suspend fun series(): String? = c.chinoApi.getItem(tag.itemId).parentId

        override suspend fun episodes(series: String) =
            c.chinoApi.seriesEpisodes(series).seasons.flatMap { it.episodes }.map { it.id }
    }

    private suspend fun <T> orNothing(call: suspend () -> T): T? = try {
        call()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** The title's subtitles as the TV gets them: the server's, and a file's
     *  own of a title that isn't packaged. The links are signed as it loads. */
    private suspend fun sidecarsOf(c: AppContainer, itemId: String, info: PlayInfo?): List<SidecarSubtitle> {
        val base = c.config.apiBaseUrl.trimEnd('/')
        val listed = sidecarsOnTheServer(base, c.chinoApi.itemSubtitles(itemId).subtitles)
        return if (info == null) listed else listed + embeddedOf(base, itemId, info)
    }

    private fun embeddedOf(base: String, itemId: String, info: PlayInfo): List<SidecarSubtitle> =
        if (info.mode.equals("packaged", ignoreCase = true)) emptyList() else embeddedSidecars(itemId, info.subtitleTracks, base, "")

    /** What the TV is told of [itemId], or of its extra, for a start: from
     *  [positionMs], null: its saved place, where casting from here would
     *  begin it. */
    private suspend fun inputOf(c: AppContainer, itemId: String, extraId: String?, positionMs: Long?, paused: Boolean): CastMediaInput? {
        val base = c.config.apiBaseUrl.trimEnd('/')
        if (extraId != null) {
            val extra = loadExtraPlayback(c.chinoApi, base, c.streamTokenManager::validFor, RECEIVER_CAPS, itemId, extraId)
                as? ExtraPlayback.Ready ?: return null
            val settings = c.playSettings(PlayChoice())
            return CastMediaInput(
                apiBase = base,
                itemId = itemId,
                extraId = extraId,
                phoneMasterUrl = extra.masterUrl,
                item = extra.item,
                seriesTitle = null,
                extraHeading = extra.heading,
                durationMs = extra.info?.durationMs,
                startMs = positionMs ?: 0L,
                autoplay = !paused,
                sidecars = emptyList(),
                audioPref = settings.preferredAudioLang,
                subtitleStart = CastSubtitleStart.Auto(settings.preferredSubLang),
                writesProgress = false,
                restart = true,
            )
        }
        // The title's kept picks, with its saved place or wherever a request
        // starts it (change 11.C56).
        val answer = orNothing { c.chinoApi.getProgress(itemId) }
        val input = inputOf(c, itemId, answer?.tracks)
        val saved = if (positionMs == null) answer?.let(::resumeSecOf) else null
        val length = (input.durationMs ?: 0L) / 1000.0
        val resume = ResumeInput(savedSec = saved, durationSec = length)
        return input.copy(
            startMs = positionMs ?: (resumeStartSec(resume) * 1000L),
            autoplay = !paused,
            // As in the phone's player: a place that couldn't be read is not
            // written over.
            writesProgress = positionMs != null || mayWriteProgress(resume),
        )
    }

    /** [itemId] as the phone casts a title from its head ([load]). */
    private suspend fun inputOf(c: AppContainer, itemId: String, picks: TrackPicks? = null): CastMediaInput {
        val base = c.config.apiBaseUrl.trimEnd('/')
        val item = c.chinoApi.getItem(itemId)
        val info = orNothing { c.chinoApi.playInfo(itemId, caps = RECEIVER_CAPS) }
        val settings = c.playSettings(PlayChoice())
        val start = castAtOpening(0L, settings, PlayChoice().firstAudio(info?.audioTracks.orEmpty()), fromStart = true)
        return CastMediaInput(
            apiBase = base,
            itemId = itemId,
            phoneMasterUrl = buildMasterUrl(base, itemId, "", AUTO_QUALITY, RECEIVER_CAPS),
            item = item,
            seriesTitle = item.parentId?.let { orNothing { c.chinoApi.getItem(it).title } },
            durationMs = info?.durationMs ?: item.durationMs,
            startMs = start.startMs,
            autoplay = start.playing,
            sidecars = orNothing { sidecarsOf(c, itemId, info) }.orEmpty(),
            audioLang = start.audioLang,
            audioPref = settings.preferredAudioLang,
            subtitleStart = start.subtitle,
            writesProgress = true,
            restart = start.restart,
        ).withKeptPicks(picks, info?.audioTracks.orEmpty())
    }

    /** What is kept of the title [tag] names, where its cast is one of the
     *  account signed in here; nothing for another's, though this phone read
     *  the same title before. */
    private fun kept(tag: CastTag?): CastLookUp? =
        tag?.takeIf { it.owner == castOwner }?.let { t -> found?.takeIf { it.isOf(t) } }

    private fun seenTracks(tag: CastTag): CastTracksSeen {
        val of = kept(tag)
        return CastTracksSeen(tvTracks(), Tv.activeTrackIds(), of?.master, of?.masterUrl, of?.sidecars, of?.audioTracks.orEmpty())
    }

    /** What the TV is meant to do with what it plays: play or wait. */
    private fun meantOf(status: RemoteMediaStatus): Boolean? = intent?.takeIf { it.first == status.tag?.load }?.second

    private fun showsOf(status: RemoteMediaStatus, tag: CastTag): PlayerShows {
        val tv = connectedSession()
        val title = found?.takeIf { it.isOf(tag) }?.title
        return castShows(
            seenTracks(tag),
            loading = status.state == RemotePlayerState.Loading ||
                (status.state == RemotePlayerState.Buffering && meantOf(status) != false),
            durationMs = status.durationMs,
            rate = client()?.mediaStatus?.playbackRate,
            volume = tv?.let { runCatching { it.volume }.getOrNull() },
            muted = tv?.let { runCatching { it.isMute }.getOrNull() },
            part = title?.segments?.let { Shown(skippableSegmentAt(it, status.positionMs)?.kind?.lowercase()) },
        )
    }

    /** What the TV plays, told to the cast's session: its next beat says it,
     *  at once where something changed. */
    private fun tellSession(status: RemoteMediaStatus? = bridge.playback?.status()) {
        if (status == null) return
        val tag = status.tag?.takeIf { it.owner == writer.value?.owner } ?: return
        val on = status.state == RemotePlayerState.Playing || status.state == RemotePlayerState.Paused ||
            status.state == RemotePlayerState.Buffering
        if (!on) return
        play.seen(
            tag.itemId,
            tag.extraId,
            paused = meantOf(status) == false,
            positionSec = (status.positionMs / 1000L).toInt(),
            shows = if (devices()) showsOf(status, tag) else null,
        )
    }

    /** The TV's level was turned, on the TV or by the phone's keys. */
    private val volumeListener = object : Cast.Listener() {
        override fun onVolumeChanged() {
            tellSession()
            publishHere()
        }
    }

    /** Waits for the TV to answer a command; false where it says no. */
    private suspend fun answeredBy(send: (RemoteMediaClient) -> PendingResult<RemoteMediaClient.MediaChannelResult>): Boolean {
        val c = client() ?: return false
        return suspendCancellableCoroutine { cont ->
            try {
                send(c).setResultCallback { if (cont.isActive) cont.resume(it.status.isSuccess) }
            } catch (e: RuntimeException) {
                cont.resume(false)
            }
        }
    }

    /** The TV, as another device's asks work it; a test has one of its own. */
    internal var askedTv: AskedTv = SdkAskedTv

    /** The media the TV plays; a test says its own. */
    internal var tvMedia: () -> MediaInfo? = { client()?.mediaInfo }

    /** A test's TV, called [name], heard as the player of a session is. */
    internal fun hearFrom(tv: RemotePlayback, name: String) {
        _state.update { it.copy(connected = true, device = name) }
        bridge.attach(tv)
    }

    /** This phone's owner id of the account signed in. */
    internal val castOwner: String? get() = writer.value?.owner

    /** What the asks need of this phone's casting. */
    private val phone = object : AskedPhone {
        override fun cut() = cut

        override fun owner() = castOwner

        override fun underWay() = oursOnTv || pending != null || opening.underWay

        override fun meantToPlay(status: RemoteMediaStatus) = meantOf(status)

        override fun title(itemId: String): CastTitle? =
            kept(bridge.playback?.status()?.tag)?.takeIf { it.itemId == itemId }?.title

        override fun tracks(tag: CastTag) = seenTracks(tag)

        override fun namesRead(tag: CastTag) = kept(tag)?.namesRead == true

        override fun coming(itemId: String) = opening.coming(itemId)

        override fun load(itemId: String) = opening.open(itemId, callsOf(activeAccountId))

        override fun stop() {
            opening.drop()
            loader.giveUp()
            pending?.result?.complete(CastAnswer.Ended)
            stopCasting()
        }

        override suspend fun start(order: StartOrder, tv: CastControls) {
            val of = Starting(order).also { startedOnTv = it }
            opening.drop()
            try {
                startOnTv(order, Starter(of), tv)
            } finally {
                if (startedOnTv === of) startedOnTv = null
            }
        }

        override fun placeMs(status: RemoteMediaStatus) = reporter.placeMs(status.tag?.load, status.positionMs)

        override fun picked(itemId: String, audio: AudioPick?, subtitle: SubtitlePick?) = reporter.picked(itemId, audio, subtitle)

        override fun handOver(atMs: Long) {
            reporter.letGo(atMs)
            play.drop()
            stop()
        }

        override fun askSoon() {
            // Once the server is done with the take.
            scope.launch {
                delay(ASK_SOON_MS)
                play.session.value?.checkSoon()
            }
        }
    }

    /** The cast as another device's asks work it: the commands the phone's own
     *  controls send the TV. */
    internal val controls = CastAskControls({ askedTv }, phone)

    /** Where the asks for the cast go. */
    private val castAsked by lazy { CastAsked(controls, ::sinceBootMillis) }

    /** The connected session's TV. */
    private object SdkAskedTv : AskedTv {
        override fun connected() = connectedSession() != null

        override fun status() = bridge.playback?.status()

        override suspend fun play() = answeredBy { it.play() }

        override suspend fun pause() = answeredBy { it.pause() }

        override suspend fun seek(ms: Long) = answeredBy { it.seek(MediaSeekOptions.Builder().setPosition(ms).build()) }

        override suspend fun tracks(ids: List<Long>) = Tv.setActiveTracks(ids)

        override fun level(): Double? = connectedSession()?.let { runCatching { it.volume }.getOrNull() }

        override fun muted(): Boolean? = connectedSession()?.let { runCatching { it.isMute }.getOrNull() }

        override fun turn(level: Double) {
            connectedSession()?.volume = level
        }

        override fun mute(quiet: Boolean) {
            connectedSession()?.isMute = quiet
        }

        override fun onVolume(heard: () -> Unit): () -> Unit {
            val tv = connectedSession() ?: return {}
            val listener = object : Cast.Listener() {
                override fun onVolumeChanged() = heard()
            }
            tv.addCastListener(listener)
            return { runCatching { tv.removeCastListener(listener) } }
        }
    }

    /** The TV, as the loader drives it: the session's RemoteMediaClient. */
    private object Tv : CastTv {
        override val device: String? get() = _state.value.device

        override fun status(): RemoteMediaStatus? = bridge.playback?.status()

        override fun playIntent(): Boolean? {
            val load = status()?.tag?.load ?: return null
            return intent?.takeIf { it.first == load }?.second
        }

        override fun contentUrl(): String? =
            client()?.mediaInfo?.takeIf { castTagOf(it.customData) != null }?.contentUrl ?: lastOurs?.media?.contentUrl

        override fun tracks(): List<TvTrack> = tvMedia()?.mediaTracks.orEmpty().map { it.toTvTrack() }

        override fun activeTrackIds(): List<Long> = client()?.mediaStatus?.activeTrackIds?.toList().orEmpty()

        override suspend fun load(media: CastMedia, owner: String): CastAnswer =
            send(media.load) { it.load(media.toLoadRequest(owner)) }

        override suspend fun reload(again: CastReload): CastAnswer {
            val playing = client()?.mediaInfo?.takeIf { castTagOf(it.customData) != null }
            val info = playing ?: lastOurs?.media ?: return CastAnswer.Ended
            val request = reloadRequest(info, again) ?: return CastAnswer.Ended
            return send(again.load) { it.load(request) }
        }

        override suspend fun setActiveTracks(ids: List<Long>): Boolean {
            val c = client() ?: return false
            return withTimeoutOrNull(TRACKS_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    try {
                        c.setActiveMediaTracks(ids.toLongArray()).setResultCallback { cont.resume(it.status.isSuccess) }
                    } catch (e: RuntimeException) {
                        cont.resume(false)
                    }
                }
            } ?: false
        }

        override fun play() {
            runCatching { client()?.play() }
        }
    }

    /** Sends one load request and waits for the TV's answer. */
    private suspend fun send(load: String, request: (RemoteMediaClient) -> PendingResult<RemoteMediaClient.MediaChannelResult>): CastAnswer {
        val c = client() ?: return CastAnswer.Ended
        pending?.result?.complete(CastAnswer.Ended)
        val p = PendingLoad(load)
        pending = p
        lastError = null
        try {
            request(c).setResultCallback { answer -> answered(p, answer) }
        } catch (e: RuntimeException) {
            p.result.complete(CastAnswer.Failed(CastErrorReport(senderStatus = CastStatusCodes.INTERNAL_ERROR)))
        }
        val answer = withTimeoutOrNull(LOAD_TIMEOUT_MS) { p.result.await() }
            ?: CastAnswer.Failed(reportOf(lastError, CastStatusCodes.TIMEOUT))
        if (pending === p) pending = null
        return answer
    }

    private fun answered(load: PendingLoad, answer: RemoteMediaClient.MediaChannelResult) {
        val code = answer.status.statusCode
        when {
            answer.status.isSuccess -> load.result.complete(CastAnswer.Playing)
            code == CastStatusCodes.REPLACED || code == CastStatusCodes.CANCELED || code == CastStatusCodes.INTERRUPTED ->
                load.result.complete(CastAnswer.Ended)
            // The phone stopped waiting, not the TV: its status says how the
            // load went (statusSeen).
            code == CastStatusCodes.TIMEOUT -> {
                load.waitingForStatus = true
                bridge.onStatus()
            }
            else -> load.result.complete(CastAnswer.Failed(reportOf(answer.mediaError ?: lastError, code)))
        }
    }

    private class PendingLoad(val load: String) {
        val result = CompletableDeferred<CastAnswer>()

        /** The phone's request ran out of time: the TV's status decides. */
        var waitingForStatus = false
    }

    /** A title of this phone's as the TV last played it. */
    private class OursOnTv(
        val load: String,
        val itemId: String,
        val positionMs: Long,
        val playing: Boolean,
        val activeTrackIds: List<Long>,
        val media: MediaInfo?,
    )

    /** The phone's owner ids, in its own preferences file. */
    private class PrefsOwnerStore(context: Context) : CastOwnerStore {
        private val prefs = context.getSharedPreferences(OWNER_PREFS, Context.MODE_PRIVATE)
        override fun read(key: String): String? = prefs.getString(key, null)
        override fun write(key: String, value: String) {
            prefs.edit().putString(key, value).apply()
        }
    }

    /** How long a load may take in all: chino-stream can take many seconds
     *  to start a title's live encode, and the TV its manifest after that. */
    private const val LOAD_TIMEOUT_MS = 60_000L

    /** How long an error status waits for the error message that names it. */
    private const val ERROR_SETTLE_MS = 400L

    /** How long a load waits for the account to be known. */
    private const val WRITER_WAIT_MS = 10_000L

    /** How long an account leaving waits for its last position to be
     *  written before casting stops. */
    private const val LEAVE_WRITE_WAIT_MS = 5_000L

    /** How long the TV may take to switch its tracks. */
    private const val TRACKS_TIMEOUT_MS = 10_000L

    /** The phone's fetch of the TV's master: to reach the server, and in all. */
    private const val MASTER_CONNECT_TIMEOUT_MS = 10_000L
    private const val MASTER_TIMEOUT_MS = 30_000L

    /** The framework's start, tried again after a failure: a few times, a
     *  little later each time. */
    private const val START_RETRIES = 5
    private const val START_RETRY_MS = 5_000L

    /** After a refused handover the server moves the title all the same,
     *  within this. */
    private const val ASK_SOON_MS = 1_000L

    private const val OWNER_PREFS = "chino_cast_owner"
    private const val OWNER_ID_BYTES = 16
    private const val LOAD_ID_BYTES = 8
}
