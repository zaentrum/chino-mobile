package cloud.nalet.chino.mobile.data.api

import cloud.nalet.chino.mobile.cast.CastProgressWrite
import cloud.nalet.chino.mobile.cast.sendCastProgress
import cloud.nalet.chino.mobile.currentTimeMillis
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.AccountStoreBlob
import cloud.nalet.chino.mobile.data.auth.BaseAccountStore
import cloud.nalet.chino.mobile.data.auth.OidcDeviceClient
import cloud.nalet.chino.mobile.data.auth.RenewalPauses
import cloud.nalet.chino.mobile.data.auth.TokenManager
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.TestTimeSource

/**
 * A call belongs to the account it was made for, from its first try to its
 * last (issue 102): with the app's own client and token manager, Mia and Leo
 * on the phone, Mia signed in as the calls are made. It goes out with her
 * token or not at all, whoever is signed in by then, and touches nobody
 * else's sign-in.
 */
class CallKeepsItsAccountTest {
    /** The store as the phone has it, its blob kept in memory. */
    private class MemoryStore : BaseAccountStore() {
        val blob = MutableStateFlow(AccountStoreBlob())
        override fun readBlobBlocking(): AccountStoreBlob = blob.value
        override suspend fun writeBlob(blob: AccountStoreBlob) { this.blob.value = blob }
        override val blobFlow: Flow<AccountStoreBlob> get() = blob
    }

    private val store = MemoryStore()

    /** The refresh tokens the sign-in service was asked with; what it
     *  answers with; held back until it completes. */
    private val renewals = mutableListOf<String>()
    private var signInStatus = 200
    private var signInBody: (who: String) -> String = { """{"access_token":"$it-2","refresh_token":"refresh-$it-2","expires_in":300}""" }
    private var signInHeld: CompletableDeferred<Unit>? = null

    /** The bearers chino-api was asked with; the ones it refuses; its answers
     *  held back until it completes. */
    private val sent = mutableListOf<String?>()
    private var refused = emptySet<String?>()
    private var serverHeld: CompletableDeferred<Unit>? = null

    private fun formOf(body: OutgoingContent): String = when (body) {
        is TextContent -> body.text
        is OutgoingContent.ByteArrayContent -> body.bytes().decodeToString()
        else -> ""
    }

    private fun tokens(scope: TestScope) = TokenManager(
        store,
        OidcDeviceClient(
            http = HttpClient(MockEngine) {
                engine {
                    dispatcher = StandardTestDispatcher(scope.testScheduler)
                    addHandler { request ->
                        val who = if ("refresh-leo" in formOf(request.body)) "leo" else "mia"
                        renewals += who
                        signInHeld?.await()
                        respond(signInBody(who), HttpStatusCode.fromValue(signInStatus), headersOf(HttpHeaders.ContentType, "application/json"))
                    }
                }
            },
            tokenEndpoint = "https://sign-in.example.org/token",
            userinfoEndpoint = "https://sign-in.example.org/userinfo",
            clientId = "chino",
            pauses = RenewalPauses(TestTimeSource()),
        ),
        CoroutineScope(StandardTestDispatcher(scope.testScheduler) + SupervisorJob()),
    )

    private fun api(scope: TestScope, tokens: TokenManager = tokens(scope)) = ChinoApi(
        HttpClient(MockEngine) {
            engine {
                dispatcher = StandardTestDispatcher(scope.testScheduler)
                addHandler { request ->
                    val bearer = request.headers[HttpHeaders.Authorization]?.removePrefix("Bearer ")
                    sent += bearer
                    serverHeld?.await()
                    if (bearer in refused) respondText("invalid token", HttpStatusCode.Unauthorized) else respondJson("""{"lists":[]}""")
                }
            }
            chinoApiClient(
                FAKE_API_BASE,
                account = { store.snapshotBlocking().activeAccount?.id },
                tokenOf = tokens::validAccessTokenOf,
                renewedAfter = tokens::renewedAfter,
            )
        },
    )

    private suspend fun onThePhone(id: String, runOut: Boolean = false) = store.addOrUpdate(
        Account(
            id = id, displayName = id, email = "", accessToken = "$id-1", refreshToken = "refresh-$id",
            expiresAtEpochMillis = currentTimeMillis() + if (runOut) -1_000 else 300_000, lastUsedAt = 0,
        ),
        setActive = id == "mia",
    )

    private fun leo() = store.snapshotBlocking().accounts.single { it.id == "leo" }

    private suspend fun assertEndsAsWithoutASignIn(call: Deferred<Result<*>>) {
        val failure = assertIs<ApiStatusException>(call.await().exceptionOrNull())
        assertEquals(401, failure.status)
        assertTrue(failure.signInRefused)
    }

    @Test
    fun issue102_aCallWaitingItsTurnAsItsAccountLeavesIsNotSentAsTheNextOne() = runTest {
        onThePhone("mia", runOut = true)
        onThePhone("leo")
        val api = api(this)
        val held = CompletableDeferred<Unit>().also { signInHeld = it }
        // The first renews Mia's token, the second waits for its turn.
        val first = async { runCatching { api.listWatchlists() } }
        runCurrent()
        val second = async { runCatching { api.listWatchlists() } }
        runCurrent()
        store.remove("mia")
        store.setActive("leo")
        held.complete(Unit)

        assertEndsAsWithoutASignIn(first)
        assertEndsAsWithoutASignIn(second)
        assertEquals(emptyList(), sent)
        assertEquals("leo-1", leo().accessToken)
    }

