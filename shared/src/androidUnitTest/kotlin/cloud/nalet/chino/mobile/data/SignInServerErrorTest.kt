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
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.Collections
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A sign-in service that answers with a server error signs nobody out (issue
 * 20). The app's own graph, against a chino-api and a sign-in service of the
 * test's, with the account's token run out: where the sign-in service
 * answers 503 - as a gateway does while it restarts -, 200 with a page in
 * place of the tokens, or a 401 that says nothing of the grant (issue 92),
 * the account stays signed in, what a screen asks fails as one that did not
 * reach the server, a job in the background closes nothing, and once the
 * sign-in service answers again the next call renews and the renewal is
 * kept. A refusal of the grant - `invalid_grant`, with a 400 or a 401 -
 * still leads to the sign-in.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SignInServerErrorTest {
    private val app = RuntimeEnvironment.getApplication() as Application

    /** What the sign-in service's token endpoint answers a renewal. */
    @Volatile
    private var signIn: () -> MockResponse = ::renewed

    /** Every request to chino-api, as "METHOD path bearer". */
    private val seen: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path == "/token") return signIn()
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

    /** A gateway in front of the sign-in service while it restarts. */
    private fun serviceUnavailable() = MockResponse().setResponseCode(503).setHeader("Content-Type", "text/html")
        .setBody("<html><body>The service is unavailable.</body></html>")

    /** Something on the way answers in the sign-in service's place. */
    private fun aPage() = MockResponse().setHeader("Content-Type", "text/html").setBody("<html>sign in to this network</html>")

    private fun refused(status: Int, error: String) = MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json")
        .setBody("""{"error":"$error"}""")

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
            // the graph's own store starts from what is kept then.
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

    /** A job of the app's scope that asks for the account's token and
     *  catches nothing, run to its end. */
    private fun jobThatAsksForTheToken(c: AppContainer): Job =
        c.appScope.launch { c.tokenManager.validAccessToken() }.also { job -> runBlocking { withTimeout(WAIT_MS) { job.join() } } }

    private fun Throwable.isIoFailure(): Boolean = generateSequence(this) { it.cause }.take(8).any { it is IOException }

    /** The account as the phone held it: signed in, with the tokens it had. */
    private fun assertSignedInAsBefore(c: AppContainer) {
        val account = c.accountStore.snapshotBlocking().activeAccount
        assertEquals("viewer", account?.id, "still the account signed in")
        assertEquals("tok-run-out", account?.accessToken)
        assertEquals("refresh-viewer", account?.refreshToken)
    }

    /** The sign-in service answers again: the next call a person makes
     *  renews - no pause between renewals keeps it waiting (issue 92) -, and
     *  the renewal is kept. */
    private fun assertALaterRenewalIsKept(c: AppContainer) {
        signIn = ::renewed
        RenewalPauses.personPressed()
        assertEquals(emptyList(), runBlocking { c.chinoApi.listWatchlists() }.lists)
        assertTrue("GET /api/v1/me/watchlists tok-renewed" in seen, seen.toString())
        val account = c.accountStore.snapshotBlocking().activeAccount
        assertEquals("viewer", account?.id)
        assertEquals("tok-renewed", account?.accessToken)
        assertEquals("refresh-renewed", account?.refreshToken)
    }

    /** With the sign-in service answering [answer]: no sign-out, and the
     *  renewal mended once it answers. */
    private fun assertNoAnswerAndNobodySignedOut(answer: () -> MockResponse) {
        signIn = answer
        val c = phone()

        // What a screen asks fails as no answer - "Can't reach the server."
        // - not as a sign-in the server refuses.
        val failure = assertFails { runBlocking { c.chinoApi.listWatchlists() } }
        assertEquals(LoadFailure.NoAnswer, failure.loadFailure(singleThing = false))
        assertFalse(failure.signInRefused)
        // The renewal itself fails as one that did not reach the server.
        assertFailsWith<IOException> { runBlocking { c.tokenManager.validAccessToken() } }
        // In a job in the background that catches nothing, it closes nothing.
        assertTrue(jobThatAsksForTheToken(c).isCancelled, "the job failed")
        assertEquals(emptyList(), uncaught.filter { it.isIoFailure() }, "nothing reaches the uncaught-exception handler")
        // The job's failure is reported, and the report asks for the token
        // too, with a renewal of its own (issue 32). Ktor's Auth plugin shares
        // a renewal that is on its way among the requests that need one: a
        // call made while the report's is out gets its answer - the outage's -
        // instead of asking anew. The sign-in service answers again only once
        // the report has ended.
        runBlocking { withTimeout(WAIT_MS) { c.bugReporter.reportsEnded() } }
        assertSignedInAsBefore(c)

        assertALaterRenewalIsKept(c)
    }

    @Test
    fun issue20_a503FromTheSignInServiceLeavesTheAccountSignedInAndALaterRenewalIsKept() =
        assertNoAnswerAndNobodySignedOut(::serviceUnavailable)

    @Test
    fun issue20_aPageInPlaceOfTheTokensLeavesTheAccountSignedInAndALaterRenewalIsKept() =
        assertNoAnswerAndNobodySignedOut(::aPage)

    @Test
    fun issue20_a400InvalidGrantStillLeadsToTheSignIn() {
        signIn = { refused(400, "invalid_grant") }
        val c = phone()

        // What a screen asks is refused by chino-api: signed out, the case
        // the screens answer with the sign-in.
        val refusal = assertFailsWith<ApiStatusException> { runBlocking { c.chinoApi.listWatchlists() } }
        assertEquals(401, refusal.status)
        assertEquals(LoadFailure.SignedOut, refusal.loadFailure(singleThing = false))
        assertTrue(refusal.signInRefused)
    }

    @Test
    fun issue92_a401InvalidClientLeavesTheAccountSignedInAndALaterRenewalIsKept() =
        assertNoAnswerAndNobodySignedOut { refused(401, "invalid_client") }

    @Test
    fun issue92_a401WithoutAReadableErrorLeavesTheAccountSignedInAndALaterRenewalIsKept() =
        assertNoAnswerAndNobodySignedOut { MockResponse().setResponseCode(401) }

    @Test
    fun aSuccessWithAnEmptyAccessTokenLeavesTheAccountSignedInAndALaterRenewalIsKept() =
        assertNoAnswerAndNobodySignedOut {
            MockResponse().setHeader("Content-Type", "application/json").setBody("""{"access_token":"","refresh_token":"","expires_in":300}""")
        }

    @Test
    fun issue92_a401InvalidGrantStillLeadsToTheSignIn() {
        signIn = { refused(401, "invalid_grant") }
        val c = phone()

        val refusal = assertFailsWith<ApiStatusException> { runBlocking { c.chinoApi.listWatchlists() } }
        assertEquals(LoadFailure.SignedOut, refusal.loadFailure(singleThing = false))
        assertTrue(refusal.signInRefused)
    }

    private companion object {
        /** Longer than the app waits for the sign-in service. */
        const val WAIT_MS = 30_000L
    }
}
