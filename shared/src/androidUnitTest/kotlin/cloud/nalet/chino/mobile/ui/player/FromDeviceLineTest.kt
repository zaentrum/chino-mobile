package cloud.nalet.chino.mobile.ui.player

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cloud.nalet.chino.mobile.data.devices.AskedBy
import cloud.nalet.chino.mobile.drawnActivityRule
import cloud.nalet.chino.mobile.ui.theme.ChinoTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The line that says who just asked: its words, and where it stands. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FromDeviceLineTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    private fun bar(width: Dp, from: AskedBy?) {
        compose.setContent {
            ChinoTheme {
                Row(modifier = Modifier.width(width)) {
                    TitleAndFrom(width, from) { place -> Text("Harbour Lights", modifier = place) }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun bounds(text: String) = compose.onNode(hasText(text), useUnmergedTree = true).getUnclippedBoundsInRoot()

    @Test
    fun aNarrowBarHasItUnderTheTitle() {
        bar(480.dp, AskedBy("Alex's phone", "phone"))
        val title = bounds("Harbour Lights")
        val line = bounds("from Alex's phone")
        assertTrue(line.top >= title.bottom, "$title $line")
    }

    @Test
    fun aWideBarHasItAtTheTitlesRight() {
        bar(481.dp, AskedBy("Alex's phone", "phone"))
        val title = bounds("Harbour Lights")
        val line = bounds("from Alex's phone")
        assertTrue(line.left >= title.right, "$title $line")
        assertTrue(line.top < title.bottom, "$title $line")
    }

    private val longName = "The tablet in the kitchen drawer"

    private fun linesOf(text: String): Int {
        val laid = mutableListOf<TextLayoutResult>()
        compose.onNode(hasText(text), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(laid) }
        return laid.single().lineCount
    }

    @Test
    fun underTheTitleALongNameTakesTwoLines() {
        assertEquals(32, longName.length)
        bar(200.dp, AskedBy(longName, "tablet"))
        assertEquals(2, linesOf("from $longName"))
    }

    @Test
    fun besideTheTitleItStaysOneLine() {
        bar(481.dp, AskedBy(longName, "tablet"))
        assertEquals(1, linesOf("from $longName"))
    }

    @Test
    fun aScreenReaderIsToldOfIt() {
        bar(360.dp, AskedBy("Alex's phone"))
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)).assertExists()
    }

    @Test
    fun aSenderWithoutANameIsAnotherDevice() {
        bar(360.dp, AskedBy(""))
        compose.onNode(hasText("from another device"), useUnmergedTree = true).assertExists()
    }

    @Test
    fun aLongNameIsCutAfterThirtyTwoCharacters() {
        assertEquals("from " + "n".repeat(32), FromDeviceWords.from("n".repeat(32)))
        assertEquals("from " + "n".repeat(32) + "…", FromDeviceWords.from("n".repeat(33)))
        // A character of two halves counts once and is never cut in half.
        val phones = "\uD83D\uDCF1"
        assertEquals("from " + phones.repeat(32) + "…", FromDeviceWords.from(phones.repeat(40)))
        assertEquals("from " + phones.repeat(32), FromDeviceWords.from(phones.repeat(32)))
    }
}
