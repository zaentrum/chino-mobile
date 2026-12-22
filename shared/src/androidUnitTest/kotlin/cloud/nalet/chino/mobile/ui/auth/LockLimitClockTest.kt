package cloud.nalet.chino.mobile.ui.auth

import android.app.Application
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.api.LockAnswer
import cloud.nalet.chino.mobile.data.auth.Learned
import cloud.nalet.chino.mobile.data.auth.learnLockAndCap
import cloud.nalet.chino.mobile.ui.profile.changeLockOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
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
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The account lock's limits are counted where the app says
 * ([AppContainer.limitsOn]): with that set to real time, an asking clock that
 * runs past a limit while the server holds its answer - as a drawn test's
 * does - gives up on nothing. One test a question: a code typed to open an
 * account, what the server says of an account's code, and a code changed.
 * The accounts are invented: Alex is open, Mia has a code.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LockLimitClockTest {
    private val app = RuntimeEnvironment.getApplication() as Application
    private val server = WhosWatchingServer()
    private val time = TestCoroutineScheduler()
    private val scope = CoroutineScope(StandardTestDispatcher(time))

    /** The answer the server holds. */
    private val go = CountDownLatch(1)

    @After
    fun tearDown() {
        go.countDown()
        scope.cancel()
        server.shutdown()
    }

    private fun held(answer: () -> MockResponse): MockResponse {
        go.await(30, TimeUnit.SECONDS)
        return answer()
    }

    private fun phone(): AppContainer = server.phone(app, "alex", "mia").also { it.limitsOn = Dispatchers.Default }

    /** Runs what is due, the asking clock standing still, until [done]. */
    private fun until(done: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000L
        while (!done()) {
            time.runCurrent()
            check(System.nanoTime() < end) { "still waiting at ${time.currentTime} ms" }
            Thread.sleep(2)
        }
    }

    /** The asking clock run far past every limit while the server holds its
     *  answer, then the answer let go: what [asked] came to. */
    private fun <T> pastTheLimits(asked: Deferred<T>, sent: () -> Boolean): T {
        until(sent)
        time.advanceTimeBy(60_000)
        time.runCurrent()
        go.countDown()
        until { asked.isCompleted }
        return asked.getCompleted()
    }

    @Test
    fun issue59_aCodeTypedIsHeardWhereTheAskingClockRanPastTheLimit() {
        server.check = { _, _ -> held { MockResponse().setResponseCode(204) } }
        val c = phone()
        val asked = scope.async { unlockAccount(c, "mia", "4826") }
        assertEquals(Unlock.Opened, pastTheLimits(asked) { server.lockRequests.size == 1 })
    }

    @Test
    fun issue59_whatTheServerSaysOfACodeIsHeardWhereTheAskingClockRanPastTheLimit() {
        server.me = { id -> held { WhosWatchingServer.json("""{"sub":"$id","name":"$id","lock":{"set":true}}""") } }
        val c = phone()
        val asked = scope.async { c.learnLockAndCap("mia") }
        val learned = pastTheLimits(asked) { server.meAsked.contains("mia") }
        assertTrue(learned is Learned.Answer && learned.lockAndCap.lockSet, "learned $learned")
    }

    @Test
    fun issue59_aCodeChangedIsHeardWhereTheAskingClockRanPastTheLimit() {
        server.change = { _, _ -> held { MockResponse().setResponseCode(204) } }
        val c = phone()
        val asked = scope.async { changeLockOf(c, "alex", null, "482913") }
        assertEquals(LockAnswer.Done, pastTheLimits(asked) { server.lockRequests.size == 1 })
    }
}
