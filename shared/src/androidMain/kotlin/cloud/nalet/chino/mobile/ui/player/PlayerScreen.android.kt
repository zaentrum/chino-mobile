package cloud.nalet.chino.mobile.ui.player

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.core.screen.ScreenKey
import cafe.adriel.voyager.core.screen.uniqueScreenKey
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import coil3.compose.AsyncImage
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.currentTimeMillis
import cloud.nalet.chino.mobile.cast.CastButton
import cloud.nalet.chino.mobile.cast.CastFailureStrip
import cloud.nalet.chino.mobile.cast.CastHandoff
import cloud.nalet.chino.mobile.cast.CastLoadResult
import cloud.nalet.chino.mobile.data.devices.AskedBy
import cloud.nalet.chino.mobile.data.downloads.DeviceKind
import cloud.nalet.chino.mobile.data.play.PLAY_OPEN_LIMIT_MS
import cloud.nalet.chino.mobile.ui.downloads.LocalDeviceKind
import cloud.nalet.chino.mobile.data.devices.AskedControls
import cloud.nalet.chino.mobile.data.api.AudioPick
import cloud.nalet.chino.mobile.data.api.SubtitlePick
import cloud.nalet.chino.mobile.data.devices.AskedPlayer
import cloud.nalet.chino.mobile.data.devices.SAVE_WAIT_MS
import cloud.nalet.chino.mobile.data.devices.Stands
import cloud.nalet.chino.mobile.data.downloads.playingHereToast
import cloud.nalet.chino.mobile.data.play.PlayReport
import cloud.nalet.chino.mobile.data.play.PlaySession
import cloud.nalet.chino.mobile.data.play.PlayerShows
import cloud.nalet.chino.mobile.data.play.SessionState
import cloud.nalet.chino.mobile.data.play.Shown
import cloud.nalet.chino.mobile.ui.components.Toast
import cloud.nalet.chino.mobile.ui.components.ToastKind
import cloud.nalet.chino.mobile.ui.devices.remoteCaps
import cloud.nalet.chino.mobile.cast.CastMediaInput
import cloud.nalet.chino.mobile.cast.CastSubtitleStart
import cloud.nalet.chino.mobile.cast.ChinoCast
import cloud.nalet.chino.mobile.cast.LocalAgain
import cloud.nalet.chino.mobile.cast.castAtOpening
import cloud.nalet.chino.mobile.cast.handoffStartMs
import cloud.nalet.chino.mobile.cast.handoffSubtitle
import cloud.nalet.chino.mobile.cast.localAgainAfterCast
import cloud.nalet.chino.mobile.cast.resumeSecOf
import cloud.nalet.chino.mobile.data.api.PlayInfo
import cloud.nalet.chino.mobile.data.api.QualityRung
import cloud.nalet.chino.mobile.data.api.Segment
import cloud.nalet.chino.mobile.data.api.SidecarSubtitle
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.ui.feedback.BugReportDialog
import cloud.nalet.chino.mobile.ui.shell.MainShellScreen
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoHeading
import cloud.nalet.chino.mobile.ui.theme.ChinoOnFill
import cloud.nalet.chino.mobile.ui.theme.ChinoSurfaceHi
import cloud.nalet.chino.mobile.ui.theme.ChinoDim
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.Captions
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronLeft
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.Gauge
import com.composables.icons.lucide.House
import com.composables.icons.lucide.Info
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Maximize
import com.composables.icons.lucide.Minimize
import com.composables.icons.lucide.MonitorSmartphone
import com.composables.icons.lucide.Pause
import com.composables.icons.lucide.Play
import com.composables.icons.lucide.RotateCcw
import com.composables.icons.lucide.RotateCw
import com.composables.icons.lucide.Settings2
import com.composables.icons.lucide.SkipForward
import com.composables.icons.lucide.Volume2
import com.composables.icons.lucide.VolumeX
import com.composables.icons.lucide.X
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Android-side PlayerScreen. Media3 ExoPlayer wrapped in PlayerView (with
 * default controls disabled), Compose chrome overlay matching chino-web's
 * PlayerPage.tsx visually. Touch-driven (no DPAD).
 *
 * Chrome structure:
 *   TopBar      : Back ◯ + Title + Mode badge
 *   Scrubber    : drag-capable; inline time labels; segment markers; thumb
 *   BottomBar   : left cluster (Play + Skip± + Mute + Vol slider) +
 *                 right cluster (Captions + Speed + Prev + Next + Info + Fs)
 *
 * Auto-hide: 4 s playing / 8 s paused; suppressed while user is scrubbing,
 * dragging volume, or a popover is open (any → keep visible).
 *
 * The picture: a tap wakes the controls; two taps in the player's left or
 * its right half skip 10 seconds back or forward, with their mark, and leave
 * the controls as they were ([DoubleTapSkips], [pictureTaps]).
 *
 * Fullscreen: WindowInsetsControllerCompat hide(systemBars); restored
 * on DisposableEffect.onDispose so back-nav doesn't leak the immersive flag.
 * On a phone a title opens sideways, the fullscreen button turns the player
 * sideways, and exit fullscreen upright ([PlayerStand],
 * [rememberPlayerStand]); sideways the bars hide.
 *
 * Extra mode ([extraId], [PlayerMode.Extra]): one of the title's extras — its
 * trailer — in this same player, chrome, menus and gestures: its master from
 * the title's detail ([loadExtraPlayback]), the quality ladder read off it,
 * from the head with sound. Nothing of the title's is read or written — no
 * progress, watched, segments, trickplay, sidecars, episodes or prewarm, and
 * of the telemetry one trailer_play. The screen closes at the end; a master
 * that is not there says "Trailer not available" with the title's link.
 */
actual class PlayerScreen actual constructor(
    private val itemId: String,
    private val fromStart: Boolean,
    private val resumeSec: Int,
    private val extraId: String?,
) : Screen {
    override val key: ScreenKey = uniqueScreenKey

    /** The stand of the player this title was started from - its next
     *  episode, say - which it keeps ([PlayerStandHold.passOn]). Not saved
     *  with the screen: a title the system restores opens anew. */
    @Transient
    internal var startedFrom: PlayerStandHold? = null

    /** The play session of the player that went on to this one - its next
     *  episode - which this one plays on in ([PlayerSession.handOn]). */
    @Transient
    internal var handedSession: PlaySession? = null

    @Transient
    internal actual var opening: PlayerOpening? = null

    internal actual var ordered: Boolean = false

    internal actual fun anew() = PlayerScreen(itemId, fromStart, resumeSec, extraId).also { it.followsSettings = followsSettings }

    internal actual var followsSettings: Boolean = false

    @Composable
    actual override fun Content() {
        val container = LocalAppContainer.current
        val nav = LocalNavigator.currentOrThrow
        val closeGuard = LocalAutoCloseGuard.current
        val playerMode = PlayerMode.of(extraId)
        val scope = rememberCoroutineScope()
        // The account signed in as the player opens: what it writes goes to
        // that account, and nothing once another is signed in (ProgressSync).
        val openedFor = remember { container.accountStore.snapshotBlocking().activeAccount?.id }

        // Own the system-back explicitly: pop exactly once and CONSUME the
        // event. Voyager 1.1.0-beta03's implicit Navigator BackHandler can
        // re-resolve to a just-popped screen (the loop in bug #151: back from
        // the player landed on Detail, then back from Detail jumped straight
        // back INTO the player). A single deterministic pop here removes the
        // player from the stack once, so the next back on Detail falls through
        // to the shell instead of replaying. `var` so a guard stops a double
        // pop if recomposition re-enters before the screen leaves composition.
        // The chrome's Back, the error screens and an extra's end close it the
        // same way — an extra's end and a Back can come together — and only
        // while the player is the screen on top.
        // The guard hears how: closed by itself, at an extra's end, the screen
        // it returns to holds off Back and taps for a moment, which the viewer
        // may have meant for the player; closed by the viewer, nothing
        // (AutoCloseGuard).
        var popped by remember { mutableStateOf(false) }
        val closeAs: (PlayerClose) -> Unit = { how ->
            if (!popped && nav.lastItem === this@PlayerScreen) {
                popped = true
                closeGuard.playerClosed(how)
                nav.pop()
            }
        }
        val close: () -> Unit = { closeAs(PlayerClose.ByViewer) }
        val closeByItself: () -> Unit = { closeAs(PlayerClose.ByItself) }
        // Opened for another device's start that is over, or went with an
        // earlier process: nothing is started by it.
        val order = opening?.order
        if (remember { ordered && (order == null || opening?.dead == true) }) {
            LaunchedEffect(Unit) { closeByItself() }
            return
        }
        // While a title is started here, back ends that, as a press does.
        BackHandler(enabled = true) { if (order != null && order.over?.done != true) order.press() else close() }
        // Asked for on this phone, it plays here though a TV is connected.
        val playsHere = opening?.playsHere == true
        fun castTakes() = !playsHere && ChinoCast.connectedSession() != null
        // The player's black edge to edge, the display cutout's strip too.
        PlayerWindowEffect()
        // The way the player stands, upright or sideways: on a phone a
        // title opens sideways, the fullscreen button turns it, and leaving
        // the player gives the app back as it was (PlayerStand). A title
        // started from another player keeps that one's stand. One that goes
        // to the TV as it opens - a device is connected - plays there, and
        // the phone is not turned for it, unless it plays here after all
        // (PlaybackSurface).
        val stand = rememberPlayerStand(startedFrom = startedFrom, opens = remember { playsHere || !ChinoCast.castingNow() })

        var ready: PlayState? by remember { mutableStateOf(null) }
        // Stopped for good, and why (PlaybackFailure.kt); "try again" starts
        // the title once more where it stopped ([retryAtSec]).
        var stop: PlaybackStop? by remember { mutableStateOf(null) }
        var attempt by remember { mutableStateOf(0) }
        // What this opening of the title plays by, over every load of it.
        val playChoice = remember(itemId) { PlayChoice() }
        var retryAtSec by remember { mutableStateOf(-1) }
        // A download that may not play: the server took it off the phone, or
        // it waits for the server's check (downloads/DownloadedPlayback.kt).
        var downloadNote: String? by remember { mutableStateOf(null) }
        val device = cloud.nalet.chino.mobile.ui.downloads.LocalDeviceKind.current
        // Casting: a load of the title on the TV under way, and where it
        // starts there (CastStarting). Null while the title plays here.
        var castStart: CastHandoff? by remember { mutableStateOf(null) }
        // Its stream stopped by someone while it started on the TV: it does
        // not play on here.
        var castStopped: SessionState.Stopped? by remember { mutableStateOf(null) }
        // The play session of what this player streams (data/play): opened
        // before anything of the title is streamed, kept across its episodes,
        // ended as the player is left. A download opens none, and a title on
        // the TV is the TV's.
        val play = remember {
            PlayerSession(
                open = { id, extra, hidden -> container.playSessions.play(id, extra, hidden) },
                handed = handedSession.also { handedSession = null },
            )
        }
        DisposableEffect(play) { onDispose { play.end() } }
        val session by play.session.collectAsState()
        val sessionState = session?.let { held -> held.state.collectAsState().value }
        // In the background a paused player says nothing; back in front, it
        // asks at once whether its session still stands.
        var away by remember { mutableStateOf(false) }
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
            away = true
            play.away(true)
        }
        LifecycleEventEffect(Lifecycle.Event.ON_START) {
            away = false
            play.away(false)
        }
        // A warning of the TV about another title is not this player's; one
        // about this title, shown here, goes with the player.
        DisposableEffect(itemId) {
            if (ChinoCast.failure.value?.itemId != itemId) ChinoCast.dismissFailure()
            onDispose { if (ChinoCast.failure.value?.itemId == itemId) ChinoCast.dismissFailure() }
        }
        // The title goes to a TV - as the player opens, or as a cast starts
        // while it plays: for the account lock, the title here is over.
        LaunchedEffect(castStart != null) {
            if (castStart != null) container.titleOver.castStarted()
        }
        // An extra that is not there: gone from the detail, or its master
        // answers 404 (at the load, or once playing).
        var notAvailable: ExtraPlayback.NotAvailable? by remember { mutableStateOf(null) }
        val appContext = LocalContext.current.applicationContext
        // The picks this play holds, over every load of it (change 11.C56),
        // and whether it starts by the title's kept ones.
        val picks = remember(itemId) { HeldPicks() }
        val readPicks = extraId == null && readsPicks(followsSettings, resumeSec, opened = opening != null)

        LaunchedEffect(itemId, fromStart, resumeSec, extraId, attempt) {
            ready = null
            stop = null
            // Tried again after it stopped: where it stopped, as a hand-off
            // says where to start.
            val resumeSec = if (retryAtSec > 1) retryAtSec else this@PlayerScreen.resumeSec
            val fromStart = this@PlayerScreen.fromStart && retryAtSec <= 1
            downloadNote = null
            notAvailable = null
            castStart = null
            castStopped = null
            // One started for another device is held until it may play; the one
            // a start took the place of is as it was.
            fun opened(state: PlayState): PlayState {
                val again = opening?.again?.takeIf { attempt == 0 }
                return when {
                    opening?.held == true -> state.copy(autoPlay = false)
                    again != null -> state.copy(resumeMs = again.positionMs, autoPlay = !again.paused)
                    else -> state
                }
            }
            // [download]: it plays whatever the limit of streams says.
            fun openSession(download: Boolean): PlaySession = if (order == null) {
                play.of(itemId, extraId)
            } else {
                play.of(itemId, extraId) { hidden ->
                    container.playSessions.play(itemId, extraId, hidden, from = opening?.from, takesOver = download)
                }
            }
            try {
                val base = container.config.apiBaseUrl.trimEnd('/')
                // The caps as playback starts: the output the sound goes to
                // now says whether a Dolby bitstream passes through.
                val caps = CodecCaps.queryParam(appContext)
                // A title on this phone plays from its download, with the
                // server or without it (downloads/DownloadedPlayback.kt).
                if (extraId == null) {
                    // The server's subtitle languages, asked beside it as a
                    // stream asks them: a download's menu has the shape it
                    // has online.
                    val languagesAsk = async { subtitleLanguagesForDownload(container) }
                    val local = cloud.nalet.chino.mobile.downloads.downloadedSession(appContext, container, itemId, fromStart, resumeSec, castFailed = playsHere, readPicks = readPicks)
                    // Played from the phone, or not at all: no session, and
                    // one handed on ends here. One started for another device
                    // has one, so that the others see and steer it.
                    if (order != null && local is cloud.nalet.chino.mobile.downloads.LocalPlay.Ready) {
                        openSession(download = true).settled()
                    } else if (local != cloud.nalet.chino.mobile.downloads.LocalPlay.None) {
                        play.end()
                    }
                    when (local) {
                        is cloud.nalet.chino.mobile.downloads.LocalPlay.Ready -> {
                            picks.restore(local.session.picks)
                            val languages = languagesAsk.await()
                            ready = opened(downloadedPlayState(local.session, itemId, base, caps, playChoice, container.playSettings(playChoice), languages))
                            // A device is connected, and the server can't be
                            // reached: here, from the phone, and it says so.
                            if (local.session.castAside && !playsHere) container.toasts.tryEmit(Toast(playingHereToast(device), ToastKind.Information))
                            return@LaunchedEffect
                        }
                        cloud.nalet.chino.mobile.downloads.LocalPlay.NoLongerAvailable -> {
                            downloadNote = cloud.nalet.chino.mobile.data.downloads.deletedOneSentence(device)
                            return@LaunchedEffect
                        }
                        cloud.nalet.chino.mobile.downloads.LocalPlay.CheckNeeded -> {
                            downloadNote = cloud.nalet.chino.mobile.data.downloads.CHECK_NEEDED_SENTENCE
                            return@LaunchedEffect
                        }
                        cloud.nalet.chino.mobile.downloads.LocalPlay.None -> Unit
                    }
                }
                // This player's session, opened beside the title's asks and
                // waited for before anything is streamed. A title that goes
                // to the TV as it opens is the TV's session, not the phone's.
                val opening = if (!castTakes()) {
                    openSession(download = false)
                } else {
                    play.end()
                    null
                }
                // An extra: the title's detail and the extra's master, and
                // nothing else of the server's (PlayerMode.Extra) — what
                // /play/info says of a title is read off the master, signed
                // with a token that outlives the extra, or with the
                // session's pass.
                val extra = extraId?.let { id ->
                    opening?.settled()
                    val signed = extraSigner({ opening?.pass() }, container.streamTokenManager::validFor)
                    when (val e = loadExtraPlayback(container.chinoApi, base, signed, caps, itemId, id)) {
                        is ExtraPlayback.Ready -> e
                        is ExtraPlayback.NotAvailable -> {
                            notAvailable = e
                            return@LaunchedEffect
                        }
                    }
                }
                // The saved position matters only when neither "from start"
                // nor a hand-off from Zap says where to begin. Null = it could
                // not be read (resumeStartSec / mayWriteProgress below).
                val handoff = !fromStart && resumeSec > 1
                // The title's requests at once, as the iOS player asks them,
                // not one after another: a server that holds them up costs the
                // start one wait, not one per request. chino-stream sat on
                // Agent 327's play info and on its segments for 21 s each, and
                // in turn each took the client's 10 s read timeout - 20 s
                // before the player was built.
                val savedAsk = async {
                    val wantsPlace = !(fromStart || handoff)
                    if (!playerMode.progress || !(wantsPlace || readPicks)) {
                        null
                    } else {
                        // A title of the phone's played on it without the
                        // server - here it streams, a TV connected - sends
                        // its newer position first, else starts from it
                        // (savedPositionToStream). A finished title has no
                        // resume point (resumeSecOf).
                        val place = savedPositionToStream(
                            hasUnsent = { container.progressSync.hasUnsent(itemId) },
                            flush = { container.progressSync.flush() },
                            lastPlayedSec = {
                                if (readPicks) picks.restore(container.progressSync.lastPlayedPicks(itemId))
                                container.progressSync.lastPlayedSec(itemId)
                            },
                            serverSec = {
                                runCatching {
                                    val answer = container.chinoApi.getProgress(itemId)
                                    if (readPicks) picks.restore(answer.tracks)
                                    resumeSecOf(answer)
                                }.getOrNull()
                            },
                        )
                        place.takeIf { wantsPlace }
                    }
                }
                val infoAsk = async {
                    if (playerMode.playInfo) {
                        runCatching { container.chinoApi.playInfo(itemId, caps = caps.ifEmpty { null }) }.getOrNull()
                    } else {
                        extra?.info
                    }
                }
                // The title's own detail; an extra's was its load's.
                val itemAsk = async { if (extra == null) runCatching { container.chinoApi.getItem(itemId) }.getOrNull() else null }
                val segsAsk = async {
                    if (playerMode.segments) {
                        runCatching { container.chinoApi.itemSegments(itemId).segments }.getOrDefault(emptyList())
                    } else {
                        emptyList()
                    }
                }
                // A title's sidecars. An extra has none: its subtitles are the
                // ones its master lists, which Media3 plays as it plays a
                // title's renditions.
                val subsAsk = async {
                    if (playerMode.sidecarSubtitles) runCatching { container.chinoApi.itemSubtitles(itemId).subtitles }.getOrNull() else null
                }
                // The server's subtitle languages, asked once a session.
                val languagesAsk = async { container.subtitleLanguages.get() }
                val saved = savedAsk.await()
                val info = infoAsk.await()
                val item = itemAsk.await()
                val segs = segsAsk.await()
                // Signed below, with the session's token.
                val subs = subsAsk.await().orEmpty()
                // Sibling episode resolution (TV pattern, ported). Series id
                // lives on Item.parentId for episodes; for movies parentId is
                // null and the prev/next chevrons stay disabled.
                val seriesId = item?.parentId?.takeIf { playerMode.episodes }
                // Series title for the episode player heading. The episode Item
                // doesn't carry the series name, so fetch the parent series item
                // by id. Best-effort — a failed/absent fetch degrades the title
                // to "S01E02 · {episodeTitle}".
                // The series' title and its episodes, at once.
                val seriesTitleAsk = async {
                    seriesId?.let { sid ->
                        runCatching { container.chinoApi.getItem(sid).title }.getOrNull()
                    }
                }
                val flatEpisodes = seriesId?.let { sid ->
                    runCatching {
                        container.chinoApi.seriesEpisodes(sid).seasons
                            .flatMap { it.episodes }
                    }.getOrDefault(emptyList())
                } ?: emptyList()
                val seriesTitle = seriesTitleAsk.await()
                val idx = flatEpisodes.indexOfFirst { it.id == itemId }
                val prevId = if (idx > 0) flatEpisodes[idx - 1].id else null
                val nextId = if (idx in 0 until flatEpisodes.size - 1) flatEpisodes[idx + 1].id else null
                // Default rung follows the server's recommendation (mirrors TV's
                // `quality ?: info?.defaultQuality ?: "high"`); the quality
                // picker overrides it at runtime via a player rebuild. Without
                // play info - it failed or timed out - Auto, the master's pick
                // (startQuality), not the top rung.
                val streamQuality = startQuality(info)
                // Trickplay scrub-preview cues — only packaged items have the
                // sprite tree (the analyzer emits it alongside the CMAF). For
                // transcode/passthrough/remux we skip the fetch so we don't log
                // a 404 every play; an empty list degrades to time-only
                // scrubbing. Mirrors chino-web's `info.mode !== 'packaged'`
                // gate before fetching thumbnails.vtt. Asked for once the
                // player is up, below.
                val wantsTrickplay = playerMode.trickplay && info?.mode?.equals("packaged", ignoreCase = true) == true
                // Where playback starts and whether this session may write its
                // position: the shared resume rule, as the iOS player reads it.
                // A barely started or finished title starts at the head; an
                // extra always does, and writes nothing.
                val resume = ResumeInput(
                    savedSec = saved,
                    durationSec = (info?.durationMs ?: item?.durationMs ?: 0L) / 1000.0,
                    startOver = fromStart || !playerMode.progress,
                    handoffSec = if (handoff) resumeSec else -1,
                )
                val startMs = resumeStartSec(resume) * 1000L
                // Waits for the session: at the limit of streams until one is
                // stopped. Where it says the title may not play, the screen
                // says why.
                when (opening?.settled()) {
                    is SessionState.Stopped, SessionState.Missing, SessionState.Closed, SessionState.Moved -> return@LaunchedEffect
                    else -> Unit
                }
                // The session's links - its master, sidecars, scrub previews -
                // are built once, with a token that outlives what is left to
                // play and half an hour (forSession): one with less life left
                // is replaced first, so a film started late in a token's 6 h
                // does not lose its segments halfway. An extra's came with it.
                // The session's pass is written over it as each link is asked
                // for (sessionSources); where the session has none, this
                // token is, so no link goes out with a pass that is gone.
                val token = linksToken(extra?.streamToken, opening?.pass()) {
                    container.streamTokenManager.forSession(item?.durationMs ?: info?.durationMs, startMs)
                }
                val sidecarSubs = subs
                    // Sidecar URLs from chino-api are `/api/v1/play/subs/{id}.vtt`.
                    // chino-api's StreamMiddleware (auth/oidc.go L78-87)
                    // accepts `?stream=<signed-token>` minted by
                    // /me/stream-token — same shape as master.m3u8. The
                    // sibling `?token=` param is reserved for raw OIDC
                    // bearers; passing a stream token there 401s with
                    // "oidc: failed to unmarshal claims". Strip `/api`
                    // so we don't double-prefix (apiBaseUrl already
                    // ends in `/api/`).
                    .map { s ->
                        val absUrl = if (s.url.startsWith("http")) {
                            s.url
                        } else {
                            base + s.url.removePrefix("/api")
                        }
                        val sep = if ('?' in absUrl) '&' else '?'
                        s.copy(url = "$absUrl${sep}stream=$token")
                    } +
                    // An unpackaged title's own tracks, from its file: the
                    // stream lists none of them (SubtitleChoices.kt).
                    if (playerMode.sidecarSubtitles && info != null && !info.mode.equals("packaged", ignoreCase = true)) {
                        embeddedSidecars(itemId, info.subtitleTracks, base, token)
                    } else {
                        emptyList()
                    }
                // The Settings languages as playback starts, and the audio
                // /play/info says plays first with them (chino-web's pick):
                // what the default subtitle rule reads, as on iOS.
                val serverLanguages = languagesAsk.await()
                val settings = container.playSettings(playChoice)
                val firstAudio = playChoice.firstAudio(info?.audioTracks.orEmpty())
                val loaded = PlayState(
                    itemId = itemId,
                    base = base,
                    streamToken = token,
                    caps = caps,
                    currentQuality = streamQuality,
                    qualities = info?.qualities ?: emptyList(),
                    resumeMs = startMs,
                    writable = playerMode.progress && mayWriteProgress(resume),
                    audioPref = settings.preferredAudioLang,
                    choice = playChoice,
                    subtitlePref = settings.preferredSubLang,
                    firstAudioLang = firstAudio?.language,
                    title = extra?.heading ?: composePlayerTitle(item, seriesTitle),
                    info = info,
                    segments = segs,
                    prevEpisodeId = prevId,
                    nextEpisodeId = nextId,
                    sidecarSubtitles = sidecarSubs,
                    trickplayCues = emptyList(),
                    playerMode = playerMode,
                    extraId = extraId,
                    extra = extra?.let { it.copy(masterUrl = resignedUrl(it.masterUrl, it.streamToken, token), streamToken = token) },
                    item = extra?.item ?: item,
                    seriesTitle = seriesTitle,
                    serverSubtitleLanguages = serverLanguages,
                )
                ready = opened(loaded)
                // Opened while casting - Play on a title's page, an episode,
                // Continue Watching: the title plays on the TV, from where it
                // would have started here - or on, where the TV plays it for
                // this phone already, unless it was Play from start - and
                // this player closes once it does. Before the player is
                // built, so it never starts here.
                if (castTakes()) {
                    play.end()
                    castStart = castAtOpening(startMs, settings, firstAudio, fromStart, picks.held, info?.audioTracks.orEmpty(), sidecarSubs)
                }
                // The scrub previews once the player is up, not before it: a
                // title's thumbnails.vtt can take chino-stream many seconds
                // (21 s for Big Buck Bunny's, past the client's 10 s read
                // timeout), and the player was not even built until it had
                // answered. Until they land the scrubber shows the time alone.
                if (wantsTrickplay) {
                    val cues = runCatching { parseTrickplayVtt(container.chinoApi.trickplayVtt(itemId, opening?.pass() ?: token)) }
                        // Refused as its session's end: the session is asked.
                        .onFailure { if ((it as? cloud.nalet.chino.mobile.data.api.ApiStatusException)?.status == 410) opening?.checkSoon() }
                        .getOrDefault(emptyList())
                    if (cues.isNotEmpty()) ready = ready?.copy(trickplayCues = cues)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                // A title on the phone, a device connected to cast to, and
                // the server doesn't answer - its token, its details - or a
                // proxy in front of it says it is down (502-504): it plays
                // here, from its download, and says why.
                val here = if (extraId == null && castTakes() && cloud.nalet.chino.mobile.cast.serverDidNotAnswer(e)) {
                    cloud.nalet.chino.mobile.downloads.downloadedSession(appContext, container, itemId, fromStart, resumeSec, castFailed = true, readPicks = readPicks)
                        as? cloud.nalet.chino.mobile.downloads.LocalPlay.Ready
                } else {
                    null
                }
                if (here != null) {
                    picks.restore(here.session.picks)
                    container.serverReach.report(answered = false)
                    ready = downloadedPlayState(here.session, itemId, container.config.apiBaseUrl.trimEnd('/'), CodecCaps.queryParam(appContext), playChoice, container.playSettings(playChoice), container.subtitleLanguages.current)
                    container.toasts.tryEmit(Toast(playingHereToast(device), ToastKind.Information))
                } else {
                    // The reason in words; the status under details.
                    stop = PlaybackStop(e.playbackFailure(), e.playbackDetails())
                }
            }
        }

        // Playing from the phone, and the server takes the title off it now
        // (a check elsewhere, a refusal of its progress): playback stops, and
        // the player says why.
        LaunchedEffect(itemId) {
            container.downloadsTaken.collect { taken ->
                if (itemId in taken && ready?.local != null) {
                    ready = null
                    downloadNote = cloud.nalet.chino.mobile.data.downloads.deletedOneSentence(device)
                }
            }
        }
        // What another device of the account asks of this player (14.C15),
        // and who asked for what it shows: the next title's player takes the
        // latter over from the one that was asked for it.
        val fromDevice = remember { mutableStateOf(container.askedPlayers.carriedFrom(itemId, openedFor)) }
        val surface = remember { AskedSurface() }
        var reporting by remember { mutableStateOf(false) }
        val asked = remember {
            object : AskedPlayer {
                override val account = openedFor

                override fun covered() = reporting || nav.lastItem !== this@PlayerScreen

                // One started for another device has a session, and is steered.
                override fun download() = downloadNote != null || (ready?.local != null && play.session.value == null)

                override fun controls(): AskedControls? {
                    val held = play.session.value?.state?.value
                    val plays = ready != null && stop == null && notAvailable == null && castStart == null &&
                        castStopped == null && held !is SessionState.Busy && held !is SessionState.Stopped &&
                        held != SessionState.Missing
                    return surface.controls.takeIf { plays }
                }

                // An ask is no way around the limit of streams, a stopped
                // stream or a title that is gone.
                override fun whyNone(): String {
                    val held = play.session.value?.state?.value
                    return when {
                        held is SessionState.Busy -> "too_many_streams"
                        held is SessionState.Stopped || castStopped != null -> "session_ended"
                        held == SessionState.Missing || notAvailable != null ||
                            stop?.failure == PlaybackFailure.NotYetAvailable -> "title_not_found"
                        else -> "not_now"
                    }
                }

                override fun stop(): Int? {
                    val at = surface.controls?.positionMs()
                    // Silent and ended now: in the background the screen only
                    // goes once the app is in front again.
                    surface.halt()
                    play.end()
                    closeByItself()
                    return at?.let { (it / 1000L).toInt() }
                }

                override fun stands(): Stands? = controls()?.takeIf { surface.placeKnown() }?.let {
                    Stands(itemId, extraId, it.positionMs(), paused = it.state() == "paused")
                }

                override suspend fun save(stands: Stands) {
                    withTimeoutOrNull(SAVE_WAIT_MS) { surface.save(stands.positionMs)?.join() }
                }

                override suspend fun giveUp(stands: Stands) {
                    surface.giveUp()
                    save(stands)
                    play.letGo()
                }

                override fun leave() = closeByItself()
            }
        }
        val startedPlayer = remember {
            OrderedPlayer(
                session = { play.session.value },
                stuck = {
                    when {
                        notAvailable != null || stop?.failure == PlaybackFailure.NotYetAvailable -> "title_not_found"
                        stop != null || downloadNote != null -> "cannot_play"
                        else -> null
                    }
                },
                up = { surface.controls.takeIf { ready != null } },
                ready = { surface.loaded() },
                tracks = { ready?.info?.audioTracks.orEmpty() },
                moreTracks = {
                    runCatching { container.chinoApi.playInfo(itemId, caps = remoteCaps(CodecCaps.queryParam(appContext))).audioTracks }
                        .getOrDefault(emptyList())
                },
                keep = { atMs -> withTimeoutOrNull(SAVE_WAIT_MS) { surface.save(atMs)?.join() } },
            )
        }
        val pending = orderPending(order, startedPlayer) { play.session.value }
        // Done, it is a title's player as any: the system may restore it.
        LaunchedEffect(pending) { if (!pending) ordered = false }
        LeaveWhenMoved(session) {
            surface.giveUp()
            play.letGo()
            closeByItself()
        }
        // The title moves to another device from here. A download has no
        // session to take over: one is opened at the press, and ends again
        // where nothing came of it.
        val left = remember { booleanArrayOf(false) }
        DisposableEffect(left) { onDispose { left[0] = true } }
        val forMove = remember { arrayOfNulls<PlaySession>(1) }
        val devices = playerDevices(
            itemId = itemId,
            extraId = extraId,
            title = { surface.leaving() },
            session = session@{
                val now = play.session.value
                if (now != null || ready?.local == null) return@session (now?.state?.value as? SessionState.Open)?.id
                val opened = container.playSessions.play(itemId, extraId, takesOver = true)
                val state = withTimeoutOrNull(PLAY_OPEN_LIMIT_MS) { opened.settled() } as? SessionState.Open
                if (state == null || left[0] || play.session.value != null) {
                    opened.close()
                    return@session null
                }
                forMove[0] = opened
                play.of(itemId, extraId) { opened }
                state.id
            },
            movedNot = {
                forMove[0]?.let { if (play.session.value === it) play.end() }
                forMove[0] = null
            },
            moved = {
                surface.giveUp()
                play.letGo()
                closeByItself()
            },
            quiet = { order != null && order.over?.done != true },
        )
        DisposableEffect(asked) {
            val leave = container.askedPlayers.register(asked)
            onDispose { leave() }
        }
        val missing = notAvailable
        val note = downloadNote
        val casting = castStart
        // A screen that says why nothing plays: the session says paused, and
        // runs out by itself where the viewer leaves it standing.
        val standing = stop != null || missing != null || note != null
        LaunchedEffect(standing, session) { if (standing) session?.rest() }
        // Under a start nothing of the player is read out, or shown.
        Box(modifier = Modifier.fillMaxSize().then(if (pending) Modifier.clearAndSetSemantics {} else Modifier)) { when {
            // Stopped by an admin, or from another device: said, and nothing
            // starts it again.
            sessionState is SessionState.Stopped -> StreamStoppedScreen(stopped = sessionState, onBack = close)
            castStopped != null -> StreamStoppedScreen(stopped = castStopped!!, onBack = close)
            sessionState == SessionState.Missing -> TitleGoneScreen(onBack = close)
            note != null -> DownloadNotPlaying(message = note, onBack = close)
            missing != null -> ExtraNotAvailable(title = missing.title, link = missing.link, onBack = close)
            // The server refuses the account's sign-in: no empty state, the
            // sign-in - as a title's page does.
            stop?.failure?.goesToSignIn == true -> LaunchedEffect(Unit) {
                nav.replaceAll(cloud.nalet.chino.mobile.ui.auth.AuthScreen())
            }
            stop != null -> ErrorState(
                stop = stop!!,
                itemId = itemId,
                extraId = extraId,
                onReporting = { reporting = it },
                onBack = close,
                onTryAgain = {
                    fromDevice.value = null
                    stop?.atMs?.takeIf { it >= 0 }?.let { retryAtSec = (it / 1000L).toInt() }
                    ready = null
                    stop = null
                    attempt += 1
                },
            )
            ready == null -> LoadingState()
            // The title starts on the TV. Once it plays there, this player
            // closes; if it can't, or casting stops first, it stands here
            // again where it was.
            casting != null -> CastStarting(
                state = ready!!,
                handoff = casting,
                beforeLoad = play::awaitEnded,
                onBack = close,
                onHome = { nav.replaceAll(MainShellScreen()) },
                onPlaying = closeByItself,
                onStopped = {
                    ChinoCast.dismissFailure()
                    castStopped = it
                    castStart = null
                },
                // Back here, paused where it was: it never plays by itself.
                // A title on the phone whose cast failed before the TV was
                // asked plays from its download - and, where the server
                // didn't answer, says why in the toast alone: the TV was
                // never asked, so no warning of the TV's beside it.
                onHereAgain = { again, fromThePhone, unreachable ->
                    val streamed = ready
                    val serverDown = fromThePhone && unreachable
                    if (serverDown) container.serverReach.report(answered = false)
                    if (fromThePhone && streamed != null && streamed.local == null) {
                        scope.launch {
                            val here = cloud.nalet.chino.mobile.downloads.downloadedSession(
                                appContext, container, itemId, fromStart = false, resumeSec = (again.startMs / 1000L).toInt(), castFailed = true,
                                readPicks = readPicks,
                            ) as? cloud.nalet.chino.mobile.downloads.LocalPlay.Ready
                            picks.restore(here?.session?.picks)
                            ready = if (here != null) {
                                if (serverDown) {
                                    ChinoCast.dismissFailure()
                                    container.toasts.tryEmit(Toast(playingHereToast(device), ToastKind.Information))
                                }
                                downloadedPlayState(here.session, itemId, streamed.base, streamed.caps, playChoice, container.playSettings(playChoice), streamed.serverSubtitleLanguages)
                                    .copy(resumeMs = again.startMs, autoPlay = again.autoplay)
                            } else {
                                // The phone's session again, before it plays.
                                play.of(itemId, extraId).settled()
                                streamed.copy(resumeMs = again.startMs, autoPlay = again.autoplay)
                            }
                            castStart = null
                        }
                    } else {
                        // Handed off from its download as it played: it plays
                        // on here, and says why.
                        if (serverDown && streamed?.local != null) {
                            ChinoCast.dismissFailure()
                            container.toasts.tryEmit(Toast(playingHereToast(device), ToastKind.Information))
                        }
                        scope.launch {
                            if (streamed != null && streamed.local == null) play.of(itemId, extraId).settled()
                            ready = streamed?.copy(resumeMs = again.startMs, autoPlay = again.autoplay)
                            castStart = null
                        }
                    }
                },
            )
            else -> PlaybackSurface(
                state = ready!!,
                picks = picks,
                held = { opening?.held == true },
                session = session,
                itemId = itemId,
                openedFor = openedFor,
                stand = stand,
                asked = surface,
                devices = devices,
                fromDevice = fromDevice,
                // In the background the screen doesn't change: no other title
                // can be opened there.
                canSwitch = { !away },
                onPlays = { container.askedPlayers.says(asked, it) },
                onBack = close,
                // Home: reset the stack to the signed-in shell root. Same idiom
                // the auth/profile flows use (replaceAll(MainShellScreen())),
                // so it lands on Home regardless of how deep the stack is.
                onHome = { nav.replaceAll(MainShellScreen()) },
                onSwitchItem = { newId ->
                    // Replace this player screen with the new one so back
                    // doesn't pile up sibling episodes in the stack. A title
                    // started from the player keeps the way it stands.
                    nav.replace(
                        PlayerScreen(itemId = newId, fromStart = true).also {
                            it.startedFrom = stand.passOn()
                            // One visit, one session: the episode is named in it.
                            it.handedSession = play.handOn()
                            it.followsSettings = true
                            if (playsHere) it.opening = PlayerOpening(playsHere = true)
                        },
                    )
                },
                onPlaybackError = { stop = it },
                // The stream token signed anew: the session's links with it,
                // for every rebuild from here on.
                onSignedAnew = { fresh -> ready = ready?.signedWith(fresh) },
                onExtraMissing = {
                    val extra = ready?.extra
                    notAvailable = ExtraPlayback.NotAvailable(title = extra?.item?.title, link = extra?.link)
                },
                onEnded = closeByItself,
                onCastStart = {
                    // The TV plays it from here on: the phone's stream is over.
                    play.end()
                    castStart = it
                },
            )
        } }
        if (pending && order != null) {
            StartingHere(order)
            return
        }
        // As many streams play as the account may: over whatever is on the
        // screen, the loading or the player paused.
        val held = session
        if (sessionState is SessionState.Busy && held != null) {
            PlayingElsewhereDialog(busy = sessionState, stop = held::stopOther, onCancel = close)
        }
    }
}

