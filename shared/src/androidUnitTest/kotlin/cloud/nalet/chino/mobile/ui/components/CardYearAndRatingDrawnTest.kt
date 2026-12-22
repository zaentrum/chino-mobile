package cloud.nalet.chino.mobile.ui.components

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.hasText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.drawnComposeRule
import cloud.nalet.chino.mobile.ui.theme.ChinoTheme
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The year and the rating under a card's title, on the card of a row of a
 * phone 360 dp wide, 128 dp: each whole on one line, side by side where
 * they fit, else the rating under the year (issue 67). Measured with the
 * platform's own text layout.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CardYearAndRatingDrawnTest {
    @get:Rule
    val compose = drawnComposeRule()

    private val app = RuntimeEnvironment.getApplication() as Application

    private val container = AppContainer(
        buildConfig = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino"),
        accountStoreFactory = PlatformAccountStoreFactory(app),
        tokenStoreFactory = PlatformTokenStoreFactory(app),
        settingsStoreFactory = PlatformSettingsStoreFactory(app),
        serverConfigStoreFactory = PlatformServerConfigStoreFactory(app),
        deviceStaticContext = emptyMap(),
    )

    @After
    fun tearDown() {
        container.close()
    }

    private fun card() {
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides container) {
                ChinoTheme {
                    MediaCard(
                        Item(id = "m1", title = "Lantern Field", kind = "movie", year = 2011, rating = 7.6),
                        posterUrl = "",
                        cardWidth = 128.dp,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun node(text: String): SemanticsNode =
        compose.onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode()

    /** One line, none of it cut, inside the card's words. */
    private fun whole(text: String) {
        val node = node(text)
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        val l = layouts.single()
        assertEquals(1, l.lineCount, "\"$text\" on one line")
        assertTrue(!l.isLineEllipsized(0), "\"$text\" not cut")
        val density = app.resources.displayMetrics.density
        assertTrue(node.boundsInRoot.right <= (128 - 12) * density + 0.5f, "\"$text\" inside the card: ${node.boundsInRoot}")
        assertTrue(node.boundsInRoot.width >= l.size.width - 1, "\"$text\" as wide as its letters: ${node.boundsInRoot}")
    }

    private fun bulletDrawn() =
        compose.onAllNodes(hasText("•"), useUnmergedTree = true).fetchSemanticsNodes().any { it.layoutInfo.isPlaced }

    @Test
    fun atTheNormalTextSizeTheyStandSideBySide() {
        card()
        whole("2011")
        whole("7.6")
        assertTrue(bulletDrawn(), "the bullet between them")
        val year = node("2011").boundsInRoot
        val rating = node("7.6").boundsInRoot
        assertTrue(rating.left > year.right, "the rating after the year: $year $rating")
        assertEquals(year.top, rating.top, "on one line")
    }

    @Test
    @Config(fontScale = 2f)
    fun atTheLargestTextSizeTheRatingGoesUnderTheYearWhole() {
        card()
        whole("2011")
        whole("7.6")
        val year = node("2011").boundsInRoot
        val rating = node("7.6").boundsInRoot
        assertTrue(rating.top >= year.bottom, "the rating under the year: $year $rating")
        assertEquals(year.left, rating.left, "at the same edge")
        assertTrue(!bulletDrawn(), "no bullet with nothing beside it")
    }
}
