package cloud.nalet.chino.mobile.ui.addons

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import cloud.nalet.chino.mobile.data.addons.ContentAction
import cloud.nalet.chino.mobile.data.addons.ListItem
import cloud.nalet.chino.mobile.data.addons.Status
import cloud.nalet.chino.mobile.data.addons.StatusState
import cloud.nalet.chino.mobile.data.addons.agoText
import cloud.nalet.chino.mobile.drawnComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 19.C15: an addon's list row and action button at twice the font size, as
 * a person who set the largest text sees them: nothing of a label cut, and
 * the time of a row beside its status.
 */
// Real text measuring: the platform's fonts, not stand-in widths.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2400dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AddonTemplatesScaleTest {
    @get:Rule
    val compose = drawnComposeRule()

    @Composable
    private fun Twice(content: @Composable () -> Unit) {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale = 2f), content = content)
    }

    private fun SemanticsNodeInteraction.layout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }

    private val ask = ContentAction(key = "ask", label = "Ask an admin to approve it", with = emptyMap(), danger = false, confirm = "")

    @Test
    fun anActionsLabelWrapsAndItsSpinnerStandsBeforeIt() {
        compose.setContent {
            Twice {
                Box(Modifier.width(240.dp)) { AddonActionButton(ask, ButtonLook.Primary, onAction = { _, _, _ -> }, busy = true) }
            }
        }
        val label = compose.onNodeWithText(ask.label, useUnmergedTree = true)
        val text = label.layout()
        assertTrue(text.lineCount > 1, "${text.lineCount} line(s)")
        assertFalse(text.hasVisualOverflow)
        // The spinner has a place of its own, before the label: not over it.
        val spinner = compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val words = label.fetchSemanticsNode().boundsInRoot
        assertTrue(spinner.right <= words.left, "spinner $spinner, label $words")
    }

    @Test
    fun aRowsTimeKeepsItsRoomBesideALongStatus() {
        val time = "2026-12-10T08:00:00Z"
        val now = 1_796_889_600_000L + 3 * 3_600_000L
        val ago = agoText(time, now, { 0L })
        assertTrue(ago.isNotEmpty())
        val item = ListItem(
            title = "Sintel",
            line = "2010",
            note = "",
            picture = "",
            status = Status("waiting for an admin's approval of the request", StatusState.Information),
            time = time,
            open = null,
            actions = emptyList(),
        )
        compose.setContent {
            Twice { ListRow(item, origin = null, onOpen = null, onAction = null, busy = null, now = now) }
        }
        val at = compose.onNodeWithText(ago, useUnmergedTree = true)
        val layout = at.layout()
        assertEquals(1, layout.lineCount)
        // The whole time on its line, and the line within what it was given.
        assertEquals(ago.length, layout.getLineEnd(0), "the time \"$ago\" cut")
        assertTrue(layout.getLineRight(0) <= layout.size.width + 0.5f, "the time \"$ago\" cut")
        val room = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val bounds = at.fetchSemanticsNode().boundsInRoot
        assertTrue(bounds.width > 0f && bounds.right <= room.right, "time $bounds in $room")
    }
}