private data class PlayState(
    /** Item under playback — needed to rebuild the master URL on a quality
     *  switch and to fire the next-episode pre-warm. */
    val itemId: String,
    /** Trailing-slash-trimmed API base (…/api). Master + sprite URLs hang off it. */
    val base: String,
    /** `?stream=` HMAC token — stable across OIDC renews; reused for the
     *  master URL, sidecar subs, trickplay VTT, and sprite JPGs. */
    val streamToken: String,
    /** Decoder caps query value (may be empty). */
    val caps: String,
    /** Currently-selected rung name ("high" / "medium" / "low"). Switching
     *  rebuilds the player at the new ?q= URL while preserving position. */
    val currentQuality: String,
    /** Quality ladder the server can serve (drives the picker menu). */
    val qualities: List<QualityRung>,
    /** Where playback starts ([resumeStartSec]), 0 = the head. */
    val resumeMs: Long,
    /** Whether this session may write its position ([mayWriteProgress]). */
    val writable: Boolean,
    /** Settings' audio language ("orig" = the title's own) as playback started. */
    val audioPref: String,
    /** What was chosen as the title was opened: the player is asked for its
     *  audio ([preferAudioOf]). */
    val choice: PlayChoice,
    /** Settings' subtitle language, or "off". */
    val subtitlePref: String,
    /** The language of the audio that plays first ([preferredAudioTrack]);
     *  null when /play/info lists none. */
    val firstAudioLang: String?,
    val title: String,
    val info: PlayInfo?,
    val segments: List<Segment>,
    val prevEpisodeId: String?,
    val nextEpisodeId: String?,
    /** Sidecar subtitles fetched from /v1/items/{id}/subtitles. These are
     *  attached to the MediaItem via setSubtitleConfigurations() so
     *  ExoPlayer side-loads them as TEXT tracks — they appear in the
     *  captions menu alongside any embedded text tracks from the HLS
     *  manifest, and the existing applySubtitleSelection logic handles
     *  switching between them. */
    val sidecarSubtitles: List<SidecarSubtitle>,
    /** Scrub-preview thumbnail cues parsed from the trickplay VTT. Empty
     *  for non-packaged items (or when the fetch failed) — the scrubber
     *  then shows time/segment text only. */
    val trickplayCues: List<TrickplayCue>,
    /** The title's download, when it plays from the phone; null when it
     *  streams. */
    val local: cloud.nalet.chino.mobile.downloads.DownloadedSession? = null,
    /** What it plays, a title or one of its extras: what it reads and
     *  writes ([PlayerMode]). */
    val playerMode: PlayerMode,
    /** The extra it plays in extra mode; null for a title. */
    val extraId: String?,
    /** The extra's master and what was read off it; null for a title. */
    val extra: ExtraPlayback.Ready?,
    /** The title's detail (an extra's title's), and its series' title: what
     *  the TV and the Cast controls show of it. */
    val item: Item? = null,
    val seriesTitle: String? = null,
    /** Whether playback starts playing, or waits paused at [resumeMs] - the
     *  title back here after the TV couldn't play it. */
    val autoPlay: Boolean = true,
    /** The subtitle languages the server is set up for: the subtitles
     *  menu's top level after the viewer's own ([subtitleMenu]). */
    val serverSubtitleLanguages: List<String> = emptyList(),
) {
    /** The master at [quality]: a title's ([buildMasterUrl]), else the
     *  extra's — `q` for a rung the viewer picked ([withQuality]). */
    fun masterUrl(quality: String): String =
        // A download's: the one on the phone, whatever the quality.
        local?.masterUri ?: extra?.let { withQuality(it.masterUrl, quality) } ?: buildMasterUrl(base, itemId, streamToken, quality, caps)

    /** The session's links signed with [fresh] in place of its token: the
     *  master, an extra's master, the sidecars, the scrub previews. */
    fun signedWith(fresh: String): PlayState = copy(
        streamToken = fresh,
        sidecarSubtitles = sidecarSubtitles.map { it.copy(url = resignedUrl(it.url, streamToken, fresh)) },
        extra = extra?.let { e -> e.copy(masterUrl = resignedUrl(e.masterUrl, e.streamToken, fresh), streamToken = fresh) },
    )
}

/** The play state of a title played from its download
 *  ([cloud.nalet.chino.mobile.downloads.downloadedSession]): what was kept of
 *  it - its play info, segments, subtitles and heading - in its one
 *  rendition, so no quality menu, and no scrub previews. */
private fun downloadedPlayState(
    local: cloud.nalet.chino.mobile.downloads.DownloadedSession,
    itemId: String,
    base: String,
    caps: String,
    playChoice: PlayChoice,
    settings: cloud.nalet.chino.mobile.data.AppSettings,
    serverLanguages: List<String>,
): PlayState = PlayState(
    itemId = itemId,
    base = base,
    streamToken = "",
    caps = caps,
    currentQuality = AUTO_QUALITY,
    qualities = emptyList(),
    resumeMs = local.startMs,
    writable = local.writable,
    audioPref = settings.preferredAudioLang,
    subtitlePref = settings.preferredSubLang,
    firstAudioLang = playChoice.firstAudio(local.title.info?.audioTracks.orEmpty())?.language
        ?: local.title.audioLanguages.firstOrNull(),
    // Read after it: the track just found says which language that is.
    choice = playChoice,
    title = local.heading,
    info = local.title.info,
    segments = local.title.segments,
    prevEpisodeId = local.prevEpisodeId,
    nextEpisodeId = local.nextEpisodeId,
    sidecarSubtitles = local.sidecars,
    trickplayCues = emptyList(),
    playerMode = PlayerMode.Title,
    extraId = null,
    extra = null,
    // What it is called, its series and artwork: what the TV shows of it,
    // should casting start while it plays here.
    item = local.title.item,
    seriesTitle = local.title.seriesTitle,
    local = local,
    serverSubtitleLanguages = serverLanguages,
)

internal enum class OpenPopover { NONE, SPEED, AUDIO, CAPTIONS, INFO, VOLUME, QUALITY }

internal data class SubtitleTrack(
    val id: String,
    /** What the menu shows ([withMenuLabels]). */
    val label: String,
    val language: String?,
    /** Its language as a BCP 47 tag, with the script or region its own
     *  title gives ([subtitleLanguage]): what the menu lists it by. */
    val tag: String = "",
    /** The track's own label: the sidecar's, or the rendition's NAME. */
    val title: String?,
    /** Names the track across rebuilt players (a quality switch): its
     *  format's id — a sidecar's `<source>:sidecar:<id>` — else its language
     *  and label. */
    val key: String,
    /** A forced track (FORCED=YES, a sidecar that says so, or a label that
     *  does): the default rule takes a full one before it, and where that
     *  rule takes none the one in the audio's language comes on. */
    val forced: Boolean,
    /** Drawn as pictures (PGS, VobSub, DVB): a text one comes first. */
    val image: Boolean,
    /** For the deaf and hard of hearing: its label says so, or the master's
     *  CHARACTERISTICS do (public.accessibility.describes-music-and-sound). */
    val sdh: Boolean,
    val selected: Boolean,
    val group: Tracks.Group,
    val trackIndex: Int,
)

/** Format id prefix of the side-loaded sidecars, so a track tells which it is. */
internal const val SIDECAR_ID_PREFIX = "sidecar:"

/** Whether a text track's [SubtitleTrack.key] is a side-loaded sidecar's:
 *  Media3 merges the master and the sidecars into one source and puts each
 *  one's place before its tracks' ids — "1:sidecar:<id>". */
internal fun isSidecarKey(key: String): Boolean =
    key.startsWith(SIDECAR_ID_PREFIX) || key.substringAfter(':', "").startsWith(SIDECAR_ID_PREFIX)

/** [SubtitleTrack.key] of "no subtitles". */
private const val SUBTITLES_OFF = ""

/** The subtitle formats Media3 draws as pictures, as themselves or as cues
 *  parsed from them. */
private val IMAGE_SUBTITLE_MIMES = setOf(MimeTypes.APPLICATION_PGS, MimeTypes.APPLICATION_VOBSUB, MimeTypes.APPLICATION_DVBSUBS)

/** The player's text tracks as the menu and the subtitle rule read them:
 *  forced where the track's flag or its label says so ([saysForced]), a
 *  picture one (PGS) as such. */
