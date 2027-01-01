package cloud.nalet.chino.mobile.cast

import cloud.nalet.chino.mobile.data.api.AudioPick
import cloud.nalet.chino.mobile.data.api.SidecarSubtitle
import cloud.nalet.chino.mobile.data.api.SubtitlePick
import cloud.nalet.chino.mobile.data.api.TrackInfo
import cloud.nalet.chino.mobile.data.play.PlayerShows
import cloud.nalet.chino.mobile.data.play.Shown
import cloud.nalet.chino.mobile.ui.player.HlsMaster
import cloud.nalet.chino.mobile.ui.player.MasterSubtitle
import cloud.nalet.chino.mobile.ui.player.PICKED_OFF
import cloud.nalet.chino.mobile.ui.player.SubtitleKind
import cloud.nalet.chino.mobile.ui.player.displayName
import cloud.nalet.chino.mobile.ui.player.isSdhSubtitle
import cloud.nalet.chino.mobile.ui.player.languageTag
import cloud.nalet.chino.mobile.ui.player.pickLanguage
import cloud.nalet.chino.mobile.ui.player.sameSubtitleKey
import cloud.nalet.chino.mobile.ui.player.saysCommentary
import cloud.nalet.chino.mobile.ui.player.sidecarForced
import cloud.nalet.chino.mobile.ui.player.sidecarSubtitleName
import cloud.nalet.chino.mobile.ui.player.subtitleKind
import cloud.nalet.chino.mobile.ui.player.subtitleLanguage
import cloud.nalet.chino.mobile.ui.player.subtitlePickOf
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
 *  and the title's [sidecars] (null while they were not read). */
internal class CastTracksSeen(
    val tracks: List<TvTrack>,
    val active: List<Long>,
    val master: HlsMaster?,
    val masterUrl: String?,
    val sidecars: List<SidecarSubtitle>?,
    /** The title's audio tracks as /play/info describes them, empty while they
     *  were not read: a track's kind. */
    val audio: List<TrackInfo> = emptyList(),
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
 *  [listed]: the one of its language and name. Else, of an audio track, the
 *  one at its place where the TV lists as many as the master has; of a
 *  subtitle, never by a place: the only one of its language where the TV too
 *  lists one of it. */
private fun <T> rendition(
    track: TvTrack,
    listed: List<TvTrack>,
    renditions: List<T>,
    language: (T) -> String?,
    name: (T) -> String?,
): T? {
    val spoken = renditions.filter { languageTag(language(it)) == languageTag(track.language) }
    spoken.singleOrNull { name(it) == track.name }?.let { return it }
    if (track.type == TvTrackType.Text) {
        return spoken.singleOrNull()?.takeIf { listed.count { languageTag(it.language) == languageTag(track.language) } == 1 }
    }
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
        TvTrackType.Text -> seen.sidecars?.let { sidecars ->
            rendition(track, listed, master.subtitles, { it.language }, { it.name })?.let { of ->
                // A rendition of a subtitle the server lists goes by its id.
                sidecarOf(of, master.subtitles, sidecars)?.let { sidecarSubtitleName(it.id) } ?: renditionFolder(url, of.uri)
            }
        }
        else -> null
    }
}

/** Which of the server's [sidecars] the [rendition] is, one of the master's
 *  [renditions]; null where it can't be told. One of a kind — language,
 *  forced, for the hard of hearing — on each side is that one. Of several, the
 *  one whose label is the rendition's name, where each is there once. Their
 *  places say nothing: the server lists them in no order of the package's. */
private fun sidecarOf(rendition: MasterSubtitle, renditions: List<MasterSubtitle>, sidecars: List<SidecarSubtitle>): SidecarSubtitle? {
    fun kindOf(of: MasterSubtitle) = sameSubtitleKey(of.language, of.forced, isSdhSubtitle(of.name, of.characteristics))
    val kind = kindOf(rendition)
    val alike = renditions.filter { kindOf(it) == kind }
    // A picture subtitle is never a rendition of the master.
    val same = sidecars.filter {
        subtitleKind(it.format) == SubtitleKind.Text && sameSubtitleKey(it.lang, sidecarForced(it), isSdhSubtitle(it.label)) == kind
    }
    if (alike.size == 1 && same.size == 1) return same.single()
    // "German" and "German (2)" are one name, numbered by the master: which
    // of the two a label "German" means isn't said.
    val name = rendition.name?.let(::unnumbered) ?: return null
    if (alike.count { it.name?.let(::unnumbered) == name } != 1) return null
    return same.singleOrNull { it.label == rendition.name }
}

private val NUMBERED = Regex(""" \(\d+\)$""")

private fun unnumbered(name: String) = name.replace(NUMBERED, "")

/** What this phone's own controls ask for [track] by: the TV's own number of
 *  it, which needs nothing read and no server. */
internal fun tvTrackName(track: TvTrack): String = "tv:${track.id}"

private fun TvTrack.isCalled(name: String, seen: CastTracksSeen) = tvTrackName(this) == name || castTrackName(this, seen) == name

/** The tracks to have on for the audio [name]; null where the TV's media has
 *  none of that name. */
internal fun castAudioIds(seen: CastTracksSeen, name: String): List<Long>? {
    val audio = seen.tracks.filter { it.type == TvTrackType.Audio }
    val wanted = audio.firstOrNull { it.isCalled(name, seen) } ?: return null
    return seen.active.filter { id -> audio.none { it.id == id } } + wanted.id
}

/** The tracks to have on for the subtitle [name], null: none; null where the
 *  TV's media has none of that name. */
internal fun castSubtitleIds(seen: CastTracksSeen, name: String?): List<Long>? {
    val text = seen.tracks.filter { it.type == TvTrackType.Text }
    val rest = seen.active.filter { id -> text.none { it.id == id } }
    if (name == null) return rest
    val wanted = text.firstOrNull { !it.forced && it.isCalled(name, seen) } ?: return null
    return rest + wanted.id
}

/** The pick of the audio asked for by [name] (change 11.C56); null where
 *  the TV has none of that name or its kind can't be told. */
internal fun castAudioPick(seen: CastTracksSeen, name: String): AudioPick? {
    val track = seen.tracks.firstOrNull { it.type == TvTrackType.Audio && it.isCalled(name, seen) } ?: return null
    val folder = castTrackName(track, seen)
    val info = seen.audio.firstOrNull { folder != null && (it.rendition == folder || it.surround?.rendition == folder) }
        ?: seen.audio.singleOrNull { track.name != null && it.displayName == track.name }
        ?: return null
    return AudioPick(pickLanguage(track.language ?: info.language), info.commentary, info.described)
}

/** The pick of the subtitle asked for by [name], null: off; null where the TV
 *  has none of that name. */
internal fun castSubtitlePick(seen: CastTracksSeen, name: String?): SubtitlePick? {
    if (name == null) return SubtitlePick(PICKED_OFF)
    val track = seen.tracks.firstOrNull { it.type == TvTrackType.Text && !it.forced && it.isCalled(name, seen) } ?: return null
    val sidecar = track.sidecarId?.let { id -> seen.sidecars?.firstOrNull { it.id == id } }
    val title = sidecar?.label ?: track.name
    return subtitlePickOf(
        subtitleLanguage(sidecar?.lang ?: track.language, title),
        sdh = track.sdh || isSdhSubtitle(title),
        forced = false,
        commentary = saysCommentary(title),
    )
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
