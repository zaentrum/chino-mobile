package cloud.nalet.chino.mobile.ui.addons

import androidx.compose.foundation.layout.Column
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
import cloud.nalet.chino.mobile.data.addons.ADDONS
import cloud.nalet.chino.mobile.data.addons.ADDONS_SENTENCE
import cloud.nalet.chino.mobile.data.addons.AddonAdds
import cloud.nalet.chino.mobile.data.addons.Adds
import cloud.nalet.chino.mobile.data.addons.addsText
import cloud.nalet.chino.mobile.data.notices.Notice
import cloud.nalet.chino.mobile.data.notices.OPEN_PAGE
import cloud.nalet.chino.mobile.ui.notices.NoticeRow
import cloud.nalet.chino.mobile.ui.settings.AddonsRows
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 19.C15: a notice's "open page" and settings' group **addons** at twice the
 * font size, as a person who set the largest text sees them: every word
 * whole, wrapped where it has to be, and on the screen.
 */
// Real text measuring: the platform's fonts, not stand-in widths.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2400dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NoticesAndSettingsScaleTest {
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

    /** All of [text] on its lines, none of it cut, and on the screen. */
    private fun wholeOnTheScreen(text: String) {
        val layout = compose.onNodeWithText(text, useUnmergedTree = true).layout()
        assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1), "\"$text\" cut")
        assertTrue(!layout.isLineEllipsized(layout.lineCount - 1), "\"$text\" cut")
        val room = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val at = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(at.width > 0f && at.left >= room.left && at.right <= room.right, "\"$text\" at $at in $room")
    }

    private fun lines(text: String) = compose.onNodeWithText(text, useUnmergedTree = true).layout().lineCount

    @Test
    fun aNoticesWaysToOpenStayWhole() {
        val notice = Notice(
            id = "n", addon = "sample", addonTitle = "Sample addon", addonIcon = "puzzle",
            title = "Sintel is ready, and the sample addon kept it for you", body = "", link = "", itemId = "demo-sintel",
            createdAt = "2026-12-10T22:56:08Z", readAt = null,
        )
        compose.setContent {
            Twice {
                NoticeRow(
                    notice = notice, now = 0L, opensTitle = true, opensPage = true, opensLink = false,
                    onOpen = {}, onOpenPage = {}, onOpenLink = {}, onDelete = {},
                )
            }
        }
        wholeOnTheScreen("Open Title")
        wholeOnTheScreen(OPEN_PAGE)
        wholeOnTheScreen(notice.title)
        assertTrue(lines(notice.title) > 1, "the title wraps at twice the size")
    }

    @Test
    fun settingsGroupWrapsItsWords() {
        val rows = listOf(
            AddonAdds("sample", "Sample addon of the people who run this server", listOf(Adds.Search, Adds.TitlePage, Adds.Pages)),
        )
        compose.setContent { Twice { Column { AddonsRows(rows) } } }
        val adds = addsText(rows.single().adds)
        wholeOnTheScreen(ADDONS)
        wholeOnTheScreen(ADDONS_SENTENCE)
        wholeOnTheScreen(rows.single().name)
        wholeOnTheScreen(adds)
        assertTrue(lines(rows.single().name) > 1, "the name wraps at twice the size")
        assertTrue(lines(ADDONS_SENTENCE) > 1, "the sentence wraps at twice the size")
    }
}