internal fun collectSubtitleTracks(tracks: Tracks): List<SubtitleTrack> =
    tracks.groups
        .filter { it.type == C.TRACK_TYPE_TEXT }
        .flatMap { g ->
            (0 until g.length).map { i ->
                val fmt = g.getTrackFormat(i)
                SubtitleTrack(
                    id = "${g.mediaTrackGroup.id}#$i",
                    label = fmt.label ?: fmt.language ?: "Track ${i + 1}",
                    language = fmt.language,
                    title = fmt.label,
                    key = fmt.id ?: "${fmt.language.orEmpty()}:${fmt.label.orEmpty()}",
                    forced = (fmt.selectionFlags and C.SELECTION_FLAG_FORCED) != 0 || saysForced(fmt.label),
                    image = fmt.sampleMimeType in IMAGE_SUBTITLE_MIMES ||
                        (fmt.sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES && fmt.codecs in IMAGE_SUBTITLE_MIMES),
                    sdh = isSdhSubtitle(fmt.label) || (fmt.roleFlags and C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND) != 0,
                    selected = g.isTrackSelected(i),
                    group = g,
                    trackIndex = i,
                )
            }
        }

/** The captions menu's labels ([subtitleLabel]): each track by its language
 *  ("German", "No dialogue" for zxx), with what its own label says beyond
 *  that ("English · Commentary"), then its kind ("English · for deaf and hard
 *  of hearing"); a track in no language by its own label, else "Unknown".
 *  Never numbered: the menu shows two that read the same once. */
internal fun withMenuLabels(tracks: List<SubtitleTrack>): List<SubtitleTrack> =
    tracks.map { t ->
        t.copy(
            label = subtitleLabel(SubtitleLabelInput(t.language, t.title, t.sdh)),
            tag = subtitleLanguage(t.language, t.title),
        )
    }

/** The subtitles menu of [tracks] ([subtitleMenu]): what the menu lists and
 *  what the subtitle rule picks among, in its order. Where the server names
 *  no subtitle languages, the person's own are on top: the subtitle
 *  setting's, the audio setting's ([audioPref]) unless Original, the
 *  device's. */
internal fun subtitleMenuOf(tracks: List<SubtitleTrack>, subtitlePref: String, audioPref: String, serverLanguages: List<String>): SubtitleMenu<SubtitleTrack> =
    subtitleMenu(
        tracks = tracks,
        tag = { it.tag },
        forced = { it.forced },
        sdh = { it.sdh },
        label = { it.label },
        preferred = subtitlePref,
        serverLanguages = serverLanguages,
        audio = audioPref,
        device = cloud.nalet.chino.mobile.preferredLanguageTags().firstOrNull(),
        on = { it.selected },
        // An original's own track, side-loaded as "emb-<index>".
        own = { it.key.contains(SIDECAR_ID_PREFIX + EMBEDDED_SUBTITLE_PREFIX) },
        ai = { isAiSubtitle(it.title) },
        picture = { it.image },
        // An untagged track shown for its twin is listed, and comes on, in
        // the twin's language.
        retag = { kept, twin -> kept.copy(tag = twin.tag, language = twin.language) },
    )

/** The key of the track that shows for audio in [audioLang], or
 *  [SUBTITLES_OFF]: the listed one [session] has, else that audio's
 *  foreign-language parts in [menu] (change 12.C4). */
internal fun subtitleKeyOn(
    session: SubtitleSession,
    tracks: List<SubtitleTrack>,
    menu: SubtitleMenu<SubtitleTrack>,
    audioLang: String?,
): String = session.on(
    tracks = tracks,
    parts = menu.parts,
    id = { it.key },
    lang = { it.language },
    forced = { it.forced },
    text = { !it.image },
    audioLang = audioLang,
) ?: SUBTITLES_OFF

/** The language of the audio that plays: the selected track's, none where it
 *  is tagged with none; before the player says which, the one it starts with. */
internal fun playingAudioLanguage(tracks: List<AudioTrack>, first: String?): String? {
    val playing = tracks.firstOrNull { it.selected }
    return if (playing != null) playing.language else first
}

/** The subtitle on that the menu lists, by its name; null where none is - the
 *  foreign-language parts showing or not. */
internal fun listedSubtitleOn(tracks: List<SubtitleTrack>): String? = tracks.firstOrNull { it.selected && !it.forced }?.label

/** How long a title played from the phone waits for the server's subtitle
 *  languages before its menu goes without them. */
private const val DOWNLOAD_LANGUAGES_WAIT_MS = 1_500L

private suspend fun subtitleLanguagesForDownload(container: cloud.nalet.chino.mobile.data.AppContainer): List<String> {
    if (container.serverReach.state.value == cloud.nalet.chino.mobile.data.downloads.Reach.Unreachable) return container.subtitleLanguages.current
    return container.subtitleLanguages.answeredOrKnown(DOWNLOAD_LANGUAGES_WAIT_MS)
}

/** Why playback stopped for good, in the design system's cases: the answer's
 *  status where the server gave one; no answer for a connection that dropped
 *  or ran out of time; this device for what its decoders or its audio can't
 *  play; the server for a stream that can't be read. */
private fun playbackFailureOf(e: androidx.media3.common.PlaybackException): PlaybackFailure {
    (e.cause as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)?.let { return playbackFailureOf(it.responseCode) }
    return when (e.errorCode) {
        androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        androidx.media3.common.PlaybackException.ERROR_CODE_TIMEOUT,
        -> PlaybackFailure.NoAnswer
        androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> PlaybackFailure.ServerProblem
        in 3000..3999 -> PlaybackFailure.ServerProblem
        in 4000..6999 -> PlaybackFailure.NotOnThisDevice
        else -> PlaybackFailure.Stopped
    }
}

/** Why a failure made the player step down, as its notice says it: a load
 *  that ran out of time or a connection that dropped is a connection that
 *  can't keep up; anything else - an error answer, what came not playable -
 *  a quality that couldn't be streamed. */
private fun stepDownCause(e: androidx.media3.common.PlaybackException): StepDownCause = when (e.errorCode) {
    androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
    androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    androidx.media3.common.PlaybackException.ERROR_CODE_TIMEOUT,
    androidx.media3.common.PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW,
    -> StepDownCause.Slow
    else -> StepDownCause.NotStreamed
}

private fun applyAudioSelection(player: ExoPlayer, track: AudioTrack) {
    val params = player.trackSelectionParameters
    player.trackSelectionParameters = params.buildUpon()
        .setOverrideForType(TrackSelectionOverride(track.group.mediaTrackGroup, track.trackIndex))
        .build()
}

/** When `track` is null, subtitles are disabled. Otherwise the given
 *  track becomes the active text track. */
private fun applySubtitleSelection(player: ExoPlayer, track: SubtitleTrack?) {
    val params = player.trackSelectionParameters
    player.trackSelectionParameters = if (track == null) {
        params.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .build()
    } else {
        params.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(track.group.mediaTrackGroup, track.trackIndex))
            .build()
    }
}

@Composable
private fun LoadingState() {
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(color = Color(0xFF58A6FF))
    }
}

/** A download that does not play, and why - the server took it off the
 *  phone, or it waits for the server's check - with the way back. Not a
 *  failure to report: the app does what the library decided. */
@Composable
private fun DownloadNotPlaying(message: String, onBack: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier.padding(horizontal = 24.dp),
        ) {
            Text(text = message, color = Color.White, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Box(
                modifier = Modifier
                    .clip(androidx.compose.ui.graphics.RectangleShape)
                    .background(Color(0x1AFFFFFF))
                    .clickable(onClick = onBack)
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Text(text = "back", color = Color.White, style = cloud.nalet.chino.mobile.ui.theme.ChinoMono)
            }
        }
    }
}


/** Terminal playback failure — both the prepare-time catch and Media3's
 *  onPlayerError land here (the auto bug report has already fired by then).
 *  The design system's couldn't-load screen: what couldn't happen ("couldn't
 *  play this title"), why in words by cause ([PlaybackFailure.sentence]),
 *  "try again" where it can help - else "back" - and the engine's code or
 *  the answer's status under "details", never as the message. A quiet
 *  "back", and "Report a bug" where the server takes reports, pre-filled
 *  with the details. [extraId] is the extra that failed, in extra mode. */
@Composable
private fun ErrorState(
    stop: PlaybackStop,
    itemId: String,
    extraId: String?,
    /** Whether the bug report's dialog lies over the player. */
    onReporting: (Boolean) -> Unit,
    onBack: () -> Unit,
    onTryAgain: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val device = cloud.nalet.chino.mobile.ui.downloads.LocalDeviceKind.current
    val sentence = stop.failure.screenSentence(device)
    // Same choreography as Settings: capture the screenshot BEFORE the
    // dialog mounts (a dialog over the screen would only photograph
    // itself); non-null draft = dialog open. Plain holder class, not
    // data — ByteArray equality is identity anyway.
    var bugDraft by remember { mutableStateOf<PlayerBugDraft?>(null) }
    val reporting = bugDraft != null
    DisposableEffect(reporting) {
        onReporting(reporting)
        onDispose { onReporting(false) }
    }
    val retries = stop.failure.canTryAgain
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        cloud.nalet.chino.mobile.ui.components.CouldntLoad(
            title = stop.failure.heading,
            sentence = sentence,
            action = if (retries) "try again" else "back",
            onAction = if (retries) onTryAgain else onBack,
            details = stop.details,
            extra = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (retries) {
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clickable(onClick = onBack)
                                .semantics { role = androidx.compose.ui.semantics.Role.Button }
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(text = "back", color = Color.White, style = cloud.nalet.chino.mobile.ui.theme.ChinoMono)
                        }
                    }
                    // Where the server takes reports (features.feedback), as in Settings.
                    val features by LocalAppContainer.current.serverReach.features.collectAsState()
                    if (features?.feedback == true) Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clickable {
                                scope.launch {
                                    bugDraft = PlayerBugDraft(
                                        screenshot = runCatching {
                                            cloud.nalet.chino.mobile.feedback.captureScreenshot()
                                        }.getOrNull(),
                                    )
                                }
                            }
                            .semantics { role = androidx.compose.ui.semantics.Role.Button }
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(text = "Report a bug", color = Color.White, fontSize = 14.sp)
                    }
                }
            },
        )
        bugDraft?.let { draft ->
            BugReportDialog(
                screenshot = draft.screenshot,
                context = playerReportContext(itemId, extraId),
                // Same pre-fill template as web's player → BugReportDialog
                // hand-off (PlayerPage.tsx L3494).
                initialDescription = "Playback failed while watching this item." +
                    "\n\n--- technical details ---\n${sentence ?: stop.failure.heading}\n${stop.details}",
                onDismiss = { bugDraft = null },
            )
        }
    }
}

/** Holder for the pre-captured screenshot while the player's bug-report
 *  dialog is open. Plain class on purpose — a data class would lint on
 *  ByteArray equals/hashCode. */
private class PlayerBugDraft(val screenshot: ByteArray?)

/** What a player's bug report says it was playing: the title, and the
 *  extra in extra mode. */
private fun playerReportContext(itemId: String, extraId: String?): Map<String, String> = buildMap {
    put("screen", "player")
    put("itemId", itemId)
    extraId?.let { put("extraId", it) }
}

/** What shows behind the player's picture, where its window has no content
 *  of its own - the strip beside the display cutout, held sideways. */
internal const val PLAYER_WINDOW_BACKGROUND: Int = android.graphics.Color.BLACK

/**
 * While the player shows, its window's background is the player's black
 * ([PLAYER_WINDOW_BACKGROUND]): held sideways, the strip the content keeps
 * clear of beside the display cutout shows the window's background - it was
 * the app's navy beside the picture's black pillarbox. As it was once the
 * player closes. The fitted picture keeps to the safe area ([PictureFitter]:
 * only fill covers the cutout's band), and the chrome too.
 * No-ops if the host LocalContext isn't an Activity.
 */
@Composable
internal fun PlayerWindowEffect() {
    val ctx = LocalContext.current
    DisposableEffect(ctx) {
        val window = (ctx as? Activity)?.window ?: return@DisposableEffect onDispose {}
        val before = window.decorView.background
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(PLAYER_WINDOW_BACKGROUND))
        onDispose { window.setBackgroundDrawable(before) }
    }
}

/** Hides system bars while mounted; restores on dispose. No-ops if the
 *  host LocalContext isn't an Activity (e.g. Compose preview). */
