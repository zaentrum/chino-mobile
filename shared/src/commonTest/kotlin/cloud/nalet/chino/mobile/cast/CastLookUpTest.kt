@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.mobile.cast

import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.api.PlayInfo
import cloud.nalet.chino.mobile.data.api.Segment
import cloud.nalet.chino.mobile.data.api.SidecarSubtitle
import cloud.nalet.chino.mobile.ui.player.HlsMaster
import cloud.nalet.chino.mobile.ui.player.parseHlsMaster
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CastLookUpTest {
    /** The TV's master and the server; each part fails as often as [fails]
     *  says, or answers [status] for good. */
    private class Source : CastTitleSource {
        val fails = mutableMapOf<String, Int>()
        val status = mutableMapOf<String, Int>()
        val asked = mutableListOf<String>()

        private fun part(name: String) {
            asked += name
            status[name]?.let { throw ApiStatusException(it, name) }
            val left = fails[name] ?: 0
            if (left > 0) {
                fails[name] = left - 1
                throw ApiStatusException(500, name)
            }
        }

        override suspend fun master(): Pair<String, HlsMaster?> {
            part("master")
            return "https://media.example.org/m.m3u8" to parseHlsMaster("#EXTM3U\n")
        }

        override suspend fun info(): PlayInfo {
            part("info")
            return PlayInfo(mode = "packaged")
        }

        override suspend fun listed(): List<SidecarSubtitle> {
            part("listed")
            return listOf(SidecarSubtitle(id = "s-1", lang = "de", url = "u"))
        }

        override fun embedded(info: PlayInfo): List<SidecarSubtitle> = emptyList()

        override suspend fun segments(): List<Segment> {
            part("segments")
            return listOf(Segment("intro", 1_000, 2_000))
        }

        override suspend fun series(): String? {
            part("series")
            return "series-1"
        }

        override suspend fun episodes(series: String): List<String> {
            part("episodes")
            return listOf("one", "two", "three")
        }
    }

    private class Reading(test: TestScope, extraId: String? = null) {
        val source = Source()
        val of = CastLookUp("two", extraId, source)
        var found = 0
        var there = true
        var job: Job? = null
        private val scope = test.backgroundScope

        fun start() {
            job = scope.launch { of.read(still = { there }, found = { found++ }) }
        }
    }

    private fun reading(extraId: String? = null, block: suspend TestScope.(Reading) -> Unit) =
        runTest { block(Reading(this, extraId)) }

    @Test
    fun whatFailedIsReadAgainAndWhatCameIsUsedMeanwhile() = reading { r ->
        r.source.fails["episodes"] = 2
        r.start()
        runCurrent()
        // Everything but the neighbours, used at once.
        assertEquals(5, r.found)
        assertNotNull(r.of.master)
        assertEquals(listOf("s-1"), r.of.sidecars?.map { it.id })
        assertEquals(1, r.of.title?.segments?.size)
        assertNull(r.of.title?.nextId)
        advanceTimeBy(5_000)
        runCurrent()
        assertNull(r.of.title?.nextId)
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals("three", r.of.title?.nextId)
        assertEquals("one", r.of.title?.previousId)
        assertTrue(r.of.complete)
        assertEquals(true, r.job?.isCompleted)
        // What was read once is not asked again.
        assertEquals(1, r.source.asked.count { it == "segments" })
        assertEquals(3, r.source.asked.count { it == "episodes" })
    }

    @Test
    fun itIsAskedAfterFiveFifteenFortyFiveSecondsThenEveryTwoMinutes() = reading { r ->
        r.source.fails["segments"] = 100
        r.start()
        runCurrent()
        fun tries() = r.source.asked.count { it == "segments" }
        for ((after, sofar) in listOf(5_000L to 2, 15_000L to 3, 45_000L to 4, 120_000L to 5, 120_000L to 6)) {
            advanceTimeBy(after - 1)
            runCurrent()
            assertEquals(sofar - 1, tries())
            advanceTimeBy(1)
            runCurrent()
            assertEquals(sofar, tries())
        }
    }

    @Test
    fun thatItIsNotThereIsAnAnswer() = reading { r ->
        r.source.status["segments"] = 404
        r.source.status["listed"] = 403
        r.start()
        runCurrent()
        assertTrue(r.of.complete)
        assertEquals(emptyList(), r.of.sidecars)
        assertEquals(emptyList(), r.of.title?.segments)
        assertEquals(true, r.job?.isCompleted)
    }

    @Test
    fun beforeTheServersSubtitlesAreReadNoneIsKnownNotToBeListed() = reading { r ->
        r.source.fails["listed"] = 1
        r.start()
        runCurrent()
        assertNull(r.of.sidecars)
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(1, r.of.sidecars?.size)
    }

    @Test
    fun aTitleThatIsGoneIsReadNoMore() = reading { r ->
        r.source.fails["episodes"] = 100
        r.start()
        runCurrent()
        r.there = false
        advanceTimeBy(600_000)
        runCurrent()
        assertEquals(1, r.source.asked.count { it == "episodes" })
        assertEquals(true, r.job?.isCompleted)
    }

    @Test
    fun anExtraHasItsMasterAlone() = reading(extraId = "trailer") { r ->
        r.start()
        runCurrent()
        assertEquals(listOf("master"), r.source.asked)
        assertTrue(r.of.complete)
        assertNull(r.of.title?.nextId)
    }
}
