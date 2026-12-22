package cloud.nalet.chino.mobile.data.addons

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Issue 81: a progress's share, size, speed, time left and counts in the
 * number form of the person's language, written by the platform's own
 * formatter: English, German, and Arabic in Egypt with its own digits. It
 * runs on the JVM and on the iOS simulator.
 */
class NumberFormTest {
    private fun progress(fields: String) = progressOf(Json.parseToJsonElement("""{$fields}"""))!!

    private val moving = progress(""""share": 62, "done": 1400000000, "total": 2200000000, "speed": 2500000, "left": 240, "failed": 9999""")

    /** A number and its unit stay together, as a German number and its percent
     *  sign do: a no-break space. */
    private val nbsp = '\u00A0'

    @Test
    fun issue81_englishAndGermanWriteTheirOwnSeparatorsAndPercent() {
        val en = NumberForm("en-US")
        val de = NumberForm("de-DE")
        assertEquals("62% · 1.4 of 2.2${nbsp}GB · 2.5${nbsp}MB/s · about 4 minutes left", valueLine(moving, en))
        assertEquals("62$nbsp% · 1,4 of 2,2${nbsp}GB · 2,5${nbsp}MB/s · about 4 minutes left", valueLine(moving, de))
        assertEquals("62$nbsp%, 1,4 of 2,2${nbsp}GB, failed: 9.999", spokenValue(moving, de))
        assertEquals(listOf(ProgressFact("failed", "9,999")), progressFacts(moving, en))
        assertEquals(ProgressFact("more", "1.000"), moreFact(1_000, de))
        assertEquals("1.000 of 9.999 episodes", episodesText(1_000, 9_999, de))
        assertEquals("512${nbsp}kB", bytesText(512_000.0, de))
    }

    @Test
    fun issue81_aLanguageWithDigitsOfItsOwnWritesThem() {
        val ar = NumberForm("ar-EG")
        // Arabic-Indic digits: 62, 1 and 4, 4.
        assertTrue("٦٢" in shareText(62.0, ar), shareText(62.0, ar))
        val size = sizeText(1_400_000_000.0, 2_200_000_000.0, ar)
        assertTrue("١" in size && "٤" in size && "٢" in size, size)
        assertTrue("٤" in leftText(240.0, ar), leftText(240.0, ar))
        assertFalse(valueLine(moving, ar).any { it in '0'..'9' }, valueLine(moving, ar))
    }

    @Test
    fun issue81_roundingAndKeptDigitsAreTheAppsInEveryLanguage() {
        val de = NumberForm("de-DE")
        // A whole of one digit after the point keeps it on the bytes done too.
        assertEquals("1,0 of 1,6${nbsp}GB", sizeText(1_000_000_000.0, 1_600_000_000.0, de))
        assertEquals("3 of 15${nbsp}GB", sizeText(3_000_000_000.0, 15_000_000_000.0, de))
        assertEquals("2${nbsp}GB", bytesText(2_000_000_000.0, de))
        assertEquals("99$nbsp%", shareText(99.6, de))
        assertEquals("100$nbsp%", shareText(100.0, de))
        assertEquals("0$nbsp%", shareText(0.0, de))
    }
}
