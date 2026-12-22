package cloud.nalet.chino.mobile.ui.downloads

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.AppGraphs
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.data.downloads.AvailabilityCheck
import cloud.nalet.chino.mobile.data.downloads.DeletedNotice
import cloud.nalet.chino.mobile.data.downloads.DownloadEntry
import cloud.nalet.chino.mobile.data.downloads.DownloadPlan
import cloud.nalet.chino.mobile.data.downloads.DownloadPreferences
import cloud.nalet.chino.mobile.data.downloads.DownloadStatus
import cloud.nalet.chino.mobile.data.downloads.DownloadedTitle
import cloud.nalet.chino.mobile.data.downloads.Downloads
import cloud.nalet.chino.mobile.data.downloads.DownloadsPlatform
import cloud.nalet.chino.mobile.data.downloads.DownloadsSummary
import cloud.nalet.chino.mobile.data.downloads.MemoryProgressBookStore
import cloud.nalet.chino.mobile.data.downloads.Owner
import cloud.nalet.chino.mobile.data.downloads.OwnerClaim
import cloud.nalet.chino.mobile.data.downloads.StorageUse
import cloud.nalet.chino.mobile.data.downloads.UNREACHABLE_BANNER
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.drawnComposeRule
import cloud.nalet.chino.mobile.ui.theme.ChinoTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * The downloads' list while it changes under its own measure: the banner
 * coming and going, a title ending and its row leaving, several changes
 * before one frame - each made from another thread, as a request's answer
 * or the download manager's word is.
 *
 * A lazy list reads what it holds twice in one measure. What it reads must
 * be written on the thread that draws, as on a phone: written from another
 * one between the two reads, a list that just grew is asked for an item
 * the first read never had (IndexOutOfBoundsException). [drawnComposeRule]
 * keeps the screen's coroutines on the test's thread; under the compose
 * rules' own dispatcher these tests fail with that error.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DownloadsListDrawnTest {
    @get:Rule
    val compose = drawnComposeRule()

    @get:Rule
    val graphs = AppGraphs()

    private val app = RuntimeEnvironment.getApplication() as Application

    private val downloads = FakeDownloads()

    private val one = entry("one", "First invented film")
    private val two = entry("two", "Second invented film")

    private fun screen(): AppContainer {
        val container = graphs.ends(
            AppContainer(
                buildConfig = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino"),
                accountStoreFactory = PlatformAccountStoreFactory(app),
                tokenStoreFactory = PlatformTokenStoreFactory(app),
                settingsStoreFactory = PlatformSettingsStoreFactory(app),
                serverConfigStoreFactory = PlatformServerConfigStoreFactory(app),
                deviceStaticContext = emptyMap(),
                downloadsPlatform = FakePlatform(downloads),
            ),
        )
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides container) {
                // As on a phone held upright: the name is in the bar.
                ChinoTheme { DownloadsSection(onPlay = {}, titled = false) }
            }
        }
        compose.waitForIdle()
        return container
    }

    private val banner = hasContentDescription("information: $UNREACHABLE_BANNER")

    private fun row(entry: DownloadEntry) = hasText(entry.title.item.title)

    /** Runs [change] over and over on another thread while the screen draws
     *  frame after frame. */
    private fun whileAnotherThreadChanges(change: (turn: Int) -> Unit) {
        val stop = AtomicBoolean(false)
        compose.mainClock.autoAdvance = false
        val other = thread {
            var turn = 0
            while (!stop.get()) change(turn++)
        }
        try {
            repeat(FRAMES) {
                compose.mainClock.advanceTimeByFrame()
                shadowOf(Looper.getMainLooper()).idle()
            }
        } finally {
            stop.set(true)
            other.join()
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
    }

    @Test
    fun theBannerComesAndGoesWhileTheRowsShow() {
        downloads.entries.value = listOf(one, two)
        val container = screen()

        whileAnotherThreadChanges { turn -> container.serverReach.report(turn % 2 == 1) }

        container.serverReach.report(false)
        compose.waitForIdle()
        compose.onAllNodes(banner).assertCountEquals(1)
        compose.onAllNodes(row(one)).assertCountEquals(1)
        compose.onAllNodes(row(two)).assertCountEquals(1)
        container.serverReach.report(true)
        compose.waitForIdle()
        compose.onAllNodes(banner).assertCountEquals(0)
        compose.onAllNodes(row(two)).assertCountEquals(1)
    }

    @Test
    fun aRowLeavesAndComesWhileTheBannerChanges() {
        downloads.entries.value = listOf(one, two)
        val container = screen()

        // Several changes before one frame: the banner, a title on its way
        // that ends, its row leaving, all rows leaving.
        whileAnotherThreadChanges { turn ->
            container.serverReach.report(turn % 2 == 1)
            downloads.entries.value = when (turn % 5) {
                0 -> listOf(one, two)
                1 -> listOf(one, two.copy(status = DownloadStatus.Downloading(50)))
                2 -> listOf(one)
                3 -> emptyList()
                else -> listOf(two)
            }
            downloads.notice.value = if (turn % 7 < 3) DeletedNotice(listOf("Gone invented film")) else null
        }

        downloads.entries.value = listOf(one)
        container.serverReach.report(false)
        compose.waitForIdle()
        compose.onAllNodes(banner).assertCountEquals(1)
        compose.onAllNodes(row(one)).assertCountEquals(1)
        compose.onAllNodes(row(two)).assertCountEquals(0)
    }

    private fun entry(id: String, name: String) = DownloadEntry(
        title = DownloadedTitle(
            itemId = id,
            item = Item(id = id, title = name, kind = "movie"),
            quality = "Medium (720p)",
            server = "https://media.example.org/api/",
        ),
        status = DownloadStatus.Downloaded(1_000_000),
        onPhoneBytes = 1_000_000,
        claim = OwnerClaim(subject = "anna", addedAtMs = 0, checkedAtMs = 0),
    )

    private class FakePlatform(private val downloads: Downloads) : DownloadsPlatform {
        override fun downloadCaps() = ""
        override fun networkUp(): Boolean? = null
        override val progressBookStore = MemoryProgressBookStore()
        override fun downloads(container: AppContainer) = downloads
        override fun scheduleProgressFlush() = Unit
    }

    /** Downloads that hold what the test says they do. */
    private class FakeDownloads : Downloads {
        override val entries = MutableStateFlow<List<DownloadEntry>>(emptyList())
        override val preferences = MutableStateFlow(DownloadPreferences())
        override val notice = MutableStateFlow<DeletedNotice?>(null)
        override suspend fun setQuality(sizeClass: Int) = Unit
        override suspend fun setWifiOnly(wifiOnly: Boolean) = Unit
        override suspend fun start(plan: DownloadPlan) = Unit
        override fun cancel(itemId: String) = Unit
        override fun delete(itemId: String) = Unit
        override fun deleteAll() = Unit
        override fun retry(itemId: String) = Unit
        override suspend fun storage() = StorageUse(usedBytes = 1_000_000, freeBytes = 5_000_000_000)
        override fun isOnPhone(owner: Owner, itemId: String) = false
        override fun summaryOf(owner: Owner) = DownloadsSummary(0, 0)
        override fun summaryOfServer(server: String) = DownloadsSummary(0, 0)
        override suspend fun dropOwner(owner: Owner) = Unit
        override suspend fun dropServer(server: String) = Unit
        override fun noticeSeen(titles: List<String>) = Unit
        override suspend fun checkAvailability(itemIds: List<String>?) = AvailabilityCheck.NotAnswered
        override fun fileUrl(itemId: String, file: String?): String? = null
    }

    private companion object {
        const val FRAMES = 1500
    }
}