@Composable
private fun ImmersiveFullscreenEffect(active: Boolean) {
    val view = LocalView.current
    val ctx = LocalContext.current
    DisposableEffect(active, view, ctx) {
        val activity = ctx as? Activity
        val controller = activity?.window?.let { WindowCompat.getInsetsController(it, view) }
        if (controller != null) {
            if (active) {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

/** What the playing surface gives its screen for another device's asks: its
 *  controls, and how it falls silent. */
private class AskedSurface {
    var controls: AskedControls? = null
    var halt: () -> Unit = {}

    /** Whether the title's own place was read, so that where it stands says
     *  something. */
    var placeKnown: () -> Boolean = { false }

    /** It can play, where it stands. */
    var loaded: () -> Boolean = { false }

    /** Saves a place of the title's; null where it has none. */
    var save: (positionMs: Long) -> Job? = { null }

    /** Pauses for good: another device plays it on, and saves its places. */
    var giveUp: () -> Unit = {}

    /** The title as it stands, for a move to another device. */
    var leaving: () -> LeavingTitle? = { null }
}

@Composable
private fun PlaybackSurface(
    state: PlayState,
    /** The picks this play holds, which each save carries (change 11.C56). */
    picks: HeldPicks,
    /** Whether it may not play yet: a start of another device loads it. */
    held: () -> Boolean,
    /** The play session it streams in: it signs each link as it is asked
     *  for, and hears what plays. Null while the title has none. */
    session: PlaySession?,
    itemId: String,
    /** The account the player opened for: its positions and watched mark
     *  are written for it alone, none once another account is signed in;
     *  null, nobody was: none. */
    openedFor: String?,
    /** The way the player stands: a title opens sideways on a phone, and
     *  the phone's fullscreen button turns it. */
    stand: PlayerStandHold,
    /** Where its controls are put for another device's asks. */
    asked: AskedSurface,
    /** The person's other devices, where the title can go to one. */
    devices: PlayerDevices,
    /** Who asked for what it shows, for as long as the controls show. */
    fromDevice: MutableState<AskedBy?>,
    /** Whether another title can be opened now. */
    canSwitch: () -> Boolean,
    /** Whether it plays, as often as it looks. */
    onPlays: (Boolean) -> Unit,
    onBack: () -> Unit,
    onHome: () -> Unit,
    onSwitchItem: (String) -> Unit,
    onPlaybackError: (PlaybackStop) -> Unit,
    /** The session's stream token was minted anew - the server no longer
     *  took the one its links carried: the state signed with [fresh]. */
    onSignedAnew: (fresh: String) -> Unit,
    /** The extra's master answered 404 once playing (extra mode). */
    onExtraMissing: () -> Unit,
    /** Playback reached the end of what closes there ([PlayerMode.closesAtEnd]). */
    onEnded: () -> Unit,
    /** Casting started while this player played: the TV takes over from it. */
    onCastStart: (CastHandoff) -> Unit,
) {
    val context = LocalContext.current
    val container = LocalAppContainer.current
    // The player's events, for a title; an extra's telemetry is its one
    // trailer_play ([PlayerMode]).
    fun playbackEvent(kind: String, extra: Map<String, String>) {
        if (state.playerMode.playbackEvents) container.telemetry.event(kind, itemId = itemId, extra = extra)
    }
    // An extra's first playback, once per screen (a quality switch rebuilds
    // the player, not the screen).
    var trailerPlaySent by remember { mutableStateOf(false) }

    // Quality switching (mirrors TV's currentQuality + reloadKey). Changing
    // the rung rebuilds the master URL, which re-keys the ExoPlayer
    // `remember` below → teardown + fresh prepare at the new ?q=. The
    // player's resume seek reads `pendingResumeMs`, set just before the
    // switch so the new stream picks up exactly where the old one was
    // instead of jumping back to `state.resumeMs` (the original entry
    // position). reloadKey forces a rebuild even if the user toggles back
    // to the same rung-string after a fallback.
    var currentQuality by remember { mutableStateOf(state.currentQuality) }
    var reloadKey by remember { mutableStateOf(0) }
    // The position to resume at on the NEXT player build. -1 means "use
    // state.resumeMs" (first build / fresh mount). A quality switch stamps
    // the live position here right before bumping reloadKey.
    var pendingResumeMs by remember { mutableStateOf(-1L) }
    val activeMasterUrl = remember(currentQuality, reloadKey) { state.masterUrl(currentQuality) }
    // What this session has played, the only position it writes back — the
    // guard the iOS player saves through (PlaybackProgress.kt): never a
    // position before the resume seek has landed, never a seek target
    // playback has not reached, nothing when the saved position could not be
    // read. One per screen, so a quality switch keeps what was played.
    val guard = remember { ProgressGuard(state.writable) }
    // The screen's playback failures in turn: what each one gets
    // (PlaybackRecovery.kt) and how many in-place retries have gone by.
    val recoveries = remember { PlaybackRecoveries() }
    // When this session's links were last signed anew (the wall clock), and
    // the scope the new token is minted in.
    var signedAnewAtMs by remember { mutableStateOf<Long?>(null) }
    val signScope = rememberCoroutineScope()
    // Another device has the title now, and saves its places.
    val givenUp = remember { booleanArrayOf(false) }
    fun savePlace(p: ExoPlayer, pos: Int): Job? {
        val account = openedFor ?: return null
        val durMs = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: state.info?.durationMs ?: 0L
        // Sent at once, or kept on the phone and sent once the server can
        // be reached (ProgressSync); nothing once another account than the
        // one it opened for is signed in - the dispose after a sign-out too.
        val playedIn = (session?.state?.value as? SessionState.Open)?.id
        return container.progressSync.save(itemId, pos, durationSec = (durMs / 1000L).toInt(), openedFor = account, session = playedIn, tracks = picks.held)
    }

    fun saveProgress(p: ExoPlayer) {
        if (givenUp[0]) return
        guard.position()?.let { savePlace(p, it) }
    }

    // On the app's one connection pool (SharedConnections): the master goes
    // over a connection the API calls just used, not a new one.
    val streamClient = remember {
        cloud.nalet.chino.mobile.data.api.SharedConnections.client.newBuilder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            // 120s (was 45s): under read contention on the media's NFS share a single packaged
            // segment can stall well past 45s; the short timeout ABORTED the fetch
            // (SocketTimeoutException) so the buffer never filled and playback
            // rebuffered. Let the slow segment complete — same fix as chino-androidtv.
            .readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }
    // The player's .sup sidecars on disk, its own until it is released
    // (SupFiles.kt).
    val sidecarFiles = remember(activeMasterUrl) { SupSidecarCache.of(context).session() }
    // The session the loads ask: the screen's one now, whichever player was
    // built under it.
    val playing by rememberUpdatedState(session)
    // What signs them where that session has no pass.
    val accountToken by rememberUpdatedState(state.streamToken)
    // How often the player was loaded again since it last played, for a link
    // refused as its session's end (afterRefusal).
    var sessionReloads by remember { mutableStateOf(0) }
    val rebuilds = remember { RebuildSpacing(::currentTimeMillis) }
    val player = remember(activeMasterUrl) {
        // Each request signed with the session's pass as it goes out.
        val httpFactory = sessionSources(
            androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(streamClient)
                .setUserAgent("chino-mobile/0.2 (Android)"),
        ) { url -> playing?.link(url, accountToken) ?: url }
        // Sidecar subs from /v1/items/{id}/subtitles attached as
        // side-loaded text tracks (TV pattern). ExoPlayer merges them
        // with any embedded text tracks from the HLS manifest, so
        // onTracksChanged sees them all in C.TRACK_TYPE_TEXT and the
        // captions menu lists every option.
        val sideSubs = state.sidecarSubtitles.map { sub ->
            // Format drives MIME so Media3 picks the right decoder: a PGS
            // sidecar (.sup) goes to SupParser (SupSubtitles.kt), which reads
            // the file's display sets, text subs flow through the legacy
            // VTT/SubRip path. Mirrors chino-androidtv.
            val mime = when (sub.format?.lowercase()) {
                "pgs" -> MimeTypes.APPLICATION_PGS
                "vobsub" -> MimeTypes.APPLICATION_VOBSUB
                "dvb" -> MimeTypes.APPLICATION_DVBSUBS
                "srt", "subrip" -> MimeTypes.APPLICATION_SUBRIP
                else -> MimeTypes.TEXT_VTT
            }
            // A file's default flag counts for nothing (the default subtitle
            // rule decides, below). A forced sidecar says so, as a FORCED=YES
            // rendition does: the rule reads it, Media3 ignores it.
            MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(sub.url))
                .setId(SIDECAR_ID_PREFIX + sub.id)
                .setMimeType(mime)
                .setLanguage(sub.lang.takeIf { it.isNotBlank() })
                .setLabel(sub.label?.takeIf { it.isNotBlank() })
                .setSelectionFlags(if (sidecarForced(sub)) C.SELECTION_FLAG_FORCED else 0)
                .build()
        }
        // A download plays from the phone alone; a stream from the server.
        // What the master lists of subtitles is parsed as it loads, by the
        // parsers the sidecars are decoded with (SubtitleParsers). Which
        // load error is final: MediaLoadErrorPolicy.
        val sessionEnded: () -> Unit = { playing?.checkSoon() }
        val hlsFactory = titleSources(state.local?.mediaSources ?: httpFactory, sessionEnded)
            .setSubtitleParserFactory(SubtitleParsers())
        // The 5.1 companions next to their stereo twins, in one group:
        // Media3 is told each rendition's codec, /play/info's, so it starts
        // from the master alone instead of loading every rendition first
        // (KnownAudioCodecs).
        state.info?.audioTracks?.takeIf { tracks -> tracks.any { it.group != null } }?.let {
            hlsFactory.setPlaylistParserFactory(KnownAudioCodecs(it))
        }
        val hlsSource = hlsFactory
            .createMediaSource(
                MediaItem.Builder()
                    .setUri(activeMasterUrl)
                    .setMimeType(MimeTypes.APPLICATION_M3U8)
                    // A download's renditions, the ones on the phone.
                    .setStreamKeys(state.local?.streamKeys.orEmpty())
                    .build(),
            )
        // Side-load each VTT as its own SingleSampleMediaSource and merge.
        // Putting the SubtitleConfiguration directly on the HLS MediaItem
        // ended up classifying the side-loaded track as METADATA (not TEXT)
        // in Media3 1.5.1 — onTracksChanged showed groups [VIDEO, AUDIO,
        // OTHER(5)] with no TEXT group, so the captions menu stayed empty.
        // MergingMediaSource with explicit SingleSampleMediaSource sources
        // ensures each VTT shows up under TRACK_TYPE_TEXT with the
        // SubtitleConfiguration's MIME/lang/label intact.
        val mediaSource = if (sideSubs.isEmpty()) {
            hlsSource
        } else {
            // Media3 1.5+ moved subtitle parsing to extraction time and
            // disabled the legacy text renderer path by default. The
            // SingleSampleMediaSource.Factory API in 1.5.1 doesn't
            // expose a SubtitleParser.Factory setter, so we re-enable
            // legacy decoding on the renderers factory below (see the
            // `ExoPlayer.Builder` call) and feed the raw VTT sample
            // through the legacy decoder. Without that flag the player
            // crashes mid-prepare with
            //   "Legacy decoding is disabled, can't handle text/vtt
            //    samples (expected application/x-media3-cues)".
            val sideSources = sideSubs.map { cfg ->
                // A download's subtitles are files beside it. A .sup sidecar
                // reaches Media3 as the place of its file on disk, never as
                // its bytes (SupSidecarDataSource): a film's PGS dialogue is
                // tens of megabytes.
                val files = state.local?.sidecarSources ?: httpFactory
                val source = if (cfg.mimeType == MimeTypes.APPLICATION_PGS) SupSidecarDataSource.Factory(files, sidecarFiles) else files
                subtitleSources(source, sessionEnded).createMediaSource(cfg, C.TIME_UNSET)
            }
            androidx.media3.exoplayer.source.MergingMediaSource(
                hlsSource,
                *sideSources.toTypedArray(),
            )
        }
        // Decoder fallback, and a text renderer that decodes the side-loaded
        // subtitles itself (PlayerRenderersFactory).
        val renderersFactory = PlayerRenderersFactory(context)
        // On a quality switch `pendingResumeMs` holds the live position so
        // the rebuilt player resumes there; on first mount it's -1 and we
        // fall back to the entry resume position.
        val seekTarget = if (pendingResumeMs >= 0) pendingResumeMs else state.resumeMs
        guard.expectSeek(seekTarget / 1000.0)
        ExoPlayer.Builder(context, renderersFactory).build().also {
            // The preferred audio language (Settings; "orig" leaves the
            // title's own) — Media3 picks the closest matching track, as
            // chino-androidtv and chino-web's auto-pick do. Subtitles start
            // off; once the tracks are known the viewer's pick or the
            // subtitle rule turns one on (onTracksChanged). A track's
            // DEFAULT or FORCED flag never selects it by itself: Media3's own
            // selection takes a DEFAULT track, and a FORCED=YES one in the
            // audio's language whenever text is on — the rule decides when
            // a forced track comes on.
            it.trackSelectionParameters = it.trackSelectionParameters.buildUpon()
                .preferAudioOf(state.choice)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT or C.SELECTION_FLAG_FORCED)
                .build()
            it.setMediaSource(mediaSource)
            it.prepare()
            if (seekTarget > 0) it.seekTo(seekTarget)
            // A rebuilt player (a quality switch) plays on, as before; the
            // first one waits paused where the state says so.
            it.playWhenReady = !held() && (pendingResumeMs >= 0 || state.autoPlay)
        }
    }

    var positionMs by remember { mutableStateOf(state.resumeMs) }
    // Where the seek bar tells a screen reader it is: the position, held
    // while TalkBack's focus is on the bar and the title plays, set by a
    // seek (seekBarSpokenMs) - a focused bar reads no clock out over the film.
    var spokenPositionMs by remember { mutableStateOf(seekBarSpokenMs(0L, state.resumeMs, playing = false, focusOnBar = false)) }
    val screenReaderFocus by rememberScreenReaderFocus()
    var durationMs by remember { mutableStateOf(0L) }
    var isPlaying by remember { mutableStateOf(state.autoPlay) }
    var bufferedMs by remember { mutableStateOf(0L) }
    var muted by remember { mutableStateOf(false) }
    var volume by remember { mutableStateOf(1f) }
    var playbackSpeed by remember { mutableStateOf(1f) }
    // A large screen's fullscreen: the system bars hidden upright too.
    var fullscreen by remember { mutableStateOf(false) }
    // A double tap's seek is under way on a title that plays: the player
    // loads for a moment and says it is not playing. Until it plays again
    // the controls' clock still reads "playing", so the seek neither shows
    // the controls nor starts their time anew - a double tap leaves them as
    // they were.
    var skipSettling by remember { mutableStateOf(false) }

    // Re-apply the user's playback prefs to the freshly built player after a
    // quality switch. The player instance is rebuilt (remember(activeMasterUrl))
    // but mute/volume/speed are only applied by the imperative chrome handlers
    // on user action, so the new instance would otherwise start at defaults
    // while the chips still show the prior selection.
    LaunchedEffect(player) {
        player.volume = if (muted) 0f else volume
        player.playbackParameters = PlaybackParameters(playbackSpeed)
    }

    // A seek the viewer makes (±10 s, the scrubber, a skip pill): the guard
    // waits for playback to get there before it counts as played.
    fun seekTo(ms: Long) {
        guard.expectSeek(ms / 1000.0)
        player.seekTo(ms)
        spokenPositionMs = seekBarSpokenMs(spokenPositionMs, ms, playing = false, focusOnBar = false)
    }

    // Hoisted "user is interacting" flags. ANY of these → suppress auto-hide.
    var scrubbing by remember { mutableStateOf(false) }
    var volumeDragging by remember { mutableStateOf(false) }
    var openPopover by remember { mutableStateOf(OpenPopover.NONE) }

    // While scrubbing, this is the preview position (so the scrubber visual
    // doesn't fight the player's currentPosition while the user drags).
    var scrubPreviewMs by remember { mutableStateOf(0L) }

    // Track lists, refreshed from Player.Listener.onTracksChanged. The
    // selected flag flips when the user picks a track AND when the
    // server starts a new adaptation period — both paths feed the same
    // override-rebuilding logic in apply{Audio,Subtitle}Selection.
    var audioTracks by remember { mutableStateOf<List<AudioTrack>>(emptyList()) }
    var subtitleTracks by remember { mutableStateOf<List<SubtitleTrack>>(emptyList()) }
    var subtitlesEnabled by remember { mutableStateOf(false) }
    // The subtitle this screen shows, by [SubtitleTrack.key] ([SUBTITLES_OFF]
    // for none); null until the player has decided. Kept across a rebuilt
    // player, so a quality switch keeps what was on.
    var subtitleKey by remember { mutableStateOf<String?>(null) }
    // Who decides it: the player, for the audio playing, until the viewer
    // picks one (SubtitleSession) — one for the screen, as the key is.
    val subtitleSession = remember { SubtitleSession() }
    // The audio the viewer picked, by its rendition's NAME — "English 5.1" —
    // kept across a rebuilt player as the subtitle is: a new player starts
    // on Media3's own pick.
    var pickedAudio by remember { mutableStateOf<String?>(null) }
    DisposableEffect(player) {
        var audioSet = false
        var audioPreferred = false
        var subtitlesSet = false
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(p: Boolean) {
                isPlaying = p
                if (p) skipSettling = false
                if (p) sessionReloads = 0
                // An extra's one trailer_play: the extra, and that it played
                // from this server.
                if (p && state.playerMode.trailerPlay && !trailerPlaySent) {
                    trailerPlaySent = true
                    container.telemetry.event(
                        "trailer_play",
                        itemId = itemId,
                        extra = mapOf("extra_id" to state.extraId.orEmpty(), "local" to "true"),
                    )
                }
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                // The title ended or stopped: no double tap's seek settles.
                if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) skipSettling = false
                // An extra closes at its end; a title stays there (the
                // up-next countdown, the chrome).
                if (playbackState == Player.STATE_ENDED && state.playerMode.closesAtEnd) onEnded()
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // Paused: nothing settles into playing.
                if (!playWhenReady) skipSettling = false
                // A title that loads says nothing of playing: the button reads
                // what it is meant to do.
                if (player.playbackState == Player.STATE_BUFFERING) isPlaying = playWhenReady
            }
            override fun onTracksChanged(t: Tracks) {
                audioTracks = collectAudioTracks(t, state.info?.audioTracks.orEmpty())
                // The sidecars, then the master's SUBTITLES renditions that
                // are not a sidecar again: a package's HLS subtitles are its
                // sidecars twice. The menu and the subtitle rule read this,
                // each track labelled by its language.
                subtitleTracks = withMenuLabels(
                    sidecarsThenOtherRenditions(
                        tracks = collectSubtitleTracks(t),
                        isSidecar = { isSidecarKey(it.key) },
                        lang = { it.language },
                        forced = { it.forced },
                        sdh = { it.sdh },
                    ),
                )
                subtitlesEnabled = listedSubtitleOn(subtitleTracks) != null
                if (t.isEmpty) return
                // Once per player: the viewer's audio pick, if they made one;
                // the subtitle waits for the tracks it brings.
                // Else the title's kept one (change 11.C56), by its language
                // and kind: asked for by its language first, so the output
                // rule takes its 5.1 or its stereo version.
                if (!audioSet) {
                    val kept = picks.held?.audio
                    if (pickedAudio != null) {
                        audioSet = true
                        val pick = audioTracks.firstOrNull { it.name == pickedAudio && it.playable && !it.selected }
                        if (pick != null) {
                            applyAudioSelection(player, pick)
                            return
                        }
                    } else if (kept != null && audioTracks.isNotEmpty()) {
                        val candidates = pickedAudioTracks(audioTracks.filter { it.playable }, kept, { it.language }, { it.commentary }, { it.described })
                        when (val step = audioStep(candidates, audioTracks.firstOrNull { it.selected }, kept, { it.language }, mayPrefer = !audioPreferred)) {
                            is AudioStep.Prefer -> {
                                audioPreferred = true
                                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                    .setPreferredAudioLanguage(step.language)
                                    .build()
                                return
                            }
                            is AudioStep.Select -> {
                                audioSet = true
                                applyAudioSelection(player, step.track)
                                return
                            }
                            AudioStep.Keep -> audioSet = true
                        }
                    }
                }
                // The player's listed subtitle for the audio playing
                // (Languages.kt autoSubtitleTrack), at the start and again
                // whenever the audio's language changes, until the viewer picks
                // one (SubtitleSession): none unless the audio playing is in
                // another language than Settings' subtitle language. Where no
                // listed one is on, the foreign-language parts in the audio's
                // language, text before PGS.
                val audioLang = playingAudioLanguage(audioTracks, state.firstAudioLang)
                val menu = subtitleMenuOf(subtitleTracks, state.subtitlePref, state.audioPref, state.serverSubtitleLanguages)
                // The title's kept subtitle, or its Off, is the viewer's
                // (change 11.C56).
                subtitleSession.restorePick(
                    picks.held?.subtitle,
                    menu.top + menu.more,
                    id = { it.key },
                    tag = { it.tag.ifEmpty { it.language.orEmpty() } },
                    sdh = { it.sdh },
                    forced = { it.forced },
                    commentary = { saysCommentary(it.title) },
                )
                if (subtitleSession.playerDecides(audioLang)) {
                    // Among the menu's tracks, in its order: a language's
                    // plain track first, the file's own before a sidecar.
                    subtitleSession.playerChose(
                        autoSubtitleTrack(
                            tracks = menu.top + menu.more,
                            lang = { it.language },
                            forced = { it.forced },
                            text = { !it.image },
                            audioLang = audioLang,
                            subtitlePref = state.subtitlePref,
                            // A setting's script or region, matched as the menu
                            // lists the track: "chi" titled "繁體中文" is the
                            // Traditional one a "zh-Hant" setting turns on.
                            tag = { it.tag.ifEmpty { it.language.orEmpty() } },
                        )?.key,
                    )
                }
                // Once per player, and whenever it changes: what shows.
                val on = subtitleKeyOn(subtitleSession, subtitleTracks, menu, audioLang)
                if (!subtitlesSet || on != subtitleKey) {
                    subtitlesSet = true
                    subtitleKey = on
                    applySubtitleSelection(player, subtitleTracks.firstOrNull { it.key == on })
                }
            }
            override fun onPlayerError(e: androidx.media3.common.PlaybackException) {
                // A 404 on the manifest = the item has no playable asset on
                // chino-stream: nothing to retry. Anything else is recovered
                // first (PlaybackRecovery.kt) — a packaged title retried in
                // place, where it was; an on-the-fly one a rung down the
                // ladder, where it was — and the viewer sees an error only
                // once there is nothing left to try.
                val http = e.cause as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
                val manifestMissing = http?.responseCode == 404 &&
                    (http.dataSpec.uri.toString().contains(".m3u8"))
                // An extra whose master is gone: "Trailer not available",
                // with the title's link — nothing to retry, nothing to report.
                if (manifestMissing && state.extra != null) {
                    onExtraMissing()
                    return
                }
                // The server couldn't check the session just now: nothing
                // failed, so it is asked again where it was, at its quality.
                if (sessionUnchecked(http)) {
                    signScope.launch {
                        delay(SESSION_UNCHECKED_RETRY_MS)
                        player.prepare()
                    }
                    return
                }
                // Still refused as its session's end after being asked again:
                // the session is asked once more, and the player loads again
                // where it was, unless the screen has something to say.
                val ended = playing
                if (http?.responseCode == 410 && ended != null) {
                    signScope.launch {
                        when (afterRefusal(ended.check(), sessionReloads)) {
                            AfterRefusal.Reload -> {
                                sessionReloads += 1
                                delay(rebuilds.next())
                                player.prepare()
                            }
                            AfterRefusal.GiveUp -> onPlaybackError(
                                PlaybackStop(playbackFailureOf(e), "${e.errorCodeName} · HTTP 410", player.currentPosition.coerceAtLeast(0L)),
                            )
                            AfterRefusal.Leave -> Unit
                        }
                    }
                    return
                }
                // A refusal of the link itself is no quality that couldn't be
                // streamed: never a step down, never the same link again. A
                // 401 is the session's stream token, which a long pause
                // outlived: minted anew, and rebuilt where it was, at its
                // quality, saying nothing. A 401 on a token just minted, and
                // a 403, stop.
                val refusal = if (state.local == null) {
                    mediaRefusalOf(http?.responseCode, signedAnewAtMs?.let { currentTimeMillis() - it })
                } else {
                    null
                }
                if (refusal == MediaRefusal.SignAnew) {
                    val atMs = player.currentPosition.coerceAtLeast(0L)
                    signedAnewAtMs = currentTimeMillis()
                    playbackEvent("retry", mapOf("signed_anew" to "true", "at" to (atMs / 1000).toString(), "error" to e.errorCodeName))
                    signScope.launch {
                        val fresh = try {
                            container.streamTokenManager.invalidate()
                            container.streamTokenManager.forSession(state.info?.durationMs ?: state.item?.durationMs, atMs)
                        } catch (ce: kotlinx.coroutines.CancellationException) {
                            throw ce
                        } catch (ex: Exception) {
                            // No new token: why, as before the player was built.
                            onPlaybackError(PlaybackStop(ex.playbackFailure(), ex.playbackDetails(), atMs))
                            return@launch
                        }
                        // The pass signs the links where there is a session.
                        playing?.renewPass()
                        onSignedAnew(fresh)
                        pendingResumeMs = atMs
                        reloadKey += 1
                    }
                    return
                }
                if (!manifestMissing && refusal == null) {
                    val atMs = player.currentPosition.coerceAtLeast(0L)
                    // An extra is packaged (its info says so): retried in place.
                    when (val recovery = recoveries.next(state.info?.mode, currentQuality, atMs, state.qualities)) {
                        PlaybackRecovery.RetryInPlace -> {
                            playbackEvent(
                                "retry",
                                mapOf("in_place" to "true", "at" to (atMs / 1000).toString(), "error" to e.errorCodeName),
                            )
                            // Media3 prepares the same source again from the
                            // position it failed at.
                            player.prepare()
                            return
                        }
                        is PlaybackRecovery.StepDown -> {
                            playbackEvent(
                                "quality_fallback",
                                mapOf("from" to currentQuality, "to" to recovery.quality, "error" to e.errorCodeName),
                            )
                            // The player says what it did and why, each
                            // quality by the server's name; the error's
                            // code stays in the playback report above.
                            container.toasts.tryEmit(
                                Toast(
                                    stepDownNotice(
                                        label = qualityNameOf(recovery.quality, state.qualities),
                                        previous = qualityNameOf(currentQuality, state.qualities),
                                        fromOriginal = playsOriginal(state.info?.mode, currentQuality, state.qualities),
                                        cause = stepDownCause(e),
                                    ),
                                    ToastKind.Information,
                                ),
                            )
                            // As a quality switch: rebuilt at the new rung,
                            // seeked to where this one failed.
                            pendingResumeMs = atMs
                            currentQuality = recovery.quality
                            reloadKey += 1
                            return
                        }
                        PlaybackRecovery.GiveUp -> Unit
                    }
                }
                // Giving up. Auto bug report, once per failure the viewer
                // sees — fire-and-forget + silent (BugReporter
                // swallows every failure and session-throttles repeat
                // fingerprints). Position is read here on the player's
                // looper, BEFORE the async hop; the screenshot is
                // best-effort — PlayerView's SurfaceView video plane may
                // come out black, which is accepted (the chrome + error
                // text are the useful pixels).
                val positionSec = (player.currentPosition / 1000L).toString()
                container.appScope.launch {
                    val shot = runCatching {
                        cloud.nalet.chino.mobile.feedback.captureScreenshot()
                    }.getOrNull()
                    container.bugReporter.report(
                        kind = "player",
                        description = buildString {
                            append(e.errorCodeName)
                            e.message?.let { append(" — ").append(it) }
                            append('\n')
                            append(e.stackTraceToString())
                        }.take(8 * 1024),
                        // codeName+message only (no frames): the same decoder
                        // failure should dedupe regardless of which call path
                        // tripped it.
                        fingerprint = cloud.nalet.chino.mobile.feedback.bugFingerprint(
                            name = e.errorCodeName,
                            message = e.message,
                        ),
                        context = playerReportContext(itemId, state.extraId) + ("positionSec" to positionSec),
                        screenshot = shot,
                    )
                }
                // What happened in words, by cause; the engine's error code
                // and the answer's status under details.
                onPlaybackError(
                    PlaybackStop(
                        failure = when {
                            manifestMissing -> PlaybackFailure.NotYetAvailable
                            refusal is MediaRefusal.Stop -> refusal.failure
                            else -> playbackFailureOf(e)
                        },
                        details = listOfNotNull(e.errorCodeName, http?.let { "HTTP ${it.responseCode}" }).joinToString(" · "),
                        atMs = player.currentPosition.coerceAtLeast(0L),
                    ),
                )
            }
        }
        player.addListener(listener)
        onDispose {
            // Leaving the screen, a quality switch, the error screen: the
            // last position played.
            saveProgress(player)
            player.removeListener(listener)
            player.release()
            sidecarFiles.release()
        }
    }
    // The names every player of the title knows the tracks by.
    fun audioName(track: AudioTrack): String? =
        renditionName(player, track.group.getTrackFormat(track.trackIndex).id)

    fun subtitleName(track: SubtitleTrack): String? =
        subtitleNameOf(player, track.key, track.group.getTrackFormat(track.trackIndex).id)

    // The subtitle a beat says is on: none, its name, or nothing while the
    // tracks aren't known or the one on has no name.
    fun subtitleShown(): Shown? {
        if (player.currentTracks.isEmpty) return null
        val on = subtitleTracks.firstOrNull { it.selected && !it.forced } ?: return Shown(null)
        return subtitleName(on)?.let(::Shown)
    }
    // Marked watched once per screen: the iOS player's moment (reachedWatched),
    // in the credits or past 95 % of a known duration, while playing.
    var markedWatched by remember { mutableStateOf(false) }
    LaunchedEffect(player) {
        while (true) {
            if (!scrubbing) {
                positionMs = player.currentPosition
                // Playing, or about to once it has buffered: the bar holds
                // under TalkBack's focus; paused or at the end it tells.
                val playing = player.playWhenReady &&
                    (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)
                spokenPositionMs = seekBarSpokenMs(
                    spokenPositionMs,
                    positionMs,
                    playing = playing,
                    focusOnBar = screenReaderFocus == ScreenReaderFocus.SeekBar,
                )
            }
            durationMs = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
            bufferedMs = player.bufferedPosition
            // What the session's beats say.
            val paused = saysPaused(
                playWhenReady = player.playWhenReady,
                ended = player.playbackState == Player.STATE_ENDED,
                failed = player.playerError != null,
            )
            playing?.report(
                PlayReport(
                    paused = paused,
                    positionSec = (player.currentPosition / 1000L).toInt(),
                    height = player.videoSize.height.takeIf { it > 0 },
                    shows = PlayerShows(
                        loading = player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_IDLE,
                        durationSec = player.duration.takeIf { it != C.TIME_UNSET }?.let { (it / 1000L).toInt() },
                        rate = playbackSpeed.toDouble(),
                        audio = audioTracks.firstOrNull { it.selected }?.let { audioName(it) },
                        subtitle = subtitleShown(),
                        volume = (volume * 100).roundToInt(),
                        muted = muted,
                        part = Shown(skippableSegmentAt(state.segments, player.currentPosition)?.kind?.lowercase()),
                    ),
                ),
            )
            onPlays(!paused)
            // Only a position the player reports while playing counts as
            // played; the guard drops one short of a seek still under way.
            if (player.isPlaying) {
                val playedMs = player.currentPosition
                guard.played(playedMs / 1000.0)
                val credits = inCredits(state.segments, playedMs)
                if (state.playerMode.watched && !markedWatched && reachedWatched(playedMs, durationMs, credits)) {
                    markedWatched = true
                    // Sent at once, or kept and sent once the server can be
                    // reached: a title finished in its credits offline is
                    // watched all the same (ProgressSync). For the account the
                    // player opened for alone, as its positions.
                    openedFor?.let { container.progressSync.markWatched(itemId, openedFor = it, showId = state.item?.parentId) }
                    playbackEvent(
                        "mark_watched",
                        mapOf("at" to (playedMs / 1000).toString(), "via" to if (credits) "credits" else "p95"),
                    )
                }
            }
            delay(250)
        }
    }
    // Every 10 s while playing; a pause and leaving the screen save too.
    LaunchedEffect(player) {
        while (true) {
            delay(10_000)
            if (player.isPlaying) saveProgress(player)
        }
    }
    PlayingIsNotAway(player)

    // The session says the title may not play on: paused at once, in the
    // background too, where nothing is drawn. At the limit of streams it
    // waits, and plays on once one is stopped.
    LaunchedEffect(player, session) {
        var wasPlaying: Boolean? = null
        session?.state?.collect { now ->
            when (now) {
                is SessionState.Busy -> {
                    if (wasPlaying == null) wasPlaying = player.playWhenReady
                    player.pause()
                }
                is SessionState.Stopped, SessionState.Missing, SessionState.Moved -> player.pause()
                is SessionState.Open, SessionState.None -> wasPlaying?.let { played ->
                    if (player.playerError != null) player.prepare()
                    player.playWhenReady = played
                    wasPlaying = null
                }
                else -> Unit
            }
        }
    }

    // Casting starts while this player plays (the Cast button in its top
    // bar): the TV continues where it is - playing or paused as it is, with
    // its subtitle - and this player pauses; it is released as the screen
    // turns to the TV's start (CastStarting), which saves where it was.
    val cast by ChinoCast.state.collectAsState()
    var castBefore by remember { mutableStateOf(cast.connected) }
    val deviceKind = cloud.nalet.chino.mobile.ui.downloads.LocalDeviceKind.current
    LaunchedEffect(cast.connected) {
        val connected = cast.connected
        // A download playing here while the server can't be reached - asked
        // again now: the TV couldn't get it from the server. It plays on
        // here, even with the TV connected, and the toast says why.
        val stayHere = connected && !castBefore && state.local != null &&
            container.serverReach.state.value == cloud.nalet.chino.mobile.data.downloads.Reach.Unreachable &&
            container.serverReach.check() == cloud.nalet.chino.mobile.data.downloads.Reach.Unreachable
        if (stayHere) {
            container.toasts.tryEmit(Toast(playingHereToast(deviceKind), ToastKind.Information))
        } else if (connected && !castBefore) {
            val ended = player.playbackState == Player.STATE_ENDED
            val known = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: state.info?.durationMs ?: 0L
            val audioLang = audioTracks.firstOrNull { it.selected }?.language ?: state.firstAudioLang
            val handoff = CastHandoff(
                startMs = handoffStartMs(player.currentPosition, known, ended),
                playing = player.playWhenReady && !ended,
                audioLang = audioLang,
                // The listed one; the parts the TV picks for its own audio.
                subtitle = handoffSubtitle(subtitleSession.handoffKey, state.sidecarSubtitles, CastSubtitleStart.Auto(state.subtitlePref)),
                // The phone says where: the TV continues from here, even
                // where it played this title for this phone before.
                restart = true,
                picks = picks.held,
            )
            player.pause()
            onCastStart(handoff)
        }
        castBefore = connected
    }

    // Held sideways the picture fills the screen, and the status bar would
    // sit over its top: the system bars hide, as in fullscreen, and a swipe
    // from the edge brings them back for a moment. A phone's fullscreen
    // button turns the player sideways (PlayerStand) and hides nothing
    // upright; a large screen's hides the bars upright too, as before - the
    // system does not let the app turn it.
    val landscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val phone = isPhoneScreen(LocalConfiguration.current.smallestScreenWidthDp)
    ImmersiveFullscreenEffect(active = playerHidesSystemBars(fullscreen = fullscreen && !phone, landscape = landscape))
    // The title plays on this screen: it has opened here - also one that
    // went to the TV first and stands here again. One opened here before
    // keeps the way the player stands.
    LaunchedEffect(stand) { stand.titleOpens(phone) }

    // Auto-hide chrome — bumped on any interaction, suppressed while user
    // is dragging anything, a popover is open, or TalkBack's focus is on a
    // control (controlsHideAfterMs): hidden under it, the control would be
    // lost to a screen-reader user. Its focus moving counts as a touch.
    var chromeVisible by remember { mutableStateOf(true) }
    var lastInteraction by remember { mutableStateOf(cloud.nalet.chino.mobile.currentTimeMillis()) }
    val noteInteraction: () -> Unit = { lastInteraction = cloud.nalet.chino.mobile.currentTimeMillis() }
    // What the person here does with a control of the player takes the line
    // of who asked away. A press says so as it lands (onAnyPress); a screen
    // reader's double tap and a key send no press, so each control says it.
    // What another device asks goes by none of these.
    val personActed: () -> Unit = {
        fromDevice.value = null
        noteInteraction()
    }
    val screenReaderOnControls = screenReaderFocus != ScreenReaderFocus.None
    // Playing, for the controls: also while a double tap's seek settles.
    val playingForControls = isPlaying || skipSettling
    LaunchedEffect(lastInteraction, playingForControls, scrubbing, volumeDragging, openPopover, screenReaderOnControls, devices.shown.holdsControls) {
        chromeVisible = true
        val grace = controlsHideAfterMs(
            playing = playingForControls,
            dragging = scrubbing || volumeDragging,
            menuOpen = openPopover != OpenPopover.NONE || devices.shown.holdsControls,
            screenReaderOnThem = screenReaderOnControls,
        ) ?: return@LaunchedEffect
        delay(grace)
        chromeVisible = false
        // Who asked is said for as long as the controls show.
        fromDevice.value = null
    }

    // ---- The player's controls, as its buttons and another device's asks work them ----
    fun pressPlay() {
        player.play()
    }

    fun pressPause() {
        player.pause()
        saveProgress(player)
    }

    fun skipPart(segment: Segment) {
        seekTo(segment.endMs)
        playbackEvent("skip_segment", mapOf("kind" to segment.kind))
    }

    fun toggleMute() {
        muted = !muted
        player.volume = if (muted) 0f else volume
    }

    fun setLevel(level: Float) {
        volume = level.coerceIn(0f, 1f)
        muted = false
        player.volume = volume
    }

    // [viewers]: picked in this play, so held and saved at once - not one a
    // start brought along.
    fun selectAudio(track: AudioTrack, viewers: Boolean = true) {
        if (track.playable) {
            pickedAudio = track.name
            applyAudioSelection(player, track)
            if (viewers) {
                picks.picked(AudioPick(pickLanguage(track.language), track.commentary, track.described))
                saveProgress(player)
            }
        }
    }

    // The viewer's from now on: a track stays on whatever the audio, an Off
    // stays off.
    fun selectSubtitle(track: SubtitleTrack?, viewers: Boolean = true) {
        subtitleSession.viewerPicks(track?.key)
        if (viewers) {
            picks.picked(
                track?.let { subtitlePickOf(it.tag.ifEmpty { it.language.orEmpty() }, it.sdh, it.forced, saysCommentary(it.title)) }
                    ?: SubtitlePick(PICKED_OFF),
            )
            saveProgress(player)
        }
        // "off" leaves the foreign-language parts on.
        val on = subtitleKeyOn(
            subtitleSession,
            subtitleTracks,
            subtitleMenuOf(subtitleTracks, state.subtitlePref, state.audioPref, state.serverSubtitleLanguages),
            playingAudioLanguage(audioTracks, state.firstAudioLang),
        )
        subtitleKey = on
        applySubtitleSelection(player, subtitleTracks.firstOrNull { it.key == on })
    }

    val displayPositionMs = if (scrubbing) scrubPreviewMs else positionMs

    // ---- Binge: pre-warm + auto-play-next countdown (TV/web parity) ----
    // Settings drive whether the countdown auto-fires; the next/prev
    // chevrons stay manual regardless (they're rendered from
    // state.prevEpisodeId / nextEpisodeId, resolved at prepare time).
    val settings by container.playbackSettings.current.collectAsState(
        initial = cloud.nalet.chino.mobile.data.AppSettings(),
    )

    // Active segment under the *played* head (not the scrub preview) —
    // the credits gate must follow real playback, otherwise scrubbing into
    // credits would arm the auto-next while the user is just inspecting.
    val inCredits = remember(positionMs, state.segments) {
        val ms = positionMs
        state.segments.any { it.kind.equals("credits", ignoreCase = true) && ms >= it.startMs && ms < it.endMs }
    }
    // Fallback end gate: within ~20s of a known duration and no credits
    // segment exists. Mirrors web's "credits OR near-end" trigger so movies
    // / unsegmented episodes still chain.
    val hasCredits = remember(state.segments) {
        state.segments.any { it.kind.equals("credits", ignoreCase = true) }
    }
    // Later of (20s-from-end) and 95% so short clips don't arm in their first
    // half (a fixed 20s window covers half of a <40s clip). Mirrors web's
    // credits-or-95% trigger.
    val nearEnd = remember(positionMs, durationMs) {
        durationMs > 0 && positionMs > 0 &&
            positionMs >= maxOf(durationMs - 20_000L, (durationMs * 0.95).toLong())
    }
    val atEnd = inCredits || (!hasCredits && nearEnd)

    // Manual Skip button — web parity (PlayerPage.tsx skipSegment). Shown
    // whenever the *played* head sits inside an intro / recap / credits
    // segment; tapping seeks to that segment's end. INDEPENDENT of the
    // binge auto-skip settings, so a user who turned auto-skip OFF can
    // still skip manually. Follows the played head (not the scrub preview)
    // so it doesn't pop up while the user is just inspecting via the
    // scrubber. The credits button is suppressed while the auto-play-next
    // countdown card is on screen (web does the same: the countdown card
    // replaces the bare "Skip Credits" pill when a next episode exists).
    val activeSkipSegment = remember(positionMs, state.segments) {
        val ms = positionMs
        state.segments.firstOrNull { seg ->
            ms >= seg.startMs && ms < seg.endMs &&
                seg.kind.lowercase() in SKIPPABLE_KINDS &&
                // A post-credits preview (a next-episode teaser mislabelled as a
                // recap, or an explicit `preview`) is NOT skippable — the teaser
                // plays under a "Next episode ▶" card instead. Excluding it here
                // stops a post-credits recap from showing "Skip Recap".
                !isPostCreditsPreview(seg, state.segments)
        }
    }

    // Active post-credits preview under the played head — only meaningful when a
    // next episode exists. Drives the "Next episode ▶" card (and, with
    // autoPlayNext on, the auto-next countdown below). An explicit `preview`
    // segment, or a `recap` starting at/after the credits, both qualify.
    val activePreviewSegment = remember(positionMs, state.segments, state.nextEpisodeId) {
        if (state.nextEpisodeId == null) return@remember null
        val ms = positionMs
        state.segments.firstOrNull { seg ->
            ms >= seg.startMs && ms < seg.endMs && isPostCreditsPreview(seg, state.segments)
        }
    }

    // Pre-warm lead window: fire ~30s BEFORE the cut-over (credits start, or
    // 30s-from-end when unsegmented) so chino-stream has head start before the
    // auto-next countdown — matches TV's PREWARM_WINDOW_MS. Separate from [atEnd]
    // (which arms the countdown) so the warm genuinely leads.
    val creditsStartMs = remember(state.segments) {
        state.segments.firstOrNull { it.kind.equals("credits", ignoreCase = true) }?.startMs
    }
    val prewarmZone = remember(positionMs, creditsStartMs, durationMs) {
        positionMs > 0 && when {
            creditsStartMs != null -> positionMs >= creditsStartMs - 30_000L
            durationMs > 0 -> positionMs >= durationMs - 30_000L
            else -> false
        }
    }

    // Binge pre-warm — fire ChinoApi.prewarm(nextId) once per nextId when we
    // hit the credits/near-end zone so chino-stream warms the next stream
    // before the countdown elapses. Deduped via prewarmedFor. Mirrors
    // TV.prewarmMaster / web's prewarmedNextRef. q="high" matches the
    // master URL the next player will request from a binge nav (fromStart).
    var prewarmedFor by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(prewarmZone, state.nextEpisodeId) {
        val nextId = state.nextEpisodeId ?: return@LaunchedEffect
        if (!prewarmZone || prewarmedFor == nextId) return@LaunchedEffect
        prewarmedFor = nextId
        container.appScope.launch {
            runCatching {
                container.chinoApi.prewarm(nextId, caps = state.caps.ifEmpty { null }, quality = "high")
            }
        }
        playbackEvent("binge_prewarm", mapOf("next_item" to nextId))
    }

    // Auto-play-next countdown: arms when we're in credits/near-end OR inside a
    // post-credits preview teaser, AND a next episode exists AND the setting is
    // on AND the user hasn't dismissed it. Counts down `countdownSec` then
    // advances. autoNextSec == null → no overlay. A single in-flight guard
    // (`advancing`) stops the tick loop from firing the nav twice if
    // recomposition re-enters at 0. The preview reuses this same countdown +
    // next-episode id + navigation the credits auto-advance already uses; the
    // "Next episode ▶" card just renders the seconds instead of AutoNextOverlay.
    val autoNext = remember { mutableStateOf<Int?>(null) }
    var autoNextSec by autoNext
    var autoNextDismissed by remember { mutableStateOf(false) }
    var advancing by remember { mutableStateOf(false) }
    val previewActive = activePreviewSegment != null
    UpNextCountdown(
        left = autoNext,
        atEnd = atEnd,
        previewActive = previewActive,
        nextId = state.nextEpisodeId,
        autoPlayNext = settings.autoPlayNext,
        dismissed = autoNextDismissed,
        seconds = settings.countdownSec,
        paused = { player.pausedByViewer() },
        playNext = { nextId ->
            if (!advancing) {
                advancing = true
                onSwitchItem(nextId)
            }
        },
    )

    // Quality switch: stamp the live position so the rebuilt player resumes
    // there, set the new rung, and bump reloadKey to force a teardown even
    // when the rung-string is unchanged after a fallback. The player
    // `remember` re-keys on activeMasterUrl (currentQuality + reloadKey).
    val switchQuality: (String) -> Unit = remember(player) {
        { rung ->
            if (rung != currentQuality) {
                playbackEvent("quality_switch", mapOf("from" to currentQuality, "to" to rung))
                pendingResumeMs = player.currentPosition.coerceAtLeast(0L)
                currentQuality = rung
                reloadKey += 1
            }
        }
    }

    // The picture fitted by its own part of the frame (PictureFit.kt): the
    // frame's bars cropped, never the picture. A pinch out fills the screen
    // with it, its edges cropped, held sideways; a pinch in fits it again.
    // The choice is kept on the phone (PictureFillChoice) where it carries
    // over to the next title - a picture area, a tenth cropped at most -
    // elsewhere it is this title's alone (titleFill).
    val fitter = remember { arrayOfNulls<PictureFitter>(1) }
    val pictureArea = remember(state.info) { fittedArea(state.info?.pictureArea) }
    val fillChoice = remember { PictureFillChoice.of(context) }
    var fillChosen by remember { mutableStateOf(fillChoice.fill) }
    var titleFill by remember { mutableStateOf<Boolean?>(null) }
    val zoomScope = rememberCoroutineScope()
    val settling = remember { Animatable(0f) }
    var settle by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var pinchFrom by remember { mutableFloatStateOf(0f) }
    // Whether fill applies, and whether the picture rests filled: the screen
    // reader's zoom action (pictureZoomAction).
    var zoomAtRest by remember { mutableStateOf(false to false) }
    // The picture settles at fit (0) or fill (1), as a pinch's end or the
    // screen reader's action chose: the remembered choice kept where it
    // carries over to this title, else this title's own (PictureFit.choose).
    fun settleAt(f: PictureFitter, fit: PictureFit, rest: Float) {
        // From where it is: held there before the choice redraws it.
        val from = f.zoom
        f.driven = from
        val chosen = fit.choose(fill = rest == 1f, rememberedFill = fillChosen)
        if (chosen.remembered != fillChosen) fillChoice.fill = chosen.remembered
        fillChosen = chosen.remembered
        titleFill = chosen.title
        settle?.cancel()
        settle = zoomScope.launch {
            settling.snapTo(from)
            settling.animateTo(rest, spring(stiffness = Spring.StiffnessMediumLow)) { f.driven = value }
            // At rest: fill or fit as chosen. A pinch that takes it on
            // cancels this before it gets here.
            f.fill = fillChosen
            f.titleFill = titleFill
            f.driven = null
        }
    }
    // The display cutout's band at each side, held sideways: the fitted
    // picture keeps out of it (fill covers it).
    val cutout = WindowInsets.displayCutout
    val density = LocalDensity.current
    val layoutDirection = androidx.compose.ui.platform.LocalLayoutDirection.current
    val cutoutSide = maxOf(cutout.getLeft(density, layoutDirection), cutout.getRight(density, layoutDirection), 0).toFloat()

    // A single tap on the picture is ONLY a wake gesture. When chrome is
    // hidden, the tap brings it back. When visible, the auto-hide timer
    // handles dismissal, and the tap does nothing, as before: a tap on the
    // picture does not hide the controls yet.
    val wakeControls: () -> Unit = {
        if (!chromeVisible) {
            chromeVisible = true
            noteInteraction()
        }
    }
    // Two taps in one half of the player - the black beside the picture
    // counts with its half - skip 10 seconds, back in the left half and
    // forward in the right, more taps adding up, with their mark
    // (DoubleTapSkips). A single tap waits out the time a second one may
    // take, then wakes the controls.
    val pictureTaps = rememberPictureTaps()
    val accessibility = remember(context) {
        context.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as? android.view.accessibility.AccessibilityManager
    }

    // What another device asks, done by the same functions as the buttons.
    fun seekAsked(ms: Long) = seekTo(ms)
    fun setMuted(quiet: Boolean) {
        if (quiet != muted) toggleMute()
    }
    // The player says where its start seek goes from the moment it has its
    // source.
    fun place() = playerPlace(
        keepsPlace = state.playerMode.progress,
        placeRead = state.writable,
        startSeekDone = player.mediaItemCount > 0,
        positionMs = player.currentPosition,
        goingToMs = if (pendingResumeMs >= 0) pendingResumeMs else state.resumeMs,
    )
    val controls = object : AskedControls {
        override fun state(): String = when {
            !player.playWhenReady || player.playbackState == Player.STATE_ENDED -> "paused"
            player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_IDLE -> "loading"
            else -> "playing"
        }

        override fun ended() = player.playbackState == Player.STATE_ENDED

        override fun positionMs() = place().ms

        override fun durationMs() = player.duration.takeIf { it != C.TIME_UNSET && it > 0 }

        override fun play() = pressPlay()

        override fun pause() = pressPause()

        override fun seekTo(ms: Long) = seekAsked(ms)

        override fun part() = skippableSegmentAt(state.segments, player.currentPosition)?.kind?.lowercase()

        override fun skip() {
            skippableSegmentAt(state.segments, player.currentPosition)?.let(::skipPart)
        }

        override fun open(next: Boolean): String? {
            val id = if (next) state.nextEpisodeId else state.prevEpisodeId
            if (id == null || advancing || !canSwitch()) return null
            advancing = true
            onSwitchItem(id)
            return id
        }

        override fun tracksKnown() = !player.currentTracks.isEmpty

        override fun audio(track: String) = audioNamed(track, viewers = true)

        override fun startAudio(track: String) = audioNamed(track, viewers = false)

        fun audioNamed(track: String, viewers: Boolean): Boolean {
            val found = audioTracks.firstOrNull { it.playable && audioName(it) == track } ?: return false
            selectAudio(found, viewers)
            return true
        }

        override fun subtitles(track: String?) = subtitlesNamed(track, viewers = true)

        override fun startSubtitles(track: String?) = subtitlesNamed(track, viewers = false)

        fun subtitlesNamed(track: String?, viewers: Boolean): Boolean {
            if (track == null) {
                selectSubtitle(null, viewers)
                return true
            }
            val menu = subtitleMenuOf(subtitleTracks, state.subtitlePref, state.audioPref, state.serverSubtitleLanguages)
            val found = (menu.top + menu.more).firstOrNull { subtitleName(it) == track } ?: return false
            selectSubtitle(found, viewers)
            return true
        }

        override fun volume(level: Int?, muted: Boolean?) {
            level?.let { setLevel(it / 100f) }
            if (muted != null) setMuted(muted)
        }

        override fun asked(from: AskedBy) {
            fromDevice.value = from
            noteInteraction()
        }
    }
    SideEffect { asked.controls = controls }
    DisposableEffect(player) {
        asked.halt = { pressPause() }
        asked.placeKnown = { place().known }
        asked.loaded = { player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED }
        asked.save = { ms -> if (state.playerMode.progress && place().known) savePlace(player, (ms / 1000L).toInt()) else null }
        asked.giveUp = {
            givenUp[0] = true
            player.pause()
        }
        asked.leaving = {
            LeavingTitle(
                itemId = itemId,
                extraId = state.extraId,
                title = state.title,
                positionMs = place().ms,
                durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: state.info?.durationMs,
                paused = !player.playWhenReady || player.playbackState == Player.STATE_ENDED,
                audio = audioTracks.firstOrNull { it.selected }?.let { audioName(it) },
                subtitle = subtitleShown(),
            )
        }
        onDispose {
            asked.controls = null
            asked.halt = {}
            asked.placeKnown = { false }
            asked.loaded = { false }
            asked.save = { null }
            asked.giveUp = {}
            asked.leaving = { null }
            onPlays(false)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            // A press in the player is the person's here: who asked is no
            // longer said.
            .onAnyPress { fromDevice.value = null }
            .pictureTaps { atMs, rightHalf, oneFinger ->
                pictureTaps.tap(
                    atMs = atMs,
                    forward = rightHalf,
                    positionMs = player.currentPosition.coerceAtLeast(0L),
                    // The title's length, the player's or the play info's;
                    // 0 while neither knows it: forward does nothing then.
                    durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: state.info?.durationMs ?: 0L,
                    // Only one finger alone, from down to up. Not with a
                    // screen reader on - a double tap is its own gesture,
                    // for pressing what has its focus - nor while a menu is
                    // open or a card shows over the picture (up next, the
                    // next episode's): a tap is that part's then, beside it
                    // too. Else it does at once what a single tap does.
                    offered = doubleTapOffered(
                        oneFingerAlone = oneFinger,
                        screenReaderOn = accessibility?.isTouchExplorationEnabled == true,
                        menuOpen = openPopover != OpenPopover.NONE && openPopover != OpenPopover.VOLUME || devices.shown.listOpen,
                        cardShown = state.nextEpisodeId != null && (activePreviewSegment != null || autoNextSec != null),
                    ),
                    onSingleTap = wakeControls,
                    onSkip = { toMs ->
                        // The controls stay as they were: hidden, they stay
                        // hidden while the seek loads (skipSettling); where
                        // they show, their time to hide starts again.
                        if (player.isPlaying) skipSettling = true
                        seekTo(toMs)
                        if (chromeVisible) noteInteraction()
                    },
                )
            }
            // Two fingers zoom the picture, from fit to fill and back, the
            // picture following them; let go, it settles at fill if they
            // spread, at fit if they closed (pinchRest). Not while a menu is
            // open, nor where fill is fit (upright, a picture of the
            // screen's shape).
            .pointerInput(Unit) {
                detectPinch(
                    mayBegin = { openPopover == OpenPopover.NONE && fitter[0]?.fit?.fillApplies == true },
                    onBegin = {
                        // From where the picture is, settling or at rest.
                        val f = fitter[0]
                        pinchFrom = f?.zoom ?: 0f
                        settle?.cancel()
                        settle = null
                        f?.driven = pinchFrom
                    },
                    onSpread = { spread ->
                        val f = fitter[0]
                        val fit = f?.fit
                        if (f != null && fit != null) f.driven = pinchGive(fit.zoomAfterPinch(pinchFrom, spread))
                    },
                    onEnd = { spread ->
                        val f = fitter[0]
                        val fit = f?.fit
                        if (f != null && fit != null) {
                            settleAt(f, fit, pinchRest(pinchFrom, fit.zoomAfterPinch(pinchFrom, spread)))
                        } else {
                            f?.driven = null
                        }
                    },
                )
            },
    ) {
        // The subtitles in the one look (SubtitleLook.kt), over the picture.
        val subtitles = remember { arrayOfNulls<LookSubtitles>(1) }
        DisposableEffect(player) {
            subtitles[0]?.bind(player)
            fitter[0]?.bind(player)
            onDispose {
                subtitles[0]?.bind(null)
                fitter[0]?.bind(null)
            }
        }
        // The line rises above the controls while they show and comes back
        // down as they hide, at their pace: the chrome's fade's spring.
        var subtitleClearancePx by remember { mutableFloatStateOf(0f) }
        val subtitleLift by animateFloatAsState(
            targetValue = if (chromeVisible) subtitleClearancePx else 0f,
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            label = "subtitle lift",
        )
        LaunchedEffect(Unit) { snapshotFlow { subtitleLift }.collect { subtitles[0]?.lift(it) } }
        // Fill and fit for a screen reader, where a pinch would switch them.
        val zoomAction = if (!zoomAtRest.first) {
            null
        } else {
            PictureZoomAction(filled = zoomAtRest.second) {
                fromDevice.value = null
                val f = fitter[0]
                val fit = f?.fit
                if (f != null && fit != null && fit.fillApplies) settleAt(f, fit, if (zoomAtRest.second) 0f else 1f)
            }
        }
        AndroidView(
            // The whole screen: the fitted picture keeps out of the cutout's
            // band held sideways (PictureFitter), the strip beside it is the
            // player's black; fill covers it too.
            modifier = Modifier.fillMaxSize().pictureZoomAction(state.title, zoomAction),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    useController = false
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    keepScreenOn = true
                    subtitles[0] = LookSubtitles(this).also {
                        it.bind(player)
                        // A picture lower than the last one rises further.
                        it.onClearance = { px -> subtitleClearancePx = px }
                    }
                    fitter[0] = PictureFitter(this, subtitles[0]).also {
                        it.onRest = { applies, filled -> zoomAtRest = applies to filled }
                        it.area = pictureArea
                        it.side = cutoutSide
                        it.fill = fillChosen
                        it.titleFill = titleFill
                        it.bind(player)
                    }
                }
            },
            // A quality switch rebuilds the ExoPlayer instance (player is
            // remember(activeMasterUrl)); the factory only runs once, so without
            // this the view keeps the old, released player and the surface goes
            // black after switching. Re-bind whenever the player instance changes.
            update = { view ->
                if (view.player !== player) view.player = player
                subtitles[0]?.bind(player)
                fitter[0]?.let {
                    it.area = pictureArea
                    it.side = cutoutSide
                    // A settling pinch sets them as it comes to rest.
                    if (it.driven == null) {
                        it.fill = fillChosen
                        it.titleFill = titleFill
                    }
                    it.bind(player)
                }
            },
        )
        // A double tap's mark, in the middle of the half that was tapped.
        SkipMarkOverlay(mark = pictureTaps.mark)
        AnimatedVisibility(
            visible = chromeVisible,
            // Under the list of devices a screen reader reads nothing.
            modifier = if (devices.shown.listOpen) Modifier.clearAndSetSemantics {} else Modifier,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Chrome(
                state = state,
                // The scrub pictures are asked for by their own addresses:
                // signed here with the session's pass.
                spriteToken = session?.pass() ?: state.streamToken,
                positionMs = displayPositionMs,
                // A drag the viewer makes tells where it goes, as the times do.
                spokenPositionMs = if (scrubbing) scrubPreviewMs else spokenPositionMs,
                durationMs = durationMs,
                bufferedMs = bufferedMs,
                isPlaying = isPlaying,
                muted = muted,
                volume = volume,
                captionsOn = subtitlesEnabled,
                // Sideways on a phone, however it got there, the button is
                // exit fullscreen.
                fullscreen = playerOffersExitFullscreen(phone = phone, standsSideways = landscape, barsHidden = fullscreen),
                playbackSpeed = playbackSpeed,
                openPopover = openPopover,
                audioTracks = audioTracks,
                subtitleTracks = subtitleTracks,
                onPlayPause = {
                    if (player.isPlaying) pressPause() else pressPlay()
                    personActed()
                },
                onSkipBack = {
                    seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L))
                    personActed()
                },
                onSkipForward = {
                    val dur = player.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
                    seekTo((player.currentPosition + 10_000L).coerceAtMost(dur))
                    personActed()
                },
                onScrubStart = { ms ->
                    fromDevice.value = null
                    scrubbing = true
                    scrubPreviewMs = ms
                },
                onScrubUpdate = { ms ->
                    scrubPreviewMs = ms
                },
                onScrubCommit = { ms ->
                    seekTo(ms)
                    scrubbing = false
                    personActed()
                },
                // A pinch took the drag over: the bar shows the title again.
                onScrubCancel = {
                    scrubbing = false
                    personActed()
                },
                onToggleMute = {
                    toggleMute()
                    personActed()
                },
                onVolumeChange = { v ->
                    fromDevice.value = null
                    setLevel(v)
                },
                onVolumeDragStart = { volumeDragging = true },
                onVolumeDragEnd = {
                    volumeDragging = false
                    personActed()
                },
                onToggleCaptions = {
                    // Captions button now opens the inline captions menu;
                    // a tap when the menu is already open closes it. The
                    // actual on/off is per-track via the menu — there's
                    // no separate visible flag. (Inlined toggle instead
                    // of routing through onTogglePopover because named
                    // arguments can't reference each other in the same
                    // call.)
                    openPopover = if (openPopover == OpenPopover.CAPTIONS) {
                        OpenPopover.NONE
                    } else {
                        OpenPopover.CAPTIONS
                    }
                    personActed()
                },
                onSelectAudio = { t ->
                    selectAudio(t)
                    openPopover = OpenPopover.NONE
                    personActed()
                },
                onSelectSubtitle = { t ->
                    selectSubtitle(t)
                    openPopover = OpenPopover.NONE
                    personActed()
                },
                onTogglePopover = { p ->
                    openPopover = if (openPopover == p) OpenPopover.NONE else p
                    personActed()
                },
                onSelectSpeed = { s ->
                    playbackSpeed = s
                    player.playbackParameters = PlaybackParameters(s)
                    openPopover = OpenPopover.NONE
                    personActed()
                },
                currentQuality = currentQuality,
                onSelectQuality = { q ->
                    switchQuality(q)
                    openPopover = OpenPopover.NONE
                    personActed()
                },
                onToggleFullscreen = {
                    // A phone's turns the player: sideways from upright,
                    // upright from sideways.
                    if (phone) stand.fullscreenPressed(standsSideways = landscape, phone = true) else fullscreen = !fullscreen
                    personActed()
                },
                onPrevEpisode = state.prevEpisodeId?.let { id ->
                    {
                        fromDevice.value = null
                        onSwitchItem(id)
                    }
                },
                onNextEpisode = state.nextEpisodeId?.let { id ->
                    {
                        fromDevice.value = null
                        onSwitchItem(id)
                    }
                },
                from = fromDevice.value,
                devices = devices.shown,
                onDevices = {
                    openPopover = OpenPopover.NONE
                    devices.open()
                    personActed()
                },
                onBack = onBack,
                onHome = onHome,
                onControlsTop = { top -> subtitleClearancePx = subtitles[0]?.clearance(top) ?: 0f },
            )
        }
        // Auto-play-next affordance — rendered OUTSIDE
        // AnimatedVisibility(chromeVisible) so it stays on screen even after
        // the chrome auto-hides during the credits / preview. Sits at the
        // bottom above the controls. Dismiss cancels the auto-fire for the
        // rest of this episode; "Play now" advances immediately.
        val nextId = state.nextEpisodeId
        val sec = autoNextSec
        when {
            // Post-credits preview teaser: the teaser keeps playing under a
            // "Next episode ▶" card. With autoPlayNext on it counts down
            // (autoNextSec, reusing the credits countdown) and auto-advances at
            // 0; with it off, it's a plain manual button. Either way it reuses
            // state.nextEpisodeId + onSwitchItem — the SAME nav the credits
            // auto-advance uses. Takes priority over AutoNextOverlay so the two
            // don't stack while a preview is active.
            activePreviewSegment != null && nextId != null -> {
                NextEpisodeCard(
                    secondsLeft = sec.takeIf { settings.autoPlayNext },
                    onDismiss = {
                        personActed()
                        autoNextDismissed = true
                        autoNextSec = null
                    },
                    onPlayNext = {
                        personActed()
                        if (!advancing) {
                            advancing = true
                            onSwitchItem(nextId)
                        }
                    },
                )
            }
            sec != null && nextId != null -> {
                AutoNextOverlay(
                    secondsLeft = sec,
                    onDismiss = {
                        personActed()
                        autoNextDismissed = true
                        autoNextSec = null
                    },
                    onPlayNow = {
                        personActed()
                        if (!advancing) {
                            advancing = true
                            onSwitchItem(nextId)
                        }
                    },
                )
            }
        }
        // Manual Skip pill — Lucide SkipForward + web wording ("Skip Intro"
        // / "Skip Recap" / "Skip Credits"), bottom-right, seeking to the
        // segment end. Rendered OUTSIDE the chrome's AnimatedVisibility so
        // it stays reachable even after the chrome auto-hides inside the
        // segment. Suppressed for credits while the auto-play-next card is
        // up (the card carries the skip-forward intent there). Reuses the
        // same seek path as the ±10s controls; touches neither auto-skip
        // nor the auto-next countdown.
        val skipSeg = activeSkipSegment
        val countdownShowing = autoNextSec != null && state.nextEpisodeId != null
        if (skipSeg != null && !(skipSeg.kind.equals("credits", ignoreCase = true) && countdownShowing)) {
            SkipSegmentButton(
                label = skipSegmentLabel(skipSeg.kind),
                onClick = {
                    fromDevice.value = null
                    skipPart(skipSeg)
                },
            )
        }
        // The TV couldn't play the title: the warning, over this player,
        // which stands here again, paused where it was - casting stopped.
        val castFailure by ChinoCast.failure.collectAsState()
        castFailure?.takeIf { it.itemId == itemId }?.let { failure ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(start = 16.dp, top = 72.dp, end = 16.dp),
                contentAlignment = Alignment.TopCenter,
            ) {
                CastFailureStrip(
                    failure = failure,
                    onDismiss = {
                        fromDevice.value = null
                        ChinoCast.dismissFailure()
                    },
                    modifier = Modifier.widthIn(max = 560.dp),
                )
            }
        }
        PlayerDevicesList(devices)
    }
}

