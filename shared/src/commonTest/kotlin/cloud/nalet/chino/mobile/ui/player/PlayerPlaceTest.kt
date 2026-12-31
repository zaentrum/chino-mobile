package cloud.nalet.chino.mobile.ui.player

import kotlin.test.Test
import kotlin.test.assertEquals

/** Where a title stands, for another device that takes it over. */
class PlayerPlaceTest {
    private fun place(
        startSeekDone: Boolean,
        positionMs: Long,
        goingToMs: Long,
        keepsPlace: Boolean = true,
        placeRead: Boolean = true,
    ) = playerPlace(keepsPlace, placeRead, startSeekDone, positionMs, goingToMs)

    @Test
    fun beforeTheSourceIsLoadedItStandsWhereItIsGoing() {
        assertEquals(PlayerPlace(600_000, known = true), place(startSeekDone = false, positionMs = 0, goingToMs = 600_000))
    }

    @Test
    fun loadedItStandsThereUntilTheStartSeekHasLanded() {
        assertEquals(PlayerPlace(600_000, known = true), place(startSeekDone = false, positionMs = 40, goingToMs = 600_000))
        assertEquals(PlayerPlace(600_000, known = true), place(startSeekDone = true, positionMs = 600_000, goingToMs = 600_000))
    }

    /** The item is built again where the old one had got to, not where the
     *  title was opened. */
    @Test
    fun afterAQualityChangeItStandsWhereTheOldOneWas() {
        val left = place(startSeekDone = true, positionMs = 900_000, goingToMs = 600_000).ms
        assertEquals(900_000, place(startSeekDone = false, positionMs = 0, goingToMs = left).ms)
    }

    @Test
    fun playingItStandsWhereItPlays() {
        assertEquals(900_000, place(startSeekDone = true, positionMs = 900_000, goingToMs = 600_000).ms)
        // Wound back to the start, that is its place.
        assertEquals(0, place(startSeekDone = true, positionMs = 0, goingToMs = 600_000).ms)
        assertEquals(0, place(startSeekDone = true, positionMs = -20, goingToMs = 600_000).ms)
    }

    @Test
    fun aPlaceThatWasNotReadIsNotKnown() {
        assertEquals(false, place(startSeekDone = true, positionMs = 5_000, goingToMs = 0, placeRead = false).known)
        // One that keeps none, an extra's, has nothing to read.
        assertEquals(true, place(startSeekDone = true, positionMs = 5_000, goingToMs = 0, keepsPlace = false, placeRead = false).known)
    }
}
