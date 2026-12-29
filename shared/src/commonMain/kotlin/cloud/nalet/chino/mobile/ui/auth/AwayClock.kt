package cloud.nalet.chino.mobile.ui.auth

import kotlin.concurrent.Volatile

/**
 * How long the app was away from the front (the specification, chino,
 * section 3.5.5): where an account on the phone has a code, the app opens
 * on who's watching when it comes back after [AWAY_MS] or more. Measured on
 * [now], a clock that goes on while the phone sleeps and that no change of
 * the phone's clock moves ([cloud.nalet.chino.mobile.sinceBootMillis]).
 * While a title plays - in picture in picture, in the background - the app
 * is not away ([PLAYING_IS_NOT_AWAY]): the time counts from the last moment
 * it played.
 */
class AwayClock(private val now: () -> Long) {
    @Volatile private var leftAt: Long? = null
    @Volatile private var playedAt: Long? = null

    /** The app left the front. */
    fun left() {
        leftAt = now()
    }

    /** A title plays now: the player says so while it plays. */
    fun playing() {
        playedAt = now()
    }

    /** Whether a player said within [ms] that it plays. */
    fun playedWithin(ms: Long): Boolean = playedAt?.let { now() - it <= ms } == true

    /** The app came back to the front: how long it was away, null where it
     *  had not left. */
    fun cameBack(): Long? {
        val left = leftAt ?: return null
        leftAt = null
        val played = playedAt
        val from = if (PLAYING_IS_NOT_AWAY && played != null) maxOf(left, played) else left
        return (now() - from).coerceAtLeast(0)
    }
}

/** How long away the app opens on who's watching when it comes back, where
 *  an account on the phone has a code: 15 minutes. */
const val AWAY_MS: Long = 15 * 60 * 1000L
