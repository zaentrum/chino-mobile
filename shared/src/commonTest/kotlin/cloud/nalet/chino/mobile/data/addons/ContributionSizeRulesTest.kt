package cloud.nalet.chino.mobile.data.addons

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Issue 88: a progress's sizes by the web app's rules. The cases are those of
 * chino-web's contributionProgress.test.ts, with its numbers and its texts.
 * A number and its unit stay together here (a no-break space); the texts are
 * compared as the web's tests compare them, with plain spaces.
 */
class ContributionSizeRulesTest {
    private val en = NumberForm("en")
    private val de = NumberForm("de")
    private val fr = NumberForm("fr")

    private fun p(fields: String) = progressOf(Json.parseToJsonElement("""{$fields}"""))!!

    private fun plain(s: String) = s.replace('\u00A0', ' ').replace('\u202F', ' ')

    private fun line(fields: String, numbers: NumberForm = en) = plain(valueLine(p(fields), numbers))

    private val moving = """"share": 62, "done": 1400000000, "total": 2200000000, "speed": 12000000, "left": 240"""

    @Test
    fun theValueLine() {
        assertEquals("62% · 1.4 of 2.2 GB · 12 MB/s · about 4 minutes left", line(moving))
        assertEquals("62 % · 1,4 of 2,2 GB · 12 MB/s · about 4 minutes left", line(moving, de))
        assertEquals("67% · 2 of 3 episodes · 9 MB/s · about 2 minutes left", line(""""share": 67, "episodes": {"done": 2, "of": 3}, "speed": 9000000, "left": 120"""))
        assertEquals("38% · 3 of 8 episodes", line(""""share": 37.5, "episodes": {"done": 3, "of": 8}"""))
        assertEquals("1.0 of 1.6 GB", line(""""done": 992000000, "total": 1600000000"""))
        assertEquals("3 of 15 GB", line(""""done": 3400000000, "total": 15000000000"""))
        assertEquals("0.0 of 2.2 GB", line(""""done": 0, "total": 2200000000"""))
        assertEquals("1.4 GB · 12 MB/s", line(""""done": 1400000000, "speed": 12000000"""))
        assertEquals("99%", line(""""share": 99.7"""))
        assertEquals("100%", line(""""share": 100"""))
    }

    @Test
    fun belowAKilobyteBytesAreWrittenWithTheirSymbol() {
        assertEquals("0 of 0 B", line(""""done": 0, "total": 0"""))
        assertEquals("256 of 512 B", line(""""done": 256, "total": 512"""))
        assertEquals("1 B · 1 B/s", line(""""done": 1, "speed": 1"""))
        assertEquals("1 B · 512 B/s", line(""""done": 1, "speed": 512""", de))
        assertEquals("256 of 512 o", line(""""done": 256, "total": 512""", fr))
    }

    @Test
    fun frenchCountsInOctetsInEveryUnit() {
        assertEquals("1,4 of 2,0 Go", line(""""done": 1400000000, "total": 2000000000""", NumberForm("fr-CH")))
        assertEquals("512 ko · 12 Mo/s", line(""""done": 512000, "speed": 12000000""", NumberForm("fr_FR")))
    }

    @Test
    fun aNumberThatRoundsToAThousandIsWrittenInTheNextUnit() {
        assertEquals("0.5 of 1.0 GB", line(""""done": 500000000, "total": 999999999"""))
        assertEquals("1 GB", line(""""done": 999600000"""))
        assertEquals("999 MB", line(""""done": 999400000"""))
        assertEquals("1 B · 1 MB/s", line(""""done": 1, "speed": 999999"""))
        assertEquals("1 kB", line(""""done": 999.6"""))
    }

    @Test
    fun theWholeShowsAsManyDigitsAsThePartNeeds() {
        assertEquals("1.4 of 2.0 GB", line(""""done": 1400000000, "total": 2000000000"""))
        assertEquals("1 of 2 GB", line(""""done": 1000000000, "total": 2000000000"""))
    }

    @Test
    fun whileNothingMovesThereIsNoSpeedAndNoTimeLeft() {
        val stalled = """"share": 62, "done": 1400000000, "total": 2200000000, "speed": 1, "left": 60"""
        assertEquals("62% · 1.4 of 2.2 GB · waiting for a source", line("""$stalled, "state": "waiting", "text": "waiting for a source""""))
        assertEquals("62% · 1.4 of 2.2 GB · the copy broke off", line("""$stalled, "state": "failed", "text": "the copy broke off""""))
        assertEquals("10%", line(""""share": 10, "speed": 0, "left": 600"""))
        assertEquals("10% · about 10 minutes left", line(""""share": 10, "left": 600"""))
    }

    @Test
    fun theTimeLeft() {
        val cases = listOf(
            0.0 to "less than a minute left",
            59.0 to "less than a minute left",
            60.0 to "about 1 minute left",
            240.0 to "about 4 minutes left",
            3570.0 to "about 1 hour left",
            3 * 3600.0 to "about 3 hours left",
            ProgressLimits.LEFT to "about 30 days left",
        )
        for ((seconds, said) in cases) assertEquals(said, leftText(seconds, en), "$seconds")
    }

    @Test
    fun whatAScreenReaderHears() {
        assertEquals("62%, 1.4 of 2.2 GB", plain(spokenValue(p(moving), en)))
        assertEquals("62%, waiting for a source", spokenValue(p(""""state": "waiting", "share": 62, "text": "waiting for a source""""), en))
    }
}
