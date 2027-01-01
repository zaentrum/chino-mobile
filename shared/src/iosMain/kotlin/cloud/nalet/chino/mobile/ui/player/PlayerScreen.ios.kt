package cloud.nalet.chino.mobile.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.core.screen.ScreenKey
import cafe.adriel.voyager.core.screen.uniqueScreenKey
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cloud.nalet.chino.mobile.IosSystemChrome
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.currentTimeMillis
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.AppSettings
import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.api.PlayInfo
import cloud.nalet.chino.mobile.data.api.Segment
import cloud.nalet.chino.mobile.data.api.TrackInfo
import cloud.nalet.chino.mobile.data.api.artworkUrl
import cloud.nalet.chino.mobile.data.devices.AskedBy
import cloud.nalet.chino.mobile.data.devices.AskedControls
import cloud.nalet.chino.mobile.data.devices.AskedPlayer
import cloud.nalet.chino.mobile.data.devices.SAVE_WAIT_MS
import cloud.nalet.chino.mobile.data.devices.Stands
import cloud.nalet.chino.mobile.data.play.PlaySession
import cloud.nalet.chino.mobile.data.play.SessionState
import cloud.nalet.chino.mobile.feedback.withoutQuotedAnswers
import cloud.nalet.chino.mobile.ui.feedback.BugReportDialog
import cloud.nalet.chino.mobile.ui.devices.remoteCaps
import cloud.nalet.chino.mobile.ui.shell.MainShellScreen
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationState
import platform.UIKit.UIDevice

/**
 * iOS PlayerScreen: AVPlayer on an AVPlayerLayer, under the Android player's
 * Compose chrome. Same master URL (/play/master.m3u8?stream=&caps=&q=, with
 * the iOS caps), same resume (the saved position, never overwritten with one
 * the player did not play), the same up-next countdown, skip pill, audio,
 * subtitle and quality menus. Subtitles are drawn by an overlay from the
 * sidecar / embedded cue files, as AVPlayer cannot side-load WebVTT. Playback
 * keeps going in the background and in picture in picture, with Now Playing
 * and the remote commands.
 *
 * Extra mode ([extraId], [PlayerMode.Extra]): one of the title's extras — its
 * trailer — in this same player, chrome and menus: its master from the title's
 * detail ([loadExtraPlayback]), the quality ladder read off it, its subtitles
 * the master's (AVPlayer draws them), from the head with sound. Nothing of the
 * title's is read or written — no progress, watched, segments, trickplay,
 * sidecars, episodes or prewarm, and of the telemetry one trailer_play. The
 * screen closes at the end; a master that is not there says "Trailer not
 * available" with the title's link.
 */
/** The session of the player that went on to the next episode, for the
 *  screen that takes its place. */
private val handedSession = HandedSession()

