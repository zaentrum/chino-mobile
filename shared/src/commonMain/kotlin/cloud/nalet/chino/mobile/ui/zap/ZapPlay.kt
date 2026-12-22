package cloud.nalet.chino.mobile.ui.zap

import cloud.nalet.chino.mobile.currentTimeMillis
import cloud.nalet.chino.mobile.data.auth.streamTokenOf
import cloud.nalet.chino.mobile.data.auth.withStreamToken
import cloud.nalet.chino.mobile.data.play.PlayReport
import cloud.nalet.chino.mobile.data.play.PlaySession
import cloud.nalet.chino.mobile.data.play.SessionState
import cloud.nalet.chino.mobile.ui.player.AfterRefusal
import cloud.nalet.chino.mobile.ui.player.MediaRefusal
import cloud.nalet.chino.mobile.ui.player.PlayerSession
import cloud.nalet.chino.mobile.ui.player.RebuildSpacing
import cloud.nalet.chino.mobile.ui.player.afterRefusal
import cloud.nalet.chino.mobile.ui.player.mediaRefusalOf
import kotlin.concurrent.Volatile
import kotlinx.coroutines.flow.StateFlow

/** Whether Zap's cards stream on this platform: a visit opens a play session
 *  only where they do. */
internal expect val zapPreviewsStream: Boolean

/**
 * What one visit's cards stream with: its play session, the links signed as
 * they are asked for, and what a card's player is refused.
 */
internal class ZapPlay(
    private val visit: PlayerSession,
    /** The account's stream token, the cards' links are built with. */
    private val streamToken: () -> String,
    private val now: () -> Long = { currentTimeMillis() },
) {
    val session: StateFlow<PlaySession?> get() = visit.session

    @Volatile
    private var signedAnewAt: Long? = null

    /** What the cards last said of themselves: a session opened after it is
     *  told. */
    @Volatile
    private var said: PlayReport? = null

    /** Opens the visit's session, with the card [itemId], and waits until it
     *  is known whether the cards may play. */
    suspend fun open(itemId: String): SessionState =
        visit.of(itemId, null).also { opened -> said?.let(opened::report) }.settled()

    /** [url] signed as the cards stream now: with the session's pass, else
     *  with the stream token. One that is not signed stays as it is. */
    fun link(url: String): String {
        if (streamTokenOf(url) == null) return url
        val with = session.value?.pass() ?: streamToken()
        return if (with.isEmpty()) url else withStreamToken(url, with)
    }

    /** What the bytes of [url] are kept under on the phone: the link with the
     *  stream token, whatever pass it is asked for with - so what was fetched
     *  ahead is found, and a new session does not fetch it again. */
    fun cacheKey(url: String): String {
        val token = streamToken()
        return if (token.isEmpty() || streamTokenOf(url) == null) url else withStreamToken(url, token)
    }

    /** The card that plays now. */
    fun show(itemId: String) {
        val held = session.value ?: return
        // The card it was opened with is gone from the server: another card's
        // is opened, so that the visit does not go on without one.
        if (held.state.value == SessionState.Missing && !held.isOf(itemId, null)) {
            visit.of(itemId, null).also { opened -> said?.let(opened::report) }
        } else {
            held.show(itemId)
        }
    }

    fun report(positionSec: Int, paused: Boolean) {
        val report = PlayReport(paused = paused, positionSec = positionSec)
        said = report
        session.value?.report(report)
    }

    /** The app left the front, or is back. */
    fun away(isAway: Boolean) {
        visit.away(isAway)
    }

    /** Asks whether the session still stands: a link was refused as ended,
     *  or the app is back in front. */
    fun checkSoon() {
        session.value?.checkSoon()
    }

    private val spacing = RebuildSpacing(now)

    /** A card's player stopped on a link refused as its session's end, loaded
     *  again [reloads] times since it last played: how long until it is
     *  loaded again; null to leave it. */
    suspend fun reloadAfterEnded(reloads: Int): Long? {
        val held = session.value ?: return null
        return if (afterRefusal(held.check(), reloads) == AfterRefusal.Reload) spacing.next() else null
    }

    /** What a card's player that was answered [status] does about the
     *  sign-in; null for an answer that says nothing of it. */
    fun refused(status: Int?): MediaRefusal? {
        if (status != 401) return null
        val refusal = mediaRefusalOf(status, signedAnewAt?.let { now() - it })
        if (refusal == MediaRefusal.SignAnew) signedAnewAt = now()
        return refusal
    }

    /** The viewer asks to try again: the links may be signed anew once more. */
    fun tryAgain() {
        signedAnewAt = null
    }

    fun end() {
        visit.end()
    }
}

/** What the preview players and the prefetcher ask of the visit on screen. */
internal object ZapLinks {
    @Volatile
    private var visit: ZapPlay? = null

    fun serve(play: ZapPlay) {
        visit = play
    }

    /** [play]'s visit is over; a newer one stays. */
    fun leave(play: ZapPlay) {
        if (visit === play) visit = null
    }

    fun link(url: String): String = visit?.link(url) ?: url

    fun cacheKey(url: String): String = visit?.cacheKey(url) ?: url

    fun sessionEnded() {
        visit?.checkSoon()
    }

    suspend fun reloadAfterEnded(reloads: Int): Long? = visit?.reloadAfterEnded(reloads)
}
