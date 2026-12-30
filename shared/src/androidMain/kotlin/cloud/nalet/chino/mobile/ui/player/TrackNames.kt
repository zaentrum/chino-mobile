package cloud.nalet.chino.mobile.ui.player

import androidx.media3.common.Player
import androidx.media3.exoplayer.hls.HlsManifest
import java.net.URI

/**
 * The name every player of a title knows a track by, which is how one device
 * asks another for it (spec/portal/people.md, A person's own devices): an
 * audio rendition is the folder of its playlist beside the master, a sidecar
 * subtitle the server's id, a stream of the file "emb:4", a subtitle that is
 * only in the master its playlist's folder. As the TV reads them.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun renditionName(player: Player, formatId: String?): String? {
    val master = (player.currentManifest as? HlsManifest)?.multivariantPlaylist ?: return null
    val id = formatId ?: return null
    // Media3 puts the place of its source before an id where sidecars are
    // merged in.
    val rendition = (master.audios + master.subtitles)
        .firstOrNull { it.format.id == id || id.endsWith(":${it.format.id}") } ?: return null
    return folderBeside(master.baseUri, rendition.url?.toString() ?: return null)
}

/** The folder of [playlist] beside [master]: "a0", "audio/1"; null for one
 *  that has none there. */
internal fun folderBeside(master: String, playlist: String): String? {
    val beside = pathOf(master)?.substringBeforeLast('/') ?: return null
    val path = pathOf(playlist) ?: return null
    if (!path.startsWith("$beside/")) return null
    return path.removePrefix("$beside/").substringBeforeLast('/', "").ifEmpty { null }
}

private fun pathOf(address: String): String? = runCatching { URI(address).path }.getOrNull()

/** The name of the subtitle whose [SubtitleTrack.key] is [key]; [formatId]:
 *  Media3's, for one only the master lists. */
internal fun subtitleNameOf(player: Player, key: String, formatId: String?): String? {
    if (!isSidecarKey(key)) return renditionName(player, formatId)
    return sidecarSubtitleName(key.substringAfter(SIDECAR_ID_PREFIX))
}