actual class PlayerScreen actual constructor(
    private val itemId: String,
    private val fromStart: Boolean,
    private val resumeSec: Int,
    private val extraId: String?,
) : Screen {
    override val key: ScreenKey = uniqueScreenKey

    internal actual var opening: PlayerOpening? = null

    internal actual var ordered: Boolean = false

    internal actual fun anew() = PlayerScreen(itemId, fromStart, resumeSec, extraId).also { it.followsSettings = followsSettings }

    internal actual var followsSettings: Boolean = false

    @Composable
    actual override fun Content() {
        val container = LocalAppContainer.current
        val nav = LocalNavigator.currentOrThrow
        val closeGuard = LocalAutoCloseGuard.current
        // The account signed in as the player opens: what it writes goes to
        // that account, and nothing once another is signed in.
        val openedFor = remember { container.accountStore.snapshotBlocking().activeAccount?.id }
        var loadAttempt by remember { mutableStateOf(0) }
        // What this opening of the title plays by, over every load of it.
        val playChoice = remember(itemId) { PlayChoice() }
        // The picks this play holds, over every load of it (change 11.C56),
        // and whether it starts by the title's kept ones.
        val picks = remember(itemId) { HeldPicks() }
        val readPicks = extraId == null && readsPicks(followsSettings, resumeSec, opened = opening != null)
        var state by remember { mutableStateOf<IosPlayState?>(null) }
        var loadError by remember { mutableStateOf<String?>(null) }
        var reportDraft by remember { mutableStateOf<String?>(null) }
        // The play session: opened before anything of the title is streamed,
        // kept across the episodes, ended as the player is left.
        val play = remember {
            PlayerSession(
                open = { id, extra, hidden -> container.playSessions.play(id, extra, hidden) },
                handed = handedSession.take(itemId),
            )
        }
        DisposableEffect(play) { onDispose { play.end() } }
        val session by play.session.collectAsState()
        val sessionState = session?.state?.collectAsState()?.value
        // In the background a paused player says nothing; back in front, it
        // asks at once whether its session still stands.
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) { play.away(true) }
        LifecycleEventEffect(Lifecycle.Event.ON_START) { play.away(false) }
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { session?.checkSoon() }
        // An extra that is not there: gone from the detail, or its master
        // answers 404 (at the load, or once playing).
        var notAvailable by remember { mutableStateOf<ExtraPlayback.NotAvailable?>(null) }
        // Back, the panels and an extra's end close it the same way — an
        // extra's end and a Back can come together — and only while the
        // player is the screen on top. The guard hears how: closed by itself,
        // the page it returns to holds off Back and taps for a moment — its
        // Back sits where the player's does; closed by the viewer, nothing
        // (AutoCloseGuard).
        val closeAs: (PlayerClose) -> Unit = { how ->
            if (nav.lastItem === this@PlayerScreen) {
                closeGuard.playerClosed(how)
                nav.pop()
            }
        }
        val close: () -> Unit = { closeAs(PlayerClose.ByViewer) }
        val closeByItself: () -> Unit = { closeAs(PlayerClose.ByItself) }

        // Opened for another device's start that is over: nothing is started by
        // it.
        val order = opening?.order
        if (remember { ordered && (order == null || opening?.dead == true) }) {
            LaunchedEffect(Unit) { closeByItself() }
            return
        }

        LaunchedEffect(itemId, fromStart, resumeSec, extraId, loadAttempt) {
            state = null
            loadError = null
            notAvailable = null
            try {
                val opening = if (order == null) {
                    play.of(itemId, extraId)
                } else {
                    play.of(itemId, extraId) { hidden ->
                        container.playSessions.play(itemId, extraId, hidden, from = this@PlayerScreen.opening?.from)
                    }
                }
                // Stopped while it waited, or not this account's title:
                // nothing of it is asked for.
                when (opening.settled()) {
                    is SessionState.Stopped, SessionState.Missing, SessionState.Closed, SessionState.Moved -> return@LaunchedEffect
                    else -> Unit
                }
                // An extra: the title's detail and the extra's master, and
                // nothing else of the server's (PlayerMode.Extra), signed with
                // a token that outlives the extra.
                val extra = extraId?.let { id ->
                    val load = loadExtraPlayback(
                        api = container.chinoApi,
                        apiBase = container.config.apiBaseUrl,
                        streamToken = extraSigner({ opening.pass() }, container.streamTokenManager::validFor),
                        caps = CodecCaps.queryParam,
                        itemId = itemId,
                        extraId = id,
                    )
                    when (load) {
                        is ExtraPlayback.Ready -> load
                        is ExtraPlayback.NotAvailable -> {
                            notAvailable = load
                            // Its screen plays nothing, said also from the
                            // background, where it isn't drawn.
                            play.session.value?.rest()
                            return@LaunchedEffect
                        }
                    }
                }
                val loaded = loadPlayState(container, playChoice, itemId, fromStart, resumeSec, extraId, extra, opening.pass(), picks, readPicks)
                state = loaded
                // The scrub previews once the player is up, not before it: a
                // title's thumbnails.vtt can take chino-stream many seconds
                // (21 s for Big Buck Bunny's), and the player waited for them
                // to start at all. Until they land the scrubber shows the
                // time alone.
                val cues = loadTrickplay(container, loaded, opening)
                if (cues.isNotEmpty()) state = state?.copy(trickplayCues = cues)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The report dialog shows it: without an answer it quotes.
                loadError = withoutQuotedAnswers(e.message ?: e::class.simpleName.orEmpty())
                play.session.value?.rest()
            }
        }

        // Another device of the account's asks the player up for what the
        // buttons do, and who asked for what it shows: the next title's player
        // takes the latter over from the one that was asked for it.
        val fromDevice = remember { mutableStateOf(container.askedPlayers.carriedFrom(itemId, openedFor)) }
        val surface = remember { AskedSurface() }
        val asked = remember {
            object : AskedPlayer {
                override val account = openedFor

                override fun covered() = reportDraft != null || surface.covered() || nav.lastItem !== this@PlayerScreen

                // Nothing is downloaded on iOS.
                override fun download() = false

                override fun controls(): AskedControls? {
                    val held = play.session.value?.state?.value
                    val plays = state != null && notAvailable == null && loadError == null &&
                        held !is SessionState.Busy && held !is SessionState.Stopped && held != SessionState.Missing
                    return surface.controls().takeIf { plays }
                }

                // An ask is no way around the limit of streams, a stopped
                // stream or a title that is gone.
                override fun whyNone(): String {
                    val held = play.session.value?.state?.value
                    return when {
                        held is SessionState.Busy -> "too_many_streams"
                        held is SessionState.Stopped -> "session_ended"
                        held == SessionState.Missing || notAvailable != null || surface.gone() -> "title_not_found"
                        else -> "not_now"
                    }
                }

                override fun stop(): Int? {
                    val at = surface.controls()?.positionMs()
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
                        notAvailable != null || surface.gone() -> "title_not_found"
                        loadError != null || (state != null && surface.failed()) -> "cannot_play"
                        else -> null
                    }
                },
                up = { surface.controls().takeIf { state != null } },
                ready = { surface.loaded() },
                tracks = { state?.info?.audioTracks.orEmpty() },
                moreTracks = {
                    runCatching { container.chinoApi.playInfo(itemId, caps = remoteCaps(CodecCaps.queryParam)).audioTracks }.getOrDefault(emptyList())
                },
                keep = { atMs -> withTimeoutOrNull(SAVE_WAIT_MS) { surface.save(atMs)?.join() } },
            )
        }
        val pending = orderPending(order, startedPlayer) { play.session.value }
        LaunchedEffect(pending) { if (!pending) ordered = false }
        LeaveWhenMoved(session) {
            surface.giveUp()
            play.letGo()
            closeByItself()
        }
        // The title moves to another device from here.
        val devices = playerDevices(
            itemId = itemId,
            extraId = extraId,
            title = { surface.leaving() },
            session = { (play.session.value?.state?.value as? SessionState.Open)?.id },
            movedNot = {},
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

        val ready = state
        val missing = notAvailable
        // Under a start nothing of the player is read out, or shown.
        Box(modifier = Modifier.fillMaxSize().then(if (pending) Modifier.clearAndSetSemantics {} else Modifier)) { when {
            // Stopped by an admin, or from another device: said, and nothing
            // starts it again.
            sessionState is SessionState.Stopped -> StreamStoppedScreen(stopped = sessionState, onBack = close)
            sessionState == SessionState.Missing -> TitleGoneScreen(onBack = close)
            missing != null -> ExtraNotAvailable(title = missing.title, link = missing.link, onBack = close)
            loadError != null -> PlaybackFailurePanel(
                title = "Playback failed",
                label = "The server didn't answer the player. Try again in a moment.",
                onRetry = {
                    fromDevice.value = null
                    loadAttempt += 1
                },
                onBack = close,
                onReport = { reportDraft = loadError },
            )
            ready == null -> PlayerLoading()
            else -> IosPlaybackSurface(
                state = ready,
                picks = picks,
                again = opening?.again,
                held = { opening?.held == true },
                openedFor = openedFor,
                asked = surface,
                devices = devices,
                fromDevice = fromDevice,
                onPlays = { container.askedPlayers.says(asked, it) },
                onBack = close,
                onHome = { nav.replaceAll(MainShellScreen()) },
                // Replace, so back from the next episode does not walk the chain.
                onSwitchItem = { id ->
                    handedSession.hand(id, play.handOn())
                    nav.replace(PlayerScreen(itemId = id, fromStart = true).also { it.followsSettings = true })
                },
                onExtraMissing = {
                    notAvailable = ExtraPlayback.NotAvailable(title = ready.extra?.item?.title, link = ready.extra?.link)
                },
                onEnded = closeByItself,
                session = { play.session.value },
                waiting = sessionState is SessionState.Busy,
                starting = pending,
            )
        } }
        if (pending && order != null) {
            StartingHere(order)
            return
        }
        // At the limit of streams: where the account plays, over the
        // loading or the player paused.
        val held = session
        if (sessionState is SessionState.Busy && held != null) {
            PlayingElsewhereDialog(busy = sessionState, stop = held::stopOther, onCancel = close)
        }
        reportDraft?.let { tech ->
            BugReportDialog(
                screenshot = null,
                context = buildMap {
                    put("screen", "player")
                    put("itemId", itemId)
                    extraId?.let { put("extraId", it) }
                },
                initialDescription = "Playback failed while watching this item.\n\n--- technical details ---\n$tech",
                onDismiss = { reportDraft = null },
            )
        }
    }
}

