package cloud.nalet.chino.mobile.cast

import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.auth.withStreamToken
import cloud.nalet.chino.mobile.data.play.SessionEnded
import cloud.nalet.chino.mobile.data.play.playAnswer
import cloud.nalet.chino.mobile.ui.player.HlsMaster
import cloud.nalet.chino.mobile.ui.player.UNCHECKED_RETRY_MS
import cloud.nalet.chino.mobile.ui.player.parseHlsMaster
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/*
 * A title loaded on the TV, start to end: who it is cast for, whether the TV
 * plays it already, the links signed for the TV, the master read first, the
 * load, the audio and subtitle once the TV has it; and a load or a title that
 * fails - the phone fetches the TV's master itself for the reason, and loads
 * it once more with its links signed anew before it says the TV can't. The
 * TV and the server behind ports, so commonTest drives it all; on a device
 * they are the Cast SDK's RemoteMediaClient and the phone's HTTP client
 * (ChinoCast).
 */

/** How a load on the TV ended. */
sealed interface CastLoadResult {
    /** The TV plays it. */
    data object Playing : CastLoadResult

    /**
     * It can't be played on the TV. [endsCasting]: the TV failed at it, and
     * casting stops; false where the phone found that out before it asked
     * the TV anything - the session, and whatever the TV plays, go on.
     */
    data class Failed(val failure: CastFailure, val endsCasting: Boolean = true) : CastLoadResult

    /** No session to load into, or it ended first - the viewer stopped
     *  casting - or another load took its place. */
    data object Ended : CastLoadResult
}

/** How the TV answered one load request. */
sealed interface CastAnswer {
    data object Playing : CastAnswer

    /** The TV, or the phone's request, failed: [report] says what each said. */
    data class Failed(val report: CastErrorReport) : CastAnswer

    /** The session ended first, or another load took its place. */
    data object Ended : CastAnswer
}

/** How a signing of the TV's links anew ended. */
sealed interface CastRenewal {
    /** The links last; nothing was sent. */
    data object NotNeeded : CastRenewal

    /** The TV plays on with links signed anew. */
    data object Renewed : CastRenewal

    /** The TV failed at it, once more too: casting stops. */
    data class Failed(val failure: CastFailure) : CastRenewal
}

/** The media the TV plays, loaded again: its links signed with [token], at
 *  [atMs], playing or paused as [autoplay] says, with the tracks
 *  [activeTrackIds] on - as the load [load]. */
data class CastReload(
    val token: CastToken,
    val load: String,
    val atMs: Long,
    val autoplay: Boolean,
    val activeTrackIds: List<Long>,
)

/** What the phone got fetching a master itself, as the TV fetches it: no
 *  sign-in, the stream token in the URL. */
sealed interface MasterFetch {
    data class Answered(val status: Int, val body: String) : MasterFetch

    data object NoAnswer : MasterFetch
}

/** The TV, as the loads drive it. */
internal interface CastTv {
    /** The name the device goes by ([castDeviceName]); null for none. */
    val device: String?

    /** What it plays now; null with no media. */
    fun status(): RemoteMediaStatus?

    /** Whether the TV is meant to play (true) or wait paused (false): its
     *  last Playing or Paused - Buffering is neither (a seek while paused
     *  buffers too). Null before it said either. */
    fun playIntent(): Boolean?

    /** The master the media it plays was loaded from. */
    fun contentUrl(): String?

    /** The tracks of the media it plays, as it lists them. */
    fun tracks(): List<TvTrack>
    fun activeTrackIds(): List<Long>

    /** Loads [media] as cast by [owner], and waits for the TV's answer. */
    suspend fun load(media: CastMedia, owner: String): CastAnswer

    /** Loads the media it plays again ([CastReload]), and waits for the answer. */
    suspend fun reload(again: CastReload): CastAnswer

    suspend fun setActiveTracks(ids: List<Long>): Boolean
    fun play()
}

/** Where a title the TV played stood as it failed: the last position the
 *  TV confirmed of it, and whether it was meant to play. */
data class CastStoppedAt(
    val itemId: String,
    val atMs: Long,
    val playing: Boolean,
    val activeTrackIds: List<Long>,
    /** The extra it was instead of the title; null: the title. */
    val extraId: String? = null,
)

/** How much later a renewal must make the links end to be sent: less, and
 *  it would only reload the TV for nothing (a title longer than a token
 *  lives runs out of links however fresh they are). */
const val CAST_RENEWAL_MIN_GAIN_MS: Long = 30L * 60 * 1000

