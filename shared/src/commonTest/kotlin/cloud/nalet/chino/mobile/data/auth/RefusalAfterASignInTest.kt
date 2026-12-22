package cloud.nalet.chino.mobile.data.auth

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * A refusal that arrives after the person signed in again is not a refusal of
 * that sign-in: it was the refresh token of the one before that was sent. The
 * caller gets the new sign-in's token, not "signed out".
 */
class RefusalAfterASignInTest {
    private class MemoryStore : BaseAccountStore() {
        val blob = MutableStateFlow(AccountStoreBlob())
        override fun readBlobBlocking(): AccountStoreBlob = blob.value
        override suspend fun writeBlob(blob: AccountStoreBlob) { this.blob.value = blob }
        override val blobFlow: Flow<AccountStoreBlob> get() = blob
    }

    private fun mia(accessToken: String, refreshToken: String, expiresAt: Long) = Account(
        id = "mia", displayName = "Mia", email = "", accessToken = accessToken, refreshToken = refreshToken,
        expiresAtEpochMillis = expiresAt, lastUsedAt = 0,
    )

    private fun tokens(scope: TestScope, store: MemoryStore, answer: CompletableDeferred<Unit>): TokenManager {
        val client = OidcDeviceClient(
            http = HttpClient(MockEngine) {
                engine {
                    dispatcher = StandardTestDispatcher(scope.testScheduler)
                    addHandler {
                        answer.await()
                        respond(
                            """{"error":"invalid_grant"}""",
                            HttpStatusCode.BadRequest,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }
                }
            },
            tokenEndpoint = "https://sign-in.example.org/token",
            userinfoEndpoint = "https://sign-in.example.org/userinfo",
            clientId = "chino",
        )
        return TokenManager(store, client, CoroutineScope(StandardTestDispatcher(scope.testScheduler) + SupervisorJob()))
    }

    /** Each way a renewal is asked for: what its caller gets. */
    private val ways: List<Pair<String, suspend (TokenManager) -> String?>> = listOf(
        "the request's token" to { it.validAccessToken() },
        "the token after a 401" to { it.forceRefresh() },
        "the account's token" to { it.validAccessTokenOf("mia") },
        "the account's token after a 401" to { it.renewedAfter("mia", "access-1") },
    )

    @Test
    fun issue57_aRefusalOfTheSignInBeforeIsNoneOfTheOneMadeSince() = runTest {
        for ((what, renewed) in ways) {
            for (signedInAgain in listOf(true, false)) {
                val store = MemoryStore()
                store.addOrUpdate(mia("access-1", "refresh-1", expiresAt = 0), setActive = true)
                val answer = CompletableDeferred<Unit>()
                val tokens = tokens(this, store, answer)
                val asked = async { renewed(tokens) }
                runCurrent()
                if (signedInAgain) store.addOrUpdate(mia("access-new", "refresh-new", expiresAt = Long.MAX_VALUE), setActive = true)
                answer.complete(Unit)
                if (signedInAgain) assertEquals("access-new", asked.await(), what) else assertNull(asked.await(), what)
            }
        }
    }
}