/** Everything the surface needs, fetched before it mounts. */
internal data class IosPlayState(
    val itemId: String,
    /** An episode's show: its watched mark is sent in turn with the show's. */
    val showId: String?,
    val apiBase: String,
    val streamToken: String,
    val caps: String,
    val title: String,
    val info: PlayInfo?,
    val quality: QualityLadder,
    /** Where playback starts, whole seconds ([resumeStartSec]). */
    val startSec: Int,
    /** Whether this session may write its position ([mayWriteProgress]). */
    val writable: Boolean,
    val durationMs: Long,
    val segments: List<Segment>,
    val subtitles: List<SubtitleChoice>,
    val defaultSubtitleId: String?,
    /** The audio /play/info lists that should play first (Settings). */
    val preferredAudio: TrackInfo?,
    val prevEpisodeId: String?,
    val nextEpisodeId: String?,
    val nextEpisodeTitle: String?,
    val trickplayCues: List<TrickplayCue>,
    val artworkUrl: String?,
    /** What it plays, a title or one of its extras: what it reads and
     *  writes ([PlayerMode]). */
    val mode: PlayerMode,
    /** The extra it plays in extra mode; null for a title. */
    val extraId: String?,
    /** The extra's master and what was read off it; null for a title. */
    val extra: ExtraPlayback.Ready?,
    /** Settings' subtitle and audio languages as playback started: the
     *  default rule for an extra's subtitles, known once its item is. */
    val subtitlePref: String,
    val audioPref: String,
) {
    /** The master at [quality]: a title's ([buildMasterUrl]), else the
     *  extra's — `q` for a rung the viewer picked ([withQuality]). */
    fun masterUrl(quality: String): String =
        extra?.let { withQuality(it.masterUrl, quality) } ?: buildMasterUrl(apiBase, itemId, streamToken, quality, caps)
}

