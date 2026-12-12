package cloud.nalet.chino.mobile.ui.shell

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Where the avatar's menu opens (the specification, chino, figure 2.7 and
 * section 2.4.1; change 2.C1): under the avatar, its right edge on the
 * avatar's, within the screen's width. The avatar is the top bar's, 36 dp, 16
 * dp from the screen's edge; in dp of one pixel. How far under it is the
 * shell's to say (AvatarMenuDrawnTest).
 */
class UnderTheAvatarTest {
    private val menu = UnderTheAvatar(gap = 4, margin = 8)
    private val avatar = IntRect(308, 38, 344, 74)

    private fun at(window: IntSize, anchor: IntRect, size: IntSize, from: LayoutDirection = LayoutDirection.Ltr) =
        menu.calculatePosition(anchor, window, from, size)

    @Test
    fun change2_C1_itsRightEdgeIsOnTheAvatars() {
        assertEquals(IntOffset(344 - 248, 78), at(IntSize(360, 780), avatar, IntSize(248, 260)))
    }

    @Test
    fun change2_C1_itStaysWithinTheScreensWidth() {
        // The narrowest phone, and a menu as wide as it may get there.
        val narrow = IntRect(268, 38, 304, 74)
        assertEquals(IntOffset(8, 78), at(IntSize(320, 568), narrow, IntSize(304, 260)))
        // An avatar nearer to the edge than the menu may be.
        assertEquals(IntOffset(360 - 8 - 248, 78), at(IntSize(360, 780), IntRect(322, 38, 358, 74), IntSize(248, 260)))
    }

    @Test
    fun change2_C1_whereThePhoneReadsFromTheRightItsLeftEdgeIsOnTheAvatars() {
        val left = IntRect(16, 38, 52, 74)
        assertEquals(IntOffset(16, 78), at(IntSize(360, 780), left, IntSize(248, 260), LayoutDirection.Rtl))
    }
}
