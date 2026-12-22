package cloud.nalet.chino.mobile.data.addons

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Issue 80, 19.8: a page with something on its way is read again at the
 * chapter's pace - on a clock moved by hand - one read at a time, never
 * while the app is behind or the page is closed, at once in front again, and
 * no more once nothing is on its way.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ContributionPaceTest {
    private val kept = contributionListOf(Json.parseToJsonElement(LIST))!!.contributions.first { it.key == "kept" }

    /** A list with one row for each of [states]: "active", "waiting",
     *  "failed", or "" for a row without a progress; each at [share]. */
    private fun list(vararg states: String, share: Int = 10): ContentRead.Answered {
        val rows = states.mapIndexed { i, state ->
            val progress = if (state.isEmpty()) "" else """, "progress": {"share": $share, "state": "$state"}"""
            """{"title": "Example $i"$progress}"""
        }.joinToString(",")
        val body = """{"addon": "sample", "key": "kept", "template": "list", "items": [$rows]}"""
        return ContentRead.Answered(contentOf(Json.parseToJsonElement(body), kept)!!)
    }

    /** The reads asked, each waiting for the answer the test gives it. */
    private class Reads {
        val answers = mutableListOf<CompletableDeferred<ContentRead>>()
        val asked: Int get() = answers.size
        var stopped = 0

        suspend fun read(): ContentRead {
            val answer = CompletableDeferred<ContentRead>().also { answers += it }
            try {
                return answer.await()
            } catch (e: CancellationException) {
                stopped++
                throw e
            }
        }

        fun answer(r: ContentRead) {
            answers.last().complete(r)
        }
    }

    private class Page(scope: CoroutineScope, place: Place) {
        val clock = HandClock()
        val reads = Reads()
        var account: String? = "a"
        val content = ContentPlace(scope, clock, place, "Sample addon", { account }) { reads.read() }

        fun shows(): ContributionContent? = (content.shown.value as? Shown.Drawn)?.content
    }

    private fun TestScope.page(place: Place = Place.Page) = Page(CoroutineScope(Job() + UnconfinedTestDispatcher(testScheduler)), place)

    /** A page in front, opened and answered [first]. */
    private fun TestScope.shown(first: ContentRead) = page().also {
        it.content.open()
        it.content.seen(true)
        it.reads.answer(first)
    }

    @Test
    fun issue80_thePaceIsFiveSecondsWhileOneMovesThirtyWhileAllWaitAndNeverWithoutOne() {
        fun pace(vararg states: String) = readAgainIn(thingsOf(list(*states).content))
        assertEquals(READ_AGAIN_MOVING_MS, pace("active"))
        assertEquals(READ_AGAIN_MOVING_MS, pace("failed", "waiting", "active"))
        assertEquals(READ_AGAIN_WAITING_MS, pace("waiting"))
        assertEquals(READ_AGAIN_WAITING_MS, pace("failed", "", "waiting"))
        assertEquals(null, pace("failed"))
        assertEquals(null, pace(""))
        assertEquals(null, pace())
        assertEquals(5_000L, READ_AGAIN_MOVING_MS)
        assertEquals(30_000L, READ_AGAIN_WAITING_MS)

        val detail = contentOf(
            Json.parseToJsonElement("""{"addon": "sample", "key": "title", "template": "detail", "title": "Example", "progress": {"share": 5}}"""),
            contributionListOf(Json.parseToJsonElement(LIST))!!.contributions.first { it.key == "title" },
        )
        assertEquals(READ_AGAIN_MOVING_MS, readAgainIn(thingsOf(detail)))
    }

    @Test
    fun issue80_aRowKeepsItsKeyWhileRowsBeforeItComeAndGo() {
        fun row(title: String, fields: String = "") = """{"title": "$title"$fields}"""
        fun keys(vararg rows: String): List<String> {
            val body = """{"addon": "sample", "key": "kept", "template": "list", "items": [${rows.joinToString(",")}]}"""
            return rowKeys((contentOf(Json.parseToJsonElement(body), kept) as ContributionContent.ListOf).items)
        }
        val opens = row("Opens", """, "open": {"item": "demo-opens"}""")
        val acts = row("Acts", """, "actions": [{"key": "let-go", "label": "let go", "with": {"id": 8}}]""")
        val both = keys(opens, acts)
        assertEquals(2, both.toSet().size)
        assertEquals(both[1], keys(row("New"), acts)[1])
        assertEquals(listOf(both[1]), keys(acts))
        // Where it leads is the row, whatever else changes.
        assertEquals(both[0], keys(row("Renamed", """, "open": {"item": "demo-opens"}, "progress": {"share": 5}"""))[0])
        // Two the same are told apart by their count.
        assertEquals(2, keys(opens, opens).toSet().size)
        assertEquals(both[0], keys(opens, opens)[0])
    }

    @Test
    fun issue80_aPageReadsAgainEveryFiveSecondsFromTheEndOfTheReadBefore() = runTest {
        val p = shown(list("active"))
        p.clock.advance(4_999)
        assertEquals(1, p.reads.asked)
        p.clock.advance(1)
        assertEquals(2, p.reads.asked)
        // One read at a time, however long this one takes.
        p.clock.advance(60_000)
        assertEquals(2, p.reads.asked)
        p.reads.answer(list("active", share = 20))
        assertEquals(list("active", share = 20).content, p.shows())
        p.clock.advance(4_999)
        assertEquals(2, p.reads.asked)
        p.clock.advance(1)
        assertEquals(3, p.reads.asked)
    }

    @Test
    fun issue80_whileAllOfThemWaitEveryThirtySeconds() = runTest {
        val p = shown(list("waiting", "failed"))
        p.clock.advance(29_999)
        assertEquals(1, p.reads.asked)
        p.clock.advance(1)
        assertEquals(2, p.reads.asked)
        // It moves again: the pace is the new answer's.
        p.reads.answer(list("active"))
        p.clock.advance(5_000)
        assertEquals(3, p.reads.asked)
    }

    @Test
    fun issue80_noMoreOnceNothingIsOnItsWay() = runTest {
        for (ended in listOf(list(""), list("failed"), list())) {
            val p = shown(list("active"))
            p.clock.advance(5_000)
            p.reads.answer(ended)
            assertEquals(0, p.clock.armed)
            p.clock.advance(600_000)
            p.content.seen(false)
            p.content.seen(true)
            assertEquals(2, p.reads.asked)
        }
    }

    @Test
    fun issue80_nothingIsReadBehindAndInFrontAgainItIsReadAtOnce() = runTest {
        val p = shown(list("active"))
        p.content.seen(false)
        assertEquals(0, p.clock.armed)
        p.clock.advance(600_000)
        assertEquals(1, p.reads.asked)
        p.content.seen(true)
        assertEquals(2, p.reads.asked)
    }

    @Test
    fun issue80_aReadOfThePaceUnderWayIsStoppedBehind() = runTest {
        val p = shown(list("active"))
        p.clock.advance(5_000)
        p.content.seen(false)
        assertEquals(1, p.reads.stopped)
        p.reads.answer(list("active", share = 90))
        assertEquals(list("active").content, p.shows())
        assertEquals(0, p.clock.armed)
        p.content.seen(true)
        assertEquals(3, p.reads.asked)
    }

    @Test
    fun issue80_thePagesFirstReadGoesOnBehindAndIsNotAskedTwice() = runTest {
        val p = page()
        p.content.open()
        p.content.seen(true)
        p.content.seen(false)
        p.content.seen(true)
        assertEquals(1, p.reads.asked)
        p.content.seen(false)
        assertEquals(0, p.reads.stopped)
        p.reads.answer(list("active"))
        assertEquals(list("active").content, p.shows())
        p.clock.advance(600_000)
        assertEquals(1, p.reads.asked)
        p.content.seen(true)
        assertEquals(2, p.reads.asked)
    }

    @Test
    fun issue80_aPageOpenedBehindReadsNoMoreUntilItIsSeen() = runTest {
        val p = page()
        p.content.open()
        p.reads.answer(list("active"))
        p.clock.advance(600_000)
        assertEquals(1, p.reads.asked)
        p.content.seen(true)
        assertEquals(2, p.reads.asked)
    }

    @Test
    fun issue80_aPageClosedIsReadNoMore() = runTest {
        val waiting = shown(list("active"))
        waiting.content.close()
        assertEquals(0, waiting.clock.armed)
        waiting.clock.advance(600_000)
        assertEquals(1, waiting.reads.asked)

        val reading = shown(list("active"))
        reading.clock.advance(5_000)
        reading.content.close()
        assertEquals(1, reading.reads.stopped)
        assertEquals(0, reading.clock.armed)
    }

    @Test
    fun issue80_aReadThatFailsKeepsWhatShowsAndTheNextIsTriedAtThePace() = runTest {
        val p = shown(list("active"))
        for ((i, failed) in listOf(ContentRead.Failed(null), ContentRead.Failed(502), ContentRead.Failed(429), ContentRead.Loading).withIndex()) {
            p.clock.advance(5_000)
            assertEquals(i + 2, p.reads.asked)
            p.reads.answer(failed)
            assertEquals(list("active").content, p.shows(), "$failed")
        }
    }

    @Test
    fun issue80_aReadThatAnswersGoneEndsTheReads() = runTest {
        val p = shown(list("active"))
        p.clock.advance(5_000)
        p.reads.answer(ContentRead.Failed(404))
        assertEquals(Shown.Gone, p.content.shown.value)
        assertEquals(0, p.clock.armed)
    }

    @Test
    fun issue80_anActionsReadTakesThePlaceOfThePacesOne() = runTest {
        val p = shown(list("active"))
        p.clock.advance(5_000)
        p.content.readAgain()
        assertEquals(1, p.reads.stopped)
        assertEquals(3, p.reads.asked)
        // It isn't the pace's: behind, it goes on.
        p.content.seen(false)
        assertEquals(1, p.reads.stopped)
        p.reads.answer(list("waiting"))
        p.content.seen(true)
        assertEquals(4, p.reads.asked)
    }

    @Test
    fun issue80_anotherAccountsAnswerShowsNowhereAndIsNotReadAgain() = runTest {
        val p = shown(list("active"))
        p.clock.advance(5_000)
        p.account = "b"
        p.reads.answer(list("active", share = 50))
        assertEquals(list("active").content, p.shows())
        assertEquals(0, p.clock.armed)
    }

    @Test
    fun issue80_onlyAPageIsReadAgain() = runTest {
        for (place in listOf(Place.Section, Place.Group)) {
            val p = page(place)
            p.content.open()
            p.content.seen(true)
            p.reads.answer(list("active"))
            assertEquals(0, p.clock.armed, "$place")
        }
    }
}