/** What the surface plays: [itemId], or its extra [extra] (loaded first,
 *  [loadExtraPlayback]), each request gated by the mode. */
private suspend fun loadPlayState(
    container: AppContainer,
    playChoice: PlayChoice,
    itemId: String,
    fromStart: Boolean,
    resumeSec: Int,
    extraId: String?,
    extra: ExtraPlayback.Ready?,
    /** The session's pass, null without one. */
    sessionsPass: String?,
    picks: HeldPicks,
    readPicks: Boolean,
): IosPlayState = coroutineScope {
    val mode = PlayerMode.of(extraId)
    val api = container.chinoApi
    val apiBase = container.config.apiBaseUrl
    val caps = CodecCaps.queryParam
    val handoff = !fromStart && resumeSec > 1
    // The saved position matters only when neither "from start" nor a
    // hand-off says where to begin. Null = it could not be read.
    // The title's kept picks come with its saved place (change 11.C56).
    val saved = async {
        val wantsPlace = !(fromStart || handoff)
        if (!mode.progress || !(wantsPlace || readPicks)) return@async null
        val answer = runCatching { api.getProgress(itemId) }.getOrNull()
        if (readPicks) picks.restore(answer?.tracks)
        answer?.positionSec?.takeIf { wantsPlace }
    }
    val info = async {
        if (mode.playInfo) runCatching { api.playInfo(itemId, caps = caps.ifEmpty { null }) }.getOrNull() else extra?.info
    }
    // The title's detail: an extra's came with its load (its poster is Now
    // Playing's).
    val item = async { extra?.item ?: runCatching { api.getItem(itemId) }.getOrNull() }
    val segments = async {
        if (mode.segments) runCatching { api.itemSegments(itemId).segments }.getOrDefault(emptyList()) else emptyList()
    }
    // An extra has no sidecars: its subtitles are its master's.
    val sidecars = async {
        if (mode.sidecarSubtitles) runCatching { api.itemSubtitles(itemId).subtitles }.getOrDefault(emptyList()) else emptyList()
    }
    val settings = container.playSettings(playChoice)

    val it = item.await()
    val playInfo = info.await()
    val seriesId = it?.parentId?.takeIf { mode.episodes }
    val seriesTitle = async { seriesId?.let { sid -> runCatching { api.getItem(sid).title }.getOrNull() } }
    val episodes = async {
        seriesId?.let { sid -> runCatching { api.seriesEpisodes(sid).seasons.flatMap { s -> s.episodes } }.getOrNull() }.orEmpty()
    }

    // An extra's length is its own, never the title's.
    val durationMs = playInfo?.durationMs ?: it?.durationMs?.takeIf { extra == null } ?: 0L
    val resume = ResumeInput(
        savedSec = saved.await(),
        durationSec = durationMs / 1000.0,
        startOver = fromStart || !mode.progress,
        handoffSec = if (handoff) resumeSec else -1,
    )
    val startSec = resumeStartSec(resume)
    // The session's links - its master, subtitles, scrub previews, artwork -
    // are built once, with a token that outlives what is left to play and
    // half an hour (forSession): one with less life left is replaced first.
    // An extra's came with it, where it isn't a session's pass.
    val token = linksToken(extra?.streamToken, sessionsPass) {
        container.streamTokenManager.forSession(it?.durationMs ?: playInfo?.durationMs, startSec * 1000L)
    }
    val subtitles = buildSubtitleChoices(itemId, sidecars.await(), playInfo?.subtitleTracks.orEmpty(), apiBase, token)
    val preferredAudio = playChoice.firstAudio(playInfo?.audioTracks.orEmpty())
    // The subtitle on at the start: the rule's for the audio that plays
    // first, a full track where it plays in another language, else
    // the forced one in the audio's (the controller follows the audio).
    val defaultSub = autoSubtitleChoice(
        subtitles,
        audioLang = preferredAudio?.language,
        subtitlePref = settings.preferredSubLang,
    )
    val flat = episodes.await()
    val idx = flat.indexOfFirst { e -> e.id == itemId }
    val next = if (idx in 0 until flat.size - 1) flat[idx + 1] else null
    IosPlayState(
        itemId = itemId,
        showId = seriesId,
        apiBase = apiBase,
        streamToken = token,
        caps = caps,
        title = extra?.heading ?: composePlayerTitle(it, seriesTitle.await()),
        info = playInfo,
        quality = qualityLadder(playInfo),
        startSec = startSec,
        writable = mode.progress && mayWriteProgress(resume),
        durationMs = durationMs,
        segments = segments.await(),
        subtitles = subtitles,
        defaultSubtitleId = defaultSub?.id,
        preferredAudio = preferredAudio,
        prevEpisodeId = if (idx > 0) flat[idx - 1].id else null,
        nextEpisodeId = next?.id,
        nextEpisodeTitle = next?.let { e ->
            val se = buildString {
                e.seasonNumber?.let { n -> append("S").append(n.toString().padStart(2, '0')) }
                e.episodeNumber?.let { n -> append("E").append(n.toString().padStart(2, '0')) }
            }
            if (se.isEmpty()) e.title else "$se · ${e.title}"
        },
        // Asked for once the player is up (loadTrickplay).
        trickplayCues = emptyList(),
        artworkUrl = artworkUrl(apiBase, it?.posterUrl ?: it?.backdropUrl, token),
        mode = mode,
        extraId = extraId,
        extra = extra,
        subtitlePref = settings.preferredSubLang,
        audioPref = settings.preferredAudioLang,
    )
}

