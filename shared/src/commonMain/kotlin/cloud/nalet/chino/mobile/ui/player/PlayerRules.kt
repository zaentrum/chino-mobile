package cloud.nalet.chino.mobile.ui.player

import cloud.nalet.chino.mobile.data.api.Segment
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.data.model.episodeCode

/**
 * The player's rules about segments, the up-next countdown and the heading —
 * the same on Android and iOS (chino-web's and the TV's): pure, so both
 * players read the same answers and the tests pin them.
 */

/** Segment kinds that get a manual "Skip …" pill. Matches web's
 *  skipSegment('intro' | 'credits' | 'recap'). Post-credits previews are
 *  excluded — they get the "Next episode" card instead (see
 *  [isPostCreditsPreview]). */
val SKIPPABLE_KINDS: Set<String> = setOf("intro", "recap", "credits")

/**
 * Position-based reclassification of a next-episode preview. The analyzer
 * mislabels post-credits "next time on…" teasers as `recap` (a "Previously
 * on…" opener), so a recap that STARTS at or after the credits is really a
 * post-roll preview, and an explicit `preview` kind always is. Such segments
 * get the "Next episode" card treatment (play the teaser, offer to jump)
 * instead of the skip-recap treatment. A genuine opening recap starts near
 * 0:00 and keeps the skip behaviour. Mirrors the TV implementation exactly.
 */
fun isPostCreditsPreview(seg: Segment, all: List<Segment>): Boolean = when (seg.kind.lowercase()) {
    "preview" -> true
    "recap" -> {
        val creditsStart = all
            .filter { it.kind.equals("credits", ignoreCase = true) }
            .minByOrNull { it.startMs }?.startMs
        creditsStart != null && seg.startMs >= creditsStart
    }
    else -> false
}

/** Whether [ms] (the PLAYED head, not a scrub preview) is inside a credits
 *  segment. */
fun inCredits(segments: List<Segment>, ms: Long): Boolean =
    segments.any { it.kind.equals("credits", ignoreCase = true) && ms >= it.startMs && ms < it.endMs }

/** The intro / recap / credits segment under [ms] that offers a manual skip,
 *  or null. A post-credits preview is not skippable. */
fun skippableSegmentAt(segments: List<Segment>, ms: Long): Segment? = segments.firstOrNull { seg ->
    ms >= seg.startMs && ms < seg.endMs &&
        seg.kind.lowercase() in SKIPPABLE_KINDS &&
        !isPostCreditsPreview(seg, segments)
}

/** The post-credits preview under [ms], or null — only meaningful when a
 *  next episode exists ([hasNext]). */
fun previewSegmentAt(segments: List<Segment>, ms: Long, hasNext: Boolean): Segment? {
    if (!hasNext) return null
    return segments.firstOrNull { seg -> ms >= seg.startMs && ms < seg.endMs && isPostCreditsPreview(seg, segments) }
}

/** Within the last 20 s, or past 95 % — whichever is later, so a short clip
 *  does not arm in its first half. Mirrors web's credits-or-95 % trigger. */
fun nearEnd(positionMs: Long, durationMs: Long): Boolean =
    durationMs > 0 && positionMs > 0 &&
        positionMs >= maxOf(durationMs - 20_000L, (durationMs * 0.95).toLong())

/** Where the up-next countdown arms: in the credits, or — for a title
 *  without a credits segment — near the end. */
fun atEnd(segments: List<Segment>, positionMs: Long, durationMs: Long): Boolean {
    val hasCredits = segments.any { it.kind.equals("credits", ignoreCase = true) }
    return inCredits(segments, positionMs) || (!hasCredits && nearEnd(positionMs, durationMs))
}

/** The start of the first credits segment, or null. */
fun creditsStartMs(segments: List<Segment>): Long? =
    segments.firstOrNull { it.kind.equals("credits", ignoreCase = true) }?.startMs

/** ~30 s before the cut-over (credits start, or 30 s from the end when
 *  unsegmented): when the next episode's stream is warmed, so chino-stream
 *  has a head start before the countdown. */
fun inPrewarmZone(positionMs: Long, creditsStartMs: Long?, durationMs: Long): Boolean =
    positionMs > 0 && when {
        creditsStartMs != null -> positionMs >= creditsStartMs - 30_000L
        durationMs > 0 -> positionMs >= durationMs - 30_000L
        else -> false
    }

/** Web wording for the manual skip pill ("Skip Intro" / "Skip Recap" /
 *  "Skip Credits"); an unknown kind reads "Skip <Kind>". */
fun skipSegmentLabel(kind: String): String = when (kind.lowercase()) {
    "intro" -> "Skip Intro"
    "recap" -> "Skip Recap"
    "credits" -> "Skip Credits"
    else -> "Skip ${kind.replaceFirstChar { it.uppercase() }}"
}