/**
 * The title starting on the TV ([ChinoCast.load]): the top bar, and a
 * spinner where the picture was. Once the TV plays it, [onPlaying] closes the
 * player - the bar while casting takes over on the screen below; where the TV
 * can't, or casting stops first, [onHereAgain] stands it here again where it
 * was ([localAgainAfterCast]).
 */
@Composable
private fun CastStarting(
    state: PlayState,
    handoff: CastHandoff,
    /** The player's own play session is ended first. */
    beforeLoad: suspend () -> Unit,
    onBack: () -> Unit,
    onHome: () -> Unit,
    onPlaying: () -> Unit,
    /** Someone stopped its stream meanwhile. */
    onStopped: (SessionState.Stopped) -> Unit,
    /** Back on the phone: where, whether from its download (the cast
     *  failed before the TV was asked), and whether the server didn't
     *  answer. */
    onHereAgain: (again: LocalAgain, fromThePhone: Boolean, unreachable: Boolean) -> Unit,
) {
    val container = LocalAppContainer.current
    LaunchedEffect(handoff) {
        // Its links are signed for the TV as it loads (ChinoCast), with a
        // token minted for it - not this player's.
        val asPlayedHere = CastMediaInput(
            apiBase = state.base,
            itemId = state.itemId,
            extraId = state.extraId,
            phoneMasterUrl = state.masterUrl(AUTO_QUALITY),
            item = state.item,
            seriesTitle = state.seriesTitle,
            extraHeading = state.extra?.heading,
            durationMs = state.info?.durationMs ?: state.item?.durationMs,
            startMs = handoff.startMs,
            autoplay = handoff.playing,
            sidecars = state.sidecarSubtitles,
            audioLang = handoff.audioLang,
            audioPref = state.audioPref,
            subtitleStart = handoff.subtitle,
            writesProgress = state.writable,
            restart = handoff.restart,
            picks = handoff.picks,
        )
        // Played here from its download: the TV gets it from the server as a
        // streamed title, never a file of the phone's.
        val input = if (state.local != null) {
            val subs = runCatching { container.chinoApi.itemSubtitles(state.itemId).subtitles }.getOrDefault(emptyList())
            cloud.nalet.chino.mobile.cast.fromTheServer(
                asPlayedHere,
                cloud.nalet.chino.mobile.cast.sidecarsOnTheServer(state.base, subs),
                state.caps,
            )
        } else {
            asPlayedHere
        }
        beforeLoad()
        val r = ChinoCast.load(input)
        val stopped = ChinoCast.stoppedStream
        when {
            r == CastLoadResult.Playing -> onPlaying()
            stopped != null -> onStopped(stopped)
            r is CastLoadResult.Failed -> onHereAgain(
                localAgainAfterCast(handoff),
                !r.endsCasting && state.extraId == null,
                r.failure.serverUnreachable,
            )
            else -> onHereAgain(localAgainAfterCast(handoff), false, false)
        }
    }
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        CircularProgressIndicator(color = ChinoCloudBlue, modifier = Modifier.align(Alignment.Center))
        TopBar(title = state.title, onBack = onBack, onHome = onHome)
    }
    // At the limit of streams the cast asks as a player does.
    val held by ChinoCast.playSession.collectAsState()
    val standing = held?.state?.collectAsState()?.value
    held?.let { cast ->
        if (standing is SessionState.Busy) {
            PlayingElsewhereDialog(
                busy = standing,
                stop = cast::stopOther,
                onCancel = {
                    ChinoCast.endPlaySession()
                    onBack()
                },
            )
        }
    }
}

