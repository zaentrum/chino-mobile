package cloud.nalet.chino.mobile.ui.auth

import android.app.Application
import cloud.nalet.chino.mobile.data.AppContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import okhttp3.mockwebserver.MockResponse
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
import kotlin.test.assertFalse

/**
 * One limit for a whole unlock ([unlockAccount]; the specification, chino,
 * section 3.5.5: no answer): the token, the checks, a renewal and the wait
 * for a busy server count against the same 15 seconds. The time is the
 * test's own, moved by hand; the server, a MockWebServer, holds each answer
 * until the test lets it go. The accounts are invented: Alex is open, Mia
 * has a code.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UnlockLimitTest {
    private val app = RuntimeEnvironment.getApplication() as Application
    private val server = WhosWatchingServer()
    private val time = TestCoroutineScheduler()
    private val scope = CoroutineScope(StandardTestDispatcher(time))

    /** Every answer the server holds: let go as the test ends. */
    private val held = mutableListOf<CountDownLatch>()

    @After
    fun tearDown() {
        held.forEach { it.countDown() }
        scope.cancel()
        server.shutdown()
    }

    /** [answer], sent once the returned latch is opened. */
    private fun holding(answer: () -> MockResponse): Pair<CountDownLatch, () -> MockResponse> {
        val go = CountDownLatch(1).also { held += it }
        return go to {
            go.await(30, TimeUnit.SECONDS)
            answer()
        }
    }

    /** The phone with Alex open and Mia beside, whose sign-in can be renewed. */
    private fun phone(): AppContainer {
        val c = server.phone(app, "alex", "mia")
        runBlocking { c.accountStore.addOrUpdate(WhosWatchingServer.account("mia", lastUsedAt = 1).copy(refreshToken = "refresh-mia")) }
        return c
    }

    private fun unlocking(c: AppContainer): Deferred<Unlock> = scope.async { unlockAccount(c, "mia", "4826") }

    /** Runs what is due, the time standing still, until [done]; real time
     *  passes only for the requests on their way - less than the client's
     *  own limits for a silent server. */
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

    /** Time for what a late answer would set off. */
    private fun settle() = repeat(20) {
        time.runCurrent()
        Thread.sleep(5)
    }

    private fun AppContainer.open() = accountStore.snapshotBlocking().activeAccount?.id

    private fun AppContainer.tokenOfMia() = accountStore.snapshotBlocking().accounts.first { it.id == "mia" }.accessToken

    private val refused = { MockResponse().setResponseCode(401) }
    private val right = { MockResponse().setResponseCode(204) }
    private val busy = { MockResponse().setResponseCode(503).setHeader("Retry-After", "1").setBody("account lock busy\n") }
    private val renewed = { WhosWatchingServer.json("""{"access_token":"tok-mia2","refresh_token":"refresh-mia2","expires_in":300}""") }

    @Test
    fun issue57_theCheckAndTheRenewalShareOneLimit() {
        val c = phone()
        val (first, answerFirst) = holding(refused)
        val (_, answerRenewal) = holding(renewed)
        val renewals = AtomicInteger()
        server.check = { _, _ -> answerFirst() }
        server.renewal = { renewals.incrementAndGet(); answerRenewal() }
        val asked = unlocking(c)
        until { server.lockRequests.size == 1 }
        pass(9_000)
        first.countDown()
        until { renewals.get() == 1 }

        pass(5_999)
        settle()
        assertFalse(asked.isCompleted, "given up before 15 s")
        pass(1)
        until { asked.isCompleted }
        assertEquals(Unlock.NoAnswer, asked.getCompleted())
    }

    @Test
    fun issue57_aRenewalThatAnswersPastTheLimitSendsNoCodeAndOpensNothing() {
        val c = phone()
        val (renewal, answerRenewal) = holding(renewed)
        val renewals = AtomicInteger()
        val checks = AtomicInteger()
        server.check = { _, _ -> if (checks.incrementAndGet() == 1) refused() else right() }
        server.renewal = { renewals.incrementAndGet(); answerRenewal() }
        val asked = unlocking(c)
        until { renewals.get() == 1 }
        pass(15_000)
        until { asked.isCompleted }
        assertEquals(Unlock.NoAnswer, asked.getCompleted())

        renewal.countDown()
        // The renewal was on its way: what it brings is kept, or the
        // account's sign-in would be lost with it.
        until { c.tokenOfMia() == "tok-mia2" }
        settle()
        assertEquals(1, server.lockRequests.size)
        assertEquals("alex", c.open())
    }

    @Test
    fun change3_C16_aTokenRenewedPastTheLimitSendsNoCode() {
        // Mia's token has run out: it is renewed before the code is sent.
        val c = phone()
        runBlocking {
            c.accountStore.addOrUpdate(
                WhosWatchingServer.account("mia", lastUsedAt = 1).copy(refreshToken = "refresh-mia", expiresAtEpochMillis = 0),
            )
        }
        val (renewal, answerRenewal) = holding(renewed)
        val renewals = AtomicInteger()
        server.renewal = { renewals.incrementAndGet(); answerRenewal() }
        val asked = unlocking(c)
        until { renewals.get() == 1 }
        pass(15_000)
        until { asked.isCompleted }
        assertEquals(Unlock.NoAnswer, asked.getCompleted())

        renewal.countDown()
        until { c.tokenOfMia() == "tok-mia2" }
        settle()
        assertEquals(0, server.lockRequests.size)
        assertEquals("alex", c.open())
    }

    @Test
    fun issue57_aBusyServerCountsAgainstTheSameLimit() {
        val c = phone()
        val (first, answerFirst) = holding(busy)
        val (second, answerSecond) = holding(right)
        val checks = AtomicInteger()
        server.check = { _, _ -> if (checks.incrementAndGet() == 1) answerFirst() else answerSecond() }
        val asked = unlocking(c)
        until { server.lockRequests.size == 1 }
        pass(9_500)
        first.countDown()
        // The wait of a second before the code is sent once more.
        settle()
        pass(1_000)
        until { server.lockRequests.size == 2 }

        pass(4_499)
        settle()
        assertFalse(asked.isCompleted, "given up before 15 s")
        pass(1)
        until { asked.isCompleted }
        assertEquals(Unlock.NoAnswer, asked.getCompleted())
        // The right code's answer, late: nothing opens.
        second.countDown()
        settle()
        assertEquals("alex", c.open())
    }

    @Test
    fun issue57_anAnswerWithinTheLimitOpensTheAccount() {
        val c = phone()
        val (check, answer) = holding(right)
        server.check = { _, _ -> answer() }
        val asked = unlocking(c)
        until { server.lockRequests.size == 1 }
        pass(14_000)
        settle()
        assertFalse(asked.isCompleted, "given up before 15 s")
        check.countDown()
        until { asked.isCompleted }
        assertEquals(Unlock.Opened, asked.getCompleted())
        assertEquals("mia", c.open())
    }
}
