package cloud.nalet.chino.mobile.data.auth

import android.app.Application
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.api.LockAnswer
import cloud.nalet.chino.mobile.ui.auth.WhosWatchingServer
import cloud.nalet.chino.mobile.ui.profile.changeLockOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * A renewal of a sign-in runs to its end whoever stops waiting for it: the
 * sign-in service gives a new refresh token with each, so one that is cut
 * off on the way back takes the sign-in with it. The time is the test's
 * own, moved by hand; the server holds the renewal's answer until the test
 * lets it go. The accounts are invented: Alex is open, Mia's token has run
 * out.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RenewalOutlivesItsWaitTest {
    private val app = RuntimeEnvironment.getApplication() as Application
    private val server = WhosWatchingServer()
    private val time = TestCoroutineScheduler()
    private val scope = CoroutineScope(StandardTestDispatcher(time))
    private val answer = CountDownLatch(1)
    private val renewals = AtomicInteger()

    @After
    fun tearDown() {
        answer.countDown()
        scope.cancel()
        server.shutdown()
    }

    private fun phone(): AppContainer {
        server.renewal = {
            renewals.incrementAndGet()
            answer.await(30, TimeUnit.SECONDS)
            WhosWatchingServer.json("""{"access_token":"tok-mia2","refresh_token":"refresh-mia2","expires_in":300}""")
        }
        val c = server.phone(app, "alex", "mia")
        runBlocking {
            c.accountStore.addOrUpdate(
                WhosWatchingServer.account("mia", lastUsedAt = 1).copy(refreshToken = "refresh-mia", expiresAtEpochMillis = 0),
            )
        }
        return c
    }

    private fun until(done: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000L
        while (!done()) {
            time.runCurrent()
            check(System.nanoTime() < end) { "still waiting at ${time.currentTime} ms" }
            Thread.sleep(2)
        }
    }

    private fun pass(ms: Long) {
        time.advanceTimeBy(ms)
        time.runCurrent()
    }

    private fun settle() = repeat(20) {
        time.runCurrent()
        Thread.sleep(5)
    }

    private fun AppContainer.mia() = accountStore.snapshotBlocking().accounts.firstOrNull { it.id == "mia" }

    /** The question about Mia's code, given up on with her renewal out. */
    private fun givenUp(c: AppContainer) {
        val asked = scope.async { c.learnLockAndCap("mia") }
        until { renewals.get() == 1 }
        pass(LOCK_ANSWER_MS)
        until { asked.isCompleted }
        assertEquals(Learned.NoAnswer, asked.getCompleted())
    }

    @Test
    fun issue57_aLockQuestionThatGivesUpKeepsTheRenewedSignIn() {
        val c = phone()
        givenUp(c)

        answer.countDown()
        until { c.mia()?.refreshToken == "refresh-mia2" }
        assertEquals("tok-mia2", c.mia()?.accessToken)
    }

    @Test
    fun issue57_aCodeChangeThatGivesUpKeepsTheRenewedSignIn() {
        val c = phone()
        val asked = scope.async { changeLockOf(c, "mia", "4826", null) }
        until { renewals.get() == 1 }
        pass(LOCK_ANSWER_MS)
        until { asked.isCompleted }
        assertEquals(LockAnswer.NoAnswer, asked.getCompleted())

        answer.countDown()
        until { c.mia()?.refreshToken == "refresh-mia2" }
        settle()
        assertEquals(0, server.lockRequests.size, "the code is not sent late")
    }

    @Test
    fun issue57_theNextCallerWaitsForTheRenewalOnItsWay() {
        val c = phone()
        givenUp(c)

        val next = scope.async { c.tokenManager.validAccessTokenOf("mia") }
        settle()
        assertEquals(1, renewals.get(), "one renewal at a time")
        answer.countDown()
        until { next.isCompleted }
        assertEquals("tok-mia2", next.getCompleted())
        assertEquals(1, renewals.get())
    }

    @Test
    fun issue57_anAccountSignedOutWhileItsRenewalIsOutStaysOut() {
        val c = phone()
        val asked = scope.async { c.tokenManager.validAccessTokenOf("mia") }
        until { renewals.get() == 1 }
        runBlocking { c.accountStore.remove("mia") }

        answer.countDown()
        until { asked.isCompleted }
        assertNull(asked.getCompleted(), "no token for an account that is gone")
        assertNull(c.mia())
    }

    @Test
    fun issue57_aSignInMadeWhileARenewalIsOutIsNotWrittenOver() {
        val c = phone()
        val asked = scope.async { c.tokenManager.validAccessTokenOf("mia") }
        until { renewals.get() == 1 }
        runBlocking {
            c.accountStore.remove("mia")
            c.accountStore.addOrUpdate(
                WhosWatchingServer.account("mia").copy(accessToken = "tok-mia-anew", refreshToken = "refresh-anew"),
            )
        }

        answer.countDown()
        until { asked.isCompleted }
        assertEquals("tok-mia-anew", asked.getCompleted())
        assertEquals("refresh-anew", c.mia()?.refreshToken)
    }
}
