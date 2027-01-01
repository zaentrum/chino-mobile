package cloud.nalet.chino.mobile.ui.player

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cloud.nalet.chino.mobile.IosSystemChrome
import cloud.nalet.chino.mobile.currentTimeMillis
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.api.AudioPick
import cloud.nalet.chino.mobile.data.api.SubtitlePick
import cloud.nalet.chino.mobile.data.api.ProgressBody
import cloud.nalet.chino.mobile.data.auth.streamTokenOf
import cloud.nalet.chino.mobile.data.auth.withStreamToken
import cloud.nalet.chino.mobile.data.devices.Stands
import cloud.nalet.chino.mobile.data.play.PlayReport
import cloud.nalet.chino.mobile.data.play.PlaySession
import cloud.nalet.chino.mobile.data.play.PlayerShows
import cloud.nalet.chino.mobile.data.play.SessionEnded
import cloud.nalet.chino.mobile.data.play.SessionState
import cloud.nalet.chino.mobile.data.play.playAnswer
import cloud.nalet.chino.mobile.data.play.Shown
import cloud.nalet.chino.mobile.feedback.bugFingerprint
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationState
import kotlin.math.roundToInt

/** How long a title may take to show its first frame before the player gives
 *  up and says so (chino-web's STARTUP_DEADLINE_MS). Counted while the app is
 *  in the foreground. */
internal const val STARTUP_DEADLINE_MS = 20_000L

/**
 * One playback session of the iOS player: the engine, what it has played, and
 * everything the chrome shows. A plain object remembered by the screen, so the
 * player's clock, the remote commands and the 10 s save always act on current
 * values (no state captured by a long-lived effect goes stale).
 *
 * In extra mode ([PlayerMode.Extra]) it plays the extra's master and tells
 * the server nothing of the title's: no progress (the session is not
 * writable), no watched mark, none of the player's events — one
 * trailer_play at the first playback. Its subtitles are the master's own,
 * which AVPlayer draws ([masterSubtitleChoices]).
 */
