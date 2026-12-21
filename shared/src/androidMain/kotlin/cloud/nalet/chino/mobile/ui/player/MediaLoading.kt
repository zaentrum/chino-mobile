package cloud.nalet.chino.mobile.ui.player

import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.SingleSampleMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/*
 * How the player loads a title's media: its HLS master, playlists and
 * segments, and the sidecar subtitles beside them - each with the same rule
 * for a load that fails ([MediaLoadErrorPolicy]).
 */

/**
 * Media3's rule for a load that failed, but for the answers asking again
 * can't change, which are final at once:
 *
 * - 401: the server refuses the stream token, which the link carries. The
 *   player hears of it, signs a new one and rebuilds ([mediaRefusalOf]).
 * - 404 on a playlist (.m3u8): chino-stream has no playback asset for the
 *   item. A 404 on a segment keeps Media3's own rule (it backs off).
 */
internal class MediaLoadErrorPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val answer = info.exception as? HttpDataSource.InvalidResponseCodeException
        if (answer?.responseCode == 401) return C.TIME_UNSET
        if (answer != null && answer.responseCode == 404 && answer.dataSpec.uri.toString().contains(".m3u8")) return C.TIME_UNSET
        return super.getRetryDelayMsFor(info)
    }
}

/** A title's HLS source, read through [data]. */
internal fun titleSources(data: DataSource.Factory): HlsMediaSource.Factory =
    HlsMediaSource.Factory(data).setLoadErrorHandlingPolicy(MediaLoadErrorPolicy())

/** A sidecar subtitle's source, read through [data]: a load error ends the
 *  subtitle there, and the playback goes on. */
internal fun subtitleSources(data: DataSource.Factory): SingleSampleMediaSource.Factory =
    SingleSampleMediaSource.Factory(data).setLoadErrorHandlingPolicy(MediaLoadErrorPolicy())
