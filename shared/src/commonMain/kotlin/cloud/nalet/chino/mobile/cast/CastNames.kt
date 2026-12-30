package cloud.nalet.chino.mobile.cast

import cloud.nalet.chino.mobile.data.api.SidecarSubtitle
import cloud.nalet.chino.mobile.data.play.PlayerShows
import cloud.nalet.chino.mobile.data.play.Shown
import cloud.nalet.chino.mobile.ui.player.HlsMaster
import cloud.nalet.chino.mobile.ui.player.isSdhSubtitle
import cloud.nalet.chino.mobile.ui.player.languageTag
import cloud.nalet.chino.mobile.ui.player.sameSubtitleKey
import cloud.nalet.chino.mobile.ui.player.sidecarForced
import cloud.nalet.chino.mobile.ui.player.sidecarSubtitleName
import kotlin.math.roundToInt

/*
 * The TV's tracks under the names every player of a title knows them by, which
 * is how one device asks another for them: an audio track is the folder of its
 * playlist beside the master, a subtitle the server's id of its sidecar, and
 * one that only the master lists the folder of its playlist. The TV numbers
 * the tracks in its own way, so each is found again in the master.
 */

/** The media the TV plays as far as its tracks can be named: the [tracks] as
 *  it lists them, the ids [active], the [master] it was given from [masterUrl]
 *  (null while neither was read) and the title's [sidecars]. */
internal class CastTracksSeen(
    val tracks: List<TvTrack>,
    val active: List<Long>,
    val master: HlsMaster?,
    val masterUrl: String?,
    val sidecars: List<SidecarSubtitle>,
)

/** The folder of a rendition's playlist, [uri] as the master at [master]
 *  addresses it: "a0", "audio/1"; null for one that isn't beside it. */
internal fun renditionFolder(master: String, uri: String?): String? {
    val path = uri?.substringBefore('?')?.takeIf { it.isNotEmpty() } ?: return null
    val beside = pathOf(master).substringBeforeLast('/') + "/"
    val relative = when {
        "://" in path || path.startsWith("/") -> pathOf(path).takeIf { it.startsWith(beside) }?.removePrefix(beside)
        else -> path.removePrefix("./")
    }
    return relative?.takeUnless { it.startsWith("..") }?.substringBeforeLast('/', "")?.ifEmpty { null }
}

private fun pathOf(address: String): String {
    val bare = address.substringBefore('?')
    return if ("://" in bare) "/" + bare.substringAfter("://").substringAfter('/', "") else bare
}

/** The rendition among [renditions] that the TV lists as [track], one of
 *  [listed]: the one of its language and name, else the one at its place where
 *  the TV lists as many as the master has. */
private fun <T> rendition(
    track: TvTrack,
    listed: List<TvTrack>,
    renditions: List<T>,
    language: (T) -> String?,
    name: (T) -> String?,
): T? {
    val spoken = renditions.filter { languageTag(language(it)) == languageTag(track.language) }
    spoken.singleOrNull { name(it) == track.name }?.let { return it }
    if (listed.size != renditions.size) return null
    return renditions.getOrNull(listed.indexOfFirst { it.id == track.id })?.takeIf { it in spoken }
}

/** What [track] of [seen] is called; null where it can't be told. */
internal fun castTrackName(track: TvTrack, seen: CastTracksSeen): String? {
    track.sidecarId?.let { return sidecarSubtitleName(it) }
    val master = seen.master ?: return null
    val url = seen.masterUrl ?: return null
    // The master's own: the TV's of that kind that the phone did not put there.
    val listed = seen.tracks.filter { it.type == track.type && it.sidecarId == null }
    return when (track.type) {
        TvTrackType.Audio -> rendition(track, listed, master.audio, { it.language }, { it.name })
            ?.let { renditionFolder(url, it.uri) }
        TvTrackType.Text -> rendition(track, listed, master.subtitles, { it.language }, { it.name })?.let { of ->
            // A rendition of a subtitle the server lists goes by its id.
            val key = sameSubtitleKey(of.language, of.forced, isSdhSubtitle(of.name, of.characteristics))
            seen.sidecars.firstOrNull { sameSubtitleKey(it.lang, sidecarForced(it), isSdhSubtitle(it.label)) == key }
                ?.let { sidecarSubtitleName(it.id) }
                ?: renditionFolder(url, of.uri)
        }
        else -> null
    }
}

/** The tracks to have on for the audio [name]; null where the TV's media has
 *  none of that name. */
internal fun castAudioIds(seen: CastTracksSeen, name: String): List<Long>? {
    val audio = seen.tracks.filter { it.type == TvTrackType.Audio }
    val wanted = audio.firstOrNull { castTrackName(it, seen) == name } ?: return null
    return seen.active.filter { id -> audio.none { it.id == id } } + wanted.id
}

/** The tracks to have on for the subtitle [name], null: none; null where the
 *  TV's media has none of that name. */
internal fun castSubtitleIds(seen: CastTracksSeen, name: String?): List<Long>? {
    val text = seen.tracks.filter { it.type == TvTrackType.Text }
    val rest = seen.active.filter { id -> text.none { it.id == id } }
    if (name == null) return rest
    val wanted = text.firstOrNull { !it.forced && castTrackName(it, seen) == name } ?: return null
    return rest + wanted.id
}

/** What the cast's beats tell the person's other devices. [volume]: the TV's
 *  level from 0 to 1. [part]: null while the title's parts aren't known. */
internal fun castShows(
    seen: CastTracksSeen,
    loading: Boolean,
    durationMs: Long?,
    rate: Double?,
    volume: Double?,
    muted: Boolean?,
    part: Shown?,
): PlayerShows {
    val on = seen.tracks.filter { it.id in seen.active }
    val subtitle = on.firstOrNull { it.type == TvTrackType.Text && !it.forced }
    return PlayerShows(
        loading = loading,
        durationSec = durationMs?.takeIf { it > 0 }?.let { (it / 1000).toInt() },
        rate = rate,
        audio = on.firstOrNull { it.type == TvTrackType.Audio }?.let { castTrackName(it, seen) },
        subtitle = when {
            seen.tracks.isEmpty() -> null
            subtitle == null -> Shown(null)
            else -> castTrackName(subtitle, seen)?.let(::Shown)
        },
        volume = volume?.let { (it * 100).roundToInt() },
        muted = muted,
        part = part,
    )
}