/** Friendly scrub-preview label for a segment — mirrors web's
 *  segmentDisplayLabel: a human chapter label, else the kind capitalised.
 *  Detector labels (numeric tags, dash-joined ranges) fall back to the kind so
 *  the preview does not surface raw analyzer noise. */
fun segmentDisplayLabel(seg: Segment): String {
    val friendlyKind = when (seg.kind.lowercase()) {
        "intro" -> "Intro"
        "credits" -> "Credits"
        "recap" -> "Recap"
        "chapter" -> "Chapter"
        else -> seg.kind.replaceFirstChar { it.uppercase() }
    }
    val raw = seg.label?.trim().orEmpty()
    if (seg.kind.equals("chapter", ignoreCase = true) && raw.isNotEmpty()) return raw
    if (raw.isEmpty()) return friendlyKind
    if (raw.contains('-')) return friendlyKind
    if (raw.first() in '0'..'9') return friendlyKind
    return raw
}

/**
 * The player heading. An episode (kind "episode", or any item with a season or
 * episode number) reads `{seriesTitle} — S01E02 · {episodeTitle}`, or
 * `S01E02 · {episodeTitle}` until the series title is known; anything else
 * its plain title. Mirrors chino-web's heading.
 */
fun composePlayerTitle(item: Item?, seriesTitle: String?): String {
    val episodeTitle = item?.title ?: "Playing"
    val isEpisode = item?.kind.equals("episode", ignoreCase = true) ||
        item?.seasonNumber != null || item?.episodeNumber != null
    if (item == null || !isEpisode) return episodeTitle
    // S03E18–21 for a file that holds several episodes: the file plays.
    val se = episodeCode(item.seasonNumber, item.episodeNumber, item.episodeEnd)
    val tail = if (se.isNotEmpty()) "$se · $episodeTitle" else episodeTitle
    return if (!seriesTitle.isNullOrBlank()) "$seriesTitle — $tail" else tail
}

/** "1:02:03" past an hour, else "2:03". */
fun formatTime(totalSec: Long): String {
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    val ss = s.toString().padStart(2, '0')
    return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$ss" else "$m:$ss"
}

/** The speeds the speed menu offers, slowest first. */
val PLAYBACK_SPEEDS: List<Float> = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

/** A speed as the speed menu names it: "normal" for 1, else the rate with no
 *  trailing zero, "0.75x", "1.5x", "2x" - never "2.0x". */
fun speedLabel(rate: Float): String = when {
    rate == 1.0f -> "normal"
    rate == rate.toInt().toFloat() -> "${rate.toInt()}x"
    else -> "${rate}x"
}

/** What a screen reader says of one of the player's controls - its round
 *  buttons, the audio chip, the seek bar: what it does ([name]) and the
 *  state it is in ([state]), none where the name says it ("pause"). */
data class PlayerButtonName(val name: String, val state: String? = null)

/**
 * The player's round buttons, each named by what it does and with its state,
 * as chino-web's player names its buttons - in the chrome's lowercase. An
 * icon alone says nothing to a screen reader; these do.
 */
object PlayerButtons {
    val back = PlayerButtonName("back")
    val home = PlayerButtonName("home")
    val devices = PlayerButtonName("devices")

    /** What pressing it does: "pause" while it plays, "play" while it doesn't. */
    fun playPause(playing: Boolean) = PlayerButtonName(if (playing) "pause" else "play")

    /** The volume, which it opens: "muted", else how loud ("80%"). */
    fun volume(muted: Boolean, volume: Float) =
        PlayerButtonName("volume", if (muted || volume <= 0f) "muted" else "${kotlin.math.round(volume.coerceIn(0f, 1f) * 100).toInt()}%")

    /** The subtitles menu, with the subtitle on ([on], as the menu names
     *  it), else "off". */
    fun subtitles(on: String?) = PlayerButtonName("subtitles", on?.takeIf { it.isNotBlank() } ?: "off")

    /** The speed menu, with the speed ("normal", "1.5x"). */
    fun speed(rate: Float) = PlayerButtonName("speed", speedLabel(rate))

    /** The audio menu - the chip with the track's code, "ENG" - with the
     *  track playing, as the audio menu names it ("English", "English ·
     *  Commentary"). */
    fun audio(track: String) = PlayerButtonName("audio", track)

    /** The quality menu, with the quality's name ("Auto", "Medium (720p)"). */
    fun quality(name: String) = PlayerButtonName("quality", name)

    val previousEpisode = PlayerButtonName("previous episode")
    val nextEpisode = PlayerButtonName("next episode")
    val info = PlayerButtonName("playback info")