    @Test
    fun issue102_aCallRefusedWhoseAccountLeftMeanwhileIsNotSentAgainAsTheNextOne() = runTest {
        onThePhone("mia")
        onThePhone("leo")
        refused = setOf("mia-1")
        val api = api(this)
        val held = CompletableDeferred<Unit>().also { serverHeld = it }
        val call = async { runCatching { api.listWatchlists() } }
        runCurrent()
        store.remove("mia")
        store.setActive("leo")
        held.complete(Unit)

        assertEndsAsWithoutASignIn(call)
        assertEquals(listOf<String?>("mia-1"), sent)
        assertEquals(emptyList(), renewals)
    }

    @Test
    fun issue102_aCallRefusedAfterASwitchIsRenewedAndSentAgainAsItsOwnAccount() = runTest {
        onThePhone("mia")
        onThePhone("leo")
        refused = setOf("mia-1")
        val api = api(this)
        val held = CompletableDeferred<Unit>().also { serverHeld = it }
        val call = async { runCatching { api.listWatchlists() } }
        runCurrent()
        store.setActive("leo")
        held.complete(Unit)

        assertTrue(call.await().isSuccess, "${call.await()}")
        assertEquals(listOf<String?>("mia-1", "mia-2"), sent)
        assertEquals(listOf("mia"), renewals)
        // The one signed in keeps its token, and its calls go with it.
        assertEquals("leo-1", leo().accessToken)
        api.listWatchlists()
        assertEquals("leo-1", sent.last())
    }

    @Test
    fun issue102_aRefusalForOneAccountLeavesTheSignInAndThePausesOfTheOtherAlone() = runTest {
        // Mia's renewal: no answer about her alone, and a no.
        for ((status, body) in listOf(500 to "", 400 to """{"error":"invalid_grant"}""")) {
            sent.clear()
            renewals.clear()
            onThePhone("mia")
            onThePhone("leo")
            store.setActive("mia")
            refused = setOf("mia-1", "leo-1")
            signInStatus = status
            signInBody = { body }
            val api = api(this)
            val held = CompletableDeferred<Unit>().also { serverHeld = it }
            val call = async { runCatching { api.listWatchlists() } }
            runCurrent()
            store.setActive("leo")
            held.complete(Unit)

            assertTrue(call.await().isFailure)
            assertEquals(listOf<String?>("mia-1"), sent, "after $status")
            assertEquals(listOf("mia"), renewals, "after $status")
            assertEquals("leo", store.snapshotBlocking().activeAccount?.id)
            assertEquals("leo-1" to "refresh-leo", leo().accessToken to leo().refreshToken)

            // Leo's own renewal waits out no pause of hers.
            signInStatus = 200
            signInBody = { """{"access_token":"$it-2","refresh_token":"refresh-$it-2","expires_in":300}""" }
            api.listWatchlists()
            assertEquals(listOf("mia", "leo"), renewals, "after $status")
            assertEquals("leo-2", sent.last())
        }
    }

    @Test
    fun issue102_whatIsLaunchedForAnAccountGoesAsThatOne() = runTest {
        onThePhone("mia")
        onThePhone("leo")
        store.setActive("leo")
        val api = api(this)
        withContext(callsOf("mia")) { api.listWatchlists() }
        withContext(callsOf(null)) { api.listWatchlists() }
        assertEquals(listOf<String?>("mia-1", "leo-1"), sent)
    }

    @Test
    fun issue102_aCallMadeWithNobodySignedInGoesWithoutATokenAndOnce() = runTest {
        refused = setOf(null)
        val api = api(this)
        val held = CompletableDeferred<Unit>().also { serverHeld = it }
        val call = async { runCatching { api.listWatchlists() } }
        runCurrent()
        // Somebody signs in while it is out: it stays nobody's.
        onThePhone("mia")
        held.complete(Unit)

        assertEndsAsWithoutASignIn(call)
        assertEquals(listOf<String?>(null), sent)
    }

    @Test
    fun issue102_aTvsPositionGoesAsTheAccountThatCastThoughAnotherIsSignedInByNow() = runTest {
        onThePhone("mia")
        onThePhone("leo")
        val tokens = tokens(this)
        val api = api(this, tokens)
        val last = CastProgressWrite("mia", "film", positionSec = 600, durationSec = 1_800, final = true)
        store.setActive("leo")
        assertTrue(sendCastProgress(last, tokens::validAccessTokenOf, api::postProgress, progressSync = null))
        assertEquals(listOf<String?>("mia-1"), sent)

        // Her account gone: not sent at all.
        store.remove("mia")
        assertEquals(false, sendCastProgress(last, tokens::validAccessTokenOf, api::postProgress, progressSync = null))
        assertEquals(1, sent.size)
    }

    @Test
    fun issue102_aLinkThatCarriesItsOwnTokenGoesWithoutABearerWhereTheAccountHasNone() = runTest {
        onThePhone("leo")
        store.setActive("leo")
        val api = api(this)
        withContext(callsOf("mia")) { api.hlsMaster("https://media.example.com/api/v1/items/film/play/master.m3u8?stream=TOKEN") }
        assertEquals(listOf<String?>(null), sent)
    }
}
