package cloud.nalet.chino.mobile.ui.addons

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import cloud.nalet.chino.mobile.data.addons.ContentAction
import cloud.nalet.chino.mobile.data.addons.Toast
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoOnFill
import cloud.nalet.chino.mobile.ui.theme.ChinoWarning
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 19.C15: what an addon's actions draw on a phone (figures 19.19 and 19.20)
 * at twice the font size, as a person who set the largest text sees them:
 * the warning banner's sentence, a toast and the question wrap their words,
 * none of them cut; and the question's confirming button, the danger button
 * where the addon marks the action so, else the emphasized one.
 */
// Real text measuring and drawing: the platform's fonts, not stand-in widths.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AddonActionsScaleTest {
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

    /** All of [text] on more than one line, none of it cut. */
    private fun wrapsWhole(text: String) {
        val layout = compose.onNodeWithText(text, useUnmergedTree = true).layout()
        assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1), "\"$text\" cut")
        assertTrue(!layout.isLineEllipsized(layout.lineCount - 1), "\"$text\" cut")
        assertTrue(layout.lineCount > 1, "\"$text\" wraps at twice the size")
    }

    private fun withinTheScreen(text: String) {
        val room = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val at = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(at.width > 0f && at.left >= room.left && at.right <= room.right, "\"$text\" at $at in $room")
    }

    @Test
    fun theBannersSentenceWrapsWhole() {
        val sentence = "That didn't work: Sample addon of the people who run it didn't answer."
        compose.setContent { Twice { AddonWarning(ActionFailure(sentence, 1)) } }
        wrapsWhole(sentence)
        withinTheScreen(sentence)
    }

    @Test
    fun aToastWrapsWholeAtThePagesFoot() {
        val text = "Let go of Pioneer One: it leaves the titles you kept"
        compose.setContent {
            Twice {
                Box(modifier = Modifier.fillMaxSize()) {
                    AddonToaster(listOf(Toast(1, text)), modifier = Modifier.align(Alignment.BottomCenter))
                }
            }
        }
        wrapsWhole(text)
        withinTheScreen(text)
    }

    private fun action(danger: Boolean, label: String = "let go") = ContentAction(
        key = "let-go",
        label = label,
        with = mapOf("id" to JsonPrimitive(8)),
        danger = danger,
        confirm = "Let go of Pioneer One? It leaves the titles you kept.",
    )

    @Test
    fun theQuestionWrapsItsSentenceAndKeepsBothButtons() {
        compose.setContent { Twice { AddonQuestion(action(danger = true), onCancel = {}, onConfirm = {}) } }
        wrapsWhole("Let go of Pioneer One? It leaves the titles you kept.")
        compose.onNode(hasText("cancel").and(hasClickAction())).assertIsDisplayed()
        compose.onNode(hasText("let go").and(hasClickAction())).assertIsDisplayed()
    }

    /** The colours [label] is drawn in: the question's title, and its
     *  confirming button's label. A dialog's pixels can't be read here, its
     *  text's style can. */
    private fun coloursOf(label: String): Set<Color> =
        compose.onAllNodes(hasText(label), useUnmergedTree = true).fetchSemanticsNodes().map { node ->
            val results = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            results.single().layoutInput.style.color
        }.toSet()

    @Test
    fun theConfirmingButtonIsTheEmphasizedOneWhereTheActionTakesNothingAway() {
        compose.setContent { AddonQuestion(action(danger = false, label = "keep"), onCancel = {}, onConfirm = {}) }
        // The title in the foreground's colour, the filled button's label dark.
        assertEquals(setOf(ChinoFg, ChinoOnFill), coloursOf("keep"))
    }

    @Test
    fun aDangerousActionsConfirmingButtonIsTheDangerButton() {
        compose.setContent { AddonQuestion(action(danger = true), onCancel = {}, onConfirm = {}) }
        assertEquals(setOf(ChinoFg, ChinoWarning), coloursOf("let go"))
    }
}
