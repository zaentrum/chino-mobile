package cloud.nalet.chino.mobile.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import cloud.nalet.chino.mobile.drawnComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * Settings' language setting is one control whatever the server says: the
 * design system's select, a field with its label that opens its list of one
 * choice over the page (16.3.2), for four languages as for every language.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class LanguageSettingTest {
    @get:Rule
    val compose = drawnComposeRule()

    private val dropdown = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.DropdownList)
    private val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

    private fun setting(choices: List<LanguageChoice>, value: String, picked: MutableList<String>) {
        compose.setContent {
            Box(modifier = Modifier.width(360.dp)) {
                LanguageSetting(name = "subtitle language", value = value, choices = choices, onSelect = { picked += it })
            }
        }
    }

    private fun change16_C2_opensOverThePage(choices: List<LanguageChoice>, value: String, firstName: String) {
        val picked = mutableListOf<String>()
        setting(choices, value, picked)
        compose.onNodeWithContentDescription("subtitle language").assert(dropdown).performClick()
        // A window of its own, over the page.
        compose.onNode(hasText(firstName) and radio).assert(hasAnyAncestor(isPopup()))
        compose.onNode(hasText("German") and radio).performClick()
        compose.runOnIdle { assertEquals(listOf("de"), picked) }
        // Picked: the list closes, the field stays.
        compose.onNode(hasText("German") and radio).assertDoesNotExist()
    }

    @Test
    fun theServersFourLanguagesAreTheSameControlAsEveryLanguage() {
        change16_C2_opensOverThePage(subtitleSettingChoices(listOf("en", "de", "zh-Hans"), "off"), "off", "off")
    }

    @Test
    fun everyLanguageIsOneListTooTheOwnFirst() {
        change16_C2_opensOverThePage(subtitleSettingChoices(emptyList(), "off", device = "de-CH"), "off", "off")
    }

    @Test
    fun subtitlesSetOffTheFieldSaysOffAsThePlayersMenuDoes() {
        setting(subtitleSettingChoices(listOf("en", "de"), "off"), "off", mutableListOf())
        compose.onNodeWithContentDescription("subtitle language")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "off"))
        // Drawn as it is said: "off", lowercase, never "Off".
        compose.onNode(hasText("off") and dropdown).assertExists()
        // The same word on a server that names no languages.
        assertEquals("off", subtitleSettingChoices(emptyList(), "off").first().name)
    }

    @Test
    fun theFieldSaysWhatIsSetAndTheMenuPicksIt() {
        setting(subtitleSettingChoices(listOf("en", "de"), "deu"), "deu", mutableListOf())
        compose.onNodeWithContentDescription("subtitle language")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "German"))
            .performClick()
        compose.onNode(hasText("German") and radio).assertIsSelected()
        compose.onNode(hasText("English") and radio).assertIsNotSelected()
    }
}
