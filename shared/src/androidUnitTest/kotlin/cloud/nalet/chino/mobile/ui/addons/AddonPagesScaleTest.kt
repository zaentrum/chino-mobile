package cloud.nalet.chino.mobile.ui.addons

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import cloud.nalet.chino.mobile.data.addons.BarName
import cloud.nalet.chino.mobile.data.addons.Contribution
import cloud.nalet.chino.mobile.data.addons.Slot
import cloud.nalet.chino.mobile.data.addons.Template
import cloud.nalet.chino.mobile.ui.shell.AddonPageItem
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 19.C15: an addon's page's bar and its item in the avatar's menu, at twice
 * the font size, as a person who set the largest text sees them: the page's
 * title whole, the addon's name cut first, and an item's words wrapped, not
 * cut.
 */
// Real text measuring: the platform's fonts, not stand-in widths.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2400dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AddonPagesScaleTest {
    @get:Rule
    val compose = createComposeRule()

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

    /** All of [text] on its lines, none of it cut. */
    private fun whole(text: String) {
        val layout = compose.onNodeWithText(text, useUnmergedTree = true).layout()
        assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1), "\"$text\" cut")
        assertTrue(!layout.isLineEllipsized(layout.lineCount - 1), "\"$text\" cut")
    }

    private fun withinTheScreen(text: String) {
        val room = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val at = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(at.width > 0f && at.left >= room.left && at.right <= room.right, "\"$text\" at $at in $room")
    }

    @Test
    fun aPagesTitleWrapsWholeAndTheAddonsNameIsCutFirst() {
        val name = BarName(addon = "Sample addon of the people who run it", title = "titles you kept")
        compose.setContent { Twice { PageBar(name, detail = false, onBack = {}) } }

        val title = compose.onNodeWithText(name.title, useUnmergedTree = true).layout()
        assertTrue(title.lineCount in 1..2, "${title.lineCount} lines")
        whole(name.title)
        val addon = compose.onNodeWithText(name.addon, useUnmergedTree = true).layout()
        assertTrue(addon.isLineEllipsized(0), "the addon's name, not the title, gives way")
        withinTheScreen(name.title)
        withinTheScreen(name.addon)
    }

    @Test
    fun anItemInTheAvatarsMenuWrapsItsWords() {
        val c = Contribution(
            addon = "sample",
            addonTitle = "Sample addon",
            key = "kept",
            slot = Slot.Page,
            template = Template.List,
            title = "titles you kept for later",
            icon = "bookmark",
        )
        compose.setContent { Twice { AddonPageItem(c, onClick = {}) } }

        whole(c.title)
        whole(c.addonTitle)
        withinTheScreen(c.title)
        withinTheScreen(c.addonTitle)
        val title = compose.onNodeWithText(c.title, useUnmergedTree = true).layout()
        assertTrue(title.lineCount > 1, "the title wraps at twice the size")
    }
}
