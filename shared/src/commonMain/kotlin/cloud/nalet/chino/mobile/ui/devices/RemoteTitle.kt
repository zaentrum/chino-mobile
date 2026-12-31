package cloud.nalet.chino.mobile.ui.devices

import cloud.nalet.chino.mobile.data.api.ChinoApi
import cloud.nalet.chino.mobile.data.api.Episode
import cloud.nalet.chino.mobile.data.api.PlayInfo
import cloud.nalet.chino.mobile.data.api.Segment
import cloud.nalet.chino.mobile.data.api.SidecarSubtitle
import cloud.nalet.chino.mobile.data.api.TrackInfo
import cloud.nalet.chino.mobile.data.devices.CastPlays
import cloud.nalet.chino.mobile.data.devices.CastTrack
import cloud.nalet.chino.mobile.data.devices.DevicePlaying
import cloud.nalet.chino.mobile.data.model.FileEntry
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.data.model.fileEntries
import cloud.nalet.chino.mobile.ui.player.AudioLabelInput
import cloud.nalet.chino.mobile.ui.player.SubtitleKind
import cloud.nalet.chino.mobile.ui.player.SubtitleLabelInput
import cloud.nalet.chino.mobile.ui.player.SubtitleMenu
import cloud.nalet.chino.mobile.ui.player.audioDetail
import cloud.nalet.chino.mobile.ui.player.audioLabels
import cloud.nalet.chino.mobile.ui.player.displayName
import cloud.nalet.chino.mobile.ui.player.isAiSubtitle
import cloud.nalet.chino.mobile.ui.player.isSdhSubtitle
import cloud.nalet.chino.mobile.ui.player.sidecarForced
import cloud.nalet.chino.mobile.ui.player.subtitleKind
import cloud.nalet.chino.mobile.ui.player.subtitleLabel
import cloud.nalet.chino.mobile.ui.player.subtitleLanguage
import cloud.nalet.chino.mobile.ui.player.subtitleMenu
import kotlinx.coroutines.CancellationException

/*
 * What the full controls know of the title a device plays, beyond what the
 * device says: its episode's name, its marks, whether there is an episode
 * before and after it, and its tracks as the player's menus name them. The
 * master playlist is never asked for: that can start an encode.
 */

/** A track the other device can be asked for by [name]; [twin] is its stereo
 *  form, asked where the device can't play it. */
internal data class AudioRow(val name: String, val label: String, val detail: String?, val twin: String? = null)

/** A subtitle the other device can be asked for by [name]. */
internal data class RemoteSubtitle(
    val name: String,
    val label: String,
    /** Its language, with what its title says of it. */
    val tag: String,
    val forced: Boolean,
    val sdh: Boolean,
    val ai: Boolean,
    val picture: Boolean,
    /** A track of the file's own. */
    val own: Boolean,
)

/** The settings the subtitle menu is ordered by, the phone's own as its
 *  player's menu is. */
internal data class MenuLanguages(
    val subtitle: String?,
    val audio: String?,
    val server: List<String>,
    val phone: String?,
)

internal data class RemoteTitle(
    /** The episode's name; null for a film or an extra. */
    val episodeName: String? = null,
    /** The intro, the recap and the credits. */
    val segments: List<Segment> = emptyList(),
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
    /** More than one, or none. */
    val audio: List<AudioRow> = emptyList(),
    val subtitles: List<RemoteSubtitle> = emptyList(),
    val languages: MenuLanguages? = null,
    /** The tracks are not read yet: the menus' button stands where the title
     *  before had it, off. */
    val tracksPending: Boolean = false,
) {
    /** Whether the subtitles menu lists anything. */
    val hasSubtitles: Boolean get() = subtitles.any { !it.forced }

    /** Whether the menus have their button. */
    val hasTracks: Boolean get() = audio.isNotEmpty() || hasSubtitles || tracksPending
}

/** The player's subtitle menu of [title]'s tracks, [on] the one the device
 *  says it shows. */
internal fun remoteMenu(title: RemoteTitle, on: String?): SubtitleMenu<RemoteSubtitle> {
    val languages = title.languages ?: return SubtitleMenu(emptyList(), emptyList())
    return subtitleMenu(
        tracks = title.subtitles,
        tag = { it.tag },
        forced = { it.forced },
        sdh = { it.sdh },
        label = { it.label },
        preferred = languages.subtitle,
        serverLanguages = languages.server,
        audio = languages.audio,
        device = languages.phone,
        on = { it.name == on },
        own = { it.own },
        ai = { it.ai },
        picture = { it.picture },
        retag = { kept, twin -> kept.copy(tag = twin.tag) },
    )
}

/** The row marked for the subtitle a device says it shows: its name, null for
 *  "off" (none, or the foreign-language parts, which are no row), or
 *  [NOTHING_MARKED] where the menu has no such track. */
