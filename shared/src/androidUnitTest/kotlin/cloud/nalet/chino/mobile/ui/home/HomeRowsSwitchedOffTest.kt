package cloud.nalet.chino.mobile.ui.home

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.api.ContinueWatchingItem
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.drawnComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * Home with rows switched off (change 4.C26): a row the person switched off
 * in settings is left out as a row with nothing in it is, the other rows
 * keep their order, and a change shows at once, without a reload.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h2400dp")
class HomeRowsSwitchedOffTest {
    @get:Rule
    val compose = drawnComposeRule()

    private val app = RuntimeEnvironment.getApplication() as Application

    private fun container() = AppContainer(
        buildConfig = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino"),
        accountStoreFactory = PlatformAccountStoreFactory(app),
        tokenStoreFactory = PlatformTokenStoreFactory(app),
        settingsStoreFactory = PlatformSettingsStoreFactory(app),
        serverConfigStoreFactory = PlatformServerConfigStoreFactory(app),
        deviceStaticContext = emptyMap(),
    )

    private val everyRow = HomeUiState.Ready(
        heroPool = listOf(Item(id = "m1", title = "Harbour Lights", kind = "movie")),
        continueWatching = listOf(ContinueWatchingItem(id = "m1", title = "Harbour Lights", positionSec = 103, durationSec = 5400, type = "movie")),
        nextUp = listOf(
            ContinueWatchingItem(id = "e2", title = "Low Tide", type = "episode", upNext = true, seriesTitle = "Quiet Water", seasonNumber = 1, episodeNumber = 2),
        ),
        recentMovies = listOf(Item(id = "r1", title = "Northern Coast", kind = "movie")),
        recentSeries = listOf(Item(id = "s1", title = "Quiet Water", kind = "series")),
        topRated = listOf(Item(id = "t1", title = "Long Shadows", kind = "movie")),
        baseUrl = "http://localhost",
        streamToken = "t",
    )

    private val names = listOf(CONTINUE_WATCHING, NEXT_UP, RECENTLY_ADDED_MOVIES, RECENTLY_ADDED_SHOWS, TOP_RATED)

    private var hidden by mutableStateOf(emptySet<String>())

    private var manageHome = 0

    private fun home(state: HomeUiState.Ready = everyRow) {
        val c = container()
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c) {
                ReadyContent(
                    state,
                    onItemSelected = {},
                    hiddenRows = hidden,
                    onManageHome = { manageHome++ },
                    onPlayCard = { _, _ -> },
                    onPlayHero = { _, _ -> },
                    onTrailerHero = { _, _ -> },
                    onRemoveFromContinueWatching = {},
                    onToggleWatched = {},
                )
            }
        }
    }

    private fun shown(): List<String> =
        names.filter { compose.onAllNodes(hasText(it), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun change4_C26_everyRowShowsWhileNoneIsSwitchedOff() {
        home()
        assertEquals(names, shown())
    }

    @Test
    fun change4_C26_aRowSwitchedOffIsLeftOutAndTheOthersKeepTheirOrder() {
        hidden = setOf("next-up", "top-rated")
        home()
        assertEquals(listOf(CONTINUE_WATCHING, RECENTLY_ADDED_MOVIES, RECENTLY_ADDED_SHOWS), shown())
        // The rows are still where they were, one under the other.
        val tops = listOf(CONTINUE_WATCHING, RECENTLY_ADDED_MOVIES, RECENTLY_ADDED_SHOWS).map {
            compose.onNodeWithText(it, useUnmergedTree = true).performScrollTo().fetchSemanticsNode().positionInRoot.y
        }
        assertEquals(tops.sorted(), tops)
    }

    @Test
    fun change4_C26_aChangeOfTheChoiceShowsAtOnceWithoutAReload() {
        home()
        assertEquals(names, shown())
        hidden = setOf("recently-added-movies")
        compose.waitForIdle()
        assertEquals(names - RECENTLY_ADDED_MOVIES, shown())
        hidden = emptySet()
        compose.waitForIdle()
        assertEquals(names, shown())
    }

    @Test
    fun change4_C26_withEveryRowSwitchedOffHomeShowsNoRow() {
        hidden = HomeRow.entries.map { it.id }.toSet()
        home()
        assertEquals(emptyList(), shown())
    }

    @Test
    fun change4_C26_withNoHeroAndEveryRowSwitchedOffHomeSaysSoWithManageHome() {
        hidden = HomeRow.entries.map { it.id }.toSet()
        home(everyRow.copy(heroPool = emptyList()))
        compose.onNodeWithText("nothing on home").assertIsDisplayed()
        compose.onNodeWithText("Every row is switched off in settings.").assertIsDisplayed()
        compose.onNode(hasText("manage home") and hasClickAction()).performClick()
        compose.runOnIdle { assertEquals(1, manageHome) }
        assertEquals(emptyList(), shown())
        // Switched on again, the rows come back at once.
        hidden = emptySet()
        compose.waitForIdle()
        assertEquals(names, shown())
        assertEquals(0, compose.onAllNodes(hasText("nothing on home")).fetchSemanticsNodes().size)
    }

    @Test
    fun change4_C26_withTheHeroOrARowStillShowingThereIsNoEmptyState() {
        hidden = HomeRow.entries.map { it.id }.toSet() - "top-rated"
        home(everyRow.copy(heroPool = emptyList()))
        assertEquals(listOf(TOP_RATED), shown())
        assertEquals(0, compose.onAllNodes(hasText("nothing on home")).fetchSemanticsNodes().size)
        // With the hero (not a row) it stays, whatever is switched off.
        hidden = HomeRow.entries.map { it.id }.toSet()
        compose.waitForIdle()
        // (everyRow has a hero in its other tests; here it has none, so the state shows.)
        compose.onNodeWithText("nothing on home").assertIsDisplayed()
    }

    @Test
    fun change4_C26_aLibraryWithNoTitlesKeepsItsOwnStateNotThisOne() {
        hidden = HomeRow.entries.map { it.id }.toSet()
        home(everyRow.copy(heroPool = emptyList(), continueWatching = emptyList(), nextUp = emptyList(), recentMovies = emptyList(), recentSeries = emptyList(), topRated = emptyList()))
        assertEquals(0, compose.onAllNodes(hasText("nothing on home")).fetchSemanticsNodes().size)
    }
}
