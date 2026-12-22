package cloud.nalet.chino.mobile.data

import android.app.Application
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.api.LoadFailure
import cloud.nalet.chino.mobile.data.api.loadFailure
import cloud.nalet.chino.mobile.data.api.signInRefused
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.data.auth.RenewalPauses
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A sign-in renewal that gets no answer never closes the app (issue 17). The
 * app's own graph, against a chino-api and a sign-in service of the test's:
 * the account's token has run out, and a job in the app's scope asks for it
 * without catching what that throws, as the downloads' check did. Where the
 * sign-in service does not answer, nothing reaches the thread's
 * uncaught-exception handler - which ends the process - the scope lives, the
 * account stays signed in and the job's next run renews; the failure is
 * reported once. An error in the app still reaches that handler, and a
 * renewal the sign-in service refuses still leads to the sign-in.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RenewalWithoutAnAnswerTest {
    private val app = RuntimeEnvironment.getApplication() as Application

    /** How the sign-in service takes a renewal. */
    private enum class SignIn {
        /** The first one is never answered - the app's timeout ends it - the
         *  ones after it are. */
        SilentOnce,

        /** The connection is dropped once the request is in: no answer, at
         *  once. */
        Dropped,

        /** Answered, with a no: the refresh token is not taken any more. */
        Refuses,
    }

    @Volatile
    private var signIn = SignIn.SilentOnce

    private val renewals = AtomicInteger()

    /** Every request to chino-api, as "METHOD path bearer". */
    private val seen: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path == "/token") {
                    val n = renewals.incrementAndGet()
                    return when (signIn) {
                        SignIn.SilentOnce -> if (n == 1) MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE) else renewed()
                        SignIn.Dropped -> MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                        SignIn.Refuses -> MockResponse().setResponseCode(400).setHeader("Content-Type", "application/json")
                            .setBody("""{"error":"invalid_grant"}""")
                    }
                }
                val bearer = request.getHeader("Authorization")?.removePrefix("Bearer ") ?: "-"
                seen += "${request.method} ${request.path} $bearer"
                return when {
                    // chino-api takes the renewed token alone: the one the
                    // phone held has run out.
                    bearer != "tok-renewed" -> MockResponse().setResponseCode(401).setHeader("Content-Type", "text/plain").setBody("invalid token")
                    request.path == "/api/v1/feedback" -> MockResponse().setResponseCode(201).setHeader("Content-Type", "application/json")
                        .setBody("""{"id":1,"url":"https://media.example.com/bugs/1"}""")
                    request.path == "/api/v1/me/watchlists" -> MockResponse().setHeader("Content-Type", "application/json").setBody("""{"lists":[]}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }

    private fun renewed() = MockResponse().setHeader("Content-Type", "application/json")
        .setBody("""{"access_token":"tok-renewed","refresh_token":"refresh-renewed","expires_in":300}""")

    /** What reached the thread's uncaught-exception handler: on a phone, it
     *  records the crash and ends the process. */
    private val uncaught: MutableList<Throwable> = Collections.synchronizedList(mutableListOf())
    private var handlerBefore: Thread.UncaughtExceptionHandler? = null

    @Before
    fun setUp() {
        handlerBefore = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught += e }
    }

    /** The graphs the test built: their work ends with it. */
    private val graphs = mutableListOf<AppContainer>()

    @After
    fun tearDown() {
        graphs.forEach { it.close() }
        Thread.setDefaultUncaughtExceptionHandler(handlerBefore)
        web.shutdown()
    }

    /** A phone with one account signed in, whose token has run out. */
    private fun phone(): AppContainer {
        runBlocking {
            PlatformServerConfigStoreFactory(app).create().save(
                ServerConfig(
                    baseUrl = web.url("/api/").toString(), issuer = web.url("/auth").toString(), clientId = "chino",
                    tokenEndpoint = web.url("/token").toString(), userinfoEndpoint = web.url("/userinfo").toString(),
                ),
            )
            // The account as the phone keeps it, before the graph is built:
            // the graph's own store starts from what is kept then. Written
            // through the graph's store, an older value of the file could
            // reach that store after the write, and stand for a moment.
            val kept = PlatformAccountStoreFactory(app).create()
            kept.snapshotBlocking().accounts.forEach { kept.remove(it.id) }
            kept.addOrUpdate(
                Account(
                    id = "viewer", displayName = "Viewer", email = "", accessToken = "tok-run-out", refreshToken = "refresh-viewer",
                    expiresAtEpochMillis = 0, lastUsedAt = 0,
                ),
                setActive = true,
            )
        }
        return AppContainer(
            buildConfig = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino"),
            accountStoreFactory = PlatformAccountStoreFactory(app),
            tokenStoreFactory = PlatformTokenStoreFactory(app),
            settingsStoreFactory = PlatformSettingsStoreFactory(app),
            serverConfigStoreFactory = PlatformServerConfigStoreFactory(app),
            deviceStaticContext = emptyMap(),
        ).also { graphs += it }
    }

    /** The token a job of the app's scope gets for the account now. */
    private fun tokenNow(c: AppContainer): String? =
        runBlocking { withTimeout(WAIT_MS) { c.appScope.async { c.tokenManager.validAccessTokenOf("viewer") }.await() } }

    /** A job of the app's scope that asks for the account's token and
     *  catches nothing, run to its end. */
    private fun jobThatAsksForTheToken(c: AppContainer): Job =
        c.appScope.launch { c.tokenManager.validAccessTokenOf("viewer") }.also { job -> runBlocking { withTimeout(WAIT_MS) { job.join() } } }

    private fun reports() = seen.count { it.startsWith("POST /api/v1/feedback ") }

    private fun waitFor(what: () -> Boolean) {
        val end = System.nanoTime() + WAIT_MS * 1_000_000
        while (!what() && System.nanoTime() < end) Thread.sleep(20)
    }

    private fun Throwable.isIoFailure(): Boolean = generateSequence(this) { it.cause }.take(8).any { it is IOException }

    @Test
    fun issue17_aJobWhoseRenewalTimesOutLeavesTheAppRunningAndItsNextRunRenews() {
        signIn = SignIn.SilentOnce
        val c = phone()

        // The sign-in service says nothing: the app's own timeout ends the
        // renewal, and the job, which caught nothing.
        val job = c.appScope.launch { c.tokenManager.validAccessTokenOf("viewer") }
        // A press while that renewal is out: the automatic report of its
        // failure, which needs a token too, waits out no pause (issue 92).
        waitFor { renewals.get() >= 1 }
        RenewalPauses.personPressed()
        runBlocking { withTimeout(WAIT_MS) { job.join() } }

        assertTrue(job.isCancelled, "the job failed")
        assertEquals(emptyList(), uncaught.filter { it.isIoFailure() }, "nothing reaches the uncaught-exception handler")
        assertTrue(c.appScope.isActive, "the scope lives")
        // No answer is no lapsed sign-in: the account is still signed in,
        // and has a refresh token - the one it had, or the next one where
        // the report's own request has renewed it by now.
        val account = c.accountStore.snapshotBlocking().activeAccount
        assertEquals("viewer", account?.id)
        assertNotNull(account?.refreshToken)

        // A later job of the same scope runs, and has a renewed token: the
        // sign-in service was asked again, and answered.
        assertEquals("tok-renewed", tokenNow(c))
        assertTrue(renewals.get() >= 2, "the sign-in service was asked again")

        // The failure was reported, as the app's automatic reports are.
        waitFor { reports() == 1 }
        assertEquals(1, reports())
        assertEquals(emptyList(), uncaught.filter { it.isIoFailure() })
    }

    @Test
    fun issue17_aJobThatFailsAgainAndAgainWhileTheConnectionDropsLeavesTheAppRunning() {
        signIn = SignIn.Dropped
        val c = phone()

        // Another kind of no answer, and not once: the job at each of its
        // turns while the sign-in service can't be reached.
        repeat(3) { assertTrue(jobThatAsksForTheToken(c).isCancelled, "the job failed") }

        assertEquals(emptyList(), uncaught.filter { it.isIoFailure() }, "nothing reaches the uncaught-exception handler")
        assertTrue(c.appScope.isActive, "the scope lives")
        assertEquals("refresh-viewer", c.accountStore.snapshotBlocking().activeAccount?.refreshToken)

        // The sign-in service answers again: the job's next run renews, once
        // the pause between renewals is over - here by a press (issue 92).
        signIn = SignIn.SilentOnce
        RenewalPauses.personPressed()
        assertFalse(jobThatAsksForTheToken(c).isCancelled)
        assertEquals("tok-renewed", tokenNow(c))
    }

    @Test
    fun issue17_anErrorInTheAppStillReachesTheUncaughtExceptionHandler() {
        val c = phone()
        val bug = IllegalStateException("an error in the app")

        val job = c.appScope.launch { throw bug }
        runBlocking { withTimeout(WAIT_MS) { job.join() } }

        // As without a handler: the crash is recorded, and the process ends.
        assertEquals(listOf("an error in the app"), uncaught.filterIsInstance<IllegalStateException>().map { it.message })
        Thread.sleep(500)
        assertEquals(0, reports(), "no automatic report in its place")

        // kotlinx-coroutines-test keeps the error as well, once a runTest has
        // run in this sandbox before, and hands it to the next runTest, which
        // fails on it as uncaught before it started - another class's test.
        // An empty one here takes it.
        runCatching { runTest { } }
    }

    @Test
    fun issue17_aRenewalWithoutAnAnswerIsNoLapsedSignIn() {
        signIn = SignIn.Dropped
        val c = phone()

        // What a screen asks then fails as no answer - "Can't reach the
        // server." - not as a sign-in the server refuses.
        val failure = assertFails { runBlocking { c.chinoApi.listWatchlists() } }

        assertEquals(LoadFailure.NoAnswer, failure.loadFailure(singleThing = false))
        assertFalse(failure.signInRefused)
        assertEquals("refresh-viewer", c.accountStore.snapshotBlocking().activeAccount?.refreshToken)
    }

    @Test
    fun issue17_aRefusedRenewalStillLeadsToTheSignIn() {
        signIn = SignIn.Refuses
        val c = phone()

        // The sign-in service answered, with a no: no token, and nothing
        // thrown - in a job in the background too.
        assertNull(runBlocking { c.tokenManager.validAccessTokenOf("viewer") })
        assertFalse(jobThatAsksForTheToken(c).isCancelled)
        // What a screen asks then ends as refused, not sent without a
        // sign-in: signed out, the case the screens answer with the sign-in.
        val refusal = assertFailsWith<ApiStatusException> { runBlocking { c.chinoApi.listWatchlists() } }
        assertEquals(401, refusal.status)
        assertEquals(LoadFailure.SignedOut, refusal.loadFailure(singleThing = false))
        assertTrue(refusal.signInRefused)
        assertEquals(0, reports(), "a refusal is no failure to report")
    }

    private companion object {
        /** Longer than the app waits for the sign-in service. */
        const val WAIT_MS = 30_000L
    }
}
