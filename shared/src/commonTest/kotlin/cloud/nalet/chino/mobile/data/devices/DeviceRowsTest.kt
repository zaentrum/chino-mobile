package cloud.nalet.chino.mobile.data.devices

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What choosing a row of the list does (14.7.3): the cases every client's list
 *  has. */
class DeviceRowsTest {
    private fun plays(itemId: String? = "item-1", session: String? = "s-1", extraId: String? = null) =
        RowPlaying(itemId, "Pioneer One", PlayState.Playing, 60_000, 600_000, 1.0, 0, 0, extraId = extraId, session = session)

    private fun row(key: String, playing: RowPlaying? = null, canStart: Boolean = true, connected: Boolean = true) =
        DeviceRow(key, "Device $key", "tv", connected, playing, canPlay = true, canPause = true, canStart = canStart)

    private val tv = row(TV, plays())
    private val tablet = row(TABLET)

    @Test
    fun whileATitlePlaysAnIdleDeviceTakesItAndTheOneThatPlaysItDoesNothing() {
        val list = ListCase(about = tv, chosen = null)
        assertEquals(RowDoes.Move, rowDoes(tablet, list))
        assertNull(rowDoes(tv, list))
        assertEquals(RowDoes.Here, thisRowDoes(list, moves = true))
    }

    @Test
    fun whileNothingPlaysAnIdleDeviceIsChosenAndTheChosenOneDoesNothing() {
        assertEquals(RowDoes.Choose, rowDoes(tablet, ListCase(null, null)))
        assertNull(rowDoes(tablet, ListCase(tablet, TABLET)))
        assertNull(rowDoes(tablet, ListCase(null, TABLET)))
        assertEquals(RowDoes.Choose, rowDoes(row(LAPTOP), ListCase(tablet, TABLET)))
    }

    @Test
    fun aDeviceThatPlaysAnotherTitleTurnsTheBarAndIsNeverMovedTo() {
        val other = row(LAPTOP, plays("item-2", "s-2"))
        assertEquals(RowDoes.Turn, rowDoes(other, ListCase(tv, null)))
        assertEquals(RowDoes.Turn, rowDoes(other, ListCase(tablet, TABLET)))
        // With no bar to turn, what plays there is only shown.
        assertNull(rowDoes(other, ListCase(null, null, inPlayer = true)))
    }

    @Test
    fun aDeviceThatCannotStartATitleIsNoButton() {
        val old = row(TABLET, canStart = false)
        for (list in listOf(ListCase(tv, null), ListCase(null, null), ListCase(null, null, inPlayer = true))) assertNull(rowDoes(old, list))
        // It still plays something the bar can turn to.
        assertEquals(RowDoes.Turn, rowDoes(row(TABLET, plays("item-2"), canStart = false), ListCase(tv, null)))
    }

    @Test
    fun whatTheServerDoesNotNameCannotMove() {
        for (playing in listOf(plays(itemId = null), plays(session = null), plays(session = ""))) {
            val list = ListCase(row(TV, playing), null)
            assertNull(rowDoes(tablet, list))
            assertNull(thisRowDoes(list, moves = true))
            assertEquals(RowDoes.Unchoose, thisRowDoes(list.copy(chosen = TV), moves = true))
        }
    }

    @Test
    fun thisPhonesRowBringsTheTitleHereOrEndsTheChoice() {
        assertEquals(RowDoes.Here, thisRowDoes(ListCase(tv, TV), moves = true))
        assertEquals(RowDoes.Unchoose, thisRowDoes(ListCase(tablet, TABLET), moves = true))
        assertNull(thisRowDoes(ListCase(null, null), moves = true))
        // A server that moves nothing: only a choice can end.
        assertNull(thisRowDoes(ListCase(tv, null), moves = false))
        assertEquals(RowDoes.Unchoose, thisRowDoes(ListCase(tv, TV), moves = false))
        assertNull(thisRowDoes(ListCase(null, TABLET, inPlayer = true), moves = true))
    }

    @Test
    fun inAPlayerAnIdleDeviceTakesItsTitle() {
        assertEquals(RowDoes.Move, rowDoes(tablet, ListCase(null, null, inPlayer = true)))
        assertEquals(RowDoes.Move, rowDoes(tablet, ListCase(null, TABLET, inPlayer = true)))
    }

    @Test
    fun aPlayerOffersTheListWhereADeviceCanStartOrPlays() {
        assertFalse(offersDevices(emptyList()))
        assertFalse(offersDevices(listOf(row(TV, canStart = false))))
        assertTrue(offersDevices(listOf(tablet)))
        assertTrue(offersDevices(listOf(row(TV, plays(), canStart = false))))
    }

    @Test
    fun aRowMeansTheTitleThatWouldMoveWithIt() {
        val list = ListCase(tv, null)
        assertEquals(RowMeans(RowDoes.Move, TABLET, TV, "item-1"), rowMeans(tablet, list, moves = true))
        assertEquals(RowMeans(RowDoes.Here, null, TV, "item-1"), rowMeans(null, list, moves = true))
        // An extra is another thing than its title.
        val extra = ListCase(row(TV, plays(extraId = "extra-1")), null)
        assertEquals("extra-1", rowMeans(tablet, extra, moves = true)?.title)
        assertEquals(RowMeans(RowDoes.Choose, TABLET), rowMeans(tablet, ListCase(null, null), moves = true))
        assertNull(rowMeans(null, ListCase(null, null), moves = true))
    }

    @Test
    fun titlesStartOnlyWhereTheServerMovesThemAndTheDeviceIsThere() {
        fun seen(connected: Boolean = true, can: List<String> = listOf("play", "start")) = DevicesSeen(
            account = "anna",
            ref = OWN,
            devices = mapOf(TV to KnownDevice(ToldDevice(TV, "Living Room TV", "tv", connected, can), heardAtMs = 0)),
        )
        assertTrue(deviceRows(seen(), null, moves = true).single().canStart)
        assertFalse(deviceRows(seen(), null, moves = false).single().canStart)
        assertFalse(deviceRows(seen(connected = false), null, moves = true).single().canStart)
        assertFalse(deviceRows(seen(can = listOf("play")), null, moves = true).single().canStart)
    }

    @Test
    fun theTvThisPhoneIsConnectedToIsARowWhileItPlaysNothing() {
        val nobody = DevicesSeen(account = "anna", ref = OWN, devices = emptyMap())
        val idle = deviceRows(nobody, null, idleCast = "Bedroom", moves = true).single()
        assertEquals(CAST_ROW, idle.key)
        assertNull(idle.playing)
        assertTrue(idle.canStart)
        assertEquals(emptyList(), deviceRows(nobody, null, idleCast = "Bedroom", moves = false))
    }

    @Test
    fun aLoadingTitlesLineStandsWhereItWas() {
        val on = plays().loadingFrom(30_000)
        assertEquals(PlayState.Loading, on.state)
        assertEquals(90_000, on.positionMs)
        assertEquals(on.progress(30_000), on.progress(90_000))
    }
}