@Stable
internal class IosPlaybackController(
    val state: IosPlayState,
    private val container: AppContainer,
    /** The account the player opened for: its positions and watched mark
     *  are written for it alone, none once another account is signed in;
     *  null, nobody was: none. */
    private val openedFor: String?,
    private val onSwitchItem: (String) -> Unit,
    /** The play session it streams in; null without one. */
    private val session: () -> PlaySession?,
    /** Where and how the title stood before a start took its place. */
    again: Stands? = null,
    /** Whether it may not play yet, whoever asks: a start of another device
     *  loads it. */
    private val held: () -> Boolean = { false },
    /** The picks this play holds, which each save carries (change 11.C56). */
    private val picks: HeldPicks = HeldPicks(),
) {
    val engine = IosVideoPlayer()

    /** The stream token its links are signed with while no session is open. */
    private var streamToken = state.streamToken

    /** What the loaded item's links are signed with. */
    var linkToken by mutableStateOf(session()?.pass() ?: state.streamToken)
        private set

    private val recovery = PlayerRecovery(::currentTimeMillis)

    /** What of the item [recover] was asked about already. */
    private val troubles = ItemTroubles()

    /** The player's own, not the screen's: it runs with nothing drawn. */
    private val scope = MainScope()
    private val drive = PlayerDrive<Broken>(scope, stop = { pause() }, load = { load() }, recover = { recover(it) })

    /** Where the item stood, and what was seen of it: [failed] its own
     *  failure, [status] the server's answer where it is known, [newPass] a
     *  pass it was not loaded with. */
    data class Broken(val load: Int, val status: Int?, val failed: PlayerFailure?, val newPass: String?)

    /** [url] signed as this player streams now, where it is signed at all. */
    fun signed(url: String): String {
        if (streamTokenOf(url) == null) return url
        return withStreamToken(url, session()?.pass() ?: streamToken)
    }
    private val guard = ProgressGuard(state.writable)
    private val api = container.chinoApi
    private val telemetry = container.telemetry
    private val itemId = state.itemId

    var snapshot by mutableStateOf(PlayerSnapshot())
        private set
    var quality by mutableStateOf(state.quality.initial)
        private set

    /** Bumped by a quality switch and by Try again: the item is rebuilt at
     *  [resumeAtMs], where the old one had got to. */
    var loadKey by mutableStateOf(0)
        private set
    private var resumeAtMs = again?.positionMs ?: (state.startSec * 1000L)
    private var playIntent = !held() && again?.paused != true

    /** Another device has the title now, and saves its places. */
    private var givenAway = false

    /** The opening, then each Try again: the startup deadline is per attempt. */
    var attempt by mutableStateOf(0)
        private set

    /** A frame has shown since the start seek landed (this attempt). */
    var started by mutableStateOf(false)
        private set
    var failure by mutableStateOf<PlayerFailure?>(null)
        private set

    var muted by mutableStateOf(false)
        private set
    var volume by mutableStateOf(1f)
        private set
    var speed by mutableStateOf(1f)
        private set
    var fullscreen by mutableStateOf(false)
        private set
    private var forcedLandscape = false

    var audioChoices by mutableStateOf<List<AudioChoice>>(emptyList())
        private set

    /** The audio chosen holds across a rebuilt item; until one is, the
     *  title's kept pick, else Settings. */
    private var chosenAudio: AudioPick? = null

    /** The captions menu: a title's sidecar and embedded tracks, an extra's
     *  master renditions once the item knows them. */
    var subtitleChoices by mutableStateOf(state.subtitles)
        private set
    var activeSubtitleId by mutableStateOf(state.defaultSubtitleId)
        private set
    /** Who decides the subtitle: the player, for the audio playing — its
     *  first decision [IosPlayState.defaultSubtitleId], for the audio that
     *  plays first — until the viewer picks one. */
    private val subtitleSession = SubtitleSession().also { session ->
        session.playerDecides(state.preferredAudio?.language)
        // The parts showing at the start are no choice of a listed one.
        session.playerChose(listedSubtitles(state.subtitles).firstOrNull { it.id == state.defaultSubtitleId }?.id)
    }
    /** The subtitle rule has picked an extra's subtitle (or none). */
    private var masterSubtitleSet = false
    private var cues: List<SubtitleCue> = emptyList()
    var subtitleText by mutableStateOf("")
        private set

    var pipActive by mutableStateOf(false)
        private set

    /** Whether it plays, as often as it looks. */
    var onPlays: (Boolean) -> Unit = {}

    private var markedWatched = false
    private var trailerPlaySent = false
    private var lastPublishedPlaying = false
    private var lastPublishAt = 0L
    private var foregroundWaitMs = 0L
    private var backgroundObserver: Any? = null

    private val audioSession = IosAudioSession(
        onInterrupted = { pause() },
        onResumable = { play() },
    )
    private val nowPlaying = IosNowPlaying(
        object : RemoteControls {
            override fun play() = this@IosPlaybackController.play()
            override fun pause() = this@IosPlaybackController.pause()
            override fun togglePlayPause() = this@IosPlaybackController.togglePlayPause()
            override fun seekBy(deltaMs: Long) = seek(snapshot.positionMs + deltaMs)
            override fun seekTo(ms: Long) = seek(ms)
            override val next: (() -> Unit)? = state.nextEpisodeId?.let { id -> { if (!held()) onSwitchItem(id) } }
        },
    )

    val durationMs: Long get() = snapshot.durationMs.takeIf { it > 0 } ?: state.durationMs

    val isPlaying: Boolean get() = snapshot.playing || (engine.wantsPlay && snapshot.waiting)

    init {
        // The title's kept subtitle, or its Off, is the viewer's (change
        // 11.C56).
        picks.held?.subtitle?.let { pick ->
            subtitleSession.restorePick(
                pick,
                listedSubtitles(state.subtitles).filter { it.available },
                id = { it.id },
                tag = { it.tag },
                sdh = { it.sdh },
                forced = { it.forced },
                commentary = { it.commentary },
            )
            if (subtitleSession.viewerPicked) showSubtitle(picks.held?.audio?.language ?: state.preferredAudio?.language)
        }
        // The audio renditions are known once the item has its playlist: play
        // the viewer's pick, else the Settings language (chino-web's pick).
        engine.onAudioGroupLoaded = {
            val renditions = engine.audioRenditions()
            // By its language and kind; which of a track's 5.1 and stereo
            // versions plays is AVPlayer's pick. Gone from the title: as
            // Settings have it.
            val kept = (chosenAudio ?: picks.held?.audio)?.let { pick ->
                val rows = audioChoicesFor(renditions, state.info?.audioTracks.orEmpty())
                val alike = pickedAudioTracks(rows, pick, { it.language }, { it.commentary }, { it.described })
                (alike.firstOrNull { it.selected } ?: alike.firstOrNull())?.let { row -> renditions.firstOrNull { it.index == row.index } }
            }
            val want = normalizeLang(state.preferredAudio?.language)
            val match = kept
                ?: (if (want.isEmpty()) null else renditions.firstOrNull { normalizeLang(it.language) == want })
                ?: state.preferredAudio?.displayName
                    ?.let { t -> renditions.firstOrNull { it.name.equals(t, ignoreCase = true) } }
            if (match != null && !match.selected) engine.selectAudio(match.index)
            refreshAudioChoices()
            followAudio()
        }
        // An extra's subtitles are its master's renditions (it has no
        // sidecars): listed once the item knows them, the subtitle rule's
        // pick on for the audio playing, and the pick kept across a rebuilt
        // item.
        if (!state.mode.sidecarSubtitles) {
            engine.onLegibleGroupLoaded = {
                val choices = masterSubtitleChoices(engine.subtitleRenditions())
                subtitleChoices = choices
                if (!masterSubtitleSet) {
                    masterSubtitleSet = true
                    subtitleSession.playerChose(autoListedSubtitle(playingAudioLang()))
                }
                showSubtitle(playingAudioLang())
            }
        }
    }

    /** The language of the audio playing: the option AVPlayer plays, else the
     *  track /play/info says plays first. */
    private fun playingAudioLang(): String? {
        val playing = audioChoices.firstOrNull { it.selected }
        return if (playing != null) playing.language else state.preferredAudio?.language
    }

    /** The listed subtitle the rule picks for audio in [audioLang], by its
     *  id; null for none ([autoSubtitleChoice]). */
    private fun autoListedSubtitle(audioLang: String?): String? =
        autoSubtitleChoice(subtitleChoices, audioLang, state.subtitlePref)?.takeIf { !it.forced }?.id

    /** What shows for audio in [audioLang]: the listed subtitle on, else that
     *  audio's foreign-language parts ([SubtitleSession.on]). */
    private fun showSubtitle(audioLang: String?) {
        activeSubtitleId = subtitleSession.on(
            tracks = subtitleChoices,
            parts = subtitleChoices.filter { it.available },
            id = { it.id },
            lang = { it.lang },
            forced = { it.forced },
            text = { it.kind == SubtitleKind.Text },
            audioLang = audioLang,
        )
        if (!state.mode.sidecarSubtitles) engine.selectSubtitleRendition(masterSubtitleIndex(activeSubtitleId))
    }

    /** The audio's language changed — the item's audio known, or another
     *  picked: the subtitle rule picks again, until the viewer has picked a
     *  subtitle ([SubtitleSession]) — the full one for a language the viewer
     *  does not follow, else none — and where none is on, the parts in the new
     *  language, the viewer's off or not. */
    private fun followAudio() {
        val playing = audioChoices.firstOrNull { it.selected } ?: return
        val lang = playing.language
        if (subtitleSession.playerDecides(lang)) subtitleSession.playerChose(autoListedSubtitle(lang))
        showSubtitle(lang)
    }

    /** The player's events, for a title; an extra's telemetry is its one
     *  trailer_play ([PlayerMode]). */
    private fun event(kind: String, extra: Map<String, String>) {
        if (state.mode.playbackEvents) telemetry.event(kind, itemId = itemId, extra = extra)
    }

    /** The screen came up: sound, Now Playing, the background save. */
    fun start() {
        audioSession.activate()
        nowPlaying.start(state.title)
        backgroundObserver = NSNotificationCenter.defaultCenter.addObserverForName(
            name = UIApplicationDidEnterBackgroundNotification,
            `object` = null,
            queue = NSOperationQueue.mainQueue,
        ) { _ -> saveProgress() }
        // The player's clock: 5 looks a second, on the main thread.
        scope.launch {
            while (isActive) {
                tick()
                delay(200)
            }
        }
    }

    /** The screen went: the last position, then everything down. */
    fun release() {
        scope.cancel()
        backgroundObserver?.let { NSNotificationCenter.defaultCenter.removeObserver(it) }
        backgroundObserver = null
        saveProgress()
        nowPlaying.stop()
        engine.release()
        audioSession.deactivate()
        IosSystemChrome.setImmersive(false)
        if (forcedLandscape) IosSystemChrome.requestOrientation(landscape = false)
    }

    /** (Re)builds the item for [loadKey]: master URL at the current rung, the
     *  start seek armed in the guard. */
    private fun load() {
        linkToken = session()?.pass() ?: streamToken
        val url = signed(state.masterUrl(quality))
        guard.expectSeek(resumeAtMs / 1000.0)
        engine.load(url, startAtSec = resumeAtMs / 1000.0, play = playIntent)
        engine.speed = speed
        engine.muted = muted
        engine.volume = volume
    }

    /** One look at the player (5 a second): what played, the subtitle on
     *  screen, a failure, the watched moment, Now Playing. */
    private fun tick() {
        drive.look(session()?.state?.value, loadKey, playing = snapshot.playing)
        val s = engine.tick()
        snapshot = s
        pipActive = engine.pipActive
        if (s.startSeekDone && s.firstFrame && !started) started = true
        if (started && s.playing) guard.played(s.positionMs / 1000.0)
        // An extra's one trailer_play: the extra, and that it played from
        // this server.
        if (state.mode.trailerPlay && !trailerPlaySent && started && s.playing) {
            trailerPlaySent = true
            telemetry.event("trailer_play", itemId = itemId, extra = mapOf("extra_id" to state.extraId.orEmpty(), "local" to "true"))
        }
        subtitleText = if (cues.isEmpty()) "" else cueTextAt(cues, s.positionMs)
        val held = session()
        // A player that says why it stopped plays nothing.
        val paused = saysPaused(engine.wantsPlay, ended = false, failed = failure != null)
        held?.report(PlayReport(paused = paused, positionSec = (place().ms / 1000).toInt(), height = s.height.takeIf { it > 0 }, shows = shows()))
        onPlays(!paused)
        if (started && s.playing) recovery.played()
        if (failure == null) {
            val failed = engine.failure()
            val status = engine.refusedStatus()
            // A session opened anew has a new pass; the item still has the
            // old one, which opens nothing.
            val pass = held?.pass()?.takeIf { it != linkToken }
            if (troubles.take(loadKey, status, failed != null, pass)) drive.recoverFrom(Broken(loadKey, status, failed, pass))
        }
        val dur = durationMs
        val credits = inCredits(state.segments, s.positionMs)
        if (state.mode.watched && !markedWatched && started && s.playing && reachedWatched(s.positionMs, dur, credits)) {
            markedWatched = true
            // Its turn now, before the token is asked for: one still to renew
            // does not lose it its place.
            val turn = container.markOrder.take(itemId, watched = true, show = state.showId)
            container.appScope.launch {
                runCatching {
                    val bearer = ownBearer() ?: return@launch
                    turn.run { api.postWatched(itemId, bearer) }
                }
            }.invokeOnCompletion { turn.release() }
            event("mark_watched", mapOf("at" to (s.positionMs / 1000).toString(), "via" to if (credits) "credits" else "p95"))
        }
        val now = currentTimeMillis()
        if (s.playing != lastPublishedPlaying || now - lastPublishAt > 5_000) {
            lastPublishedPlaying = s.playing
            lastPublishAt = now
            publishNowPlaying()
        }
    }

    /** The title as it stands, for a move to another device. */
    fun leaving() = LeavingTitle(
        itemId = itemId,
        extraId = state.extraId,
        title = state.title,
        positionMs = place().ms,
        durationMs = durationMs.takeIf { it > 0 },
        paused = !engine.wantsPlay || snapshot.ended,
        audio = audioChoices.firstOrNull { it.selected }?.track,
        subtitle = subtitleShown(),
    )

    /** Where the title stands, for other devices. */
    fun place() = playerPlace(
        keepsPlace = state.mode.progress,
        placeRead = state.writable,
        startSeekDone = snapshot.startSeekDone,
        positionMs = snapshot.positionMs,
        goingToMs = resumeAtMs,
    )

    /** What a beat says beside playing or paused and where. */
    private fun shows() = PlayerShows(
        loading = failure == null && (snapshot.waiting || !started),
        durationSec = (durationMs / 1000).toInt().takeIf { it > 0 },
        rate = speed.toDouble(),
        audio = audioChoices.firstOrNull { it.selected }?.track,
        subtitle = subtitleShown(),
        volume = (volume * 100).roundToInt(),
        muted = muted,
        part = Shown(skippableSegmentAt(state.segments, snapshot.positionMs)?.kind?.lowercase()),
    )

    /** The subtitle that is on: none - the foreign-language parts are no
     *  choice of anybody's -, its name, or nothing while the tracks aren't
     *  known or the one on has no name (one only an extra's master has). */
    private fun subtitleShown(): Shown? {
        if (!started) return null
        val on = subtitleChoices.firstOrNull { it.id == activeSubtitleId && !it.forced } ?: return Shown(null)
        return subtitleName(on)?.let(::Shown)
    }

    private fun subtitleName(choice: SubtitleChoice): String? =
        choice.id.takeIf { masterSubtitleIndex(it) == null }?.let(::sidecarSubtitleName)

    /** Whether it knows which tracks it has. */
    val tracksKnown: Boolean get() = started || audioChoices.isNotEmpty()

    /** Plays the track another device names; false where there is none. */
    fun selectAudioTrack(track: String, viewers: Boolean = true): Boolean {
        val choice = askedAudio(audioChoices, track, rendition = { it.track }, surround = { it.surround }) ?: return false
        selectAudio(choice, viewers)
        return true
    }

    /** Shows the subtitle another device names, null: none; false where there
     *  is none of that name. */
    fun selectSubtitleTrack(track: String?, viewers: Boolean = true): Boolean {
        if (track == null) {
            selectSubtitle(null, viewers)
            return true
        }
        val choice = subtitleChoices.firstOrNull { it.available && subtitleName(it) == track } ?: return false
        selectSubtitle(choice, viewers)
        return true
    }

    /**
     * What becomes of the item [broken] ([PlayerRecovery]): the session is
     * asked first - one that timed out opens again, one that was stopped says
     * so on the screen - and the item is loaded again where it was, or the
     * panel says why it stopped.
     */
    private suspend fun recover(broken: Broken) {
        // A server that couldn't answer is asked again after a moment.
        if (broken.status == 503) delay(UNCHECKED_RETRY_MS)
        val held = session()
        // A refusal of the stream token says nothing of the session: no
        // waiting for a beat.
        val standing = if (broken.status == 401) held?.state?.value else held?.check()
        // AVPlayer keeps the answer's body to itself: the master is asked
        // for, to hear whether the server couldn't check the session.
        val unchecked = broken.status == 503 && standing is SessionState.Open && sessionUnchecked()
        if (broken.load != loadKey || failure != null) return
        val passChanged = held?.pass().let { it != null && it != linkToken }
        when (val next = recovery.of(broken.status, standing, passChanged = passChanged, unchecked = unchecked)) {
            is Recovery.Reload -> {
                delay(next.afterMs)
                if (broken.load == loadKey && failure == null) loadAgain()
            }
            Recovery.SignAnew -> {
                val tokens = container.streamTokenManager
                tokens.invalidate()
                streamToken = runCatching { tokens.forSession(durationMs.takeIf { it > 0 }, snapshot.positionMs) }.getOrDefault(streamToken)
                // The pass signs the links where there is a session.
                session()?.renewPass()
                loadAgain()
            }
            is Recovery.Stop -> giveUp(
                PlayerFailure(
                    notFound = false,
                    title = next.failure.heading,
                    message = next.failure.sentence(),
                    tech = broken.failed?.tech ?: "HTTP ${broken.status}",
                    signature = next.failure.name,
                ),
            )
            Recovery.Fail -> broken.failed?.let { f ->
                event("media_error", mapOf("signature" to f.signature, "message" to f.message, "not_found" to f.notFound.toString()))
                giveUp(f)
            }
            // Stopped, or asked about at the limit: the item waits, and one
            // that failed is loaded again once a stream was stopped.
            Recovery.Wait -> Unit
        }
    }

    private suspend fun sessionUnchecked(): Boolean {
        val answer = runCatching { container.http.get(signed(state.masterUrl(quality))) }.exceptionOrNull()
        return (answer as? ApiStatusException)?.serverMessage == "session_unchecked"
    }

    /** The same title, from where it stood, playing or paused as it was. */
    private fun loadAgain() {
        resumeAtMs = placeKept(snapshot.startSeekDone, snapshot.positionMs, resumeAtMs)
        playIntent = engine.wantsPlay
        loadKey += 1
    }

    /** Called every second until a frame shows: give up after 20 s. */
    fun checkStartup() {
        if (started || failure != null) return
        if (UIApplication.sharedApplication.applicationState == UIApplicationState.UIApplicationStateActive) foregroundWaitMs += 1_000
        if (foregroundWaitMs < STARTUP_DEADLINE_MS) return
        event("startup_timeout", mapOf("attempt" to attempt.toString()))
        giveUp(
            PlayerFailure(
                notFound = false,
                title = "This title won't start",
                message = "Nothing playable arrived from the server within ${STARTUP_DEADLINE_MS / 1000} seconds. " +
                    "Try again in a moment, or report it if it keeps happening.",
                tech = listOf(
                    "no frame within ${STARTUP_DEADLINE_MS / 1000} s",
                    "item: $itemId",
                    "mode: ${state.info?.mode ?: "unknown"}",
                    "quality: $quality",
                    "caps: ${state.caps.ifEmpty { "(none)" }}",
                ).joinToString("\n"),
                signature = STARTUP_TIMEOUT,
            ),
        )
    }

    /** The position this session played to, if it may write one: for the
     *  account it opened for, with its own token, and nothing once another
     *  is signed in, or nobody is - the release after a sign-out too. */
    fun saveProgress() {
        if (!givenAway) guard.position()?.let(::savePlace)
    }

    fun savePlace(pos: Int): Job {
        val dur = (durationMs / 1000).toInt()
        val playedIn = session()?.let { (it.state.value as? SessionState.Open)?.id to it }
        val tracks = picks.held
        return container.appScope.launch {
            runCatching {
                val bearer = ownBearer() ?: return@launch
                api.postProgress(itemId, ProgressBody(positionSec = pos, durationSec = dur, session = playedIn?.first, tracks = tracks), bearer)
            }.onFailure { e ->
                // Another device took it over: the player leaves.
                val refusal = (e as? ApiStatusException)?.takeIf { it.status == 410 } ?: return@onFailure
                if (playAnswer<SessionEnded>(refusal.body)?.moved == true) playedIn?.second?.movedAway()
            }
        }
    }

    /** Another device plays it on: paused for good, and nothing more saved. */
    fun giveAway() {
        givenAway = true
        playIntent = false
        engine.pause()
        publishNowPlaying()
    }

    /** The token of the account the player opened for while it is the one
     *  signed in; null once it is not, or where it opened for nobody. */
    private suspend fun ownBearer(): String? = openedFor?.let { container.bearerWhileActive(it) }

    fun play() {
        // A stopped stream is not resumed from the lock screen either.
        if (drive.stopped || givenAway || held()) return
        playIntent = true
        engine.play()
        publishNowPlaying()
    }

    fun pause() {
        playIntent = false
        engine.pause()
        saveProgress()
        publishNowPlaying()
    }

    fun togglePlayPause() = if (engine.wantsPlay) pause() else play()

    /** A seek the viewer made: the guard waits for playback to get there. */
    fun seek(ms: Long) {
        val dur = durationMs
        val target = ms.coerceIn(0L, if (dur > 0) dur else Long.MAX_VALUE)
        guard.expectSeek(target / 1000.0)
        engine.seekTo(target)
        // Where it is going from here on: its start seek may not have landed.
        resumeAtMs = target
        snapshot = snapshot.copy(positionMs = target)
        publishNowPlaying()
    }

    fun skip(seg: cloud.nalet.chino.mobile.data.api.Segment) {
        seek(seg.endMs)
        event("skip_segment", mapOf("kind" to seg.kind))
    }

    fun setVolume(v: Float) {
        volume = v.coerceIn(0f, 1f)
        muted = false
        engine.muted = false
        engine.volume = volume
    }

    fun toggleMute() {
        muted = !muted
        engine.muted = muted
    }

    fun setSpeed(s: Float) {
        speed = s
        engine.speed = s
        publishNowPlaying()
    }

    fun toggleFullscreen() {
        fullscreen = !fullscreen
        forcedLandscape = fullscreen
        IosSystemChrome.requestOrientation(landscape = fullscreen)
    }

    fun togglePip() = engine.togglePip()

    fun switchQuality(q: String) {
        if (q == quality) return
        event("quality_switch", mapOf("from" to quality, "to" to q))
        if (snapshot.startSeekDone && snapshot.positionMs > 0) resumeAtMs = snapshot.positionMs
        playIntent = engine.wantsPlay
        quality = q
        loadKey += 1
    }

    /** [viewers]: picked in this play, so held and saved at once - not one
     *  a start brought along. */
    fun selectAudio(choice: AudioChoice, viewers: Boolean = true) {
        val from = audioChoices.firstOrNull { it.selected }
        if (from?.index != choice.index) {
            event(
                "audio_switch",
                mapOf("from" to (from?.language ?: from?.index?.toString().orEmpty()), "to" to (choice.language ?: choice.index.toString())),
            )
        }
        val pick = AudioPick(pickLanguage(choice.language), choice.commentary, choice.described)
        chosenAudio = pick
        engine.selectAudio(choice.index)
        refreshAudioChoices()
        followAudio()
        if (viewers) {
            picks.picked(pick)
            saveProgress()
        }
    }

    /** Off (null) or a track the overlay can draw — an extra's, a rendition
     *  of its master that AVPlayer draws. The viewer's from now on: a track
     *  stays on whatever the audio, an Off stays off. */
    fun selectSubtitle(choice: SubtitleChoice?, viewers: Boolean = true) {
        if (choice != null && !choice.available) return
        subtitleSession.viewerPicks(choice?.id)
        // "off" leaves the foreign-language parts on.
        showSubtitle(playingAudioLang())
        if (viewers) {
            picks.picked(
                choice?.let { subtitlePickOf(it.tag, it.sdh, it.forced, it.commentary) } ?: SubtitlePick(PICKED_OFF),
            )
            saveProgress()
        }
    }

    /** Loads the active track's cue file (?stream=) for the overlay. A
     *  master's rendition has none: AVPlayer draws it. */
    suspend fun loadCues() {
        cues = emptyList()
        subtitleText = ""
        val choice = subtitleChoices.firstOrNull { it.id == activeSubtitleId && it.available && it.url.isNotEmpty() } ?: return
        val load = loadKey
        val file = runCatching { container.http.get(signed(choice.url)).bodyAsText() }
        // The cue file's link is turned down as the item's are.
        val refused = (file.exceptionOrNull() as? ApiStatusException)?.status
        if (refused == 401 || refused == 410) turnedDown(load, refused)
        cues = file.mapCatching(::parseSubtitleCues).getOrDefault(emptyList())
    }

    /** A link beside the item's own was answered [status] while item [load]
     *  was on: recovered from once per item, as the item's are. */
    private fun turnedDown(load: Int, status: Int) {
        if (load != loadKey || failure != null || !troubles.take(load, status, failed = false)) return
        drive.recoverFrom(Broken(load, status, null, null))
    }

    /** Now Playing's artwork: the poster. */
    suspend fun loadArtwork() {
        val url = state.artworkUrl ?: return
        nowPlaying.setArtwork(runCatching { container.http.get(url).readRawBytes() }.getOrNull())
        publishNowPlaying()
    }

    /** The player gives up: the item goes, the panel says why, and one
     *  automatic report is filed — none for a title that is not there. */
    fun giveUp(f: PlayerFailure) {
        if (failure != null) return
        saveProgress()
        resumeAtMs = placeKept(snapshot.startSeekDone, snapshot.positionMs, resumeAtMs)
        engine.stop()
        failure = f
        if (f.notFound) return
        container.bugReporter.report(
            kind = "player",
            // The heading and the message's first sentence.
            title = "${f.title}: ${f.message.substringBefore(". ").trimEnd('.')}".take(120),
            description = f.tech.take(8 * 1024),
            fingerprint = bugFingerprint(name = f.signature, message = f.message),
            context = buildMap {
                put("itemId", itemId)
                state.extraId?.let { put("extraId", it) }
                put("positionSec", (resumeAtMs / 1000).toString())
                put("screen", "player")
                put("mode", state.info?.mode ?: "unknown")
                put("quality", quality)
            },
        )
    }

    /** Try again: a fresh item and a fresh deadline, where the give-up was. */
    fun retry() {
        event("retry", mapOf("attempt" to (attempt + 1).toString()))
        recovery.again()
        failure = null
        started = false
        foregroundWaitMs = 0
        playIntent = true
        attempt += 1
        loadKey += 1
    }

    fun prewarmNext(nextId: String) {
        container.appScope.launch { runCatching { api.prewarm(nextId, caps = state.caps.ifEmpty { null }, quality = "high") } }
        event("binge_prewarm", mapOf("next_item" to nextId))
    }

    private fun refreshAudioChoices() {
        audioChoices = audioChoicesFor(engine.audioRenditions(), state.info?.audioTracks.orEmpty())
    }

    private fun publishNowPlaying() {
        val s = snapshot
        nowPlaying.update(s.positionMs, durationMs, if (engine.wantsPlay && s.playing) speed else 0f)
    }

    private companion object {
        const val STARTUP_TIMEOUT = "StartupTimeout"
    }
}

