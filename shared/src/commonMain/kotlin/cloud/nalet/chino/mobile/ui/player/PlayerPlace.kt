package cloud.nalet.chino.mobile.ui.player

/** Where a player's title stands, as it says it to other devices. [known]:
 *  the title's own place was read, so that [ms] says something; a player that
 *  keeps no place of its title's has none to read. */
internal data class PlayerPlace(val ms: Long, val known: Boolean)

/** The place of a player that is at [positionMs]. An item says 0 until its
 *  start seek has landed ([startSeekDone]): until then the title stands where
 *  it is going, [goingToMs]. */
internal fun playerPlace(
    keepsPlace: Boolean,
    placeRead: Boolean,
    startSeekDone: Boolean,
    positionMs: Long,
    goingToMs: Long,
): PlayerPlace = PlayerPlace(
    ms = (if (startSeekDone) positionMs else goingToMs).coerceAtLeast(0L),
    known = !keepsPlace || placeRead,
)
