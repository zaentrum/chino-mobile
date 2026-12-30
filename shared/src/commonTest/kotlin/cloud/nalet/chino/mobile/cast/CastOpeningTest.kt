@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.mobile.cast

import cloud.nalet.chino.mobile.data.model.Item
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun input(itemId: String) = CastMediaInput(
    apiBase = "https://media.example.org/api",
    itemId = itemId,
    phoneMasterUrl = "https://media.example.org/api/v1/items/$itemId/play/master.m3u8",
    item = Item(id = itemId, title = "Harbour Lights", kind = "movie"),
    seriesTitle = null,
    durationMs = 120_000,
    startMs = 0,
    autoplay = true,
    sidecars = emptyList(),
    audioLang = null,
    audioPref = null,
    subtitleStart = CastSubtitleStart.Auto(null),
    writesProgress = true,
    restart = true,
)

class CastOpeningTest {
    /** A title's details, read when the test says so, and the TV it goes to. */
    private class Way(test: TestScope) {
        val reads = mutableMapOf<String, CompletableDeferred<CastMediaInput?>>()
        val told = mutableListOf<String>()
        var result: CastLoadResult = CastLoadResult.Playing
        var over = 0

        val opening = CastOpening(
            test.backgroundScope,
            read = { itemId -> reads.getOrPut(itemId) { CompletableDeferred() }.await() },
            put = {
                told += it.itemId
                result
            },
            over = { over++ },
        )

        fun open(itemId: String) = opening.open(itemId, EmptyCoroutineContext)

        fun arrives(itemId: String) {
            reads.getValue(itemId).complete(input(itemId))
        }
    }

    private fun way(block: suspend TestScope.(Way) -> Unit) = runTest { block(Way(this)) }

    @Test
    fun whatIsReadIsPutOnTheTv() = way { way ->
        way.open("two")
        runCurrent()
        assertTrue(way.opening.underWay && way.opening.isReading && way.opening.coming("two"))
        assertFalse(way.opening.coming("one"))
        way.arrives("two")
        runCurrent()
        assertEquals(listOf("two"), way.told)
        assertFalse(way.opening.coming("two"))
        assertEquals(0, way.over)
    }

    @Test
    fun whatIsEndedWhileItIsReadNeverLoads() = way { way ->
        way.open("two")
        runCurrent()
        way.opening.drop()
        assertFalse(way.opening.coming("two"))
        way.arrives("two")
        runCurrent()
        assertEquals(emptyList(), way.told)
        assertEquals(1, way.over)
    }

    @Test
    fun anotherTitleAskedForTakesItsPlace() = way { way ->
        way.open("two")
        runCurrent()
        way.open("three")
        runCurrent()
        way.arrives("two")
        way.arrives("three")
        runCurrent()
        assertEquals(listOf("three"), way.told)
    }

    @Test
    fun itsDetailsAreGivenUpAfterTwentySeconds() = way { way ->
        way.open("two")
        advanceTimeBy(19_999)
        assertTrue(way.opening.coming("two"))
        assertEquals(0, way.over)
        advanceTimeBy(2)
        runCurrent()
        assertFalse(way.opening.underWay)
        assertEquals(1, way.over)
        way.arrives("two")
        runCurrent()
        assertEquals(emptyList(), way.told)
    }

    @Test
    fun whatCantBeReadOrTheTvDoesNotTakeIsOverAtOnce() = way { way ->
        way.open("two")
        runCurrent()
        way.reads.getValue("two").completeExceptionally(IllegalStateException("no"))
        runCurrent()
        assertFalse(way.opening.underWay)
        assertEquals(1, way.over)

        way.result = CastLoadResult.Ended
        way.open("three")
        runCurrent()
        way.arrives("three")
        runCurrent()
        assertEquals(listOf("three"), way.told)
        assertEquals(2, way.over)
    }
}
