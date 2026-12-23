package cloud.nalet.chino.mobile.data.model

import cloud.nalet.chino.mobile.data.api.FakeServer
import cloud.nalet.chino.mobile.data.api.respondJson
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 6.C27: what is asked of chino-api and how its answer is written. */
class TitleViewingsTest {
    @Test
    fun change6C27_theWordsAreTheRows() {
        assertNull(watchedWords(0))
        assertNull(watchedWords(0, runThroughs = true))
        assertEquals("watched once", watchedWords(1))
        assertEquals("watched 3 times", watchedWords(3))
        assertEquals("watched through once", watchedWords(1, runThroughs = true))
        assertEquals("watched through 2 times", watchedWords(2, runThroughs = true))
    }

    @Test
    fun change6C27_aDayIsWrittenAsTheRowWritesIt() {
        assertEquals("5 nov 2026", viewingDay("2026-11-05"))
        assertEquals("31 jan 2025", viewingDay("2025-01-31"))
        assertNull(viewingDay("2026-11"))
        assertNull(viewingDay("soon"))
    }

    @Test
    fun change6C27_aShowsViewingsAreAskedInTheViewersZoneAndRead() = runTest {
        val server = FakeServer {
            respondJson("""{"count":1,"days":["2026-11-05"],"episodes":{"ep1":{"count":2,"days":["2026-11-05","2026-10-01"]}}}""")
        }
        val viewings = server.api.titleViewings("show", "Europe/Zurich")
        val url = server.requests.single().url
        assertEquals("/api/v1/me/items/show/viewings", url.encodedPath)
        assertEquals("Europe/Zurich", url.parameters["tz"])
        assertEquals(TitleViewings(1, listOf("2026-11-05"), mapOf("ep1" to Viewings(2, listOf("2026-11-05", "2026-10-01")))), viewings)
    }
}