internal fun markedSubtitle(menu: SubtitleMenu<RemoteSubtitle>, said: String?): String? = when {
    said == null -> null
    menu.top.any { it.name == said } || menu.more.any { it.name == said } -> said
    menu.parts.any { it.name == said } -> null
    else -> NOTHING_MARKED
}

internal const val NOTHING_MARKED = "?"

/** A track's name as a device takes one. */
private val TRACK_NAME = Regex("[A-Za-z0-9._:/-]{1,64}")

internal fun fitting(name: String?): String? = name?.takeIf { TRACK_NAME.matches(it) }

/** The audio rows of /play/info's tracks, named as the player names its own:
 *  those a device can be asked for, and only where there is a choice. */
internal fun audioRows(tracks: List<TrackInfo>): List<AudioRow> {
    val details = tracks.map { audioDetail(it.codec, it.channels) }
    val labels = audioLabels(tracks.mapIndexed { i, t -> AudioLabelInput(t.language, t.displayName, details[i]) })
    val rows = tracks.mapIndexedNotNull { i, track ->
        val name = fitting(track.rendition) ?: return@mapIndexedNotNull null
        // The entry right after a 5.1 track of the same group is its stereo
        // form; a file that isn't packaged has no groups.
        val twin = tracks.getOrNull(i + 1)?.takeIf {
            (track.channels ?: 0) > 2 && (it.channels ?: 0) <= 2 && track.group != null && it.group == track.group
        }?.let { fitting(it.rendition) }
        AudioRow(name, labels[i], details[i], twin)
    }
    return if (rows.size < 2) emptyList() else rows
}

/** The title's sidecars and, of a file that isn't packaged, its own text
 *  streams, as the players name them: those with a name a device takes. */
internal fun subtitleRows(sidecars: List<SidecarSubtitle>, info: PlayInfo?): List<RemoteSubtitle> {
    val files = sidecars.mapNotNull { s ->
        val name = fitting(s.id) ?: return@mapNotNull null
        row(name, s.lang, s.label, sidecarForced(s), subtitleKind(s.format), own = false)
    }
    val streams = if (info == null || info.mode.equals("packaged", ignoreCase = true)) emptyList() else {
        info.subtitleTracks.mapNotNull { t ->
            val index = t.index?.takeIf { it >= 0 } ?: return@mapNotNull null
            // A picture stream of the file can't be drawn by any player.
            if (subtitleKind(t.codec) != SubtitleKind.Text) return@mapNotNull null
            row("emb:$index", t.language, t.title, t.forced, SubtitleKind.Text, own = true)
        }
    }
    return files + streams
}

private fun row(name: String, lang: String?, title: String?, forced: Boolean, kind: SubtitleKind, own: Boolean): RemoteSubtitle {
    val sdh = isSdhSubtitle(title)
    return RemoteSubtitle(
        name = name,
        label = subtitleLabel(SubtitleLabelInput(lang, title, sdh)),
        tag = subtitleLanguage(lang, title),
        forced = forced,
        sdh = sdh,
        ai = isAiSubtitle(title),
        picture = kind != SubtitleKind.Text,
        own = own,
    )
}

/** The audio the TV of this phone's cast loaded, where there is a choice. */
internal fun castAudioRows(tracks: List<CastTrack>): List<AudioRow> {
    if (tracks.size < 2) return emptyList()
    val labels = audioLabels(tracks.map { AudioLabelInput(it.language, it.title, null) })
    return tracks.mapIndexed { i, track -> AudioRow(track.name, labels[i], null) }
}

/** The subtitles the TV of this phone's cast loaded, as the players name
 *  them. */
internal fun castSubtitleRows(tracks: List<CastTrack>): List<RemoteSubtitle> = tracks.map { track ->
    val sdh = track.sdh || isSdhSubtitle(track.title)
    RemoteSubtitle(
        name = track.name,
        label = subtitleLabel(SubtitleLabelInput(track.language, track.title, sdh)),
        tag = subtitleLanguage(track.language, track.title),
        forced = false,
        sdh = sdh,
        ai = isAiSubtitle(track.title),
        picture = false,
        own = track.own,
    )
}

/** This title as this phone's [cast] has it: the tracks are those its TV
 *  loaded, and there is an episode before and after it where the cast says. */
internal fun RemoteTitle.ofCast(cast: CastPlays, languages: MenuLanguages) = copy(
    audio = castAudioRows(cast.audio),
    subtitles = castSubtitleRows(cast.subtitles),
    languages = languages,
    hasPrevious = cast.hasPrevious,
    hasNext = cast.hasNext,
    tracksPending = false,
)

/** What has been read of one title. A part is null until it is read, and
 *  where it could not be. */