/** The scrub previews of [state]'s title: packaged titles only (web's
 *  gate), nothing for an extra or when they cannot be read; asked for with
 *  [session]'s pass, else the stream token. */
private suspend fun loadTrickplay(container: AppContainer, state: IosPlayState, session: PlaySession): List<TrickplayCue> {
    if (!state.mode.trickplay || !state.info?.mode.equals("packaged", ignoreCase = true)) return emptyList()
    return runCatching { parseTrickplayVtt(container.chinoApi.trickplayVtt(state.itemId, session.pass() ?: state.streamToken)) }
        .onFailure { if ((it as? ApiStatusException)?.status == 410) session.checkSoon() }
        .getOrDefault(emptyList())
}

/** What the screen's surface gives another device's asks while it is there. */
private class AskedSurface {
    var controls: () -> AskedControls? = { null }
    var halt: () -> Unit = {}
    var covered: () -> Boolean = { false }

    /** The title's media isn't there. */
    var gone: () -> Boolean = { false }

    /** The player gave up. */
    var failed: () -> Boolean = { false }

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

@OptIn(ExperimentalForeignApi::class)
@Composable
private fun IosPlaybackSurface(
    state: IosPlayState,
    picks: HeldPicks,
    /** Where and how it stood before a start took its place. */
    again: Stands?,
    /** Whether it may not play yet: a start of another device loads it. */
    held: () -> Boolean,
    /** The account the player opened for ([IosPlaybackController]). */
    openedFor: String?,
    asked: AskedSurface,
    /** The person's other devices, where the title can go to one. */
    devices: PlayerDevices,
    /** Who asked for what it shows, for as long as the controls show. */
    fromDevice: MutableState<AskedBy?>,
    /** Whether it plays, as often as it looks. */
    onPlays: (Boolean) -> Unit,
    onBack: () -> Unit,
    onHome: () -> Unit,
    onSwitchItem: (String) -> Unit,
    /** The extra's master answered 404 once playing (extra mode). */
    onExtraMissing: () -> Unit,
    /** Playback reached the end of what closes there ([PlayerMode.closesAtEnd]). */
    onEnded: () -> Unit,
    /** The play session it streams in; null without one. */
    session: () -> PlaySession?,
    /** The limit of streams is being asked about: it waits. */
    waiting: Boolean,
    /** Another device's start is under way: a black page lies over it. */
    starting: Boolean,
) {
    val container = LocalAppContainer.current
    val settings by container.playbackSettings.current.collectAsState(initial = AppSettings())
    val c = remember { IosPlaybackController(state, container, openedFor, onSwitchItem, session, again, held, picks) }

    DisposableEffect(c) {
        c.onPlays = onPlays
        c.start()
        onDispose {
            c.release()
            onPlays(false)
        }
    }
    // An extra closes at its end; a title stays there (the up-next
    // countdown, the chrome).
    val ended = c.snapshot.ended
    LaunchedEffect(ended) { if (ended && state.mode.closesAtEnd) onEnded() }
    // Played to its end: for the account lock, the title is over (TitleOver).
    // AirPlay sends this same player's picture to the TV, so it is no other
    // title, and nothing is told of it.
    LaunchedEffect(ended) { if (ended) container.titleOver.ended() }
    var resume by remember { mutableStateOf(false) }
    LaunchedEffect(waiting) {
        if (waiting) {
            resume = c.engine.wantsPlay
            c.pause()
        } else if (resume) {
            resume = false
            c.play()
        }
    }
    // Every ~10 s while playing (and on pause, background and exit).
    LaunchedEffect(c) {
        while (isActive) {
            delay(10_000)
            if (c.snapshot.playing) c.saveProgress()
        }
    }
    // While a title plays - in the background and in picture in picture
    // too - the app is not away (the account lock's 15 minutes, AwayClock).
    LaunchedEffect(c) {
        while (isActive) {
            if (c.snapshot.playing) container.awayClock.playing()
            delay(1_000)
        }
    }
    // No frame within 20 s of an attempt: say so.
    LaunchedEffect(c.attempt) {
        while (isActive && !c.started && c.failure == null) {
            delay(1_000)
            c.checkStartup()
        }
    }
    // Asked for again with new links, where the ones it had were turned down.
    LaunchedEffect(c.activeSubtitleId, c.linkToken) { c.loadCues() }
    LaunchedEffect(c) { c.loadArtwork() }

    // UI-only state.
    var openPopover by remember { mutableStateOf(OpenPopover.NONE) }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubPreviewMs by remember { mutableStateOf(0L) }
    var volumeDragging by remember { mutableStateOf(false) }
    var reportDraft by remember { mutableStateOf<String?>(null) }
    var controlsTopPx by remember { mutableStateOf<Float?>(null) }

    // Chrome auto-hide: 4 s playing, 8 s paused; never mid-gesture or with a
    // menu open.
    var chromeVisible by remember { mutableStateOf(true) }
    var lastInteraction by remember { mutableStateOf(currentTimeMillis()) }
    val noteInteraction: () -> Unit = { lastInteraction = currentTimeMillis() }
    val playing = c.isPlaying
    LaunchedEffect(lastInteraction, playing, scrubbing, volumeDragging, openPopover, devices.shown.holdsControls) {
        chromeVisible = true
        if (scrubbing || volumeDragging || openPopover != OpenPopover.NONE || devices.shown.holdsControls) return@LaunchedEffect
        delay(if (playing) 4_000L else 8_000L)
        chromeVisible = false
        // Who asked is said for as long as the controls show.
        fromDevice.value = null
    }

    // ---- Binge: prewarm, up-next countdown, preview card (Android's rules) ----
    val positionMs = c.snapshot.positionMs
    val durationMs = c.durationMs
    val nextId = state.nextEpisodeId
    val atEndNow = atEnd(state.segments, positionMs, durationMs)
    val previewSegment = previewSegmentAt(state.segments, positionMs, hasNext = nextId != null)
    val skipSegment = skippableSegmentAt(state.segments, positionMs)
    val prewarmZone = inPrewarmZone(positionMs, creditsStartMs(state.segments), durationMs)

    var prewarmedFor by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(prewarmZone, nextId) {
        if (nextId == null || !prewarmZone || prewarmedFor == nextId) return@LaunchedEffect
        prewarmedFor = nextId
        c.prewarmNext(nextId)
    }

    val autoNext = remember { mutableStateOf<Int?>(null) }
    var autoNextSec by autoNext
    var autoNextDismissed by remember { mutableStateOf(false) }
    var advancing by remember { mutableStateOf(false) }
    val previewActive = previewSegment != null
    UpNextCountdown(
        left = autoNext,
        atEnd = atEndNow,
        previewActive = previewActive,
        nextId = nextId,
        autoPlayNext = settings.autoPlayNext,
        dismissed = autoNextDismissed,
        seconds = settings.countdownSec,
        // At its end the engine is set not to play too: that is no pause.
        paused = { !c.engine.wantsPlay && !c.snapshot.ended },
        playNext = { id ->
            if (!advancing) {
                advancing = true
                onSwitchItem(id)
            }
        },
    )
    // The next card's two buttons; the countdown advances on its own (above).
    val advance: () -> Unit = {
        fromDevice.value = null
        if (!advancing && nextId != null) {
            advancing = true
            onSwitchItem(nextId)
        }
    }
    val dismissNext: () -> Unit = {
        fromDevice.value = null
        autoNextDismissed = true
        autoNextSec = null
    }

    val unavailableNote = remember { "Not available on ${UIDevice.currentDevice.model}" }
    val failure = c.failure
    // An extra whose master is gone: "Trailer not available", with the
    // title's link, in place of the panel (and without a report).
    LaunchedEffect(failure) { if (failure?.notFound == true && state.extra != null) onExtraMissing() }
    // The native AirPlay button follows the chrome's fade; it hides under what
    // Compose draws over the player, which would lie below it.
    val airPlay = airPlayShown(
        controlsVisible = chromeVisible,
        failed = failure != null,
        infoOpen = openPopover == OpenPopover.INFO,
        listOpen = devices.shown.listOpen,
        starting = starting,
    )
    val airPlayFade by animateFloatAsState(if (airPlay) 1f else 0f)
    val chromeAlpha = if (starting) 0f else airPlayFade

    // What another device asks, done by the same functions as the buttons.
    val controls = remember(c) {
        object : AskedControls {
            override fun state(): String = when {
                !c.engine.wantsPlay || c.snapshot.ended -> "paused"
                !c.started || c.snapshot.waiting -> "loading"
                else -> "playing"
            }

            override fun ended() = c.snapshot.ended

            override fun positionMs() = c.place().ms

            override fun durationMs() = c.durationMs.takeIf { it > 0 }

            override fun play() = c.play()

            override fun pause() {
                c.pause()
                // Put away, the system gives a moment for what follows.
                container.pauseTask?.paused()
            }

            override fun seekTo(ms: Long) = c.seek(ms)

            override fun part() = skippableSegmentAt(state.segments, c.snapshot.positionMs)?.kind?.lowercase()

            override fun skip() {
                skippableSegmentAt(state.segments, c.snapshot.positionMs)?.let(c::skip)
            }

            override fun open(next: Boolean): String? {
                val id = if (next) state.nextEpisodeId else state.prevEpisodeId
                // In the background the screen doesn't change: no other title
                // can be opened there.
                val away = UIApplication.sharedApplication.applicationState == UIApplicationState.UIApplicationStateBackground
                if (id == null || advancing || away) return null
                advancing = true
                onSwitchItem(id)
                return id
            }

            override fun tracksKnown() = c.tracksKnown

            override fun audio(track: String) = c.selectAudioTrack(track)

            override fun subtitles(track: String?) = c.selectSubtitleTrack(track)

            override fun startAudio(track: String) = c.selectAudioTrack(track, viewers = false)

            override fun startSubtitles(track: String?) = c.selectSubtitleTrack(track, viewers = false)

            override fun volume(level: Int?, muted: Boolean?) {
                level?.let { c.setVolume(it / 100f) }
                if (muted != null && muted != c.muted) c.toggleMute()
            }

            override fun asked(from: AskedBy) {
                fromDevice.value = from
                noteInteraction()
            }
        }
    }
    SideEffect {
        asked.controls = { controls.takeIf { c.failure == null } }
        asked.halt = { controls.pause() }
        asked.covered = { reportDraft != null }
        asked.gone = { c.failure?.notFound == true }
        asked.failed = { c.failure != null }
        asked.placeKnown = { c.place().known }
        asked.loaded = { c.started && !c.snapshot.waiting }
        asked.save = { ms -> if (state.mode.progress && c.place().known) c.savePlace((ms / 1000).toInt()) else null }
        asked.giveUp = { c.giveAway() }
        asked.leaving = { c.leaving() }
    }
    DisposableEffect(asked) {
        onDispose {
            asked.controls = { null }
            asked.halt = {}
            asked.covered = { false }
            asked.gone = { false }
            asked.failed = { false }
            asked.placeKnown = { false }
            asked.loaded = { false }
            asked.save = { null }
            asked.giveUp = {}
            asked.leaving = { null }
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            // A press in the player is the person's here: who asked is no
            // longer said.
            .onAnyPress { fromDevice.value = null }
            .pointerInput(Unit) {
                detectTapGestures(onTap = {
                    chromeVisible = true
                    noteInteraction()
                })
            },
    ) {
        val landscape = maxWidth > maxHeight
        LaunchedEffect(c.fullscreen, landscape) { IosSystemChrome.setImmersive(c.fullscreen || landscape) }

        UIKitView(
            factory = { c.engine.view },
            modifier = Modifier.fillMaxSize(),
            properties = UIKitInteropProperties(isInteractive = false, isNativeAccessibilityEnabled = false),
        )
        // Black until the resume seek has landed and a frame is there: the
        // viewer never sees 0:00 flash before the resume point.
        if (!c.started && failure == null) {
            Box(modifier = Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Accent)
            }
        } else if (c.snapshot.waiting && failure == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Accent, modifier = Modifier.size(40.dp))
            }
        }
        if (failure == null) {
            val sec = autoNextSec
            val countdownShowing = sec != null && nextId != null
            BottomOverlays(
                chromeVisible = chromeVisible,
                controlsTopPx = controlsTopPx,
                subtitle = c.subtitleText,
                card = when {
                    previewSegment != null && nextId != null -> {
                        { NextEpisodeCard(secondsLeft = sec.takeIf { settings.autoPlayNext }, nextTitle = state.nextEpisodeTitle, onDismiss = dismissNext, onPlayNext = advance) }
                    }
                    sec != null && nextId != null -> {
                        { AutoNextOverlay(secondsLeft = sec, nextTitle = state.nextEpisodeTitle, onDismiss = dismissNext, onPlayNow = advance) }
                    }
                    else -> null
                },
                // Not for credits while the countdown shows: the card carries
                // the skip forward there.
                pill = skipSegment
                    ?.takeUnless { it.kind.equals("credits", ignoreCase = true) && countdownShowing }
                    ?.let { seg ->
                        {
                            SkipSegmentButton(
                                label = skipSegmentLabel(seg.kind),
                                onClick = {
                                    fromDevice.value = null
                                    c.skip(seg)
                                },
                            )
                        }
                    },
            )
        }

