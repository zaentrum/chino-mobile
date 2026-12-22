package cloud.nalet.chino.mobile.data.auth

import cloud.nalet.chino.mobile.currentTimeMillis
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headers
import io.ktor.util.date.GMTDate
import io.ktor.http.toHttpDate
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
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

/**
 * A renewal the sign-in service gave no answer to is tried again after pauses
 * that grow (issue 92): 5 s, 15 s, 30 s, then 60 s, from the start again
 * after an answer, or after the time the service names in Retry-After, 5
 * minutes at the most. A person's press is asked at once, and never beside a
 * renewal under way. A token still valid is used meanwhile. The clock is the
 * test's.
 */
class RenewalPausesTest {
    private val time = TestTimeSource()

    /** What the sign-in service does with a renewal. */
    private var status = 503
    private var body = ""
    private var retryAfter: String? = null

    /** The connection fails: no answer at all. */
    private var down = false

    /** Renewals that reached the sign-in service. */
    private var sent = 0

    /** Held back until it completes; and the most renewals at one time. */
    private var gate: CompletableDeferred<Unit>? = null
    private var underWay = 0
    private var mostUnderWay = 0

    private fun client(scope: TestScope) = OidcDeviceClient(
        http = HttpClient(MockEngine) {
            engine {
                dispatcher = StandardTestDispatcher(scope.testScheduler)
                addHandler {
                    sent++
                    underWay++
                    mostUnderWay = maxOf(mostUnderWay, underWay)
                    gate?.await()
                    underWay--
                    if (down) throw IOException("no route")
                    respond(
                        body,
                        HttpStatusCode.fromValue(status),
                        headers {
                            append(HttpHeaders.ContentType, "application/json")
                            retryAfter?.let { append(HttpHeaders.RetryAfter, it) }
                        },
                    )
                }
            }
        },
        tokenEndpoint = "https://sign-in.example.org/token",
        userinfoEndpoint = "https://sign-in.example.org/userinfo",
        clientId = "chino",
        pauses = RenewalPauses(time),
    )

    private fun answers() {
        status = 200
        body = """{"access_token":"access-2","refresh_token":"refresh-2","expires_in":300}"""
    }

    private fun answersNothing() {
        status = 503
        body = ""
    }

    private suspend fun OidcDeviceClient.fails() {
        assertFailsWith<IOException> { refresh("refresh-1") }
    }

    /** The renewal after [fails] is not sent before [pause] has passed, and is then. */
    private suspend fun OidcDeviceClient.sendsAgainAfter(pause: kotlin.time.Duration) {
        val before = sent
        time += pause - 1.milliseconds
        fails()
        assertEquals(before, sent, "sent before $pause had passed")
        time += 1.milliseconds
        fails()
        assertEquals(before + 1, sent, "not sent once $pause had passed")
    }

    @Test
    fun issue92_thePausesGrowFrom5To60Seconds() = runTest {
        val client = client(this)
        client.fails()
        client.fails()
        assertEquals(1, sent, "asked again at once")
        for (pause in listOf(5, 15, 30, 60, 60, 60)) client.sendsAgainAfter(pause.seconds)
    }

    @Test
    fun issue92_aHeldRenewalFailsAsNotAnswered() = runTest {
        val client = client(this)
        client.fails()
        assertFailsWith<SignInNotAnswered> { client.refresh("refresh-1") }
        assertEquals(1, sent)
    }

    @Test
    fun issue92_anAnswerStartsThePausesOver() = runTest {
        for (refusal in listOf(false, true)) {
            val client = client(this)
            answersNothing()
            client.fails()
            client.sendsAgainAfter(5.seconds)
            // The next is 15 s on, and is answered.
            time += 15.seconds
            if (refusal) {
                status = 400
                body = """{"error":"invalid_grant"}"""
                assertNull(client.refresh("refresh-1"))
            } else {
                answers()
                assertEquals("access-2", client.refresh("refresh-1")?.accessToken)
            }
            // After it nothing is held: the next is sent at once, and the pause after it is 5 s again.
            answersNothing()
            val before = sent
            client.fails()
            assertEquals(before + 1, sent)
            client.sendsAgainAfter(5.seconds)
        }
    }

    @Test
    fun issue92_aConnectionThatFailsPausesToo() = runTest {
        down = true
        val client = client(this)
        client.fails()
        client.fails()
        assertEquals(1, sent)
        client.sendsAgainAfter(5.seconds)
    }

