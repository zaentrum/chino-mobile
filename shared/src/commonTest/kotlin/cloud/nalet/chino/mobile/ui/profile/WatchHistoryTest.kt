package cloud.nalet.chino.mobile.ui.profile

import cloud.nalet.chino.mobile.data.model.Item
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The watch history's logic (change 16.C29, specification chino, section
 * 16.5.1): the years and their sums, which months open first, what a tap
 * opens and closes, which months are read, the day and the month in the
 * viewer's zone. The titles are invented.
 */
class WatchHistoryTest {
    private val months = listOf(
        HistoryMonth("2026-11", 12),
        HistoryMonth("2026-10", 30),
        HistoryMonth("2025-12", 5),
        HistoryMonth("2025-03", 75),
    )

    private fun item(id: String) = Item(id = id, title = "Harbour Lights $id", kind = "movie")

    @Test
    fun change16C29_theMonthsGroupByYearNewestFirstAndAYearsTotalIsItsMonthsAdded() {
        val years = months.byYear()
        assertEquals(listOf(2026, 2025), years.map { it.year })
        assertEquals(listOf("2026-11", "2026-10"), years[0].months.map { it.month })
        assertEquals(listOf("2025-12", "2025-03"), years[1].months.map { it.month })
        assertEquals(42, years[0].total)
        assertEquals(80, years[1].total)
        assertEquals("2026 (42)", yearHeading(years[0]))
        assertEquals("November 2026 (12)", monthHeading("November 2026", 12))
    }

    @Test
    fun change16C29_theYearsOfMonthsGivenOutOfOrderStillRunNewestFirst() {
        val years = months.reversed().byYear()
        assertEquals(listOf(2026, 2025), years.map { it.year })
        assertEquals(listOf("2026-11", "2026-10"), years[0].months.map { it.month })
    }

    @Test
    fun change16C29_itOpensWithTheCurrentYearAndItsCurrentMonthTheRestCollapsed() {
        val open = defaultOpen(months, thisMonth = "2026-10")
        assertTrue(open.isYearOpen(2026))
        assertTrue(open.isMonthOpen("2026-10"))
        assertFalse(open.isMonthOpen("2026-11"))
        assertFalse(open.isYearOpen(2025))
        assertFalse(open.isMonthOpen("2025-12"))
    }

    @Test
    fun change16C29_withNothingInTheCurrentMonthItOpensWithTheNewestYearAndItsNewestMonth() {
        val open = defaultOpen(months, thisMonth = "2027-01")
        assertEquals(setOf(2026), open.years)
        assertEquals(setOf("2026-11"), open.months)
        // and with the newest year's months all older than the current one's
        val older = defaultOpen(months.drop(2), thisMonth = "2027-01")
        assertEquals(setOf(2025), older.years)
        assertEquals(setOf("2025-12"), older.months)
        assertEquals(HistoryOpen(), defaultOpen(emptyList(), thisMonth = "2026-11"))
    }

    @Test
    fun change16C29_aHeadingOpensAndClosesItsYearOrMonthAndNothingElse() {
        var open = defaultOpen(months, thisMonth = "2026-11")
        open = open.toggleMonth("2025-12").toggleYear(2025)
        assertTrue(open.isYearOpen(2025) && open.isMonthOpen("2025-12"))
        open = open.toggleYear(2025)
        assertFalse(open.isYearOpen(2025))
        assertTrue(open.isMonthOpen("2025-12"), "the month keeps its own state")
        open = open.toggleMonth("2026-11")
        assertFalse(open.isMonthOpen("2026-11"))
        assertTrue(open.isYearOpen(2026))
    }

    @Test
    fun change16C29_aMonthReadsInPagesAndIsCompleteOnAShortPageOrWhenItsCountIsIn() {
        val march = HistoryMonth("2025-03", 75)
        val first = march.withPage((1..50).map { item("m$it") })
        assertEquals(50, first.read)
        assertFalse(first.complete)
        val second = first.withPage((51..75).map { item("m$it") })
        assertEquals(75, second.read)
        assertTrue(second.complete)
        // a page that brings the month to its count ends it without another request
        val exact = HistoryMonth("2025-12", 50).withPage((1..50).map { item("d$it") })
        assertTrue(exact.complete)
        // a failed page keeps what was read, and try again clears the mark
        val failed = listOf(first).withFailed("2025-03")
        assertTrue(failed.single().failed)
        assertEquals(50, failed.single().read)
        assertFalse(failed.withRetry("2025-03").single().failed)
    }

    @Test
    fun change16C29_theDayIsTheOneWrittenInTheViewersZoneNeverMovedToUtc() {
        // 00:30 on the 8th at +01:00 is the 7th in UTC
        assertEquals(8, watchedDay("2026-11-08T00:30:00+01:00"))
        assertEquals(7, watchedDay("2026-11-07T23:30:00-05:00"))
        assertEquals(1, watchedDay("2026-12-01T09:00:00Z"))
        assertNull(watchedDay(null))
        assertNull(watchedDay("2026"))
    }

    @Test
    fun change16C29_theCurrentMonthIsTheViewersAtTheDevicesOffset() {
        // 2026-11-30 23:30 UTC
        val at = 1_796_081_400_000L
        assertEquals("2026-11", monthOf(at, 0))
        assertEquals("2026-12", monthOf(at, 2 * 3_600_000L))
        assertEquals("2026-11", monthOf(at, -5 * 3_600_000L))
    }
}