/** Bottom-right white pill matching chino-web's manual skip button
 *  (`bg-white text-black rounded-full shadow`). Lucide SkipForward glyph
 *  + label. Sits above the bottom chrome and clears the nav bar. */
@Composable
private fun SkipSegmentButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomEnd,
    ) {
        Row(
            modifier = Modifier
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = 96.dp, end = 16.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color.White)
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Lucide.SkipForward,
                contentDescription = null,
                tint = Color.Black,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                color = Color.Black,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun Chrome(
    state: PlayState,
    /** The `?stream=` the scrub previews are asked with. */
    spriteToken: String,
    positionMs: Long,
    /** Where the seek bar tells a screen reader it is ([seekBarSpokenMs]). */
    spokenPositionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    isPlaying: Boolean,
    muted: Boolean,
    volume: Float,
    captionsOn: Boolean,
    fullscreen: Boolean,
    playbackSpeed: Float,
    openPopover: OpenPopover,
    audioTracks: List<AudioTrack>,
    subtitleTracks: List<SubtitleTrack>,
    onPlayPause: () -> Unit,
    onSkipBack: () -> Unit,
    onSkipForward: () -> Unit,
    onScrubStart: (Long) -> Unit,
    onScrubUpdate: (Long) -> Unit,
    onScrubCommit: (Long) -> Unit,
    onScrubCancel: () -> Unit,
    onToggleMute: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onVolumeDragStart: () -> Unit,
    onVolumeDragEnd: () -> Unit,
    onToggleCaptions: () -> Unit,
    onTogglePopover: (OpenPopover) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onSelectAudio: (AudioTrack) -> Unit,
    onSelectSubtitle: (SubtitleTrack?) -> Unit,
    currentQuality: String,
    onSelectQuality: (String) -> Unit,
    onToggleFullscreen: () -> Unit,
    onPrevEpisode: (() -> Unit)?,
    onNextEpisode: (() -> Unit)?,
    /** Who asked for what is on the screen, another device of the account's. */
    from: AskedBy?,
    devices: DevicesShown,
    onDevices: () -> Unit,
    onBack: () -> Unit,
    onHome: () -> Unit,
    /** Where the controls start, in window pixels, each time they are laid
     *  out: the subtitle line rises above them while they show. */
    onControlsTop: (Float) -> Unit = {},
) {
    // System bar insets are applied to TopBar (statusBars) and the
    // bottom-strip wrapper (navigationBars) individually — NOT to the
    // outer Box, because the Playback info dialog backdrop must still
    // fill the full screen, including under the bars. When fullscreen
    // is on, ImmersiveFullscreenEffect hides the bars so the insets
    // resolve to 0 and chrome rides edge-to-edge.
    // Stray-tap absorbers: a tap on a bar's backdrop (between its buttons,
    // on its gradient) is the bar's own and does nothing. It never falls
    // through to the picture, where it would count towards a double tap.
    // The top bar and the bottom strip each take theirs (ownTaps); between
    // the two the picture's taps are the picture's, while the controls show
    // too.
    // devices: at the top right of a phone's, before playback info on a
    // tablet.
    val devicesBelow = LocalDeviceKind.current == DeviceKind.Tablet
    Box(modifier = Modifier.fillMaxSize()) {
        TopBar(
            title = state.title,
            onBack = onBack,
            onHome = onHome,
            from = from,
            moving = devices.line,
            onDevices = onDevices.takeIf { devices.offered && !devicesBelow },
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .ownTaps(),
        ) {
            // Gradient sits BEHIND the controls.
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.6f to Color(0x99000000),
                            1.0f to Color(0xCC000000),
                        ),
                    ),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    // Push controls above the gesture pill / nav bar, and
                    // clear of a cutout. Gradient backdrop stays edge-to-edge
                    // below.
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Inline popover row — sits ABOVE the scrubber+controls
                // inside the same bottom strip. End-aligned so it appears
                // near the speed button on the right. Rendering here
                // (rather than as an offset child of the speed button)
                // dodges Compose's input-bounds-clipping behaviour where
                // a popover rendered outside its parent's bounds is
                // visible but untappable, AND avoids Popup-window
                // composition pitfalls inside AnimatedVisibility.
                if (openPopover == OpenPopover.SPEED ||
                    openPopover == OpenPopover.AUDIO ||
                    openPopover == OpenPopover.CAPTIONS ||
                    openPopover == OpenPopover.QUALITY
                ) {
                    BoxWithConstraints(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.BottomEnd,
                    ) {
                        // Pad-right so the menu lands roughly under its
                        // anchor button. Each right-cluster slot is ~40dp
                        // (36 button + 4 gap); we walk back from the
                        // Fullscreen edge by the anchor's index. Quality is
                        // the new 3rd-from-right (Settings gear), pushing
                        // Speed/Captions/Audio one slot further left.
                        val anchorPad = when (openPopover) {
                            OpenPopover.QUALITY -> 120.dp   // Quality gear = 3rd from right
                            OpenPopover.SPEED -> 160.dp      // Speed = 4th from right
                            OpenPopover.CAPTIONS -> 200.dp   // Captions = 5th from right
                            OpenPopover.AUDIO -> 240.dp      // JAP chip = 6th from right
                            else -> 0.dp
                        }
                        val cardWidth = when (openPopover) {
                            OpenPopover.CAPTIONS, OpenPopover.AUDIO -> 320.dp
                            else -> 180.dp
                        }
                        // Where the anchor sits too far left for the card
                        // (a phone held upright), the card moves right and
                        // keeps its width: its names stay whole.
                        val endPad = minOf(anchorPad, (maxWidth - cardWidth).coerceAtLeast(0.dp))
                        // No taller than leaves the top bar and the controls
                        // on screen (a phone held sideways is ~410 dp tall):
                        // a long menu scrolls instead.
                        val menuMaxHeight = (LocalConfiguration.current.screenHeightDp.dp - 190.dp).coerceIn(160.dp, 420.dp)
                        Box(modifier = Modifier.padding(end = endPad).heightIn(max = menuMaxHeight)) {
                            when (openPopover) {
                                OpenPopover.SPEED -> SpeedMenuCard(
                                    currentSpeed = playbackSpeed,
                                    onSelect = onSelectSpeed,
                                )
                                OpenPopover.AUDIO -> AudioMenuCard(
                                    tracks = audioTracks,
                                    onSelect = onSelectAudio,
                                )
                                OpenPopover.CAPTIONS -> CaptionsMenuCard(
                                    tracks = subtitleTracks,
                                    subtitlePref = state.subtitlePref,
                                    audioPref = state.audioPref,
                                    serverLanguages = state.serverSubtitleLanguages,
                                    onSelect = onSelectSubtitle,
                                )
                                OpenPopover.QUALITY -> QualityMenuCard(
                                    qualities = state.qualities,
                                    currentQuality = currentQuality,
                                    onSelect = onSelectQuality,
                                )
                                else -> {}
                            }
                        }
                    }
                }
                Box(modifier = Modifier.fillMaxWidth().onGloballyPositioned { onControlsTop(it.positionInWindow().y) }) {
                    Scrubber(
                        positionMs = positionMs,
                        durationMs = durationMs,
                        bufferedMs = bufferedMs,
                        segments = state.segments,
                        trickplayCues = state.trickplayCues,
                        trickplayBaseUrl = "${state.base}/v1/items/${state.itemId}/play/trickplay",
                        streamToken = spriteToken,
                        onScrubStart = onScrubStart,
                        onScrubUpdate = onScrubUpdate,
                        onScrubCommit = onScrubCommit,
                        onScrubCancel = onScrubCancel,
                        spokenPositionMs = spokenPositionMs,
                    )
                }
                BottomControls(
                    isPlaying = isPlaying,
                    muted = muted,
                    volume = volume,
                    captionsOn = captionsOn,
                    // What the subtitles and quality buttons say to a
                    // screen reader: the one on, as their menus name it.
                    subtitleOn = listedSubtitleOn(subtitleTracks)?.takeIf { captionsOn },
                    subtitlesButton = hasSubtitlesButton(subtitleTracks.any { !it.forced }, audioTracks.size),
                    qualityName = qualityNameOf(currentQuality, state.qualities),
                    fullscreen = fullscreen,
                    playbackSpeed = playbackSpeed,
                    openPopover = openPopover,
                    canPrev = onPrevEpisode != null,
                    canNext = onNextEpisode != null,
                    // A row per name: three `q` the server names alike are
                    // one picture, nothing to switch to.
                    hasQualities = qualityMenuRows(state.qualities).size > 1,
                    info = state.info,
                    audioTracks = audioTracks,
                    onPlayPause = onPlayPause,
                    onSkipBack = onSkipBack,
                    onSkipForward = onSkipForward,
                    onToggleMute = onToggleMute,
                    onVolumeChange = onVolumeChange,
                    onVolumeDragStart = onVolumeDragStart,
                    onVolumeDragEnd = onVolumeDragEnd,
                    onToggleCaptions = onToggleCaptions,
                    onTogglePopover = onTogglePopover,
                    onSelectSpeed = onSelectSpeed,
                    onToggleFullscreen = onToggleFullscreen,
                    onPrevEpisode = onPrevEpisode,
                    onNextEpisode = onNextEpisode,
                    onDevices = onDevices.takeIf { devices.offered && devicesBelow },
                )
            }
        }
        // Playback info dialog — rendered LAST so it z-orders ABOVE both
        // TopBar and bottom strip. Without this, the bottom controls
        // bled through the dim backdrop because they painted after the
        // dialog in tree order. The dialog also has its own backdrop
        // tap-to-close handler, which takes precedence over the Chrome
        // root's tap-absorber for taps in the dim area.
        if (openPopover == OpenPopover.INFO) {
            PlaybackInfoDialog(
                info = state.info,
                positionMs = positionMs,
                durationMs = durationMs,
                bufferedMs = bufferedMs,
                isPlaying = isPlaying,
                onClose = { onTogglePopover(OpenPopover.INFO) },
            )
        }
    }
}

@Composable
private fun TopBar(
    title: String,
    onBack: () -> Unit,
    onHome: () -> Unit,
    from: AskedBy? = null,
    /** "loading on Living Room TV", while the title moves there. */
    moving: String? = null,
    /** Opens the list of devices; null: no button. */
    onDevices: (() -> Unit)? = null,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth().ownTaps()) {
        val barWidth = maxWidth
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color(0xCC000000),
                        1.0f to Color.Transparent,
                    ),
                ),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // Push the row content below the status bar - and clear of
                // a cutout, with the bars hidden held sideways. The gradient
                // backdrop stays edge-to-edge above so the fade is
                // continuous up to the screen top.
                .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout))
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ChromeButton(
                icon = Lucide.ArrowLeft,
                onClick = onBack,
                name = PlayerButtons.back,
                variant = ChromeBtnVariant.Neutral,
            )
            // Home — resets to the app root (chino-web parity). Sits next to
            // Back, same neutral chrome styling.
            ChromeButton(
                icon = Lucide.House,
                onClick = onHome,
                name = PlayerButtons.home,
                variant = ChromeBtnVariant.Neutral,
            )
            // The web player's `h1.text-lg font-medium truncate`. It takes the
            // rest of the row, as on iOS: beside a spacer of the same weight it
            // had half of it, and "Sintel · Trailer" or "Series — S01E02 ·
            // Title" was cut short on a phone held upright. The playback mode
            // is not on the always-visible chrome — it lives in the Playback
            // info dialog (Info button).
            // Who asked, at the title's right or under it (14.C15).
            TitleAndFrom(barWidth, from) { place ->
                OverLine(moving, place) { inPlace ->
                    Text(
                        text = title,
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = ChinoHeading,
                        modifier = inPlace,
                    )
                }
            }
            onDevices?.let { ChromeButton(icon = Lucide.MonitorSmartphone, onClick = it, name = PlayerButtons.devices) }
            // The Cast button, on the right: Google's icon in the chrome's
            // circle, there while a device is on the network.
            CastButton(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(ChinoSurfaceHi),
            )
        }
    }
}

/** The taps on a bar of the controls, between its buttons too: the bar's
 *  own, which do nothing, and never the picture's - no double tap begins
 *  there. */
private fun Modifier.ownTaps(): Modifier = pointerInput(Unit) { detectTapGestures(onTap = { }) }

/** The seek bar's track not played yet, and what is buffered of it: solid
 *  greys, so the bar reads the same over a bright picture as over a dark one
 *  (docs/chino playback: nothing over the picture is see-through). */
private val TRACK_UNPLAYED = Color(0xFF3A4150)
private val TRACK_BUFFERED = Color(0xFF7B8597)

/** The card colour of the player's menus. */
private val MENU_BACKGROUND = Color(0xFF161B22)

/** A menu that scrolls fades out at its end while there is more below it,
 *  so a list cut at a row's edge still shows it goes on. */
private fun Modifier.fadeAtEnd(scroll: androidx.compose.foundation.ScrollState): Modifier = drawWithContent {
    drawContent()
    if (scroll.canScrollForward) {
        val h = 32.dp.toPx().coerceAtMost(size.height)
        drawRect(
            brush = Brush.verticalGradient(0f to Color.Transparent, 1f to MENU_BACKGROUND, startY = size.height - h, endY = size.height),
            topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - h),
            size = androidx.compose.ui.geometry.Size(size.width, h),
        )
    }
}

/** A drag along the seek bar ([Scrubber]): where it is, in the title. */
private class BarDrag {
    var atMs = 0L
}

