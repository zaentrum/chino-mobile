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
 * The episode code and the episode's title under a card's title, on the card
 * of a row of a phone 360 dp wide, 128 dp, for a file of two episodes: the
 * code whole on one line, the title beside it where there is room for it,
 * else under it (issue 85). Measured with the platform's own text layout.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CardEpisodeCodeDrawnTest {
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
                        Item(id = "e1", title = "Lantern Field", kind = "episode"),
                        posterUrl = "",
                        episodeBadge = EpisodeBadge(season = 3, episode = 18, episodeTitle = "The Ferry", episodeEnd = 19),
                        cardWidth = 128.dp,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun node(text: String): SemanticsNode =
        compose.onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode()

    private fun layout(node: SemanticsNode): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        return layouts.single()
    }

    /** One line, none of it cut, inside the card's words. */
    private fun wholeCode() {
        val node = node(CODE)
        val l = layout(node)
        assertEquals(1, l.lineCount, "the code on one line")
        assertTrue(!l.isLineEllipsized(0), "the code not cut: ${l.size}")
        val density = app.resources.displayMetrics.density
        val bounds = node.boundsInRoot
        assertTrue(bounds.right <= (128 - 12) * density + 0.5f, "the code inside the card: $bounds")
        // Drawn smaller where the card is narrower than it, never clipped:
        // the drawn box keeps the shape of the letters' box.
        assertEquals(l.size.width.toFloat() / l.size.height, bounds.width / bounds.height, 0.1f, "all of the code drawn: $bounds ${l.size}")
    }

    private fun dotDrawn() =
        compose.onAllNodes(hasText("·"), useUnmergedTree = true).fetchSemanticsNodes().any { it.layoutInfo.isPlaced }

    @Test
    fun atTheNormalTextSizeTheTitleStandsBesideTheCode() {
        card()
        wholeCode()
        assertTrue(dotDrawn(), "the dot between them")
        val code = node(CODE).boundsInRoot
        val title = node("The Ferry").boundsInRoot
        assertTrue(title.width > 0f && title.left > code.right, "the title after the code: $code $title")
        assertEquals(code.top, title.top, "on one line")
    }

    @Test
    @Config(fontScale = 2f)
    fun atTheLargestTextSizeTheTitleGoesUnderTheWholeCode() {
        card()
        wholeCode()
        val code = node(CODE).boundsInRoot
        val title = node("The Ferry")
        assertTrue(title.boundsInRoot.top >= code.bottom, "the title under the code: $code ${title.boundsInRoot}")
        assertEquals(code.left, title.boundsInRoot.left, "at the same edge")
        assertTrue(title.boundsInRoot.width > code.width / 2, "the title has width: ${title.boundsInRoot}")
        assertEquals(1, layout(title).lineCount, "the title on one line")
        assertTrue(!dotDrawn(), "no dot with nothing beside it")
    }

    private companion object {
        const val CODE = "S03E18–19"
    }
}
