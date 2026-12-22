package cloud.nalet.chino.mobile.ui.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.SingleSampleMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/*
 * How the player loads a title's media: its HLS master, playlists and
 * segments, and the sidecar subtitles beside them - each signed as its play
 * session has it ([sessionSources]) and with the same rule for a load that
 * fails ([MediaLoadErrorPolicy]).
 */

/** A request the server refuses as its session's end is asked again after
 *  this: the session is asked meanwhile, and a new one signs the request. */
internal const val SESSION_REFUSED_RETRY_MS = 2_000L

/** A request the server couldn't hold against its session is asked again
 *  after this (503 session_unchecked, Retry-After 1). */
internal const val SESSION_UNCHECKED_RETRY_MS = 1_000L

/** [upstream] with each request's address as [link] signs it at that moment:
 *  a new pass reaches a player that is already playing. */
internal fun sessionSources(upstream: DataSource.Factory, link: (String) -> String): DataSource.Factory =
    ResolvingDataSource.Factory(upstream) { spec ->
        val url = spec.uri.toString()
        val signed = link(url)
        if (signed == url) spec else spec.withUri(Uri.parse(signed))
    }

/**
 * Media3's rule for a load that failed, but for the answers that mean
 * something of their own:
 *
 * - 401: the server refuses the stream token, which the link carries. Final:
 *   the player hears of it, signs a new one and rebuilds ([mediaRefusalOf]).
 * - 404 on a playlist (.m3u8): chino-stream has no playback asset for the
 *   item. Final. A 404 on a segment keeps Media3's own rule (it backs off).
 * - 410: the session the link was signed for has ended. [onSessionEnded]
 *   asks who ended it, and the request is made again, signed anew.
 * - 503 session_unchecked: asked again shortly.
 *
 * Neither of the last two says anything about a rendition, which is never
 * set aside for them.
 */
internal class MediaLoadErrorPolicy(private val onSessionEnded: () -> Unit = {}) : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val answer = info.exception as? HttpDataSource.InvalidResponseCodeException
        if (answer?.responseCode == 401) return C.TIME_UNSET
        if (answer != null && answer.responseCode == 404 && answer.dataSpec.uri.toString().contains(".m3u8")) return C.TIME_UNSET
        if (answer?.responseCode == 410) {
            onSessionEnded()
            return SESSION_REFUSED_RETRY_MS
        }
        if (sessionUnchecked(answer)) return SESSION_UNCHECKED_RETRY_MS
        return super.getRetryDelayMsFor(info)
    }

    override fun getFallbackSelectionFor(
        fallbackOptions: LoadErrorHandlingPolicy.FallbackOptions,
        loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo,
    ): LoadErrorHandlingPolicy.FallbackSelection? {
        val answer = loadErrorInfo.exception as? HttpDataSource.InvalidResponseCodeException
        if (answer?.responseCode == 410 || sessionUnchecked(answer)) return null
        return super.getFallbackSelectionFor(fallbackOptions, loadErrorInfo)
    }

}

/** Whether the server couldn't hold the request against its session just
 *  now: nothing was played, and the session has not ended. */
internal fun sessionUnchecked(answer: HttpDataSource.InvalidResponseCodeException?): Boolean =
    answer?.responseCode == 503 && answer.responseBody.decodeToString().contains("session_unchecked")

/** A title's HLS source, read through [data]. */
internal fun titleSources(data: DataSource.Factory, onSessionEnded: () -> Unit = {}): HlsMediaSource.Factory =
    HlsMediaSource.Factory(data).setLoadErrorHandlingPolicy(MediaLoadErrorPolicy(onSessionEnded))

/** A sidecar subtitle's source, read through [data]: a load error ends the
 *  subtitle there, and the playback goes on. */
internal fun subtitleSources(data: DataSource.Factory, onSessionEnded: () -> Unit = {}): SingleSampleMediaSource.Factory =
    SingleSampleMediaSource.Factory(data).setLoadErrorHandlingPolicy(MediaLoadErrorPolicy(onSessionEnded))
