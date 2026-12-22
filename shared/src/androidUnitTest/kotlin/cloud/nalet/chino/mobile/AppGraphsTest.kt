package cloud.nalet.chino.mobile

import android.app.Application
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.KeptContributions
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** A test's app graph, once ended, writes nothing over the next test's. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppGraphsTest {
    private val app = RuntimeEnvironment.getApplication() as Application

    private suspend fun connect(url: String) = PlatformServerConfigStoreFactory(app).create()
        .save(ServerConfig(baseUrl = url, issuer = url.removeSuffix("api/") + "auth", clientId = "chino"))

    private fun connected() = PlatformServerConfigStoreFactory(app).create().currentBlocking()?.baseUrl

    @Test
    fun anEndedGraphLeavesTheNextOnesServerAsItIs() = runBlocking {
        val graphs = AppGraphs()
        connect("http://localhost:1/api/")
        val before = graphs.ends(
            AppContainer(
                buildConfig = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino"),
                accountStoreFactory = PlatformAccountStoreFactory(app),
                tokenStoreFactory = PlatformTokenStoreFactory(app),
                settingsStoreFactory = PlatformSettingsStoreFactory(app),
                serverConfigStoreFactory = PlatformServerConfigStoreFactory(app),
                deviceStaticContext = emptyMap(),
            ),
        )
        before.accountStore.addOrUpdate(
            Account(
                id = "anna", displayName = "Anna", email = "", accessToken = "tok-anna", refreshToken = "refresh-anna",
                expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
            ),
            setActive = true,
        )
        before.contributions.accountChanged()
        // A list of addons kept for Anna, as a read of it leaves one.
        before.serverConfigStore.saveContributions(KeptContributions(before.serverBase, "anna", "tag", "{}"))

        graphs.end()
        connect("http://localhost:2/api/")
        PlatformAccountStoreFactory(app).create().remove("anna")
        // What a graph still alive does once the account went, it does at once.
        Thread.sleep(500)

        assertEquals("http://localhost:2/api/", connected())
    }
}
