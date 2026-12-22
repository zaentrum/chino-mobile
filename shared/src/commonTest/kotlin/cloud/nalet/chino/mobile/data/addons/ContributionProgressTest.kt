package cloud.nalet.chino.mobile.data.addons

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Issue 71, 19.C21: a progress's term, its failed count and last report, and
 * a list row's "more", read and written as chino-web does (chino-web#54):
 * each fact of its own, label then value, 0 kept, nothing made up.
 */
class ContributionProgressTest {
    private fun json(s: String): JsonElement = Json.parseToJsonElement(s)

    private val kept = contributionListOf(json(LIST))!!.contributions.first { it.key == "kept" }

    private val now = 1_797_343_200_000L // 2026-12-15T14:00:00Z
    private val last = "2026-12-15T13:38:52Z"
    private val ago: Ago = { agoText(it, now) }

    private fun progress(fields: String) = progressOf(json("""{"share": 10, $fields}"""))!!

    // What this file expects is written in the English form (NumberFormTest
    // has the other languages).
    private val en = NumberForm("en-US")
    private fun valueLine(p: Progress) = valueLine(p, en)
    private fun progressFacts(p: Progress, ago: Ago?) = progressFacts(p, en, ago)
    private fun spokenValue(p: Progress, ago: Ago? = null) = spokenValue(p, en, ago)
    private fun drawsSomething(p: Progress) = drawsSomething(p, en)
    private fun moreFact(more: Int?) = moreFact(more, en)
    private fun shareText(share: Double) = shareText(share, en)
    private fun episodesText(done: Int, of: Int) = episodesText(done, of, en)
    private fun leftText(seconds: Double) = leftText(seconds, en)

    private fun row(item: String): ListItem =
        (contentOf(json("""{"addon": "sample", "key": "kept", "template": "list", "items": [$item]}"""), kept) as ContributionContent.ListOf).items.single()

    @Test
    fun issue71_failedIsAWholeNumberFromZeroOnAnd0IsKept() {
        assertEquals(1, progress(""""failed": 1""").failed)
        assertEquals(12, progress(""""failed": 12""").failed)
        assertEquals(0, progress(""""failed": 0""").failed)
        assertEquals(9_999, progress(""""failed": 9999""").failed)
    }

    @Test
    fun issue71_failedMissingOrNotANumberOrOutOfRangeIsLeftOut() {
        assertNull(progress("""
            "text": "x" """).failed)
        for (v in listOf("null", "\"1\"", "true", "1.5", "-1", "10000", "[]", "{}")) {
            assertNull(progress(""""failed": $v""").failed, v)
        }
    }