internal data class TitleParts(
    val item: Item? = null,
    /** The episodes of its series, one entry a file. */
    val entries: List<FileEntry<Episode>>? = null,
    val info: PlayInfo? = null,
    val sidecars: List<SidecarSubtitle>? = null,
    val languages: MenuLanguages? = null,
    val segments: List<Segment>? = null,
) {
    /** This read over [before], one of the same title: what this one missed
     *  stays. */
    fun over(before: TitleParts) = TitleParts(
        item = item ?: before.item,
        entries = entries ?: before.entries,
        info = info ?: before.info,
        sidecars = sidecars ?: before.sidecars,
        languages = languages ?: before.languages,
        segments = segments ?: before.segments,
    )
}

/** What the controls keep of the title they read: of the device [key], the
 *  item [id], its [parts], and what showed [before] it. */
internal data class HeldTitle(val key: String, val id: String, val parts: TitleParts, val before: RemoteTitle = RemoteTitle())

/** The item a title is read of: none of an extra, which has its film's item
 *  id, and none of which the server names no title. */
internal val DevicePlaying.readId: String? get() = itemId?.takeIf { extraId == null }

/**
 * The title of the item [id] as its [parts] say it, for a device that [can] do
 * these things. Until its episodes are read, previous and next stay where
 * [before] had them, and until its tracks are, the menus' button.
 */
internal fun titleOf(id: String, can: Set<String>, parts: TitleParts, before: RemoteTitle): RemoteTitle {
    val item = parts.item
    val series = item?.seriesId
    // A film has no episode before or after it.
    val film = item != null && series == null
    val entries = parts.entries
    val at = entries?.indexOfFirst { id in it.ids }
    val audio = if ("audio" in can) audioRows(parts.info?.audioTracks.orEmpty()) else emptyList()
    val subtitles = if ("subtitles" in can) subtitleRows(parts.sidecars.orEmpty(), parts.info) else emptyList()
    return RemoteTitle(
        episodeName = item?.title?.takeIf { series != null },
        segments = parts.segments.orEmpty().filter { it.kind.lowercase() in MARKED },
        hasPrevious = !film && (if (at != null) at > 0 else before.hasPrevious),
        hasNext = !film && (if (at != null) at >= 0 && at < entries.lastIndex else before.hasNext),
        audio = audio,
        subtitles = subtitles,
        languages = parts.languages,
        tracksPending = parts.info == null && audio.isEmpty() && subtitles.isEmpty() && before.hasTracks,
    )
}

/** The title [playing] on the device [key], as far as [held] knows it: of
 *  another item than the one read, what stays until that is read. */
internal fun heldTitle(held: HeldTitle?, key: String, playing: DevicePlaying?, can: Set<String>): RemoteTitle {
    val id = playing?.readId ?: return RemoteTitle()
    val mine = held?.takeIf { it.key == key } ?: return RemoteTitle()
    val read = titleOf(mine.id, can, mine.parts, mine.before)
    return if (mine.id == id) read else titleOf(id, can, TitleParts(), before = read)
}

/** [held] once [parts] have been read of the item [id] on the device [key]. */
internal fun readInto(held: HeldTitle?, key: String, id: String, can: Set<String>, parts: TitleParts): HeldTitle {
    val mine = held?.takeIf { it.key == key }
    return if (mine?.id == id) {
        HeldTitle(key, id, parts.over(mine.parts), mine.before)
    } else {
        HeldTitle(key, id, parts, heldTitle(mine, key, DevicePlaying(itemId = id), can))
    }
}

/** The series of an episode; null of a film. */
private val Item.seriesId: String? get() = parentId?.takeIf { kind == null || kind == "episode" }

/** Reads the title of the item [id] for a device that [can] do these things.
 *  A part that can't be read is null. */
internal suspend fun readTitle(
    api: ChinoApi,
    id: String,
    can: Set<String>,
    /** This phone's caps for a list of tracks ([remoteCaps]). */
    caps: String,
    languages: suspend () -> MenuLanguages,
): TitleParts {
    val item = attempt { api.getItem(id) }
    val entries = item?.seriesId?.takeIf { "next" in can || "previous" in can }?.let { series ->
        attempt { fileEntries(api.seriesEpisodes(series).seasons.flatMap { it.episodes }) }
    }
    val tracks = "audio" in can || "subtitles" in can
    return TitleParts(
        item = item,
        entries = entries,
        info = if (tracks) attempt { api.playInfo(id, caps = caps) } else null,
        sidecars = if ("subtitles" in can) attempt { api.itemSubtitles(id).subtitles } else null,
        languages = if ("subtitles" in can) attempt { languages() } else null,
        segments = attempt { api.itemSegments(id).segments },
    )
}

/** This phone's [own] caps as a list of another device's tracks is asked for
 *  with: E-AC-3 added, so that the 5.1 tracks are in it, and `native` left
 *  out, so that they are entries of their own. */
internal fun remoteCaps(own: String): String {
    val tokens = own.split(',').filter { it.isNotBlank() && it != "native" }
    return (if ("eac3" in tokens) tokens else tokens + "eac3").joinToString(",")
}

private val MARKED = setOf("intro", "recap", "credits")

private suspend fun <T> attempt(read: suspend () -> T): T? = try {
    read()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null
}