        // What the person here does with a control takes the line of who asked
        // away: a press says so as it lands (onAnyPress), VoiceOver's double
        // tap and a key send no press.
        val personActed: () -> Unit = {
            fromDevice.value = null
            noteInteraction()
        }
        AnimatedVisibility(
            visible = chromeVisible && failure == null,
            // Under the list of devices a screen reader reads nothing.
            modifier = if (devices.shown.listOpen) Modifier.clearAndSetSemantics {} else Modifier,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            PlayerChrome(
                m = ChromeModel(
                    title = state.title,
                    positionMs = if (scrubbing) scrubPreviewMs else positionMs,
                    durationMs = durationMs,
                    bufferedMs = c.snapshot.bufferedMs,
                    isPlaying = playing,
                    muted = c.muted,
                    volume = c.volume,
                    speed = c.speed,
                    fullscreen = c.fullscreen,
                    openPopover = openPopover,
                    segments = state.segments,
                    trickplayCues = state.trickplayCues,
                    trickplayBaseUrl = "${state.apiBase.trimEnd('/')}/v1/items/${state.itemId}/play/trickplay",
                    streamToken = c.linkToken,
                    audio = c.audioChoices,
                    subtitles = c.subtitleChoices,
                    activeSubtitleId = c.activeSubtitleId,
                    quality = state.quality,
                    currentQuality = c.quality,
                    canPrev = state.prevEpisodeId != null,
                    canNext = nextId != null,
                    pipSupported = c.engine.pip != null,
                    pipActive = c.pipActive,
                    unavailableNote = unavailableNote,
                    info = state.info,
                    chromeAlpha = chromeAlpha,
                    from = fromDevice.value,
                    devices = devices.shown,
                ),
                a = ChromeActions(
                    onBack = onBack,
                    onHome = onHome,
                    onDevices = {
                        openPopover = OpenPopover.NONE
                        devices.open()
                        personActed()
                    },
                    onPlayPause = {
                        c.togglePlayPause()
                        personActed()
                    },
                    onScrubStart = { ms ->
                        fromDevice.value = null
                        scrubbing = true
                        scrubPreviewMs = ms
                    },
                    onScrubUpdate = { ms -> scrubPreviewMs = ms },
                    onScrubCommit = { ms ->
                        c.seek(ms)
                        scrubbing = false
                        personActed()
                    },
                    onScrubCancel = {
                        scrubbing = false
                        personActed()
                    },
                    onToggleMute = {
                        c.toggleMute()
                        personActed()
                    },
                    onVolumeChange = { v ->
                        fromDevice.value = null
                        c.setVolume(v)
                    },
                    onVolumeDragStart = { volumeDragging = true },
                    onVolumeDragEnd = {
                        volumeDragging = false
                        personActed()
                    },
                    onTogglePopover = { p ->
                        openPopover = if (openPopover == p) OpenPopover.NONE else p
                        personActed()
                    },
                    onSelectSpeed = { s ->
                        c.setSpeed(s)
                        openPopover = OpenPopover.NONE
                        personActed()
                    },
                    onSelectAudio = { choice ->
                        c.selectAudio(choice)
                        openPopover = OpenPopover.NONE
                        personActed()
                    },
                    onSelectSubtitle = { choice ->
                        if (choice == null || choice.available) {
                            c.selectSubtitle(choice)
                            openPopover = OpenPopover.NONE
                        }
                        personActed()
                    },
                    onSelectQuality = { q ->
                        c.switchQuality(q)
                        openPopover = OpenPopover.NONE
                        personActed()
                    },
                    onToggleFullscreen = {
                        c.toggleFullscreen()
                        personActed()
                    },
                    onTogglePip = {
                        c.togglePip()
                        personActed()
                    },
                    onPrevEpisode = {
                        fromDevice.value = null
                        state.prevEpisodeId?.let(onSwitchItem)
                    },
                    onNextEpisode = {
                        fromDevice.value = null
                        nextId?.let(onSwitchItem)
                    },
                    onControlsTop = { controlsTopPx = it },
                ),
            )
        }

        PlayerDevicesList(devices)

        // An extra's missing master is "Trailer not available" (above),
        // not this panel.
        if (failure != null && !(failure.notFound && state.extra != null)) {
            PlaybackFailurePanel(
                title = failure.title,
                label = failure.message,
                onRetry = if (failure.notFound) {
                    null
                } else {
                    {
                        fromDevice.value = null
                        c.retry()
                    }
                },
                onBack = onBack,
                onReport = { reportDraft = failure.tech },
            )
        }
        reportDraft?.let { tech ->
            BugReportDialog(
                screenshot = null,
                context = buildMap {
                    put("screen", "player")
                    put("itemId", state.itemId)
                    state.extraId?.let { put("extraId", it) }
                },
                initialDescription = "Playback failed while watching this item.\n\n--- technical details ---\n$tech",
                onDismiss = { reportDraft = null },
            )
        }
    }
}
