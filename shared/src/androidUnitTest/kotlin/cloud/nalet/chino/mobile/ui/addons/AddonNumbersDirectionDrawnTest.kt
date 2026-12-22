package cloud.nalet.chino.mobile.ui.addons

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.LayoutDirection
import cloud.nalet.chino.mobile.data.addons.NumberForm
import cloud.nalet.chino.mobile.data.addons.progressOf
import cloud.nalet.chino.mobile.data.addons.valueLine
import cloud.nalet.chino.mobile.drawnComposeRule
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals

/**
 * Issue 81: a value line is the app's English words with numbers in the
 * person's language. An Arabic percent ends in a mark that reads from right
 * to left; the line still reads from left to right, or its parts would stand
 * the other way round.
 */
// Real text measuring: the platform decides the direction.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2400dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AddonNumbersDirectionDrawnTest {
    @get:Rule
    val compose = drawnComposeRule()

    @Test
    fun issue81_aValueLineWithArabicNumbersReadsFromLeftToRight() {
        val arabic = NumberForm("ar-EG")
        val progress = progressOf(Json.parseToJsonElement("""{"share": 62, "done": 1400000000, "total": 2200000000}"""))!!
        compose.setContent {
            // As the app is drawn on an Arabic phone: mirrored.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                AddonProgress(progress, { "" }, numbers = arabic)
            }
        }
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(valueLine(progress, arabic), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        assertEquals(ResolvedTextDirection.Ltr, results.single().getParagraphDirection(0))
    }
}
