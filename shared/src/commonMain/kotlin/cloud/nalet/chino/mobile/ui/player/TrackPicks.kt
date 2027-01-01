package cloud.nalet.chino.mobile.ui.player

import cloud.nalet.chino.mobile.data.api.AudioPick
import cloud.nalet.chino.mobile.data.api.SubtitlePick
import cloud.nalet.chino.mobile.data.api.TrackPicks

/*
 * The audio and the subtitles picked for a title, which its resume plays
 * (change 11.C56): the server keeps them with the resume point, on every
 * device of the account. A track is found again by its language and kind,
 * never by its place, name or label. The same on Android and iOS.
 */

/** The language of a subtitle pick that says "off". */
const val PICKED_OFF = "off"

/** A track's language as a pick says it, audio and subtitles alike: its
 *  shortest tag ("de" for "ger"), with a script or a region only where the
 *  track's says which one is meant ("zh-Hant", "pt-BR"), as the settings
 *  send theirs; "und" when unknown. */
fun pickLanguage(code: String?): String = namedTag(languageTag(code)).ifEmpty { "und" }

/** The pick of a subtitle tagged [tag]: its language, with what its title
 *  says of the script or region. */
fun subtitlePickOf(tag: String?, sdh: Boolean, forced: Boolean, commentary: Boolean): SubtitlePick =
    SubtitlePick(language = pickLanguage(tag), sdh = sdh, forced = forced, commentary = commentary)

/** The tracks of [tracks] in [picked]'s language: the ones of its very tag;
 *  without one, those of the language where the track's tag or the pick's is
 *  plain. Two different scripts or regions are not the same. */
private fun <T> inPickedLanguage(tracks: List<T>, picked: String, tag: (T) -> String?): List<T> {
    val want = pickLanguage(picked)
    val base = want.substringBefore('-')
    return tracks.filter { pickLanguage(tag(it)) == want }.ifEmpty {
        tracks.filter {
            val has = pickLanguage(tag(it))
            has.substringBefore('-') == base && (has == base || want == base)
        }
    }
}

/** Whether a subtitle's title says it is a commentary. */
fun saysCommentary(title: String?): Boolean = title?.contains("commentary", ignoreCase = true) == true

/** These picks, and [older]'s for what these don't say; null for neither. */
fun TrackPicks?.over(older: TrackPicks?): TrackPicks? {
    val audio = this?.audio ?: older?.audio
    val subtitle = this?.subtitle ?: older?.subtitle
    return if (audio == null && subtitle == null) null else TrackPicks(audio, subtitle)
}

/**
 * The picks one play of a title holds, over every load of it: those the
 * viewer made in it and those restored from the server (or, without it, from
 * the phone), and never what the settings or the file chose. Each save of the
 * place carries them.
 */
class HeldPicks {
    var held: TrackPicks? = null
        private set

    /** The title's kept picks: a pick made in this play stays over them. */
    fun restore(kept: TrackPicks?) {
        held = held.over(kept)
    }

    fun picked(audio: AudioPick) {
        held = TrackPicks(audio, held?.subtitle)
    }

    fun picked(subtitle: SubtitlePick) {
        held = TrackPicks(held?.audio, subtitle)
    }
}

/**
 * Whether a player that opens reads the title's kept picks: where it starts
 * at the title's saved place or with start over, and where another device's
 * start put it ([opened]). Not the episode a player goes on to, nor a preview
 * expanded ([followsSettings]): they follow the settings.
 */
fun readsPicks(followsSettings: Boolean, resumeSec: Int, opened: Boolean): Boolean =
    !followsSettings && (resumeSec <= 1 || opened)

/** The picks the phone kept with a place [positionSec] of a title, where that
 *  is a place it resumes at: none for one barely started or finished. */
fun picksAtPlace(picks: TrackPicks?, positionSec: Int, durationSec: Int): TrackPicks? =
    picks?.takeIf { resumeStartSec(ResumeInput(positionSec, durationSec.toDouble())) > 0 }

/** The tracks of [tracks] that are [pick]'s language and kind: none where the
 *  title no longer has it, several for its 5.1 and stereo versions. */
fun <T> pickedAudioTracks(
    tracks: List<T>,
    pick: AudioPick,
    language: (T) -> String?,
    commentary: (T) -> Boolean,
    described: (T) -> Boolean,
): List<T> = inPickedLanguage(
    tracks.filter { commentary(it) == pick.commentary && described(it) == pick.described },
    pick.language,
    language,
)

/** What a player does so that its audio is the pick. */
sealed interface AudioStep<out T> {
    /** It plays it, or the title has it no longer: nothing to do. */
    data object Keep : AudioStep<Nothing>

    /** Ask for [language]: the player's own rule then takes the version the
     *  output calls for. */
    data class Prefer(val language: String) : AudioStep<Nothing>

    data class Select<T>(val track: T) : AudioStep<T>
}

/** The step from [selected] to [pick], among [candidates] (the tracks that
 *  are it, [pickedAudioTracks]); [mayPrefer]: the language was not asked for
 *  yet. */
fun <T> audioStep(
    candidates: List<T>,
    selected: T?,
    pick: AudioPick,
    language: (T) -> String?,
    mayPrefer: Boolean,
): AudioStep<T> {
    val first = candidates.firstOrNull() ?: return AudioStep.Keep
    if (selected != null && selected in candidates) return AudioStep.Keep
    val want = pickLanguage(language(first))
    val elsewhere = selected == null || pickLanguage(language(selected)) != want
    return if (mayPrefer && elsewhere && want != "und") AudioStep.Prefer(want) else AudioStep.Select(first)
}

/** The track of [tracks] that is [pick]'s language and kind; null for none,
 *  and for "off". */
fun <T> pickedSubtitleTrack(
    tracks: List<T>,
    pick: SubtitlePick,
    tag: (T) -> String?,
    sdh: (T) -> Boolean,
    forced: (T) -> Boolean,
    commentary: (T) -> Boolean,
): T? {
    if (pick.language == PICKED_OFF) return null
    val alike = tracks.filter { sdh(it) == pick.sdh && forced(it) == pick.forced && commentary(it) == pick.commentary }
    return inPickedLanguage(alike, pick.language, tag).firstOrNull()
}

/** Puts [pick] on [session] as the viewer's own: "off", or the listed track
 *  of [tracks] that is it. Nothing where the title has it no longer - the
 *  settings apply - or the viewer has picked already. */
fun <T> SubtitleSession.restorePick(
    pick: SubtitlePick?,
    tracks: List<T>,
    id: (T) -> String,
    tag: (T) -> String?,
    sdh: (T) -> Boolean,
    forced: (T) -> Boolean,
    commentary: (T) -> Boolean,
) {
    if (pick == null || viewerPicked) return
    if (pick.language == PICKED_OFF) {
        viewerPicks(null)
    } else {
        pickedSubtitleTrack(tracks, pick, tag, sdh, forced, commentary)?.let { viewerPicks(id(it)) }
    }
}