/**
 * The audio menu: AVPlayer's options — for a native player one per track,
 * whichever of its groups plays it — each described by the /play/info track
 * of its name ([audioTrackFor]: /play/info names every track as the master
 * names its rendition, the option's title, [AudioRendition.name]). Named as
 * chino-web names a track ([audioLabels]): by the language it is tagged with
 * ("German", "No dialogue" for zxx), by the track's name where there is
 * none; under it its codec and channels, and the 5.1 companion's where one
 * plays it ("AAC · Stereo or E-AC-3 · 5.1"). Which of the two plays is
 * AVPlayer's pick of the group, not the menu's: a 5.1 choice is the track's.
 * The rendition a row is known by to another device is only said where it is
 * certain ([certainAudioTracks]); the words of the row take the nearest track.
 */
internal fun audioChoicesFor(
    renditions: List<AudioRendition>,
    tracks: List<cloud.nalet.chino.mobile.data.api.TrackInfo>,
): List<AudioChoice> {
    val matched = renditions.mapIndexed { k, r ->
        audioTrackFor(tracks, place = k, count = renditions.size, language = r.language) { it.displayName == r.name }
    }
    val certain = certainAudioTracks(tracks, renditions.map { it.language }, renditions.map { it.name })
    val details = matched.map { track -> track?.let(::audioDetail) }
    val langs = renditions.mapIndexed { i, r -> r.language ?: matched[i]?.language }
    val labels = audioLabels(
        renditions.mapIndexed { i, r -> AudioLabelInput(langs[i], name = matched[i]?.displayName ?: r.name, detail = details[i]) },
    )
    return renditions.mapIndexed { i, r ->
        AudioChoice(
            index = r.index,
            label = labels[i],
            detail = details[i],
            language = langs[i],
            selected = r.selected,
            track = certain[i]?.rendition,
            surround = certain[i]?.surround?.rendition,
            commentary = matched[i]?.commentary == true,
            described = matched[i]?.described == true,
        )
    }
}

