package cloud.nalet.chino.mobile.ui.player

import androidx.compose.runtime.Composable
import cafe.adriel.voyager.core.screen.Screen

/**
 * Platform-specific HLS playback. Mirrors chino-androidtv's PlayerScreen
 * — same item lookup, same stream-token-bearing master URL, same progress
 * reporting cadence — but with touch-driven chrome instead of DPAD.
 *
 * The implementation is `expect/actual` because the native video surface
 * is platform-specific: Android uses Media3 ExoPlayer + PlayerView; iOS
 * will use AVPlayer + AVPlayerLayer (stub today). The shared `Screen`
 * declaration lets DetailScreen + HeroBanner push the same `PlayerScreen`
 * regardless of target.
 *
 * @param itemId chino-api item id to play
 * @param fromStart when true, ignores the saved resume position and
 *   starts at 0:00 — wired from DetailScreen's "Play from start" button.
 * @param resumeSec when >= 0, starts playback at exactly this many seconds
 *   instead of the saved progress — wired from Zap's expand ("Watch from
 *   here") so the full player picks up at the teaser's scene. -1 (default)
 *   means "use the saved resume position" (the pre-Zap behaviour). Ignored
 *   when [fromStart] is true.
 * @param extraId one of [itemId]'s extras to play instead of the title — its
 *   trailer, from the Trailer button of the detail page and the Home hero:
 *   the player's extra mode ([PlayerMode.Extra]), the same controls and
 *   menus, from the head, and nothing of the title's read or written. Null
 *   (default) plays the title.
 */
expect class PlayerScreen(
    itemId: String,
    fromStart: Boolean = false,
    resumeSec: Int = -1,
    extraId: String? = null,
) : Screen {
    /** How it was opened, where that was not by a button for its title. */
    internal var opening: PlayerOpening?

    /** Another device had it opened: kept with the screen, so that one the
     *  system restores without its order closes, and starts nothing. */
    internal var ordered: Boolean

    /** Neither resumed nor started over - the episode a player goes on to, a
     *  preview expanded: it follows the settings (change 11.C56). */
    internal var followsSettings: Boolean

    /** The same title once more, opened as this one was. */
    internal fun anew(): PlayerScreen

    /** The player, each platform's ([Screen.Content]): declared here, as a
     *  class that is not abstract has to - Kotlin's common metadata compile
     *  refuses an expect Screen without it. */
    @Composable
    override fun Content()
}