    @Test
    fun issue92_theTimeTheServiceNamesWins() = runTest {
        for ((named, pause) in listOf("120" to 120, "1" to 1, "300" to 300, "900" to 300, "soon" to 5, "-3" to 5)) {
            val client = client(this)
            retryAfter = named
            client.fails()
            client.sendsAgainAfter(pause.seconds)
        }
    }

    @Test
    fun issue92_theTimeTheServiceNamesAsADate() = runTest {
        // About two minutes from now, to the second: the clock of the device.
        retryAfter = GMTDate(currentTimeMillis() + 120_000).toHttpDate()
        val client = client(this)
        client.fails()
        time += 100.seconds
        client.fails()
        assertEquals(1, sent)
        time += 21.seconds
        client.fails()
        assertEquals(2, sent)
        // A date already past holds nothing back.
        retryAfter = GMTDate(currentTimeMillis() - 60_000).toHttpDate()
        time += 300.seconds
        client.fails()
        client.fails()
        assertEquals(4, sent)
    }

    @Test
    fun issue92_aPressIsAskedAtOnceAndOnlyIt() = runTest {
        retryAfter = "300"
        val client = client(this)
        client.fails()
        RenewalPauses.personPressed()
        client.fails()
        assertEquals(2, sent, "the press waited")
        client.fails()
        assertEquals(2, sent, "asked again without a press")
    }

    /** The store as the phone has it, its blob kept in memory. */
    private class MemoryStore : BaseAccountStore() {
        val blob = MutableStateFlow(AccountStoreBlob())
        override fun readBlobBlocking(): AccountStoreBlob = blob.value
        override suspend fun writeBlob(blob: AccountStoreBlob) { this.blob.value = blob }
        override val blobFlow: Flow<AccountStoreBlob> get() = blob
    }

    /** Mia open, her token [life] ms from its end. */
    private suspend fun signedIn(life: Long): MemoryStore = MemoryStore().also {
        it.addOrUpdate(
            Account(
                id = "mia", displayName = "Mia", email = "", accessToken = "access-1", refreshToken = "refresh-1",
                expiresAtEpochMillis = currentTimeMillis() + life, lastUsedAt = 0,
            ),
            setActive = true,
        )
    }

    private fun tokens(scope: TestScope, store: MemoryStore) =
        TokenManager(store, client(scope), CoroutineScope(StandardTestDispatcher(scope.testScheduler) + SupervisorJob()))

    @Test
    fun issue92_aTokenStillValidIsUsedWhileNoAnswerComesAndWhileThePauseRuns() = runTest {
        // Half a minute left: renewed ahead of its end.
        val tokens = tokens(this, signedIn(life = 30_000))
        assertEquals("access-1", tokens.validAccessToken(), "no answer")
        assertEquals("access-1", tokens.validAccessToken(), "while the pause runs")
        assertEquals("access-1", tokens.validAccessTokenOf("mia"))
        assertEquals(1, sent)
        // After a 401 the token is no use: the call fails as not answered.
        assertFailsWith<SignInNotAnswered> { tokens.forceRefresh() }
        assertFailsWith<SignInNotAnswered> { tokens.renewedAfter("mia", "access-1") }
        assertEquals(1, sent)
    }

    @Test
    fun issue92_aTokenRunOutIsNotUsed() = runTest {
        val tokens = tokens(this, signedIn(life = -1_000))
        assertFailsWith<SignInNotAnswered> { tokens.validAccessToken() }
        assertFailsWith<SignInNotAnswered> { tokens.validAccessTokenOf("mia") }
        assertEquals(1, sent)
    }

    @Test
    fun issue92_oneRenewalAtATimeAndAPressMadeMeanwhileIsAskedOnceItHasEnded() = runTest {
        for (pressed in listOf(false, true)) {
            val tokens = tokens(this, signedIn(life = -1_000))
            val before = sent
            val held = CompletableDeferred<Unit>().also { gate = it }
            val first = async { runCatching { tokens.forceRefresh() } }
            runCurrent()
            if (pressed) RenewalPauses.personPressed()
            val second = async { runCatching { tokens.forceRefresh() } }
            runCurrent()
            assertEquals(before + 1, sent, "two renewals side by side")
            held.complete(Unit)
            first.await()
            second.await()
            // Without a press the second takes the first one's answer.
            assertEquals(before + if (pressed) 2 else 1, sent, "pressed: $pressed")
            assertEquals(1, mostUnderWay)
        }
    }
}
