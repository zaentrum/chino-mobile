package cloud.nalet.chino.mobile.data.api

import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.api.Send
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.util.AttributeKey
import kotlinx.coroutines.currentCoroutineContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/*
 * Whose a call to chino-api is: the account signed in as it is made, from its
 * first try to its last, whoever is signed in by the time its turn comes.
 */

/** The account the calls made in a coroutine are for, whoever is signed in
 *  as they are made: that of the press, or of the job, they belong to. */
internal class CallAccount(val accountId: String) : AbstractCoroutineContextElement(CallAccount) {
    companion object Key : CoroutineContext.Key<CallAccount>
}

/** What a coroutine is launched with so that its calls are [accountId]'s;
 *  nothing for null - nobody known yet: then each call is that of the account
 *  signed in as it is made. */
internal fun callsOf(accountId: String?): CoroutineContext =
    accountId?.let(::CallAccount) ?: EmptyCoroutineContext

/** Whom a call made here is for: the account its coroutine is for
 *  ([callsOf]), else [signedIn], the one signed in now. */
internal suspend fun callAccountOr(signedIn: () -> String?): String? =
    currentCoroutineContext()[CallAccount]?.accountId ?: signedIn()

/** The account a request was made for, kept with it through its tries. */
private val RequestAccount = AttributeKey<String>("chino-request-account")

/**
 * Puts on every request the bearer of the account it was made for: the one
 * [callAccountOr] names as the request begins, before anything waits. Its
 * token - renewed first where it must be - comes from [tokenOf], and after a
 * 401 the next one from [renewedAfter], once; both name the account, so a
 * switch meanwhile changes nothing. Where the account on the device has no
 * token any more - run out with nothing to renew it by, its sign-in refused -
 * the request goes without one, as with nobody signed in: the server says
 * no, or does not answer. Where the account has left the device
 * ([onTheDevice]) it is not sent, and ends as one the server answered 401
 * ([ApiStatusException.answered] says it did not); but for a link that
 * carries its own stream token, which needs no bearer. One that carries an
 * account's own bearer ([asAccount]) keeps it, its 401 the answer.
 */
internal fun HttpClientConfig<*>.bearerOfTheCallsAccount(
    account: () -> String?,
    tokenOf: suspend (accountId: String) -> String?,
    renewedAfter: suspend (accountId: String, refused: String) -> String?,
    onTheDevice: (accountId: String) -> Boolean,
) {
    install(
        createClientPlugin("BearerOfTheCallsAccount") {
            onRequest { request, _ ->
                if (request.attributes.contains(AccountBearer)) return@onRequest
                val accountId = callAccountOr(account) ?: return@onRequest
                request.attributes.put(RequestAccount, accountId)
                val token = tokenOf(accountId)
                when {
                    token != null -> request.setBearer(token)
                    onTheDevice(accountId) || request.url.parameters.contains("stream") -> Unit
                    else -> throw ApiStatusException(HttpStatusCode.Unauthorized.value, request.url.build().encodedPath, answered = false)
                }
            }
            on(Send) { request ->
                val answer = proceed(request)
                val accountId = request.attributes.getOrNull(RequestAccount)
                if (accountId == null || answer.response.status != HttpStatusCode.Unauthorized) return@on answer
                // Sent without a bearer - a redirect to another host drops
                // it: none is added.
                val refused = answer.request.headers[HttpHeaders.Authorization]?.removePrefix("Bearer ") ?: return@on answer
                // The account is deleted on the server (section 16.5.6): no
                // fresh token mends that, so none is asked for and the
                // request is not sent again.
                val text = runCatching { answer.response.bodyAsText() }.getOrDefault("")
                if (saysAccountDeleted(answer.response.status.value, text)) return@on answer
                val fresh = renewedAfter(accountId, refused) ?: return@on answer
                request.setBearer(fresh)
                proceed(request)
            }
        },
    )
}

private fun HttpRequestBuilder.setBearer(token: String) {
    headers[HttpHeaders.Authorization] = "Bearer $token"
}
