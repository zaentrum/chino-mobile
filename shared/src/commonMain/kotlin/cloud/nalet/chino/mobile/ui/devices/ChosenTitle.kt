package cloud.nalet.chino.mobile.ui.devices

import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.api.Episode
import cloud.nalet.chino.mobile.data.api.PlayInfo
import cloud.nalet.chino.mobile.data.api.SidecarSubtitle
import cloud.nalet.chino.mobile.data.devices.ChosenTracks
import cloud.nalet.chino.mobile.data.devices.PagePress
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.data.model.episodeCode
import cloud.nalet.chino.mobile.ui.player.PlayChoice
import cloud.nalet.chino.mobile.ui.player.autoSubtitleTrack
import cloud.nalet.chino.mobile.ui.player.preferredAudioTrack
import cloud.nalet.chino.mobile.ui.zap.zapCodecCaps
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/*
 * A title that is started on the chosen device from its page (casting.md
 * 14.7.3): how the bar writes it, and the tracks this phone would take for it.
 */

/** How long a title's tracks are waited for; after it, the other device takes
 *  its own choice. */
private const val TRACKS_WAIT_MS = 3_000L

/** The press on [button] of the page of [item], for the title [id]: [item]'s
 *  own, or one of its [episodes]. [resumeSec]: where the page resumes it. */
internal fun pagePress(item: Item, episodes: List<Episode>, button: String, id: String, over: Boolean, resumeSec: Int?): PagePress {
    val code = episodes.firstOrNull { it.id == id }?.let { episodeCode(it.seasonNumber, it.episodeNumber, it.episodeEnd) }.orEmpty()
    return PagePress(button, id, title = if (code.isEmpty()) item.title else "${item.title} — $code", show = item.title, over = over, positionSec = resumeSec?.takeIf { it > 0 })
}

/** The tracks this phone would take for the title [itemId], as far as they can
 *  be read. */
internal suspend fun ownTracks(container: AppContainer, itemId: String): ChosenTracks = coroutineScope {
    // The stereo twins and the 5.1 tracks are entries of their own then.
    val caps = zapCodecCaps().split(',').filter { it.isNotBlank() && it != "native" }.joinToString(",")
    val info = async { withTimeoutOrNull(TRACKS_WAIT_MS) { runCatching { container.chinoApi.playInfo(itemId, caps = caps.ifEmpty { null }) }.getOrNull() } }
    val sidecars = async { withTimeoutOrNull(TRACKS_WAIT_MS) { runCatching { container.chinoApi.itemSubtitles(itemId).subtitles }.getOrNull() } }
    val settings = container.playSettings(PlayChoice())
    chosenTracks(info.await(), sidecars.await(), settings.preferredAudioLang, settings.preferredSubLang)
}

/** The audio and the subtitle that would come on by themselves. What has no
 *  name another device takes is not said. */
internal fun chosenTracks(info: PlayInfo?, sidecars: List<SidecarSubtitle>?, audioPref: String?, subtitlePref: String?): ChosenTracks {
    if (info == null) return ChosenTracks()
    val track = preferredAudioTrack(info.audioTracks, audioPref)
    val audio = fitting(track?.rendition)
    if (sidecars == null) return ChosenTracks(audio)
    val on = autoSubtitleTrack(
        tracks = subtitleRows(sidecars, info),
        lang = { it.tag },
        forced = { it.forced },
        text = { !it.picture },
        audioLang = track?.language,
        subtitlePref = subtitlePref,
    )
    return ChosenTracks(audio, on?.name, subtitleSaid = true)
}