internal class CastLoader(
    /** Who casts: the account signed in, once it is known; null when none is. */
    private val writer: suspend () -> CastWriter?,
    /** A token for the TV's links ([CastAsk]). Throws where the server
     *  gives none, [CastGivenUp] where nothing is to be loaded. */
    private val token: suspend (CastAsk) -> CastToken,
    private val fetchMaster: suspend (url: String) -> MasterFetch,
    /** The wall clock, epoch ms: the links' life is told by it. */
    private val now: () -> Long,
    /** A new load's own id ([CastTag.load]). */
    private val newLoad: () -> String,
    private val serverHost: () -> String,
    /** The phone is about to tell the TV to play [itemId] from [startMs] as
     *  the load [load] (the position writes' start guard); a takeover of
     *  where the TV was writes nothing short of [floorMs]. */
    private val loading: (load: String, itemId: String, startMs: Long, floorMs: Long?) -> Unit,
    /** A newer load is asked for: the one the TV is answering gives way. */
    private val superseded: () -> Unit = {},
    /** What the phone is called in a failure's reason: "phone", "tablet". */
    private val thisDevice: () -> String = { "phone" },
    /** The server said that an admin, [name] where it says who, stopped the
     *  stream the TV's links are of. */
    private val stopped: (name: String?) -> Unit = {},
) {
    /** One load at a time: the viewer's, a reload for the links, a retry. */
    private val mutex = Mutex()

    /** The viewer's latest load; an older one still waiting gives up. */
    private var latest = 0L

    /** The last load told to the TV, and where it was to start. */
    private var toldToStart: Pair<String, Long>? = null

    private fun told(load: String, itemId: String, startMs: Long, floorMs: Long?) {
        toldToStart = load to startMs
        loading(load, itemId, startMs, floorMs)
    }

    /** The server gave the phone no token for the TV's links. */
    private class NoToken(val probe: CastProbe) : Exception()

    private suspend fun tokenOrFail(ask: CastAsk): CastToken = try {
        token(ask)
    } catch (e: CancellationException) {
        throw e
    } catch (e: CastGivenUp) {
        throw e
    } catch (e: NoToken) {
        throw e
    } catch (e: Exception) {
        throw NoToken((e as? ApiStatusException)?.let { CastProbe.Answered(it.status) } ?: CastProbe.NoAnswer)
    }

    /** Casting stops: a load still on its way gives up. */
    fun giveUp() {
        latest++
    }

    /**
     * Plays [input] on [tv]. A title the TV plays for this phone already
     * plays on, unless the phone says where to start ([CastMediaInput.restart]).
     * Else its links are signed for the TV, its master read - for the
     * subtitles it carries itself ([sidecarsBesideTheMaster]) and for what
     * the server answers - and it is loaded; once the TV has it, the audio and
     * subtitle the phone asks for are turned on ([castActiveTracks]).
     */
    suspend fun load(tv: CastTv, input: CastMediaInput): CastLoadResult {
        val mine = ++latest
        superseded()
        return mutex.withLock {
            if (mine != latest) return@withLock CastLoadResult.Ended
            try {
                loadLocked(tv, input, mine)
            } catch (e: CastGivenUp) {
                CastLoadResult.Ended
            } catch (e: NoToken) {
                // Before the TV was asked: it plays on as it did.
                CastLoadResult.Failed(failure(tv, input.itemId, CastErrorReport(mint = e.probe)), endsCasting = false)
            }
        }
    }

    private suspend fun loadLocked(tv: CastTv, input: CastMediaInput, mine: Long): CastLoadResult {
        val owner = writer()?.owner ?: return CastLoadResult.Ended
        val status = tv.status()
        if (!input.restart && playsOnTv(status, input.itemId, input.extraId, owner)) {
            val want = if (input.autoplay) true else null
            // Its links signed anew where they run out, in the play state
            // wanted; else Resume only plays it on.
            return when (val renewal = renewLinksLocked(tv, owner, want, byViewer = true)) {
                CastRenewal.Renewed -> CastLoadResult.Playing
                is CastRenewal.Failed -> CastLoadResult.Failed(renewal.failure)
                CastRenewal.NotNeeded -> {
                    if (input.autoplay && tv.playIntent() == false) tv.play()
                    CastLoadResult.Playing
                }
            }
        }
        val ask = CastAsk(input.itemId, input.extraId, fresh = false, byViewer = true)
        var tok = tokenOrFail(ask)
        var fetched = fetchMaster(receiverMasterUrl(input, tok.token))
        giveUpWhereAnAdminStopped(fetched)
        if (fetched is MasterFetch.Answered && linkRefused(fetched.status)) {
            tok = tokenOrFail(ask.copy(fresh = true, again = true))
            fetched = fetchMaster(receiverMasterUrl(input, tok.token))
        }
        // The server couldn't check the session just now: asked once more.
        if (fetched is MasterFetch.Answered && fetched.status == 503) {
            delay(UNCHECKED_RETRY_MS)
            fetched = fetchMaster(receiverMasterUrl(input, tok.token))
        }
        giveUpWhereAnAdminStopped(fetched)
        if (fetched is MasterFetch.Answered && fetched.status >= 400) {
            // The server refuses it to the phone already: the TV is not asked.
            return CastLoadResult.Failed(failure(tv, input.itemId, CastErrorReport(probe = CastProbe.Answered(fetched.status))), endsCasting = false)
        }
        if (fetched is MasterFetch.NoAnswer) {
            // No answer of the server's to the phone - the token for the TV
            // was fresh enough not to ask it: the TV, on the same network,
            // would get none either. It is not asked, and casting goes on as
            // it was; a title on the phone plays there.
            return CastLoadResult.Failed(failure(tv, input.itemId, CastErrorReport(probe = CastProbe.NoAnswer)), endsCasting = false)
        }
        val master = (fetched as? MasterFetch.Answered)?.takeIf { it.status in 200..299 }?.body?.let(::parseHlsMaster)
        // Asked for something else while the master was read.
        if (mine != latest) return CastLoadResult.Ended
        val first = castMediaFor(input, tok, master, newLoad())
        told(first.load, first.itemId, first.startMs, null)
        var loaded = first
        var answer = tv.load(first, owner)
        if (answer is CastAnswer.Failed) {
            val report = answer.report
            answer = try {
                afterFailure(report, first.contentUrl, ask, urlFor = { receiverMasterUrl(input, it.token) }) { again ->
                    val media = castMediaFor(input, again, master, newLoad())
                    loaded = media
                    told(media.load, media.itemId, media.startMs, null)
                    tv.load(media, owner)
                }
            } catch (e: NoToken) {
                // The TV failed, and no token for a second try.
                CastAnswer.Failed(report.copy(mint = e.probe))
            }
        }
        return when (answer) {
            CastAnswer.Playing -> {
                pickTracks(tv, input.tracks, loaded, master)
                CastLoadResult.Playing
            }
            CastAnswer.Ended -> CastLoadResult.Ended
            is CastAnswer.Failed -> CastLoadResult.Failed(failure(tv, input.itemId, answer.report))
        }
    }

    /**
     * A title of this phone's failed on the TV as it played ([at]), the TV
     * saying [report]: loaded once more where it was - the last position the
     * TV confirmed, which the new load starts from and writes nothing short
     * of - its links signed anew, unless the phone's own fetch of the master
     * says why it failed. Null when it plays again, or when there is nothing
     * to load it into; else why the TV can't.
     */
    suspend fun recover(tv: CastTv, at: CastStoppedAt, report: CastErrorReport): CastFailure? = mutex.withLock {
        try {
            val answer = takeOver(tv, at, report)
            (answer as? CastAnswer.Failed)?.let { failure(tv, at.itemId, it.report) }
        } catch (e: CastGivenUp) {
            null
        } catch (e: NoToken) {
            failure(tv, at.itemId, report.copy(mint = e.probe))
        }
    }

    /** [at] loaded once more after [report] ([afterFailure]), from where it
     *  stood, writing nothing short of it. */
    private suspend fun takeOver(tv: CastTv, at: CastStoppedAt, report: CastErrorReport): CastAnswer {
        val url = tv.contentUrl()
        val ask = CastAsk(at.itemId, at.extraId, fresh = false, byViewer = false)
        return afterFailure(report, url, ask, urlFor = { t -> url?.let { withStreamToken(it, t.token) } }) { again ->
            val load = newLoad()
            told(load, at.itemId, at.atMs, at.atMs)
            tv.reload(CastReload(again, load, at.atMs, at.playing, at.activeTrackIds))
        }
    }

    /**
     * The TV plays a title of this phone's again - after a pause, in a
     * session the app resumed: where its links stop working before it ends
     * ([linksRunOut]) and a token now makes them last meaningfully longer
     * ([CAST_RENEWAL_MIN_GAIN_MS]), it is loaded again where it is - playing
     * as [wantPlaying] says, else as it was meant to - with its tracks, its
     * links signed with a token minted for it. A reload that fails takes a
     * recovery's way ([recover]).
     */
    suspend fun renewLinks(tv: CastTv, wantPlaying: Boolean? = null, newPass: Boolean = false): CastRenewal = mutex.withLock {
        val owner = writer()?.owner ?: return@withLock CastRenewal.NotNeeded
        renewLinksLocked(tv, owner, wantPlaying, byViewer = false, newPass = newPass)
    }

    /** [newPass]: the cast's session was opened anew, and the TV's links open
     *  nothing any more, however long they were to live. */
    private suspend fun renewLinksLocked(
        tv: CastTv,
        owner: String,
        wantPlaying: Boolean?,
        byViewer: Boolean,
        newPass: Boolean = false,
    ): CastRenewal {
        val s = tv.status() ?: return CastRenewal.NotNeeded
        val tag = s.tag?.takeIf { it.owner == owner } ?: return CastRenewal.NotNeeded
        val on = s.state == RemotePlayerState.Playing || s.state == RemotePlayerState.Paused || s.state == RemotePlayerState.Buffering
        if (!on || !(newPass || linksRunOut(tag.linksExpireAtMs, now(), s.positionMs, s.durationMs))) return CastRenewal.NotNeeded
        val again = try {
            tokenOrFail(CastAsk(tag.itemId, tag.extraId, fresh = false, byViewer = byViewer))
        } catch (e: NoToken) {
            // No token now: the links it has go on for what they last.
            return CastRenewal.NotNeeded
        } catch (e: CastGivenUp) {
            return CastRenewal.NotNeeded
        }
        if (!newPass && again.expiresAtMs - tag.linksExpireAtMs < CAST_RENEWAL_MIN_GAIN_MS) return CastRenewal.NotNeeded
        val playing = wantPlaying ?: tv.playIntent() ?: (s.state == RemotePlayerState.Playing)
        // A TV still on its way to where it was told to start says 0: it is
        // there.
        val where = toldToStart?.takeIf { s.positionMs <= 0 && s.state == RemotePlayerState.Buffering && it.first == tag.load }
        val at = CastStoppedAt(tag.itemId, where?.second ?: s.positionMs, playing, tv.activeTrackIds(), tag.extraId)
        val load = newLoad()
        told(load, tag.itemId, at.atMs, at.atMs)
        return when (val answer = tv.reload(CastReload(again, load, at.atMs, playing, at.activeTrackIds))) {
            CastAnswer.Playing -> CastRenewal.Renewed
            CastAnswer.Ended -> CastRenewal.NotNeeded
            is CastAnswer.Failed -> try {
                when (val retried = takeOver(tv, at, answer.report)) {
                    CastAnswer.Playing -> CastRenewal.Renewed
                    CastAnswer.Ended -> CastRenewal.NotNeeded
                    is CastAnswer.Failed -> CastRenewal.Failed(failure(tv, tag.itemId, retried.report))
                }
            } catch (e: NoToken) {
                CastRenewal.Failed(failure(tv, tag.itemId, answer.report.copy(mint = e.probe)))
            } catch (e: CastGivenUp) {
                CastRenewal.NotNeeded
            }
        }
    }

    /**
     * After the TV failed at the media at [url] with [report]: where it may
     * do on a second try ([castMayRetry]), the phone fetches the master
     * itself. The server turning the TV's link down (401, or 410 for a
     * session's pass) - the TV tries once more, its links signed anew;
     * another refusal, or no answer, is the reason; an answer, the TV tries
     * once more ([again]). Failing again, the phone fetches its master once
     * more for the reason.
     */
    private suspend fun afterFailure(
        report: CastErrorReport,
        url: String?,
        ask: CastAsk,
        urlFor: (CastToken) -> String?,
        again: suspend (CastToken) -> CastAnswer,
    ): CastAnswer {
        if (!castMayRetry(report)) return CastAnswer.Failed(report)
        var probe = url?.let { fetchMaster(it) }
        // The server couldn't check the session just now: no reason against
        // the TV, and asked once more.
        if (sessionUnchecked(probe)) {
            delay(UNCHECKED_RETRY_MS)
            probe = url?.let { fetchMaster(it) }
        }
        giveUpWhereAnAdminStopped(probe)
        when (probe) {
            is MasterFetch.Answered -> if (probe.status >= 400 && !linkRefused(probe.status) && !sessionUnchecked(probe)) {
                return CastAnswer.Failed(report.copy(probe = CastProbe.Answered(probe.status)))
            }
            MasterFetch.NoAnswer -> return CastAnswer.Failed(report.copy(probe = CastProbe.NoAnswer))
            null -> Unit
        }
        val tok = tokenOrFail(ask.copy(fresh = probe is MasterFetch.Answered && linkRefused(probe.status), again = true))
        val second = again(tok)
        if (second !is CastAnswer.Failed) return second
        val seen = when (val p = urlFor(tok)?.let { fetchMaster(it) }.also(::giveUpWhereAnAdminStopped)) {
            is MasterFetch.Answered -> p.status.takeIf { it >= 400 }?.let { CastProbe.Answered(it) }
            MasterFetch.NoAnswer -> CastProbe.NoAnswer
            null -> null
        }
        return CastAnswer.Failed(second.report.copy(probe = seen))
    }

    /** A 410 that says an admin ended the session stops it here: nothing is
     *  loaded again. */
    private fun giveUpWhereAnAdminStopped(fetched: MasterFetch?) {
        val answer = (fetched as? MasterFetch.Answered)?.takeIf { it.status == 410 } ?: return
        val ended = playAnswer<SessionEnded>(answer.body)?.takeIf { it.by == "admin" } ?: return
        stopped(ended.name?.takeIf { it.isNotBlank() })
        throw CastGivenUp()
    }

    /** Whether the server says an admin stopped the stream of what [tv] was
     *  given: asked where the TV failed and is not loaded again. */
    suspend fun foundStopped(tv: CastTv): Boolean {
        val fetched = tv.contentUrl()?.let { fetchMaster(it) }
        return try {
            giveUpWhereAnAdminStopped(fetched)
            false
        } catch (e: CastGivenUp) {
            true
        }
    }

    private fun sessionUnchecked(fetched: MasterFetch?): Boolean =
        fetched is MasterFetch.Answered && fetched.status == 503 && "session_unchecked" in fetched.body

    /** The server turned the link down: its token ran out (401), or the play
     *  session it is the pass of has ended (410). */
    private fun linkRefused(status: Int): Boolean = status == 401 || status == 410

    /** The audio and subtitle [wish] asks for, once the TV has numbered its
     *  tracks - each side-loaded one known for the sidecar of [media] it is
     *  ([withWhatThePhoneKnows]); nothing sent where they are on already. */
    private suspend fun pickTracks(tv: CastTv, wish: CastTrackWish, media: CastMedia, master: HlsMaster?) {
        loadedLast = media to master
        val tracks = withWhatThePhoneKnows(tv.tracks(), media, master)
        val ids = castActiveTracks(tracks, tv.activeTrackIds(), wish) ?: return
        tv.setActiveTracks(ids)
    }

    /** What the phone loaded last, and the master it read of it. */
    private var loadedLast: Pair<CastMedia, HlsMaster?>? = null

    /** The load and the tracks on that [followParts] looked at last: it acts
     *  on a change only, so a TV that refuses is asked once. */
    private var followed: Pair<String, Set<Long>>? = null

    /** The TV's tracks, told what the phone knows of them where it plays what
     *  the phone loaded ([withWhatThePhoneKnows]). */
    fun known(tv: CastTv): List<TvTrack> {
        val tag = tv.status()?.tag
        val (media, master) = loadedLast?.takeIf { (m, _) -> tag != null && m.itemId == tag.itemId && m.extraId == tag.extraId }
            ?: return tv.tracks()
        return withWhatThePhoneKnows(tv.tracks(), media, master)
    }

    /** The TV's audio or subtitle may have been changed there: the
     *  foreign-language parts come on where no listed subtitle is, and follow
     *  the audio ([castPartsTracks]) - for a title of this phone's. */
    suspend fun followParts(tv: CastTv): Unit = mutex.withLock {
        val owner = writer()?.owner ?: return@withLock
        val tag = tv.status()?.tag?.takeIf { it.owner == owner } ?: return@withLock
        val active = tv.activeTrackIds()
        val seen = tag.load to active.toSet()
        if (seen == followed) return@withLock
        followed = seen
        castPartsTracks(known(tv), active)?.let { tv.setActiveTracks(it) }
    }

    private fun failure(tv: CastTv, itemId: String, report: CastErrorReport): CastFailure =
        CastFailure(tv.device ?: UNNAMED_CAST_DEVICE, castFailureDetails(report, serverHost(), tv.device, thisDevice()), itemId, report.serverUnreachable)
}
