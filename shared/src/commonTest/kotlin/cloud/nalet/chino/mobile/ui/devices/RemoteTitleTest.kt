@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.mobile.ui.devices

import cloud.nalet.chino.mobile.data.api.FakeServer
import cloud.nalet.chino.mobile.data.api.PlayInfo
import cloud.nalet.chino.mobile.data.api.SidecarSubtitle
import cloud.nalet.chino.mobile.data.api.TrackInfo
import cloud.nalet.chino.mobile.data.api.respondJson
import cloud.nalet.chino.mobile.data.api.respondText
import cloud.nalet.chino.mobile.data.devices.DevicePlaying
import cloud.nalet.chino.mobile.data.model.Item
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val EVERY = setOf("next", "previous", "audio", "subtitles")

private val LANGUAGES = MenuLanguages(subtitle = null, audio = null, server = emptyList(), phone = "en")

private fun track(rendition: String?, language: String, codec: String = "aac", channels: Int = 2, group: String? = null) =
    TrackInfo(rendition = rendition, language = language, codec = codec, channels = channels, group = group)

/** What the full controls read of the title another device plays. */
class RemoteTitleTest {
    @Test
    fun aTrackWithoutARenditionIsNoRowAndOneRowAloneIsNoChoice() {
        val rows = audioRows(listOf(track("a0", "eng"), track(null, "deu"), track("a2", "fra"), track("not a name", "ita")))
        assertEquals(listOf("a0", "a2"), rows.map { it.name })
        assertEquals(emptyList(), audioRows(listOf(track("a0", "eng"), track(null, "deu"))))
    }

    @Test
    fun aSurroundTrackHasItsStereoFormOfTheSameGroup() {
        val rows = audioRows(
            listOf(
                track("a0", "eng", "eac3", 6, group = "g1"),
                track("a1", "eng", group = "g1"),
                track("a2", "deu", "eac3", 6, group = "g2"),
                track("a3", "fra", group = "g3"),
                track("a4", "ita", "eac3", 6),
                track("a5", "ita"),
            ),
        )
        assertEquals(listOf("a1", null, null, null, null, null), rows.map { it.twin })
    }

    @Test
    fun theSubtitlesAreTheTitlesFilesAndTheTextOfAFileThatIsNotPackaged() {
        val sidecars = listOf(SidecarSubtitle(id = "sub-1", lang = "eng", url = "/x.vtt"))
        val streams = listOf(
            TrackInfo(index = 2, language = "deu", codec = "subrip"),
            TrackInfo(index = 3, language = "fra", codec = "hdmv_pgs_subtitle"),
            TrackInfo(language = "ita", codec = "subrip"),
        )
        val file = PlayInfo(mode = "remux", subtitleTracks = streams)
        assertEquals(listOf("sub-1", "emb:2"), subtitleRows(sidecars, file).map { it.name })
        assertEquals(listOf("sub-1"), subtitleRows(sidecars, file.copy(mode = "packaged")).map { it.name })
        assertEquals(listOf("sub-1"), subtitleRows(sidecars, null).map { it.name })
    }

    @Test
    fun theMarkIsWhatTheDeviceSays() {
        val title = RemoteTitle(
            subtitles = subtitleRows(
                listOf(
                    SidecarSubtitle(id = "en", lang = "eng", url = "/en.vtt"),
                    SidecarSubtitle(id = "parts", lang = "eng", label = "Forced", url = "/f.vtt"),
                ),
                null,
            ),
            languages = LANGUAGES,
        )
        val menu = remoteMenu(title, "en")
        assertEquals("en", markedSubtitle(menu, "en"))
        assertNull(markedSubtitle(menu, null))
        assertNull(markedSubtitle(menu, "parts"))
        assertEquals(NOTHING_MARKED, markedSubtitle(menu, "emb:7"))
    }

    private val episode = Item(id = "item-1", title = "Alone in the Night", kind = "episode", parentId = "series-1")

    @Test
    fun aFilmHasNoEpisodeBeforeOrAfterIt() {
        val film = titleOf("item-1", EVERY, TitleParts(item = Item(id = "item-1", title = "Sintel", kind = "movie")), RemoteTitle(hasNext = true))
        assertFalse(film.hasNext)
        assertFalse(film.hasPrevious)
        assertNull(film.episodeName)
    }