    /** What pressing it does: "exit fullscreen" in fullscreen, else "fullscreen". */
    fun fullscreen(on: Boolean) = PlayerButtonName(if (on) "exit fullscreen" else "fullscreen")

    /** The picture's zoom, a screen reader's action on the picture - what a
     *  pinch does: "zoom to fit" while it fills the screen, else "zoom to fill". */
    fun zoom(filled: Boolean) = PlayerButtonName(if (filled) "zoom to fit" else "zoom to fill")

    /** The seek bar, a slider - "Seek" on chino-web, here in the chrome's
     *  lowercase - with the position and the title's length as the times
     *  beside it read: "1:07 of 10:53"; the position alone while the length
     *  isn't known. */
    fun seek(positionMs: Long, durationMs: Long): PlayerButtonName {
        val length = durationMs.coerceAtLeast(0L)
        val at = formatTime(positionMs.coerceIn(0L, if (length > 0) length else Long.MAX_VALUE) / 1000)
        return PlayerButtonName(SEEK_NAME, if (length > 0) "$at of ${formatTime(length / 1000)}" else at)
    }

    /** The seek bar's name, as [seek] gives it. */
    const val SEEK_NAME = "seek"
}

/**
 * Where the seek bar tells a screen reader it is - its state
 * ([PlayerButtons.seek]) and its value: the position played, to the second,
 * except while the screen reader's focus is on the bar ([focusOnBar]) and the
 * title plays ([playing]): then it holds what it told last ([spokenMs]).
 * TalkBack reads out a focused slider's state each time it changes, over the
 * film's sound; a bar that followed the clock would say "3:52 of 10:29",
 * "3:53 of 10:29", ... for as long as the focus stays. Held, the bar tells the
 * time as the focus lands on it - it followed the clock until then - and
 * again when the title stops, or when the viewer seeks: a seek sets it to
 * where it goes.
 */
fun seekBarSpokenMs(spokenMs: Long, positionMs: Long, playing: Boolean, focusOnBar: Boolean): Long =
    if (playing && focusOnBar) spokenMs else positionMs.coerceAtLeast(0L) / 1000 * 1000

/**
 * Where a screen reader that sets the seek bar to [targetMs] seeks: as far
 * from the position played ([positionMs]) as [targetMs] is from where the
 * bar told it it is ([spokenMs], held while the title plays -
 * [seekBarSpokenMs]), within the title. A screen reader works from what it
 * read: its step on, a [SEEK_STEP_MS] past that, goes as far on from the
 * picture - never back towards the time it read as its focus landed.
 */
fun seekBarSetMs(targetMs: Long, spokenMs: Long, positionMs: Long, durationMs: Long): Long =
    (positionMs + (targetMs - spokenMs)).coerceIn(0L, durationMs.coerceAtLeast(0L))

/** How far a screen reader's own gesture on the seek bar moves it: 10 s, as
 *  a skip does. */
const val SEEK_STEP_MS = 10_000L

/** The seek bar's steps for a screen reader over a title of [durationMs]:
 *  one per [SEEK_STEP_MS] - the slider's own count, the stops between its
 *  ends - none for a title shorter than two of them. */
fun seekSteps(durationMs: Long): Int = ((durationMs / SEEK_STEP_MS) - 1).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

/**
 * How long the player's controls stay after the last touch before they hide
 * - 4 s while it plays, 8 s while it is paused - or null while they stay:
 * while the person drags the scrubber or the volume ([dragging]), while one
 * of the controls' menus is open ([menuOpen]), and while a screen reader's
 * focus is on one of them ([screenReaderOnThem]), so TalkBack never loses
 * the control it is on.
 */
fun controlsHideAfterMs(playing: Boolean, dragging: Boolean, menuOpen: Boolean, screenReaderOnThem: Boolean): Long? = when {
    dragging || menuOpen || screenReaderOnThem -> null
    playing -> 4_000L
    else -> 8_000L
}

/** Whether the AirPlay button is there. The system's own view draws it, over
 *  everything of the app's: it goes with the controls, and wherever something
 *  of the app's lies over the player - why it stopped, the playback info, the
 *  list of devices, or a title another device is [starting] here. */
fun airPlayShown(controlsVisible: Boolean, failed: Boolean, infoOpen: Boolean, listOpen: Boolean, starting: Boolean): Boolean =
    controlsVisible && !failed && !infoOpen && !listOpen && !starting

/** Whether the player hides the system bars: in fullscreen, and whenever the
 *  phone is held sideways - the picture fills the screen then, and the
 *  status bar would sit over its top. A swipe from the edge brings them
 *  back for a moment. */
fun playerHidesSystemBars(fullscreen: Boolean, landscape: Boolean): Boolean = fullscreen || landscape
