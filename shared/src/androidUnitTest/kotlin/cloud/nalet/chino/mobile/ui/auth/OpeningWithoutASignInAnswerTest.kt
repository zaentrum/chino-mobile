package cloud.nalet.chino.mobile.ui.auth

import android.app.Application
import cloud.nalet.chino.mobile.data.AppContainer
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * Who's watching where the sign-in service answers the renewal of the account
 * chosen with a 401 (issue 92): one that says nothing of the grant is no
 * answer - the account isn't asked to sign in again and keeps its tokens -,
 * `invalid_grant` alone is a refused sign-in. The accounts are invented: Alex
 * is open, Mia beside with a token that ran out.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OpeningWithoutASignInAnswerTest {
    private val app = RuntimeEnvironment.getApplication() as Application
    private val server = WhosWatchingServer()

    @After
    fun tearDown() = server.shutdown()

    private fun phone(expiresAt: Long = 0): AppContainer {
        val c = server.phone(app, "alex", "mia")
        runBlocking {
            c.accountStore.addOrUpdate(
                WhosWatchingServer.account("mia", lastUsedAt = 1).copy(refreshToken = "refresh-mia", expiresAtEpochMillis = expiresAt),
            )
            c.accountStore.setActive("alex")
        }
        return c
    }

    private val saysNothingOfTheGrant = listOf(
        { WhosWatchingServer.json("""{"error":"invalid_client"}""", status = 401) },
        { MockResponse().setResponseCode(401) },
    )
    private val refusesTheGrant = { WhosWatchingServer.json("""{"error":"invalid_grant"}""", status = 401) }

    private fun assertMiaAsBefore(c: AppContainer) {
        val mia = c.accountStore.snapshotBlocking().accounts.first { it.id == "mia" }
        assertEquals("tok-mia" to "refresh-mia", mia.accessToken to mia.refreshToken)
    }

    @Test
    fun issue92_anAccountWithoutACodeOpensAsWithoutTheServer() = runBlocking {
        for (answer in saysNothingOfTheGrant) {
            val c = phone()
            c.accountStore.keepLockAndCap("mia", lockSet = false, capped = false)
            server.renewal = answer
            assertEquals(Opening.Opened, openAccount(c, "mia", OpenedBy.Pick))
            assertMiaAsBefore(c)
        }
    }

    @Test
    fun issue92_anAccountWithACodeNeedsTheServer() = runBlocking {
        val c = phone()
        c.accountStore.keepLockAndCap("mia", lockSet = true, capped = false)
        server.renewal = saysNothingOfTheGrant.first()
        assertEquals(Opening.CodeAsked(reachable = false), openAccount(c, "mia", OpenedBy.Pick))
        assertEquals("alex", c.accountStore.snapshotBlocking().activeAccount?.id)
        assertMiaAsBefore(c)
    }

    @Test
    fun issue92_aCodeTypedHasNoAnswerWhereTheRenewalHasNone() = runBlocking {
        for (answer in saysNothingOfTheGrant) {
            val c = phone(expiresAt = Long.MAX_VALUE)
            server.check = { _, _ -> MockResponse().setResponseCode(401) }
            server.renewal = answer
            assertEquals(Unlock.NoAnswer, unlockAccount(c, "mia", "4826"))
            assertMiaAsBefore(c)
        }
    }

    @Test
    fun issue92_invalidGrantIsARefusedSignIn() = runBlocking {
        server.renewal = refusesTheGrant
        assertEquals(Opening.SignInRefused, openAccount(phone(), "mia", OpenedBy.Pick))
        server.check = { _, _ -> MockResponse().setResponseCode(401) }
        assertEquals(Unlock.SignInRefused, unlockAccount(phone(expiresAt = Long.MAX_VALUE), "mia", "4826"))
    }
}
