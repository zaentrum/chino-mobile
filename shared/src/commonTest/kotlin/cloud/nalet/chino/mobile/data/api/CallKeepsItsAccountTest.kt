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
import cloud.nalet.chino.mobile.data.downloads.MemoryProgressBookStore
import cloud.nalet.chino.mobile.data.downloads.ProgressQueue
import cloud.nalet.chino.mobile.data.downloads.ProgressSync
import cloud.nalet.chino.mobile.data.downloads.SendOutcome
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
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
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
    private var noServer = false

    /** What the pauses between renewals are measured on. */
    private val pauseClock = TestTimeSource()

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
            pauses = RenewalPauses(pauseClock),
        ),
        CoroutineScope(StandardTestDispatcher(scope.testScheduler) + SupervisorJob()),
    )

    private fun api(scope: TestScope, tokens: TokenManager = tokens(scope)) = ChinoApi(
        HttpClient(MockEngine) {
            engine {
                dispatcher = StandardTestDispatcher(scope.testScheduler)
                addHandler { request ->
                    if (noServer) throw IOException("no route to the server")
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
                onTheDevice = tokens::holds,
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
    fun issue102_manyCallsRefusedAtOnceShareOneRenewal() = runTest {
        onThePhone("mia")
        refused = setOf("mia-1")
        val api = api(this)
        val calls = List(10) { async { runCatching { api.listWatchlists() } } }
        assertTrue(calls.awaitAll().all { it.isSuccess })
        assertEquals(listOf("mia"), renewals)
        assertEquals(10, sent.count { it == "mia-2" })
    }

    @Test
    fun issue102_aRefusedSignInIsAskedAboutOnceUntilTheNextOne() = runTest {
        for (runOut in listOf(false, true)) {
            renewals.clear()
            onThePhone("mia", runOut = runOut)
            refused = setOf("mia-1", null)
            signInStatus = 400
            signInBody = { """{"error":"invalid_grant"}""" }
            val api = api(this)
            val calls = List(10) { async { runCatching { api.listWatchlists() } } }
            calls.forEach { assertEndsAsWithoutASignIn(it) }
            assertEquals(listOf("mia"), renewals, "run out: $runOut")

            // Signed in again: that sign-in is renewed as any other.
            signInStatus = 200
            signInBody = { """{"access_token":"$it-3","refresh_token":"refresh-$it-3","expires_in":300}""" }
            store.addOrUpdate(store.snapshotBlocking().accounts.single { it.id == "mia" }.copy(refreshToken = "refresh-mia-new"))
            api.listWatchlists()
            assertEquals(listOf("mia", "mia"), renewals, "run out: $runOut")
            assertEquals("mia-3", sent.last())
        }
    }

    @Test
    fun issue102_aRefusedSignInWaitsForNoOtherAccountsRenewal() = runTest {
        onThePhone("mia", runOut = true)
        onThePhone("leo", runOut = true)
        val tokens = tokens(this)
        signInStatus = 400
        signInBody = { """{"error":"invalid_grant"}""" }
        assertNull(tokens.validAccessTokenOf("mia"))
        // Leo's renewal is under way, and long.
        signInHeld = CompletableDeferred()
        val leos = async { tokens.validAccessTokenOf("leo") }
        runCurrent()
        val hers = listOf(async { tokens.validAccessTokenOf("mia") }, async { tokens.renewedAfter("mia", "mia-1") })
        runCurrent()
        assertTrue(hers.all { it.isCompleted })
        assertEquals(listOf(null, null), hers.awaitAll())
        signInHeld?.complete(Unit)
        leos.await()
    }

    @Test
    fun issue102_aRenewalWithoutAnAnswerIsAskedForAgain() = runTest {
        onThePhone("mia", runOut = true)
        val tokens = tokens(this)
        // A no to this one request, about the account alone; no refusal.
        signInStatus = 400
        signInBody = { """{"error":"temporarily"}""" }
        assertTrue(runCatching { tokens.validAccessTokenOf("mia") }.isFailure)
        pauseClock += 1.hours
        signInStatus = 200
        signInBody = { """{"access_token":"$it-2","refresh_token":"refresh-$it-2","expires_in":300}""" }
        assertEquals("mia-2", tokens.validAccessTokenOf("mia"))
        assertEquals(listOf("mia", "mia"), renewals)
    }

    @Test
    fun issue102_withNoServerAnAccountWithoutATokenHasNoAnswerNotASignInRefused() = runTest {
        // Its token run out and no refresh token; and a renewal refused.
        for (refreshToken in listOf(null, "refresh-mia")) {
            onThePhone("mia", runOut = true)
            store.blob.value = store.blob.value.let { b -> b.copy(accounts = b.accounts.map { it.copy(refreshToken = refreshToken) }) }
            signInStatus = 400
            signInBody = { """{"error":"invalid_grant"}""" }
            noServer = true
            val api = api(this)
            val reach = mutableListOf<Boolean>()
            val sync = ProgressSync(
                queue = ProgressQueue(MemoryProgressBookStore()),
                post = { id, body, bearer -> api.postProgress(id, body, bearer) },
                account = { "mia" },
                server = { FAKE_API_BASE },
                scope = this,
                onReach = { reach += it },
            )
            assertIs<IOException>(runCatching { api.listWatchlists() }.exceptionOrNull())
            assertEquals(SendOutcome.Wait, sync.saveNow("film", 600, 1_800))
            assertEquals(listOf(false), reach)

            // The server there: its own answer, and never another's token.
            noServer = false
            refused = setOf(null)
            sent.clear()
            assertEndsAsWithoutASignIn(async { runCatching { api.listWatchlists() } })
            assertEquals(listOf<String?>(null), sent)
        }
    }

    @Test
    fun issue102_aPositionThatWasNotSentSaysNothingOfTheServer() = runTest {
        onThePhone("leo")
        store.setActive("leo")
        val api = api(this)
        val reach = mutableListOf<Boolean>()
        val sync = ProgressSync(
            queue = ProgressQueue(MemoryProgressBookStore()),
            post = { id, body, bearer -> api.postProgress(id, body, bearer) },
            postWatched = { id, bearer, _, _ -> api.postWatched(id, bearer) },
            // Mia as the player saves, gone from the phone as it goes out.
            account = { "mia" },
            server = { FAKE_API_BASE },
            scope = this,
            onReach = { reach += it },
        )
        assertEquals(SendOutcome.Wait, sync.saveNow("film", 600, 1_800))
        assertEquals(SendOutcome.Wait, sync.markWatchedNow("film"))
        assertEquals(emptyList(), sent)
        assertEquals(emptyList(), reach)

        // On the phone, though Leo is the one signed in: as her.
        onThePhone("mia")
        store.setActive("leo")
        assertEquals(SendOutcome.Sent, sync.saveNow("film", 600, 1_800))
        assertEquals(SendOutcome.Sent, sync.markWatchedNow("film"))
        assertEquals(listOf<String?>("mia-1", "mia-1"), sent)
    }

    @Test
    fun issue102_aRedirectToAnotherHostCarriesNoTokenEither() = runTest {
        onThePhone("mia")
        val tokens = tokens(this)
        val asked = mutableListOf<Pair<String, String?>>()
        val http = HttpClient(MockEngine) {
            engine {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { request ->
                    asked += request.url.host to request.headers[HttpHeaders.Authorization]
                    if (request.url.host == "other.example.org") {
                        respondText("who are you", HttpStatusCode.Unauthorized)
                    } else {
                        respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://other.example.org/lists"))
                    }
                }
            }
            chinoApiClient(
                FAKE_API_BASE,
                account = { "mia" },
                tokenOf = tokens::validAccessTokenOf,
                renewedAfter = tokens::renewedAfter,
            )
        }
        assertEndsAsWithoutASignIn(async { runCatching { ChinoApi(http).listWatchlists() } })
        assertEquals(listOf("media.example.com" to "Bearer mia-1", "other.example.org" to null), asked)
        assertEquals(emptyList(), renewals)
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
