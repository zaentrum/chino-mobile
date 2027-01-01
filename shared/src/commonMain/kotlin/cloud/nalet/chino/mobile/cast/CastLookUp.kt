package cloud.nalet.chino.mobile.cast

import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.api.PlayInfo
import cloud.nalet.chino.mobile.data.api.Segment
import cloud.nalet.chino.mobile.data.api.SidecarSubtitle
import cloud.nalet.chino.mobile.ui.player.HlsMaster
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** How long after a part failed it is read again, the last one for as long as
 *  it goes on failing. */
private val LOOK_AGAIN_MS = listOf(5_000L, 15_000L, 45_000L, 120_000L)

/** What the TV and the server say of a title on the TV. Each throws where it
 *  can't be read now. */
internal interface CastTitleSource {
    /** The master the TV was given, and where from. */
    suspend fun master(): Pair<String, HlsMaster?>

    suspend fun info(): PlayInfo

    /** The server's subtitles of it. */
    suspend fun listed(): List<SidecarSubtitle>

    /** A file's own, of a title that isn't packaged. */
    fun embedded(info: PlayInfo): List<SidecarSubtitle>

    suspend fun segments(): List<Segment>

    /** The series it is an episode of; null for none. */
    suspend fun series(): String?

    /** The episodes of [series], in their order. */
    suspend fun episodes(series: String): List<String>
}

/** What is found of the title the TV plays, for another device: the master it
 *  was given, its subtitles, its parts and its neighbours. What was read is
 *  used at once; what failed is read again. That the server has it not (404,
 *  403) is an answer. */
internal class CastLookUp(val itemId: String, val extraId: String?, private val source: CastTitleSource) {
    /** One part: not answered yet, or what the answer was; null for "none". */
    private class Part<T : Any> {
        var answered = false
        var value: T? = null
    }

    private val masterRead = Part<Pair<String, HlsMaster?>>()
    private val info = Part<PlayInfo>()
    private val listed = Part<List<SidecarSubtitle>>()
    private val parts = Part<List<Segment>>()
    private val series = Part<String>()
    private val episodes = Part<List<String>>()

    val master: HlsMaster? get() = masterRead.value?.second

    val masterUrl: String? get() = masterRead.value?.first

    /** Null until they are read: until then a subtitle of the master's alone
     *  can't be told from one the server lists. */
    val sidecars: List<SidecarSubtitle>?
        get() = if (!listed.answered || !info.answered) {
            null
        } else {
            listed.value.orEmpty() + info.value?.let(source::embedded).orEmpty()
        }

    /** The title's audio tracks, empty until they are read. */
    val audioTracks get() = info.value?.audioTracks.orEmpty()

    /** What is known for next, previous and skip; null before any of it. */
    val title: CastTitle?
        get() {
            // An extra has its master alone.
            if (extraId != null) return CastTitle(null, null, emptyList())
            if (!parts.answered && !series.answered) return null
            val all = episodes.value.orEmpty()
            val at = all.indexOf(itemId)
            return CastTitle(
                previousId = if (at > 0) all[at - 1] else null,
                nextId = if (at >= 0) all.getOrNull(at + 1) else null,
                segments = if (parts.answered) parts.value.orEmpty() else null,
            )
        }

    /** Whether all that names the TV's tracks is read. */
    val namesRead: Boolean
        get() = masterRead.answered && (extraId != null || info.answered && listed.answered)

    val complete: Boolean
        get() = masterRead.answered && (
            extraId != null ||
                (info.answered && listed.answered && parts.answered && series.answered && (series.value == null || episodes.answered))
            )

    fun isOf(tag: CastTag) = itemId == tag.itemId && extraId == tag.extraId

    /** Reads what is missing, again and again, for as long as [still] says the
     *  title is the one to read; [found] after each part that came. */
    suspend fun read(still: () -> Boolean, found: () -> Unit) {
        var failed = 0
        while (true) {
            readMissing(found)
            if (complete) return
            delay(LOOK_AGAIN_MS[minOf(failed++, LOOK_AGAIN_MS.lastIndex)])
            if (!still()) return
        }
    }

    private suspend fun readMissing(found: () -> Unit) {
        readPart(masterRead, found) { source.master() }
        if (extraId != null) return
        readPart(info, found) { source.info() }
        readPart(listed, found) { source.listed() }
        readPart(parts, found) { source.segments() }
        readPart(series, found) { source.series() }
        series.value?.let { of -> readPart(episodes, found) { source.episodes(of) } }
    }

    private suspend fun <T : Any> readPart(part: Part<T>, found: () -> Unit, call: suspend () -> T?) {
        if (part.answered) return
        try {
            part.value = call()
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiStatusException) {
            if (e.status != 404 && e.status != 403) return
        } catch (e: Exception) {
            return
        }
        part.answered = true
        found()
    }
}