/** The id prefix of a master's subtitle rendition in the captions menu; the
 *  rendition's index follows. */
private const val MASTER_SUBTITLE_ID = "hls-"

/** An extra's captions menu: its master's subtitle renditions, named as a
 *  title's tracks are ([subtitleLabel]) — the language first, then what the
 *  NAME says beyond it, then "for deaf and hard of hearing" for one with sound
 *  described. Never numbered: two that read the same show once, the first
 *  ([distinctSubtitles]), the foreign-language parts - FORCED=YES, or a NAME
 *  that says so - among their own. AVPlayer draws the one picked, so
 *  each is available and has no cue file. */
internal fun masterSubtitleChoices(renditions: List<SubtitleRendition>): List<SubtitleChoice> {
    val name = { r: SubtitleRendition -> subtitleLabel(SubtitleLabelInput(r.language, r.name, r.sdh)) }
    val isParts = { r: SubtitleRendition -> r.forced || saysForced(r.name) }
    val (parts, listed) = renditions.partition(isParts)
    val shown = listOf(listed, parts).flatMap { group ->
        distinctSubtitles(group, label = name, tag = { subtitleLanguage(it.language, it.name) })
    }
    return shown.sortedBy { it.index }.map { r ->
        SubtitleChoice(
            id = MASTER_SUBTITLE_ID + r.index,
            label = name(r),
            lang = normalizeLang(r.language),
            url = "",
            kind = SubtitleKind.Text,
            forced = isParts(r),
            available = true,
        )
    }
}

/** The rendition a [masterSubtitleChoices] row shows, by its id; null for
 *  off, or a row of another kind. */
internal fun masterSubtitleIndex(id: String?): Int? =
    id?.takeIf { it.startsWith(MASTER_SUBTITLE_ID) }?.removePrefix(MASTER_SUBTITLE_ID)?.toIntOrNull()