    @Test
    fun issue71_lastReportNeedsAZoneAndARealDay() {
        assertEquals(last, progress(""""lastReport": "$last"""").lastReport)
        assertEquals("2026-12-01T10:00:00+01:00", progress(""""lastReport": "2026-12-01T10:00:00+01:00"""").lastReport)
        assertEquals("2026-12-01T10:00:00.250Z", progress(""""lastReport": "2026-12-01T10:00:00.250Z"""").lastReport)
        // Case-insensitive as the web reads it: a lower-case t and z; a trailing space is none.
        assertEquals("2026-12-15t13:38:52z", progress(""""lastReport": "2026-12-15t13:38:52z"""").lastReport)
        assertEquals("", progress(""""lastReport": "2026-12-15T13:38:52Z """").lastReport)
        for (v in listOf("\"\"", "\"yesterday\"", "\"2026-13-45T99:99:99Z\"", "\"2026-12-15\"", "\"2026-12-15T13:38:52\"", "\"2026-02-30T10:00:00Z\"", "1765800000", "null", "{}")) {
            assertEquals("", progress(""""lastReport": $v""").lastReport, v)
        }
    }

    @Test
    fun issue71_neitherValueMakesAProgressByItself() {
        assertNull(progressOf(json("""{"failed": 2, "lastReport": "$last"}""")))
        val plain = progressOf(json("""{"share": 62, "text": "x"}"""))!!
        assertNull(plain.failed)
        assertEquals("", plain.lastReport)
        assertEquals(emptyList(), progressFacts(plain, ago))
    }

    private val terms = listOf("stalled", "queued", "no report", "some failed", "retrying", "not retried")

    @Test
    fun issue71_eachTermShowsItsFactsBesideItsValueLineNotInIt() {
        for (term in terms) {
            val without = progressOf(json("""{"share": 37, "state": "waiting", "text": "$term"}"""))!!
            assertEquals("37% · $term", valueLine(without), term)
            assertEquals(emptyList(), progressFacts(without, ago), term)
            assertEquals("37%, $term", spokenValue(without, ago), term)

            val both = progressOf(json("""{"share": 37, "state": "waiting", "text": "$term", "failed": 1, "lastReport": "$last"}"""))!!
            // The line is the same: the facts are not joined into it.
            assertEquals("37% · $term", valueLine(both), term)
            assertEquals(listOf(ProgressFact("failed", "1"), ProgressFact("last report", "21m")), progressFacts(both, ago), term)
            assertEquals("37%, $term, failed: 1, last report: 21m", spokenValue(both, ago), term)
        }
    }

    @Test
    fun issue71_failedZeroShowsAs0AndEachFactStandsByItself() {
        val zero = progressOf(json("""{"episodes": {"done": 5, "of": 12}, "share": 42, "state": "active", "failed": 0}"""))!!
        assertEquals(listOf(ProgressFact("failed", "0")), progressFacts(zero, ago))
        assertEquals("42% · 5 of 12 episodes", valueLine(zero))
        assertEquals("42%, 5 of 12 episodes, failed: 0", spokenValue(zero, ago))
        val onlyLast = progressOf(json("""{"share": 62, "state": "waiting", "text": "no report", "lastReport": "$last"}"""))!!
        assertEquals(listOf(ProgressFact("last report", "21m")), progressFacts(onlyLast, ago))
    }

    @Test
    fun issue71_episodesOfNoneAreLeftOut() {
        val none = progress(""""episodes": {"done": 0, "of": 0}""")
        assertNull(none.episodes)
        assertEquals("10%", valueLine(none))
        // One to do, none done yet: that is said.
        assertEquals("10% · 0 of 1 episode", valueLine(progress(""""episodes": {"done": 0, "of": 1}""")))
    }

    @Test
    fun issue71_theLastReportIsATimeSinceAsTheAppWritesOne() {
        fun at(t: String) = progressFacts(progress(""""lastReport": "$t""""), ago).single().value
        assertEquals("now", at("2026-12-15T13:59:40Z"))
        assertEquals("21m", at(last))
        assertEquals("5h", at("2026-12-15T09:00:00Z"))
        assertEquals("2d", at("2026-12-13T09:00:00Z"))
        assertEquals(agoText("2026-12-01T09:00:00Z", now), at("2026-12-01T09:00:00Z"))
        // Without a way to say it, the last report is left out.
        assertEquals(emptyList(), progressFacts(progress(""""lastReport": "$last""""), null))
    }

    @Test
    fun issue71_eachFactIsSpokenOnceAsANameAndAValue() {
        val p = progressOf(json("""{"share": 37, "state": "active", "text": "some failed", "failed": 1, "lastReport": "$last"}"""))!!
        val said = spokenValue(p, ago)
        assertEquals(2, said.split("failed: 1").size)
        assertEquals(2, said.split("last report: 21m").size)
        assertEquals("failed: 1", factSaid(ProgressFact("failed", "1")))
        val line = valueLine(p)
        assertFalse("last report" in line || "21m" in line || "failed 1" in line)
    }

    @Test
    fun issue71_aProgressThatDrawsNothingSaysNoneOfItsFacts() {
        val silent = progressOf(json("""{"state": "waiting", "left": 120, "failed": 4, "lastReport": "$last"}"""))!!
        assertFalse(drawsSomething(silent))
        assertEquals("", spokenValue(silent, ago))
        assertEquals("queued, failed: 4", spokenValue(progressOf(json("""{"state": "waiting", "text": "queued", "failed": 4}"""))!!, ago))
        assertEquals("5%, failed: 4", spokenValue(progressOf(json("""{"state": "waiting", "share": 5, "failed": 4}"""))!!, ago))
        // On its way it draws the loader, so it says its facts.
        val moving = progressOf(json("""{"state": "active", "left": 120, "failed": 4}"""))!!
        assertTrue(drawsSomething(moving))
        assertEquals("failed: 4", spokenValue(moving, ago))
    }

    @Test
    fun issue71_theValueLineIsWrittenInItsOrderAndWaitingHasNoSpeed() {
        val moving = progressOf(json("""{"share": 62, "done": 1400000000, "total": 2200000000, "speed": 12000000, "left": 240, "state": "active", "text": "x"}"""))!!
        assertEquals("62% · 1.4 of 2.2 GB · 12 MB/s · about 4 minutes left · x", valueLine(moving))
        assertEquals("62%, 1.4 of 2.2 GB, x", spokenValue(moving))
        val waiting = progressOf(json("""{"share": 62, "done": 1400000000, "total": 2200000000, "speed": 12000000, "left": 240, "state": "waiting"}"""))!!
        assertEquals("62% · 1.4 of 2.2 GB", valueLine(waiting))
        assertEquals("99%", shareText(99.6))
        assertEquals("100%", shareText(100.0))
        assertEquals("3 of 8 episodes", episodesText(3, 8))
        assertEquals("1 of 1 episode", episodesText(1, 1))
        assertEquals("less than a minute left", leftText(59.0))
        assertEquals("about 1 hour left", leftText(3600.0))
        assertEquals("about 3 days left", leftText(3 * 86_400.0))
    }

    @Test
    fun issue71_aRowsMoreIsAWholeNumberFromZeroOn0KeptAbsentOrOtherwiseLeftOut() {
        fun more(v: String) = row("""{"title": "Example", "more": $v}""").more
        assertEquals(3, more("3"))
        assertEquals(0, more("0"))
        assertEquals(9_999, more("9999"))
        for (v in listOf("null", "\"3\"", "2.5", "-1", "10000", "true")) assertNull(more(v), v)
        assertNull(row("""{"title": "Example"}""").more)
    }

    @Test
    fun issue71_aRowsMoreIsAFactOfItsOwnSpokenAsMoreAndTheValue() {
        assertEquals(ProgressFact("more", "3"), moreFact(3))
        assertEquals(ProgressFact("more", "0"), moreFact(0))
        assertEquals(ProgressFact("more", "9,999"), moreFact(9_999))
        assertNull(moreFact(null))
        assertEquals("more: 3", factSaid(moreFact(3)!!))
    }

    @Test
    fun issue71_aRowAndAPageReadTheirProgress() {
        val item = row("""{"title": "Example", "progress": {"share": 37, "state": "waiting", "text": "queued", "failed": 0, "lastReport": "$last"}}""")
        val p = assertNotNull(item.progress)
        assertEquals(0, p.failed)
        assertEquals(ProgressState.Waiting, p.state)
        assertNull(row("""{"title": "Example", "progress": {"failed": 2}}""").progress)
        assertNull(row("""{"title": "Example", "progress": "62%"}""").progress)

        val page = contributionListOf(json(LIST))!!.contributions.first { it.key == "title" }
        val detail = (contentOf(json("""{"addon": "sample", "key": "title", "template": "detail", "title": "Example", "progress": {"share": 5, "failed": 0}}"""), page) as ContributionContent.OneThing).detail
        assertEquals(0, assertNotNull(detail.progress).failed)
    }
}