/**
 * Drag-capable scrubber. Layout matches web's PlayerPage scrubber Row:
 *   [time-left 64dp]  [track expands]  [time-right 64dp]
 *
 * Track is a 40dp tall hit area centered around a 4dp bar at the bottom
 * (web does the same — bar sits low so hover-tooltip / thumb room is above).
 *
 * Stacking order (back→front):
 *   1. Idle track (white/15)
 *   2. Buffered overlay (white/30, width = bufferedFrac)
 *   3. Played overlay (#58A6FF, width = playedFrac)
 *   4. Segment markers (per-segment colored band over the played track)
 *   5. Thumb (white circle with #58A6FF border, follows playhead)
 *
 * Positions computed in absolute px from `BoxWithConstraints.maxWidth` so
 * the layout doesn't drift when the parent resizes.
 *
 * Gestures: combined detectHorizontalDragGestures + detectTapGestures.
 * Drag commits seek on release so the user can preview; tap commits
 * immediately. Both call `change.consume()` implicitly via the detectors
 * so the parent's tap-to-toggle-chrome doesn't fire mid-drag.
 *
 * To a screen reader the row - the times and the bar - is one slider,
 * named like the buttons under it ([PlayerButtons.seek]): "seek", its
 * state the position and the title's length ("1:07 of 10:53"), its range
 * the title in seconds, and a seek it can set - TalkBack's own gesture
 * moves it [SEEK_STEP_MS] at a time. Without a length yet it shows where it
 * is and seeks nowhere. What it tells is [spokenPositionMs], held while
 * TalkBack's focus is on it and the title plays ([seekBarSpokenMs]), so a
 * focused bar doesn't read the clock out over the film; a seek it sets goes
 * from the position played ([seekBarSetMs]).
 */
@Composable
internal fun Scrubber(
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    segments: List<Segment>,
    trickplayCues: List<TrickplayCue>,
    /** `…/play/trickplay` — sprite filenames from the cues hang off this. */
    trickplayBaseUrl: String,
    streamToken: String,
    onScrubStart: (Long) -> Unit,
    onScrubUpdate: (Long) -> Unit,
    onScrubCommit: (Long) -> Unit,
    /** Where the bar tells a screen reader it is ([seekBarSpokenMs]). */
    spokenPositionMs: Long = positionMs,
    /** A drag along the bar ended without a seek: a pinch took it over. */
    onScrubCancel: () -> Unit = {},
) {
    val durationSafe = durationMs.coerceAtLeast(1L)
    val density = LocalDensity.current
    // Tracks whether the user is actively dragging/pressing the bar so the
    // trickplay preview only shows during a scrub (matches web's hover gate;
    // on touch there's no hover, so press/drag is the analogue). Reset on
    // release/commit.
    var previewMs by remember { mutableStateOf<Long?>(null) }
    // Where a drag along the bar is: where it seeks once let go.
    val drag = remember { BarDrag() }
    val seek = PlayerButtons.seek(spokenPositionMs, durationMs)
    Row(
        modifier = Modifier.clearAndSetSemantics {
            contentDescription = seek.name
            seek.state?.let { stateDescription = it }
            val lengthSec = durationMs.coerceAtLeast(0L) / 1000f
            progressBarRangeInfo = ProgressBarRangeInfo(
                current = (spokenPositionMs / 1000f).coerceIn(0f, lengthSec),
                range = 0f..lengthSec,
                steps = seekSteps(durationMs),
            )
            if (durationMs > 0) {
                setProgress { targetSec ->
                    onScrubCommit(seekBarSetMs((targetSec * 1000f).toLong(), spokenPositionMs, positionMs, durationMs))
                    true
                }
            }
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = formatTime(positionMs / 1000),
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.widthIn(min = 48.dp),
        )
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .height(20.dp),
        ) {
            val trackWidthPx = with(density) { maxWidth.toPx() }

            val playedFrac = (positionMs.toFloat() / durationSafe).coerceIn(0f, 1f)
            val bufferedFrac = (bufferedMs.toFloat() / durationSafe).coerceIn(0f, 1f)

            val playedWidthDp = with(density) { (trackWidthPx * playedFrac).toDp() }
            val bufferedWidthDp = with(density) { (trackWidthPx * bufferedFrac).toDp() }
            // Thumb center sits at the playhead x. We render the thumb with
            // CenterStart alignment so it Y-centers automatically on the
            // 20dp container — the same as the bar — and offset by
            // `playedX - thumbRadius` so the thumb's *center* lands on the
            // playhead (not its left edge). 16dp thumb (white) + 2dp blue
            // ring → effective 18dp diameter on screen.
            val thumbSize = 16.dp
            val thumbCenterX = with(density) { (trackWidthPx * playedFrac).toDp() }
            val thumbOffsetX = thumbCenterX - thumbSize / 2

            Box(
                modifier = Modifier
                    .matchParentSize()
                    .pointerInput(durationMs) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                val pct = (offset.x / trackWidthPx).coerceIn(0f, 1f)
                                val ms = (durationSafe * pct).toLong()
                                drag.atMs = ms
                                previewMs = ms
                                onScrubStart(ms)
                            },
                            // Let go: the seek, where the finger left the bar.
                            onDragEnd = {
                                previewMs = null
                                onScrubCommit(drag.atMs)
                            },
                            // Taken over - a second finger's pinch: no seek.
                            onDragCancel = {
                                previewMs = null
                                onScrubCancel()
                            },
                        ) { change, _ ->
                            val pct = (change.position.x / trackWidthPx).coerceIn(0f, 1f)
                            val ms = (durationSafe * pct).toLong()
                            drag.atMs = ms
                            previewMs = ms
                            onScrubUpdate(ms)
                            change.consume()
                        }
                    }
                    .pointerInput(durationMs) {
                        detectTapGestures(
                            onTap = { offset ->
                                val pct = (offset.x / trackWidthPx).coerceIn(0f, 1f)
                                onScrubCommit((durationSafe * pct).toLong())
                            },
                            // The press shows where it is; a tap seeks there
                            // (onTap), a drag where it ends, a pinch nowhere.
                            onPress = {
                                val pct0 = (it.x / trackWidthPx).coerceIn(0f, 1f)
                                previewMs = (durationSafe * pct0).toLong()
                                tryAwaitRelease()
                                previewMs = null
                            },
                        )
                    },
            ) {
                // All four layers use Alignment.CenterStart so they share
                // the same Y midline — that's what places the thumb
                // perfectly centered on the bar (previous bug: bar at
                // BottomStart + thumb at BottomStart with -5dp offset
                // produced a vertical mismatch that read as a floating
                // dot).
                // Idle track - solid, never see-through over the picture.
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(TRACK_UNPLAYED),
                )
                // Buffered
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .width(bufferedWidthDp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(TRACK_BUFFERED),
                )
                // Played
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .width(playedWidthDp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFF58A6FF)),
                )
                // Segments — colored bands over the bar.
                segments.forEach { seg ->
                    if (seg.endMs <= seg.startMs) return@forEach
                    val startFrac = (seg.startMs.toFloat() / durationSafe).coerceIn(0f, 1f)
                    val endFrac = (seg.endMs.toFloat() / durationSafe).coerceIn(0f, 1f)
                    if (endFrac <= startFrac) return@forEach
                    val startDp = with(density) { (trackWidthPx * startFrac).toDp() }
                    val widthDp = with(density) { (trackWidthPx * (endFrac - startFrac)).toDp() }
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .offset(x = startDp)
                            .width(widthDp)
                            .height(4.dp)
                            .background(segmentColor(seg.kind).copy(alpha = 0.85f)),
                    )
                }
                // Thumb — white fill + blue ring, centered on the played
                // position. Same Y center as the bar.
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .offset(x = thumbOffsetX)
                        .size(thumbSize)
                        .clip(CircleShape)
                        .background(Color.White)
                        .border(BorderStroke(2.dp, Color(0xFF58A6FF)), CircleShape),
                )
                // Trickplay preview — a sprite-cropped thumbnail floating
                // above the bar at the scrub position. Only while the user
                // is actively scrubbing AND we have cues for this item;
                // otherwise the bar shows time/segment text only (graceful
                // degrade). The cue lookup is O(log n); the sprite is a
                // single Coil load reused across cue tiles in the same sheet.
                val pm = previewMs
                if (pm != null && trickplayCues.isNotEmpty()) {
                    val cue = findTrickplayCue(trickplayCues, pm)
                    if (cue != null) {
                        val scrubPx = trackWidthPx * (pm.toFloat() / durationSafe)
                        val gapPx = with(density) { 16.dp.roundToPx() }
                        // Segment label under the time, like web's hover card.
                        val seg = segments.firstOrNull { pm >= it.startMs && pm < it.endMs }
                        // The bar is only as tall as its thumb, and a child
                        // measured in it is squeezed to that height: the
                        // tile showed as a thin strip and its time label
                        // not at all. So the preview is measured unbounded
                        // and placed from a zero-size anchor on the bar's
                        // centre line — its bottom 16dp above the bar, its
                        // centre on the scrub position, kept inside the
                        // track (web does the same: half-tile margins).
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .layout { measurable, _ ->
                                    val p = measurable.measure(Constraints())
                                    val half = p.width / 2f
                                    val center = scrubPx.coerceIn(half, maxOf(half, trackWidthPx - half))
                                    layout(0, 0) {
                                        p.place((center - half).roundToInt(), -p.height - gapPx)
                                    }
                                },
                        ) {
                            TrickplayPreview(
                                cue = cue,
                                spriteUrl = "$trickplayBaseUrl/${cue.sprite}?stream=$streamToken",
                                timeLabel = formatTime(pm / 1000),
                                segmentLabel = seg?.let { segmentDisplayLabel(it) },
                            )
                        }
                    }
                }
            }
        }
        Text(
            text = formatTime(durationMs / 1000),
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 12.sp,
            modifier = Modifier.widthIn(min = 48.dp),
        )
    }
}

/**
 * Sprite-cropped trickplay thumbnail + time/segment caption. Mirrors web's
 * hover preview (PlayerPage.tsx L2916): a fixed `w×h` window with the full
 * sprite sheet placed at `-x, -y`, so only the cue's tile shows. Compose
 * has no `background-position`, so we render the full sprite via Coil's
 * AsyncImage at its intrinsic pixel size (wrapContentSize unbounded,
 * ContentScale.None, TopStart) inside a `clipToBounds` window and offset
 * it by `(-x, -y)`. Sprite px → dp via the local density so the crop
 * window and the offset share one scale (keeps the tile aligned on any
 * dpi). Coil caches the sheet, so dragging across tiles in the same sheet
 * reuses the decoded bitmap.
 */
@Composable
private fun TrickplayPreview(
    cue: TrickplayCue,
    spriteUrl: String,
    timeLabel: String,
    segmentLabel: String?,
) {
    val density = LocalDensity.current
    val tileWDp = with(density) { cue.w.toDp() }
    val tileHDp = with(density) { cue.h.toDp() }
    val offX = with(density) { -cue.x.toDp() }
    val offY = with(density) { -cue.y.toDp() }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                // Exactly one tile, whatever the parent allows.
                .requiredSize(tileWDp, tileHDp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.Black)
                .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)), RoundedCornerShape(6.dp))
                .clipToBounds(),
        ) {
            AsyncImage(
                model = spriteUrl,
                contentDescription = null,
                contentScale = ContentScale.None,
                alignment = Alignment.TopStart,
                modifier = Modifier
                    // Lay out at intrinsic sprite size (unbounded) so the
                    // negative offset can shift the right tile into the
                    // clip window. Without `unbounded` the image is bounded
                    // to the tile and the offset clips to black.
                    .wrapContentSize(align = Alignment.TopStart, unbounded = true)
                    .offset(x = offX, y = offY),
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(ChinoSurfaceHi)
                .padding(horizontal = 8.dp, vertical = 2.dp),
        ) {
            Text(
                text = if (segmentLabel.isNullOrBlank()) timeLabel else "$segmentLabel · $timeLabel",
                color = Color.White,
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
internal fun BottomControls(
    isPlaying: Boolean,
    muted: Boolean,
    volume: Float,
    captionsOn: Boolean,
    /** The subtitle on, as the menu names it; null for none. */
    subtitleOn: String?,
    /** Whether the subtitles menu has anything to choose ([hasSubtitlesButton]). */
    subtitlesButton: Boolean,
    /** The quality playing, as the quality menu names it. */
    qualityName: String,
    fullscreen: Boolean,
    playbackSpeed: Float,
    openPopover: OpenPopover,
    canPrev: Boolean,
    canNext: Boolean,
    /** Whether the server offers >1 rung — gates the quality gear (a single
     *  rung has nothing to switch to, matching TV/web). */
    hasQualities: Boolean,
    info: PlayInfo?,
    audioTracks: List<AudioTrack>,
    onPlayPause: () -> Unit,
    onSkipBack: () -> Unit,
    onSkipForward: () -> Unit,
    onToggleMute: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onVolumeDragStart: () -> Unit,
    onVolumeDragEnd: () -> Unit,
    onToggleCaptions: () -> Unit,
    onTogglePopover: (OpenPopover) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onToggleFullscreen: () -> Unit,
    onPrevEpisode: (() -> Unit)?,
    onNextEpisode: (() -> Unit)?,
    /** Opens the list of devices, on a tablet; null: no button. */
    onDevices: (() -> Unit)? = null,
) {
    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // LEFT cluster — web parity: just Play + Mute + Volume slider.
            // Skip ±10s buttons removed: web doesn't have them (it uses
            // scrubber drag/click for seek). On a touch tablet the
            // scrubber is already large enough to seek precisely.
            ChromeButton(
                icon = if (isPlaying) Lucide.Pause else Lucide.Play,
                onClick = onPlayPause,
                name = PlayerButtons.playPause(isPlaying),
                variant = ChromeBtnVariant.Neutral,
            )
            // Compact volume: just the icon by default; tapping it reveals
            // the slider inline (and keeps the chrome from auto-hiding because
            // a popover is "open"). Drag the slider to 0 to mute. This frees
            // the horizontal space the always-on slider used to take.
            ChromeButton(
                icon = if (muted || volume == 0f) Lucide.VolumeX else Lucide.Volume2,
                onClick = { onTogglePopover(OpenPopover.VOLUME) },
                name = PlayerButtons.volume(muted, volume),
                variant = if (openPopover == OpenPopover.VOLUME) ChromeBtnVariant.Accent else ChromeBtnVariant.Neutral,
            )
            AnimatedVisibility(
                visible = openPopover == OpenPopover.VOLUME,
                enter = fadeIn() + expandHorizontally(expandFrom = Alignment.Start),
                exit = fadeOut() + shrinkHorizontally(shrinkTowards = Alignment.Start),
            ) {
                VolumeSlider(
                    volume = if (muted) 0f else volume,
                    onVolumeChange = onVolumeChange,
                    onDragStart = onVolumeDragStart,
                    onDragEnd = onVolumeDragEnd,
                )
            }
            Spacer(Modifier.weight(1f))
            // RIGHT cluster: Audio-language chip, Captions, Speed, Prev/Next
            // (only when this is an episode with siblings), Info, Fullscreen.
            // Per web's PlayerPage.tsx L2944: chip text is the currently
            // SELECTED audio track's language code (3-letter uppercase).
            // Tap → opens AudioMenuCard (only renders when >1 track,
            // matching web's `info.audio_tracks.length > 1` gate at L2937).
            val activeAudio = audioTracks.firstOrNull { it.selected }
                ?: audioTracks.firstOrNull()
            val audioChipText = activeAudio?.language
                ?: info?.audioTracks?.firstOrNull { it.default }?.language
                ?: info?.audioTracks?.firstOrNull()?.language
            if (!audioChipText.isNullOrBlank()) {
                // Chip is always tappable when any audio track exists —
                // single-track files still get a menu (just one entry).
                // This is more discoverable than web's >1-track gate and
                // lets the user confirm "the only audio is JAP".
                AudioLangChip(
                    language = audioChipText,
                    // The track as the audio menu names it, else its language.
                    name = PlayerButtons.audio(activeAudio?.label ?: languageName(audioChipText)),
                    enabled = audioTracks.isNotEmpty(),
                    onClick = { onTogglePopover(OpenPopover.AUDIO) },
                    accent = openPopover == OpenPopover.AUDIO,
                )
            }
            if (subtitlesButton) {
                ChromeButton(
                    icon = Lucide.Captions,
                    onClick = onToggleCaptions,
                    name = PlayerButtons.subtitles(subtitleOn),
                    variant = if (captionsOn || openPopover == OpenPopover.CAPTIONS) {
                        ChromeBtnVariant.Accent
                    } else {
                        ChromeBtnVariant.Neutral
                    },
                )
            }
            ChromeButton(
                icon = Lucide.Gauge,
                onClick = { onTogglePopover(OpenPopover.SPEED) },
                name = PlayerButtons.speed(playbackSpeed),
                variant = if (openPopover == OpenPopover.SPEED) ChromeBtnVariant.Accent else ChromeBtnVariant.Neutral,
            )
            // Quality gear — only when the menu has more than one row
            // (qualityMenuRows: one name is nothing to switch to). Opens QualityMenuCard via the shared
            // popover state. Mirrors TV's onQuality gate + Settings2 icon.
            if (hasQualities) {
                ChromeButton(
                    icon = Lucide.Settings2,
                    onClick = { onTogglePopover(OpenPopover.QUALITY) },
                    name = PlayerButtons.quality(qualityName),
                    variant = if (openPopover == OpenPopover.QUALITY) ChromeBtnVariant.Accent else ChromeBtnVariant.Neutral,
                )
            }
            // Prev/Next chevrons HIDE entirely when no sibling exists
            // (movies, first/last episode). Web does the same — the
            // chevrons only render when `siblingEpisodes` resolves a
            // prev/next neighbour.
            if (canPrev && onPrevEpisode != null) {
                ChromeButton(
                    icon = Lucide.ChevronLeft,
                    onClick = onPrevEpisode,
                    name = PlayerButtons.previousEpisode,
                    variant = ChromeBtnVariant.Neutral,
                )
            }
            if (canNext && onNextEpisode != null) {
                ChromeButton(
                    icon = Lucide.ChevronRight,
                    onClick = onNextEpisode,
                    name = PlayerButtons.nextEpisode,
                    variant = ChromeBtnVariant.Neutral,
                )
            }
            onDevices?.let { ChromeButton(icon = Lucide.MonitorSmartphone, onClick = it, name = PlayerButtons.devices) }
            // Info button — the dialog itself is rendered at the Chrome
            // root (above the bottom strip) so it can fill the screen
            // and stack above everything else. No popover anchored here.
            ChromeButton(
                icon = Lucide.Info,
                onClick = { onTogglePopover(OpenPopover.INFO) },
                name = PlayerButtons.info,
                variant = if (openPopover == OpenPopover.INFO) ChromeBtnVariant.Accent else ChromeBtnVariant.Neutral,
            )
            ChromeButton(
                icon = if (fullscreen) Lucide.Minimize else Lucide.Maximize,
                onClick = onToggleFullscreen,
                name = PlayerButtons.fullscreen(fullscreen),
                variant = ChromeBtnVariant.Neutral,
            )
        }
    }
}

/**
 * Horizontal volume slider — 96dp wide, 4dp bar. Drag with
 * detectHorizontalDragGestures (same pattern as scrubber so consumption
 * semantics match) + tap-to-set. Hoists isDragging up so auto-hide
 * suspends while the user drags.
 */
@Composable
private fun VolumeSlider(
    volume: Float,
    onVolumeChange: (Float) -> Unit,
    onDragStart: () -> Unit,
    onDragEnd: () -> Unit,
) {
    val density = LocalDensity.current
    BoxWithConstraints(
        modifier = Modifier
            .width(88.dp)
            .height(20.dp),
    ) {
        val widthPx = with(density) { maxWidth.toPx() }
        val filledDp = with(density) { (widthPx * volume.coerceIn(0f, 1f)).toDp() }
        // Smaller thumb than the scrubber's — 12dp white + 2dp blue ring.
        val thumbSize = 12.dp
        val thumbCenterX = with(density) { (widthPx * volume.coerceIn(0f, 1f)).toDp() }
        val thumbOffsetX = thumbCenterX - thumbSize / 2
        Box(
            modifier = Modifier
                .matchParentSize()
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            onDragStart()
                            onVolumeChange((offset.x / widthPx).coerceIn(0f, 1f))
                        },
                        onDragEnd = { onDragEnd() },
                        onDragCancel = { onDragEnd() },
                    ) { change, _ ->
                        onVolumeChange((change.position.x / widthPx).coerceIn(0f, 1f))
                        change.consume()
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { offset ->
                        onVolumeChange((offset.x / widthPx).coerceIn(0f, 1f))
                    })
                },
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(TRACK_UNPLAYED),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(filledDp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(0xFF58A6FF)),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = thumbOffsetX)
                    .size(thumbSize)
                    .clip(CircleShape)
                    .background(Color.White)
                    .border(BorderStroke(2.dp, Color(0xFF58A6FF)), CircleShape),
            )
        }
    }
}

internal enum class ChromeBtnVariant { Neutral, Primary, Accent }

/** One of the player's round buttons: its icon, and for a screen reader its
 *  [name] - what it does - and its state ([PlayerButtons]); a button. */
