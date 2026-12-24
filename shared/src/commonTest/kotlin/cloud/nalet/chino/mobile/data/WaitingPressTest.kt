package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.data.api.FakeServer
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Issue 110: a press waiting behind an earlier write for the same flag is
 * still sent after another account is signed in, for the account that
 * pressed, with its own token and no other - and not once that account has
 * left the phone.
 */
class WaitingPressTest {
    /** A press on, one off while the first is out, then [then]: what reached
     *  the server, per flag. */
    private fun sentAfter(then: Phone.() -> Unit): List<List<String>> = (0..2).map { which ->
        val phone = Phone()
        var sent = emptyList<String>()
        runTest(phone.dispatcher) {
            val flags = UserFlagsRepository(phone.server.api, this, phone.signedIn, phone.bearerOf)
            val lists = WatchlistsRepository(phone.server.api, this, phone.signedIn, phone.bearerOf)
            val press: (Boolean) -> Unit = when (which) {
                0 -> { on -> flags.setWatchlist("film", on) }
                1 -> { on -> flags.setLike("film", on) }
                else -> { on -> lists.setMembership("film", "later", on) }
            }
            press(true)
            advanceUntilIdle()
            press(false)
            advanceUntilIdle()
            phone.then()
            phone.firstAnswered.complete(Unit)
            advanceUntilIdle()
            sent = phone.server.requests.map { "${it.method.value} ${it.headers[HttpHeaders.Authorization]}" }
        }
        sent
    }

    private class Phone {
        val dispatcher = StandardTestDispatcher()
        val signedIn = MutableStateFlow<String?>("first")
        val accounts = mutableSetOf("first", "second")
        val withoutToken = mutableSetOf<String>()
        val firstAnswered = CompletableDeferred<Unit>()
        private fun tokenOf(id: String) = "token-of-$id".takeIf { id in accounts && id !in withoutToken }
        val bearerOf: suspend (String) -> String? = { id -> tokenOf(id).takeIf { signedIn.value == id } }
        val server = FakeServer(
            signedIn = { signedIn.value },
            tokenOf = ::tokenOf,
            onTheDevice = { it in accounts },
            dispatcher = dispatcher,
        ) {
            firstAnswered.await()
            respond("", HttpStatusCode.NoContent)
        }
    }

    private val on = "PUT Bearer token-of-first"
    private fun everyFlag(vararg sent: String) = List(3) { sent.toList() }

    @Test
    fun issue110AWaitingPressGoesForTheAccountThatPressedAfterASwitch() = assertEquals(
        everyFlag(on, "DELETE Bearer token-of-first"),
        sentAfter { signedIn.value = "second" },
    )

    @Test
    fun issue110AWaitingPressIsNotSentOnceItsAccountHasLeftThePhone() {
        assertEquals(everyFlag(on), sentAfter { accounts -= "first"; signedIn.value = "second" })
        assertEquals(everyFlag(on), sentAfter { accounts -= "first"; signedIn.value = null })
    }

    /** No usable token: it goes without one, for the server to refuse. */
    @Test
    fun issue110AWaitingPressNeverCarriesAnotherAccountsToken() = assertEquals(
        everyFlag(on, "DELETE null"),
        sentAfter { withoutToken += "first"; signedIn.value = "second" },
    )
}
