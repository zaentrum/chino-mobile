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

    /** A row for [matches]: it opens [open], or nothing; a button for each of
     *  [ids], in this order. */
    private fun item(title: String, open: String? = null, vararg ids: Int) =
        (answered(rowSaying(title, open, "s", *ids)).content as ContributionContent.ListOf).items.single()

    private fun matches(before: List<ListItem>, vararg after: ListItem) = matchRows(before, after.toList())

    @Test
    fun issue80_aRowIsKnownByWhereItLeadsAndTheValuesOfItsActions() {
        val alpha = item("Alpha", "demo-x", 1)
        val bravo = item("Bravo", "demo-x", 2)
        // The same place to lead to: the values tell them apart.
        assertEquals(listOf<Int?>(1), matches(listOf(alpha, bravo), bravo))
        assertEquals(listOf<Int?>(1, 0, null), matches(listOf(alpha, bravo), bravo, alpha, item("New", "demo-new")))
        // Its title may change, and the order of its actions.
        assertEquals(listOf<Int?>(0), matches(listOf(alpha), item("Renamed", "demo-x", 1)))
        assertEquals(listOf<Int?>(0), matches(listOf(item("Two", null, 1, 2)), item("Two", null, 2, 1)))
        // Without a place to lead to, its values alone.
        assertEquals(listOf<Int?>(0), matches(listOf(item("Acts", null, 8)), item("Acted", null, 8)))
        // With neither, its title.
        assertEquals(listOf<Int?>(1, 0), matches(listOf(item("One"), item("Other")), item("Other"), item("One")))
        assertEquals(listOf<Int?>(null), matches(listOf(item("One")), item("Another")))
    }

    @Test
    fun issue80_rowsAlikeAreToldApartByTheirTitles() {
        val alpha = item("Alpha", "demo-x", 1)
        val bravo = item("Bravo", "demo-x", 1)
        assertEquals(listOf<Int?>(1, 0), matches(listOf(alpha, bravo), bravo, alpha))
        assertEquals(listOf<Int?>(0, 1, null), matches(listOf(alpha, bravo), alpha, bravo, item("Third", "demo-x", 1)))
        // One left: the other is the one of its title, and no menu of theirs stays.
        val gone = followRows(listOf(alpha, bravo), listOf(bravo))
        assertEquals(listOf<Int?>(1), gone.from)
        assertEquals(setOf(0, 1), gone.parted)
        assertEquals(listOf<Int?>(1, null), matches(listOf(alpha, bravo), bravo, item("Third", "demo-x", 1)))
        // Nothing left: no menu closes.
        assertEquals(emptySet(), followRows(listOf(alpha, bravo), listOf(bravo, alpha)).parted)
        // Alike in title too: paired while both are there; once one left, which one can't be told.
        assertEquals(listOf<Int?>(0, 1), matches(listOf(alpha, alpha), alpha, alpha))
        assertEquals(listOf<Int?>(null), matches(listOf(alpha, alpha), alpha))
    }

    @Test
    fun issue80_aRowWhoseButtonsChangedIsFoundByATitleOfItsOwn() {
        // A button more, with values of its own.
        assertEquals(listOf<Int?>(0), matches(listOf(item("Sintel", null, 8)), item("Sintel", null, 8, 9)))
        assertEquals(listOf<Int?>(0), matches(listOf(item("Sintel", "demo-s", 8)), item("Sintel", "demo-s", 9)))
        assertEquals(listOf<Int?>(0), matches(listOf(item("Sintel")), item("Sintel", null, 9)))
        // Wherever it leads now; not where two have the title.
        assertEquals(listOf<Int?>(0), matches(listOf(item("Sintel", "demo-s", 8)), item("Sintel", "demo-t", 9)))
        assertEquals(listOf<Int?>(0), matches(listOf(item("Sintel", null, 8)), item("Sintel", "demo-s", 9)))
        assertEquals(listOf<Int?>(null, null), matches(listOf(item("Sintel", null, 8)), item("Sintel", null, 9), item("Sintel", null, 7)))
        assertEquals(listOf<Int?>(null), matches(listOf(item("Sintel", null, 8), item("Sintel", null, 7)), item("Sintel", null, 9)))
    }

    @Test
    fun issue80_aRowKeepsItsKeyAndANewOneGetsOneNeverUsed() {
        val rows = RowKeys()
        val alpha = item("Alpha", "demo-a", 1)
        val bravo = item("Bravo", "demo-b", 2)
        val (a, b) = rows.of(listOf(alpha, bravo))
        assertEquals(listOf(b), rows.of(listOf(bravo)))
        assertEquals(false, rows.has(a))
        assertEquals(true, rows.has(b))
        // Back again: a new row, not the one that left.
        val (again, kept) = rows.of(listOf(alpha, bravo))
        assertEquals(b, kept)
        assertEquals(false, again == a || again == b)
        rows.clear()
        assertEquals(false, rows.has(b))
        // Of two rows alike one left: the other's menu closes at that read, and only then.
        val first = item("First", "demo-x", 1)
        val second = item("Second", "demo-x", 1)
        val (_, stays) = rows.of(listOf(first, second))
        assertEquals(0, rows.closes(stays))
        assertEquals(listOf(stays), rows.of(listOf(second)))
        assertEquals(1, rows.closes(stays))
        rows.of(listOf(second, alpha))
        assertEquals(1, rows.closes(stays))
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

    private fun thing(status: String, progress: String?) = ProgressThing(
        "Sintel",
        status,
        progress?.let { progressOf(Json.parseToJsonElement("""{$it}""")) },
    )

    private val en = NumberForm("en-US")

    @Test
    fun issue80_aScreenReaderIsToldANewStepAndTheEndOfAProgressNeverANumber() {
        val moving = thing("on its way", """"share": 40""")
        fun told(now: ProgressThing, before: ProgressThing = moving) = listOfNotNull(toldOf(before, now, en))
        assertEquals(emptyList(), told(thing("on its way", """"share": 70, "speed": 12, "left": 90, "failed": 1""")))
        assertEquals(listOf("Sintel, being prepared"), told(thing("being prepared", """"share": 100""")))
        // The end: gone, or failed, told once.
        assertEquals(listOf("Sintel, on its way"), told(thing("on its way", null)))
        val failed = thing("on its way", """"share": 40, "state": "failed"""")
        assertEquals(listOf("Sintel, on its way"), told(failed))
        assertEquals(emptyList(), told(failed, before = failed))
        // Waiting is no end.
        assertEquals(emptyList(), told(thing("on its way", """"share": 40, "state": "waiting"""")))
        // Without a status a failure is told with its value; any other end has nothing to say.
        val noStatus = thing("", """"share": 40""")
        assertEquals(
            listOf("Sintel, 40%, the source went away"),
            told(thing("", """"share": 40, "state": "failed", "text": "the source went away""""), before = noStatus),
        )
        assertEquals(emptyList(), told(thing("", null), before = noStatus))
        // A row that came or left is told nothing.
        val one = answered(rowSaying("Sintel", "demo-s", "on its way")).content
        assertEquals(emptyList(), toldOnRead(answered().content, one, en))
        assertEquals(emptyList(), toldOnRead(one, answered().content, en))
    }

    @Test
    fun issue80_whatAReadAgainChangedIsToldOnceEachTime() = runTest {
        fun at(status: String, share: Int = 10): ContentRead {
            val body = """{"addon": "sample", "key": "kept", "template": "list", "items": [
                {"title": "Sintel", "status": {"state": "information", "text": "$status"}, "progress": {"share": $share}},
                {"title": "Other", "status": {"state": "information", "text": "$status"}, "progress": {"share": $share}}]}"""
            return ContentRead.Answered(contentOf(Json.parseToJsonElement(body), kept)!!)
        }
        val p = shown(at("on its way"))
        assertEquals(null, p.content.told.value)
        fun read(r: ContentRead) {
            p.clock.advance(5_000)
            p.reads.answer(r)
        }
        read(at("on its way", share = 50))
        assertEquals(null, p.content.told.value)
        read(at("being prepared"))
        assertEquals(Told("Sintel, being prepared. Other, being prepared", 1), p.content.told.value)
        read(ContentRead.Failed(502))
        assertEquals(1, p.content.told.value?.at)
        read(at("on its way"))
        assertEquals(Told("Sintel, on its way. Other, on its way", 2), p.content.told.value)
    }

    /** A list's answer with [rows] as written. */
    private fun answered(vararg rows: String): ContentRead.Answered {
        val body = """{"addon": "sample", "key": "kept", "template": "list", "items": [${rows.joinToString(",")}]}"""
        return ContentRead.Answered(contentOf(Json.parseToJsonElement(body), kept)!!)
    }

    /** A row that opens [open], or nothing, with a button for each of [ids]. */
    private fun rowSaying(title: String, open: String?, status: String, vararg ids: Int): String {
        val actions = ids.joinToString(",") { """{"key": "a$it", "label": "do $it", "with": {"id": $it}}""" }
        val opens = open?.let { """"open": {"item": "$it"}, """ }.orEmpty()
        return """{"title": "$title", $opens"status": {"state": "information", "text": "$status"}, "actions": [$actions]}"""
    }

    /** What is told of a page that showed [before] and reads [after]. */
    private fun TestScope.saidOf(before: ContentRead, after: ContentRead): String? {
        val p = shown(withOneMoving(before))
        p.clock.advance(5_000)
        p.reads.answer(withOneMoving(after))
        return p.content.told.value?.said
    }

    /** [read] with a row that moves last, so that the page reads again. */
    private fun withOneMoving(read: ContentRead): ContentRead {
        val rows = (read as ContentRead.Answered).content as ContributionContent.ListOf
        val moving = (list("active").content as ContributionContent.ListOf).items
        return ContentRead.Answered(rows.copy(items = rows.items + moving))
    }

    @Test
    fun issue80_aRowThatLeftDoesNotHandItsNewsToOneThatOpensTheSameThing() = runTest {
        val bravo = rowSaying("Bravo", "demo-x", "waiting", 2)
        assertEquals(null, saidOf(answered(rowSaying("Alpha", "demo-x", "on its way", 1), bravo), answered(bravo)))
    }

    @Test
    fun issue80_theRowLeftOfTwoAlikeIsStillToldItsNewStatus() = runTest {
        val alpha = rowSaying("Alpha", "demo-x", "on its way", 1)
        val bravo = rowSaying("Bravo", "demo-x", "on its way", 1)
        assertEquals("Bravo, ready", saidOf(answered(alpha, bravo), answered(rowSaying("Bravo", "demo-x", "ready", 1))))
    }

    @Test
    fun issue80_aRowWhoseButtonsChangeIsStillToldItsNewStatus() = runTest {
        for (open in listOf(null, "demo-sintel")) {
            // A button more with the same values, and buttons with other ones.
            val before = answered(rowSaying("Sintel", open, "on its way", 8))
            assertEquals("Sintel, failed", saidOf(before, answered(rowSaying("Sintel", open, "failed", 8, 9))))
            assertEquals("Sintel, failed", saidOf(before, answered(rowSaying("Sintel", open, "failed", 9))))
        }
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