@Composable
internal fun ChromeButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    name: PlayerButtonName,
    variant: ChromeBtnVariant = ChromeBtnVariant.Neutral,
    enabled: Boolean = true,
) {
    // Nothing translucent over a picture: the surface colour, solid, with
    // a light icon; on (a menu open), the accent with a dark one.
    val onFill = enabled && variant != ChromeBtnVariant.Neutral
    val bg = if (onFill) ChinoCloudBlue else ChinoSurfaceHi
    val tint = when {
        !enabled -> ChinoDim
        onFill -> ChinoOnFill
        else -> Color.White
    }
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                role = androidx.compose.ui.semantics.Role.Button,
                onClick = onClick,
            )
            .semantics {
                contentDescription = name.name
                name.state?.let { stateDescription = it }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** Compact pill chip showing the current audio track's language as its ISO
 *  639-2/T code (e.g. "ENG", "DEU", "JPN"), "—" for a film without dialogue
 *  (zxx), or "Audio" for a track that names no language ("und", or no tag) —
 *  [audioChipLabel], as chino-web's audio chip reads. To a screen reader a
 *  button like the others round it: named "audio", its value the track
 *  playing as the audio menu names it ([name]), never the code. When
 *  `enabled` (the player lists its tracks), tapping the chip opens the
 *  AudioMenuCard via the shared OpenPopover state; before, the same chip,
 *  a button that can't be pressed yet.
 *
 *  One node for a screen reader, as the round buttons are: the code's text
 *  is no node of its own under it. A button with a node inside is handed to
 *  Android as a nameless clickable view, its name and its role each on a
 *  node of their own below it - so the chip clears what is inside it and
 *  says its name itself. */
@Composable
private fun AudioLangChip(
    language: String,
    name: PlayerButtonName,
    enabled: Boolean,
    accent: Boolean,
    onClick: () -> Unit,
) {
    val label = audioChipLabel(language)
    // Solid over the picture: the surface colour, the accent while its menu
    // is open (with a dark label).
    val bg = if (accent) ChinoCloudBlue else ChinoSurfaceHi
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                role = androidx.compose.ui.semantics.Role.Button,
                onClick = onClick,
            )
            // The code is what the eye reads; the name says the track. The
            // click and the role above it stay; what is inside goes.
            .clearAndSetSemantics {
                contentDescription = name.name
                name.state?.let { stateDescription = it }
            }
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            color = if (accent) ChinoOnFill else Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            // Drawn, never read: no node anywhere says the code.
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/** Inline audio-track selector — mirrors chino-web's audio menu at
 *  PlayerPage.tsx L2946-2962. Header "audio", lowercase as its items; the
 *  picked row blue behind a small filled dot ([PickedDot]); each row
 *  renders the track's label and a dimmed format line (`E-AC-3 · 5.1`).
 *  Labels wrap freely so long titles like "Original Japanese theatrical
 *  mono (unfiltered)" stay legible. A track Media3 cannot play here is
 *  listed, greyed, and not picked. */
@Composable
private fun AudioMenuCard(tracks: List<AudioTrack>, onSelect: (AudioTrack) -> Unit) {
    Box(
        modifier = Modifier
            .width(320.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF161B22))
            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.1f)), RoundedCornerShape(8.dp))
            .padding(vertical = 4.dp),
    ) {
        val scroll = rememberScrollState()
        Column(modifier = Modifier.fillMaxWidth().fadeAtEnd(scroll).verticalScroll(scroll).selectableGroup()) {
            MenuHeader(title = "audio", trailing = null)
            if (tracks.isEmpty()) {
                Text(
                    text = "No audio tracks",
                    color = Color(0xFF8B949E),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            } else {
                tracks.forEach { t ->
                    val detail = if (t.playable) t.detail else listOfNotNull(t.detail, "Not available on this device").joinToString(" · ")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            // One choice: TalkBack says which row is picked.
                            .selectable(selected = t.selected, enabled = t.playable, role = androidx.compose.ui.semantics.Role.RadioButton) { onSelect(t) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        PickedDot(selected = t.selected, modifier = Modifier.padding(top = 1.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = t.label,
                                color = when {
                                    t.selected -> Color(0xFF58A6FF)
                                    t.playable -> Color.White
                                    else -> Color.White.copy(alpha = 0.35f)
                                },
                                fontSize = 14.sp,
                                fontWeight = if (t.selected) FontWeight.SemiBold else FontWeight.Normal,
                                lineHeight = 18.sp,
                            )
                            if (detail != null) {
                                Text(
                                    text = detail,
                                    color = Color(0xFF8B949E),
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The subtitles menu (the design system's subtitles pattern): "off" first,
 * then the languages that matter here - the viewer's subtitle language, then
 * the other subtitle languages the server is set up for, or where it names
 * none the person's own ([subtitleMenu]) - and "more languages" with the
 * rest of a title's tracks, which opens below it: never every track.
 * Each language's tracks together, plain, for deaf and hard of hearing,
 * AI; two that read the same show once; the foreign-language parts are no row
 * (change 12.C4). One subtitle at a time: picking one replaces the
 * one on. "more languages" starts open where the one on is among them;
 * opened at the menu's foot, the menu scrolls so its first rows show, the
 * row that opened them above them. A title with no subtitles lists "off"
 * alone. Scrolls where it is long.
 */
@Composable
internal fun CaptionsMenuCard(
    tracks: List<SubtitleTrack>,
    subtitlePref: String,
    audioPref: String,
    serverLanguages: List<String>,
    onSelect: (SubtitleTrack?) -> Unit,
) {
    // The foreign-language parts showing are "off" to the menu.
    val anySelected = listedSubtitleOn(tracks) != null
    val menu = remember(tracks, subtitlePref, audioPref, serverLanguages) { subtitleMenuOf(tracks, subtitlePref, audioPref, serverLanguages) }
    var moreOpen by remember(menu) { mutableStateOf(menu.more.any { it.selected }) }
    // Opened by a tap: "more languages" and its first rows scrolled into the
    // menu's view - opened at its foot, they would wait under it.
    val moreInView = remember { BringIntoViewRequester() }
    var opened by remember(menu) { mutableIntStateOf(0) }
    LaunchedEffect(opened) {
        if (opened == 0) return@LaunchedEffect
        // Once the rows are laid out.
        withFrameNanos { }
        moreInView.bringIntoView()
    }
    Box(
        modifier = Modifier
            .width(320.dp)
            .heightIn(max = 420.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF161B22))
            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.1f)), RoundedCornerShape(8.dp))
            .padding(vertical = 4.dp),
    ) {
        val scroll = rememberScrollState()
        Column(modifier = Modifier.fillMaxWidth().fadeAtEnd(scroll).verticalScroll(scroll).selectableGroup()) {
            // Lowercase, as its items (the design system's subtitles).
            MenuHeader(title = "subtitles", trailing = null)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(selected = !anySelected, role = androidx.compose.ui.semantics.Role.RadioButton) { onSelect(null) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PickedDot(selected = !anySelected)
                Text(
                    text = "off",
                    color = if (!anySelected) Color(0xFF58A6FF) else Color.White,
                    fontSize = 14.sp,
                    fontWeight = if (!anySelected) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
            menu.top.forEach { t -> SubtitleRow(t, onSelect) }
            if (menu.more.isNotEmpty()) {
                // The row and the first ones it opens: what is scrolled into
                // view as it opens.
                Column(modifier = Modifier.fillMaxWidth().bringIntoViewRequester(moreInView)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                moreOpen = !moreOpen
                                if (moreOpen) opened++
                            }
                            .semantics {
                                role = androidx.compose.ui.semantics.Role.Button
                                stateDescription = if (moreOpen) "open" else "closed"
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PickedDot(selected = false)
                        Text(
                            text = "more languages",
                            color = Color.White,
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = if (moreOpen) Lucide.ChevronDown else Lucide.ChevronRight,
                            contentDescription = null,
                            tint = Color(0xFF8B949E),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    if (moreOpen) menu.more.take(MORE_LANGUAGES_IN_VIEW).forEach { t -> SubtitleRow(t, onSelect) }
                }
                if (moreOpen) menu.more.drop(MORE_LANGUAGES_IN_VIEW).forEach { t -> SubtitleRow(t, onSelect) }
            }
        }
    }
}

/** How many of the rows "more languages" opens are scrolled into view with
 *  it. */
private const val MORE_LANGUAGES_IN_VIEW = 3

/** One track of the subtitles menu: its box and its name. */
@Composable
private fun SubtitleRow(t: SubtitleTrack, onSelect: (SubtitleTrack?) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = t.selected, role = androidx.compose.ui.semantics.Role.RadioButton) { onSelect(t) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PickedDot(selected = t.selected)
        Text(
            text = t.label,
            color = if (t.selected) Color(0xFF58A6FF) else Color.White,
            fontSize = 14.sp,
            fontWeight = if (t.selected) FontWeight.SemiBold else FontWeight.Normal,
            // A long name ("English · for deaf and hard of hearing") wraps,
            // whole, rather than losing what tells the tracks apart.
            modifier = Modifier.weight(1f),
        )
    }
}

/** The mark of a single-choice menu's picked row (subtitles, audio,
 *  quality, speed): a small filled square before it - square like every
 *  shape of the design system (docs/chino playback) - in the accent blue
 *  its text takes; no checkbox, no check. The other rows keep its room, so
 *  every name starts in one line. */
@Composable
private fun PickedDot(selected: Boolean, modifier: Modifier = Modifier) {
    Box(modifier = modifier.width(16.dp).height(18.dp), contentAlignment = Alignment.CenterStart) {
        if (selected) {
            Box(modifier = Modifier.size(6.dp).background(Color(0xFF58A6FF)))
        }
    }
}

/** Shared menu header — "subtitles", "audio", "speed", "quality": in the
 *  mono face and lowercase, as the design system's voice writes a menu's
 *  heading; gray, optional right-aligned count. The rows stay in the body
 *  face. */
@Composable
private fun MenuHeader(title: String, trailing: String?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = Color(0xFF8B949E),
            style = cloud.nalet.chino.mobile.ui.theme.ChinoMono,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (trailing != null) {
            Text(
                text = trailing,
                color = Color(0xFF8B949E).copy(alpha = 0.7f),
                fontSize = 10.sp,
            )
        }
    }
}

/** Inline speed-rate selector. Rendered as a child of the bottom strip
 *  Column above the controls row, end-aligned to land under the Gauge
 *  button. Tappable rate entries fire `onSelect` then close via the
 *  shared `openPopover` state machine.
 *
 *  Width is FIXED at 180dp — without this, the inner clickable Row's
 *  `fillMaxWidth` would grow the Column to whatever the parent Row
 *  offers, defeating Arrangement.End and stretching the menu across
 *  the whole screen. */
@Composable
internal fun SpeedMenuCard(currentSpeed: Float, onSelect: (Float) -> Unit) {
    val rates = PLAYBACK_SPEEDS
    Box(
        modifier = Modifier
            .width(180.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF161B22))
            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.1f)), RoundedCornerShape(8.dp))
            .padding(vertical = 4.dp),
    ) {
        val scroll = rememberScrollState()
        Column(modifier = Modifier.fillMaxWidth().fadeAtEnd(scroll).verticalScroll(scroll).selectableGroup()) {
            MenuHeader(title = "speed", trailing = null)
            rates.forEach { r ->
                val active = (r == currentSpeed)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(selected = active, role = androidx.compose.ui.semantics.Role.RadioButton) { onSelect(r) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PickedDot(selected = active)
                    Text(
                        text = speedLabel(r),
                        color = if (active) Color(0xFF58A6FF) else Color.White,
                        fontSize = 14.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

/** Inline quality-rung selector — mirrors chino-web's quality menu
 *  (high/medium/low) + TV's PlayerControls quality submenu. Each row is
 *  the rung label (e.g. "1080p"); the active rung is blue. Selecting a
 *  rung fires [onSelect] which rebuilds the player at the new ?q= while
 *  preserving the live position. Fixed width like SpeedMenuCard so
 *  Arrangement.End places it under the gear instead of stretching. */
@Composable
internal fun QualityMenuCard(
    qualities: List<QualityRung>,
    currentQuality: String,
    onSelect: (String) -> Unit,
) {
    Box(
        modifier = Modifier
            .width(180.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF161B22))
            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.1f)), RoundedCornerShape(8.dp))
            .padding(vertical = 4.dp),
    ) {
        val scroll = rememberScrollState()
        Column(modifier = Modifier.fillMaxWidth().fadeAtEnd(scroll).verticalScroll(scroll).selectableGroup()) {
            MenuHeader(title = "quality", trailing = null)
            // The server's names as it gives them; the `q` it names alike
            // are one picture and one row - the first, the higher - on
            // while any of them plays.
            qualityMenuRows(qualities).forEach { (label, same) ->
                val rung = same.first()
                val active = same.any { it.name.equals(currentQuality, ignoreCase = true) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(selected = active, role = androidx.compose.ui.semantics.Role.RadioButton) { onSelect(rung.name) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PickedDot(selected = active)
                    Text(
                        text = label,
                        color = if (active) Color(0xFF58A6FF) else Color.White,
                        fontSize = 14.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

/** Auto-play-next countdown overlay. Bottom-center card with the
 *  remaining seconds, a "Play now" primary action, and a "Cancel" that
 *  suppresses the auto-fire for the rest of the episode. Mirrors web's
 *  Next-Episode countdown card; stays visible even when the chrome
 *  auto-hides (rendered outside the chrome's AnimatedVisibility). */
@Composable
internal fun AutoNextOverlay(
    secondsLeft: Int,
    onDismiss: () -> Unit,
    onPlayNow: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            modifier = Modifier
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = 96.dp, start = 16.dp, end = 16.dp)
                .widthIn(max = 420.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF161B22))
                .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.1f)), RoundedCornerShape(12.dp))
                .padding(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Up next",
                    color = Color(0xFF8B949E),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = "Playing next episode in ${secondsLeft}s",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0xFF58A6FF))
                            .clickable(onClick = onPlayNow)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text(text = "Play now", color = ChinoOnFill, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.1f))
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text(text = "Cancel", color = Color.White, fontSize = 14.sp)
                    }
                }
            }
        }
    }
}

/** "Next episode ▶" card shown over a still-playing post-credits preview (a
 *  next-episode teaser the analyzer mislabelled as a recap, or an explicit
 *  `preview`). Unlike [AutoNextOverlay] the teaser is NOT skipped — it plays
 *  underneath. When [secondsLeft] is non-null (autoPlayNext on) the card
 *  counts down and auto-advances at 0; Dismiss keeps the teaser playing.
 *  When null (autoPlayNext off) it's a plain manual button: tap advances,
 *  ignore lets the teaser play. Styled as the brand-blue counterpart of
 *  [SkipSegmentButton] with SQUARE corners per the nalet design system, so it
 *  reads as the same "there's an action here" affordance family as the TV. */
@Composable
private fun NextEpisodeCard(
    secondsLeft: Int?,
    onDismiss: () -> Unit,
    onPlayNext: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            modifier = Modifier
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = 96.dp, start = 16.dp, end = 16.dp)
                .widthIn(max = 420.dp)
                // Square corners (surface-2 fill, 1px border) per the DS —
                // never rounded.
                .background(Color(0xFF161B26))
                .border(BorderStroke(1.dp, Color(0xFF1F2633)), RectangleShape)
                .padding(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Up next",
                    color = Color(0xFF8B949E),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    // With a countdown, echo the credits card's wording; without
                    // it, invite the tap while the teaser keeps playing.
                    text = if (secondsLeft != null) {
                        "Playing next episode in ${secondsLeft}s"
                    } else {
                        "Preview playing — jump to the next episode"
                    },
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier
                            // Brand-blue primary action, square corners.
                            .background(Color(0xFF58A6FF))
                            .clickable(onClick = onPlayNext)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            // SkipForward while counting down (auto-advance
                            // intent), Play for the plain manual button.
                            imageVector = if (secondsLeft != null) Lucide.SkipForward else Lucide.Play,
                            contentDescription = null,
                            tint = ChinoOnFill,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "Next episode",
                            color = ChinoOnFill,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    // Dismiss only when a countdown is armed — nothing to cancel
                    // otherwise (the manual button already leaves the teaser
                    // playing when ignored).
                    if (secondsLeft != null) {
                        Box(
                            modifier = Modifier
                                .background(Color.White.copy(alpha = 0.1f))
                                .clickable(onClick = onDismiss)
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            Text(text = "Dismiss", color = Color.White, fontSize = 14.sp)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Full-screen Playback info dialog — mirrors chino-web's InfoOverlay at
 * PlayerPage.tsx L3230-3354. Sections, in order:
 *
 *   1. Mode badge ("Remux (stream-copy, repackaged into MP4)") + reason
 *      paragraph from PlayInfo.reason.
 *   2. Source file — Container / Video (codec + WxH) / Audio / Duration.
 *   3. Live pipeline — Effective mode badge / Quality / Encoder /
 *      Position / Buffered ahead / Element state.
 *   4. This device can decode — list of common codecs with green/red
 *      status dots, probed via [probeDeviceCodecs].
 *
 * Pipeline-switches timeline is omitted: the automatic recoveries
 * (PlaybackRecovery.kt — an on-the-fly title a rung down, a packaged one
 * retried in place) go to telemetry, not to a switch log here yet. Port
 * the TV's switchHistory state and add the section when they do.
 */
@Composable
private fun PlaybackInfoDialog(
    info: PlayInfo?,
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    isPlaying: Boolean,
    onClose: () -> Unit,
) {
    val codecs = remember { probeDeviceCodecs() }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xB3000000))
            .pointerInput(Unit) {
                detectTapGestures(onTap = { onClose() })
            },
        contentAlignment = Alignment.Center,
    ) {
        // Cap dialog at 85% viewport height (web: `max-h-[85vh] overflow-
        // y-auto`). The inner body Column owns the scroll, so overflowing
        // sections (long decode list, mode reason) scroll inside the card
        // instead of running past the bottom controls.
        val maxDialogHeight = maxHeight * 0.85f
        Box(
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .widthIn(max = 640.dp)
                .heightIn(max = maxDialogHeight)
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF161B22))
                .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.1f)), RoundedCornerShape(12.dp))
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { /* swallow taps inside dialog */ })
                },
        ) {
            Column {
                // Header: title + close X
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Playback info",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Medium,
                        style = ChinoHeading,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Lucide.X,
                            contentDescription = "Close",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(Color.White.copy(alpha = 0.1f)),
                )
                // Body — scrollable so even the densest probe list fits on
                // shorter screens.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    if (info != null) {
                        ModeBadgeBlock(mode = info.mode, reason = info.reason)
                        SourceFileSection(info = info)
                        LivePipelineSection(
                            info = info,
                            positionMs = positionMs,
                            durationMs = durationMs,
                            bufferedMs = bufferedMs,
                            isPlaying = isPlaying,
                        )
                    } else {
                        Text(
                            text = "Probing source file…",
                            color = Color(0xFF8B949E),
                            fontSize = 14.sp,
                        )
                    }
                    DecodeCapabilitiesSection(codecs = codecs)
                }
            }
        }
    }
}

/** Tinted pill matching chino-web's `modeColor`/`modeLabel` mapping. */
@Composable
private fun ModeBadgeBlock(mode: String?, reason: String?) {
    val (bg, border, fg) = modeColors(mode)
    val label = modeLabel(mode)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(bg)
                .border(BorderStroke(1.dp, border), RoundedCornerShape(999.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Text(text = label, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
        if (!reason.isNullOrBlank()) {
            Text(
                text = reason,
                color = Color(0xFFC9D1D9),
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
        }
    }
}

@Composable
private fun SourceFileSection(info: PlayInfo) {
    InfoSection(title = "Source file") {
        InfoDLRow("Container", info.container ?: "—")
        val videoLine = buildString {
            append(info.videoCodec ?: "—")
            if ((info.width ?: 0) > 0 && (info.height ?: 0) > 0) {
                append(" (${info.width}×${info.height})")
            }
        }
        InfoDLRow("Video", videoLine)
        InfoDLRow("Audio", info.audioCodec ?: "—")
        InfoDLRow("Duration", info.durationMs?.let { formatTime(it / 1000) } ?: "—")
    }
}

@Composable
private fun LivePipelineSection(
    info: PlayInfo,
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    isPlaying: Boolean,
) {
    val (bg, border, fg) = modeColors(info.mode)
    val bufferedAheadSec = ((bufferedMs - positionMs).coerceAtLeast(0L)) / 1000.0
    val elementState = if (isPlaying) "PLAYING" else "PAUSED"
    InfoSection(title = "Live pipeline") {
        // "Effective mode" row uses a tinted pill instead of plain text.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Effective mode",
                color = Color(0xFF8B949E),
                fontSize = 13.sp,
                modifier = Modifier.width(140.dp),
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(bg)
                    .border(BorderStroke(1.dp, border), RoundedCornerShape(999.dp))
                    .padding(horizontal = 10.dp, vertical = 2.dp),
            ) {
                Text(text = modeLabel(info.mode), color = fg, fontSize = 11.sp)
            }
        }
        when (info.mode?.lowercase()) {
            "transcode" -> {
                InfoDLRow("Encoder", info.encoder ?: "libx264")
                InfoDLRow("Video target", "H.264")
                InfoDLRow("Audio target", "AAC stereo")
            }
            else -> {
                InfoDLRow("Quality", "Direct (${info.videoCodec?.uppercase() ?: "?"})")
                InfoDLRow("Encoder", "None — source bytes pass through unmodified")
            }
        }
        val position = "${formatTime(positionMs / 1000)} / " +
            (info.durationMs?.let { formatTime(it / 1000) }
                ?: formatTime(durationMs / 1000))
        InfoDLRow("Position", position)
        InfoDLRow(
            "Buffered ahead",
            if (bufferedAheadSec > 0) "${"%.1f".format(bufferedAheadSec)}s" else "—",
        )
        InfoDLRow("Element state", elementState)
    }
}

@Composable
private fun DecodeCapabilitiesSection(codecs: List<DeviceCodecProbe>) {
    InfoSection(title = "This device can decode") {
        // Two-column grid — pair up codecs by index.
        val pairs = codecs.chunked(2)
        pairs.forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                row.forEach { c ->
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (c.supported) Color(0xFF34D399) else Color(0xFFFB7185)),
                        )
                        Text(
                            text = c.label,
                            color = if (c.supported) Color(0xFFC9D1D9) else Color(0xFF8B949E),
                            fontSize = 13.sp,
                        )
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "When the source file uses a codec the device can't decode, " +
                "katalog-stream re-encodes it on the fly to H.264 + AAC inside a " +
                "fragmented MP4.",
            color = Color(0xFF8B949E),
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
    }
}

@Composable
private fun InfoSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // The web's h3, in the heading face.
        Text(
            text = title,
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            style = ChinoHeading,
        )
        content()
    }
}

@Composable
private fun InfoDLRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(text = label, color = Color(0xFF8B949E), fontSize = 13.sp, modifier = Modifier.width(140.dp))
        Text(text = value, color = Color(0xFFC9D1D9), fontSize = 13.sp, modifier = Modifier.weight(1f))
    }
}

/** Web's modeLabel table — used both by the badge above the dialog body
 *  and the Live pipeline "Effective mode" pill. */
private fun modeLabel(mode: String?): String = when (mode?.lowercase()) {
    "passthrough" -> "Passthrough (no transcode)"
    "remux" -> "Remux (stream-copy, repackaged into MP4)"
    "transcode" -> "Transcode (re-encoding required)"
    "packaged" -> "Packaged (pre-segmented CMAF on disk, no ffmpeg)"
    else -> mode?.replaceFirstChar { it.uppercase() } ?: "Unknown"
}

/** Web's modeColor table → Compose (bg, border, fg). */
private fun modeColors(mode: String?): Triple<Color, Color, Color> = when (mode?.lowercase()) {
    "passthrough", "packaged" -> Triple(
        Color(0x3334D399), Color(0x6634D399), Color(0xFF6EE7B7),
    )
    "remux" -> Triple(
        Color(0x33F59E0B), Color(0x66F59E0B), Color(0xFFFCD34D),
    )
    "transcode" -> Triple(
        Color(0x33F43F5E), Color(0x66F43F5E), Color(0xFFFDA4AF),
    )
    else -> Triple(
        Color(0x33FFFFFF), Color(0x66FFFFFF), Color(0xFFC9D1D9),
    )
}

/** Mirrors chino-web's CODEC_PROBES → probeClientCodecs. On Android we
 *  consult MediaCodecList (REGULAR_CODECS includes platform default
 *  decoders) instead of MSE.isTypeSupported. */
private data class DeviceCodecProbe(val label: String, val supported: Boolean)

private fun probeDeviceCodecs(): List<DeviceCodecProbe> {
    val probes = listOf(
        "H.264 (AVC)" to "video/avc",
        "H.265 (HEVC)" to "video/hevc",
        "VP9" to "video/x-vnd.on2.vp9",
        "AV1" to "video/av01",
        "AAC" to "audio/mp4a-latm",
        "MP3" to "audio/mpeg",
        "Opus" to "audio/opus",
        "AC-3" to "audio/ac3",
        "E-AC-3" to "audio/eac3",
        "DTS" to "audio/vnd.dts",
    )
    return runCatching {
        val list = android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS)
        val supportedMimes = list.codecInfos
            .filter { !it.isEncoder }
            .flatMap { it.supportedTypes.toList() }
            .map { it.lowercase() }
            .toSet()
        probes.map { (label, mime) -> DeviceCodecProbe(label, mime.lowercase() in supportedMimes) }
    }.getOrElse { probes.map { (label, _) -> DeviceCodecProbe(label, false) } }
}

/** Mirrors chino-androidtv segment palette (kept similar so the TV and
 *  mobile read as the same app). */
private fun segmentColor(kind: String): Color = when (kind.lowercase()) {
    "intro" -> Color(0xFFE3B341)
    "credits" -> Color(0xFFF59E0B)
    "recap" -> Color(0xFF8B5CF6)
    "chapter" -> Color(0xFFFFFFFF)
    else -> Color(0xFFFFFFFF)
}

/** Paused, as up next's countdown asks: set not to play, by the person or
 *  another device. A player that waits for its stream is still set to play. */
internal fun Player.pausedByViewer(): Boolean = !playWhenReady

/** While [player] plays a title - in picture in picture too - the app is
 *  not away: the account lock's 15 minutes count from the last second it
 *  played ([cloud.nalet.chino.mobile.ui.auth.AwayClock]). As the title
 *  plays to its end, the lock hears it is over
 *  ([cloud.nalet.chino.mobile.ui.auth.TitleOver]). */
@Composable
internal fun PlayingIsNotAway(player: Player) {
    val container = LocalAppContainer.current
    LaunchedEffect(player) {
        while (true) {
            if (player.isPlaying) container.awayClock.playing()
            delay(1_000)
        }
    }
    DisposableEffect(player) {
        val ends = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) container.titleOver.ended()
            }
        }
        player.addListener(ends)
        onDispose { player.removeListener(ends) }
    }
}