    @Test
    fun whatIsNotReadYetStaysWhereTheTitleBeforeHadIt() {
        val before = RemoteTitle(hasNext = true, hasPrevious = true, audio = listOf(AudioRow("a0", "en", null), AudioRow("a1", "de", null)))
        val next = titleOf("item-2", EVERY, TitleParts(), before)
        assertTrue(next.hasNext)
        assertTrue(next.hasPrevious)
        assertTrue(next.hasTracks)
        assertTrue(next.tracksPending)
        assertEquals(emptyList(), next.audio)
    }

    @Test
    fun theTitleOfAnotherDeviceOrAnExtraIsNotTakenOver() {
        val held = readInto(null, "d_tv", "item-1", EVERY, TitleParts(item = episode))
        assertEquals("Alone in the Night", heldTitle(held, "d_tv", DevicePlaying(itemId = "item-1"), EVERY).episodeName)
        assertNull(heldTitle(held, "d_tablet", DevicePlaying(itemId = "item-1"), EVERY).episodeName)
        assertNull(heldTitle(held, "d_tv", DevicePlaying(itemId = "item-2"), EVERY).episodeName)
        assertNull(heldTitle(held, "d_tv", DevicePlaying(itemId = "item-1", extraId = "extra-1"), EVERY).episodeName)
    }

    @Test
    fun aSecondReadOfTheSameTitleKeepsWhatItMisses() {
        val first = readInto(null, "d_tv", "item-1", EVERY, TitleParts(item = episode, languages = LANGUAGES))
        val again = readInto(first, "d_tv", "item-1", EVERY, TitleParts())
        assertEquals(episode, again.parts.item)
        assertEquals(LANGUAGES, again.parts.languages)
    }

    @Test
    fun theCapsForATracksListAddSurroundAndLeaveNativeOut() {
        assertEquals("h264,aac,eac3", remoteCaps("h264,aac,native"))
        assertEquals("h264,eac3", remoteCaps("h264,native,eac3"))
    }

    private val seasons = """{"seasons":[{"season":1,"episodes":[
        {"id":"item-0","title":"Before","season_number":1,"episode_number":2},
        {"id":"item-1","title":"Alone in the Night","season_number":1,"episode_number":3}]}]}"""

    @Test
    fun aTitleIsReadWithoutItsMasterPlaylist() = runTest {
        val asked = mutableListOf<String>()
        val server = FakeServer { request ->
            val path = request.url.encodedPath
            asked += path + request.url.parameters["caps"].orEmpty().let { if (it.isEmpty()) "" else " caps=$it" }
            when {
                path.endsWith("/items/item-1") -> respondJson("""{"id":"item-1","title":"Alone in the Night","type":"episode","parent_id":"series-1"}""")
                path.endsWith("/episodes") -> respondJson(seasons)
                path.endsWith("/play/info") -> respondJson(
                    """{"mode":"packaged","audio_tracks":[{"rendition":"a0","language":"eng"},{"rendition":"a1","language":"deu"}]}""",
                )
                path.endsWith("/subtitles") -> respondJson("""{"subtitles":[{"id":"sub-1","lang":"eng","url":"/x.vtt"}]}""")
                path.endsWith("/segments") -> respondJson("""{"segments":[]}""")
                else -> respondText("", HttpStatusCode.NotFound)
            }
        }
        val parts = readTitle(server.api, "item-1", EVERY, remoteCaps("h264,native"), { LANGUAGES })
        val title = titleOf("item-1", EVERY, parts, RemoteTitle())
        assertTrue(title.hasPrevious)
        assertFalse(title.hasNext)
        assertEquals("Alone in the Night", title.episodeName)
        assertEquals(listOf("a0", "a1"), title.audio.map { it.name })
        assertEquals(listOf("sub-1"), title.subtitles.map { it.name })
        assertTrue(asked.any { it.endsWith("/play/info caps=h264,eac3") }, asked.toString())
        assertTrue(asked.none { "m3u8" in it || "master" in it }, asked.toString())
    }

    @Test
    fun aPartThatCannotBeReadIsMissingAndNothingElse() = runTest {
        val server = FakeServer { request ->
            if (request.url.encodedPath.endsWith("/items/item-1")) {
                respondJson("""{"id":"item-1","title":"Sintel","type":"movie"}""")
            } else {
                respondText("", HttpStatusCode.InternalServerError)
            }
        }
        val parts = readTitle(server.api, "item-1", EVERY, "h264,eac3", { LANGUAGES })
        assertEquals("item-1", parts.item?.id)
        assertNull(parts.info)
        assertNull(parts.sidecars)
        assertNull(parts.segments)
    }
}
