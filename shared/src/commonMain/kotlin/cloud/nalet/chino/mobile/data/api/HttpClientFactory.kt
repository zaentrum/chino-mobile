package cloud.nalet.chino.mobile.data.api

import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.data.play.withoutPasses
import cloud.nalet.chino.mobile.data.auth.TokenManager
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.plugins.HttpResponseValidator
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.logging.DEFAULT
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logger
import io.ktor.client.plugins.logging.Logging
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.isSuccess
import io.ktor.http.takeFrom
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

/**
 * How every client decodes chino-api's JSON. ignoreUnknownKeys: a field the
 * server adds never breaks an older app. coerceInputValues: the server sends
 * `"qualities": null` (and can null other defaulted fields) for remux items;
 * without coercion kotlinx throws "Expected '[' but had 'n'" and the whole
 * PlayInfo (and similar) responses fail to deserialize — coercion maps a null
 * onto the property's default (emptyList()) instead.
 */
internal val ChinoJson: Json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

/**
 * How the app talks to chino-api — the app's client and the tests' FakeServer
 * alike: JSON as chino-api writes it ([ChinoJson]), the bearer of the
 * account each request was made for, through a renewal and its retry
 * ([bearerOfTheCallsAccount]: [account] the one signed in now, [tokenOf] and
 * [renewedAfter] an account's own tokens, [onTheDevice] whether it is still
 * on this device), requests relative to [apiBaseUrl], and every non-2xx answer an [ApiStatusException] with the
 * server's message. Ktor installs the response check before that bearer's
 * plugin, so it sees the answer after a renewed token's retry: a 401 the
 * renewal fixes is no error. Every 2xx answer is the server reached
 * ([onAnswered]). A 401 `account_deleted` is never renewed: it goes to
 * [onAccountDeleted] with the bearer the request went out with, before the
 * caller has the error.
 */
internal fun HttpClientConfig<*>.chinoApiClient(
    apiBaseUrl: String,
    account: () -> String? = { null },
    tokenOf: suspend (accountId: String) -> String? = { null },
    renewedAfter: suspend (accountId: String, refused: String) -> String? = { _, _ -> null },
    onTheDevice: (accountId: String) -> Boolean = { true },
    onAnswered: () -> Unit = {},
    onAccountDeleted: (bearer: String) -> Unit = {},
) {
    install(ContentNegotiation) { json(ChinoJson) }
    apiTimeouts()
    bearerOfTheCallsAccount(account, tokenOf, renewedAfter, onTheDevice)
    HttpResponseValidator {
        validateResponse { response ->
            if (!response.status.isSuccess()) {
                val e = response.apiStatusException()
                // The account the request went out for is signed out on this
                // phone: the one whose bearer it carried.
                if (e.accountDeleted) {
                    response.call.request.headers[HttpHeaders.Authorization]?.removePrefix("Bearer ")?.let(onAccountDeleted)
                }
                throw e
            }
            onAnswered()
        }
    }
    defaultRequest {
        url.takeFrom(URLBuilder().takeFrom(apiBaseUrl))
    }
}

/** An API call's time to reach the server, and the longest it may wait for
 *  the next byte of the answer ([apiTimeouts]). */
internal const val API_CONNECT_TIMEOUT_MS = 5_000L
internal const val API_SOCKET_TIMEOUT_MS = 8_000L

/** The longest the app waits for a whole answer of the sign-in service. */
private const val SIGN_IN_ANSWER_MS = 60_000L

/**
 * Explicit timeouts for an API client, the same on Android and iOS: 5 s to
 * connect, 8 s without a byte of the answer. Without them a server that holds
 * a call up held the app for the platform's default - OkHttp's 10 s read
 * timeout, NSURLSession's 60 s. Streams and segments keep the players' own
 * policy: Media3's client and AVPlayer fetch them, not this one.
 */
internal fun HttpClientConfig<*>.apiTimeouts() {
    install(HttpTimeout) {
        connectTimeoutMillis = API_CONNECT_TIMEOUT_MS
        socketTimeoutMillis = API_SOCKET_TIMEOUT_MS
    }
}

/**
 * Puts the client on the connections the app streams over, where the
 * platform's player shares its client's: Android's one OkHttp connection
 * pool, the API's, the player's and Zap's alike, so the player's first
 * request goes over a connection the API calls just used - a fresh one to
 * the same server cost the player about a second each time it opened. iOS
 * leaves the engine as it is: AVPlayer fetches on its own stack.
 */
internal expect fun HttpClientEngineConfig.shareConnections()

/**
 * The engine reads any Retry-After without ending the app: Android's OkHttp
 * would on a number of seconds it can't hold (ReadableRetryAfter). Every
 * client of the app has it - those on the shared connections by
 * [shareConnections], the others by this.
 */
internal expect fun HttpClientEngineConfig.readableRetryAfter()

/**
 * The engine follows no redirect of its own: Android's OkHttp would, on the
 * shared connections ([shareConnections]), with the request's headers. iOS's
 * engine hands every redirect to Ktor, which [HttpClientFactory.createContributions]
 * tells to follow none.
 */
internal expect fun HttpClientEngineConfig.followNoRedirects()

/** How the contributions client talks, whatever its engine: no redirect
 *  followed, and every status an answer ([HttpClientFactory.createContributions]).
 *  Every 2xx answer is the server reached ([onAnswered]), as the API
 *  client's are. */
internal fun HttpClientConfig<*>.contributionsClient(onAnswered: () -> Unit = {}) {
    followRedirects = false
    expectSuccess = false
    apiTimeouts()
    HttpResponseValidator {
        validateResponse { response -> if (response.status.isSuccess()) onAnswered() }
    }
}

/** What a client logs of its requests: nothing outside a beta build, and no
 *  link's signature in one. */
internal fun HttpClientConfig<*>.requestLog(beta: Boolean, sink: Logger = Logger.DEFAULT) {
    install(Logging) {
        logger = object : Logger {
            override fun log(message: String) = sink.log(withoutPasses(message))
        }
        level = if (beta) LogLevel.INFO else LogLevel.NONE
        // A press on "wrong movie" is logged nowhere: its link names the
        // title (6.C31).
        filter { it.url.pathSegments.lastOrNull() != "wrong" }
    }
}

object HttpClientFactory {
    /** Authenticated client used for every chino-api call. Each call is the
     *  account's signed in as it is made ([account]), or the one its
     *  coroutine is for ([callsOf]), and [tokenManager] gives that account's
     *  own tokens.
     *  [onAnswered]: a call had its answer, a 2xx - the server is reached. */
    fun create(
        config: AppConfig,
        tokenManager: TokenManager,
        account: () -> String?,
        onAnswered: () -> Unit = {},
        onAccountDeleted: (bearer: String) -> Unit = {},
    ): HttpClient = HttpClient {
        // On the connections the player streams over, so its first request
        // to the server goes over one these calls just used (shareConnections).
        engine { shareConnections() }
        chinoApiClient(
            apiBaseUrl = config.apiBaseUrl,
            account = account,
            tokenOf = tokenManager::validAccessTokenOf,
            renewedAfter = tokenManager::renewedAfter,
            onTheDevice = tokenManager::holds,
            onAnswered = onAnswered,
            onAccountDeleted = onAccountDeleted,
        )
        requestLog(config.isBeta)
    }

    /** Bare unauthenticated client for the first-run server probe
     *  ([cloud.nalet.chino.mobile.data.ServerBootstrap] + [cloud.nalet.chino.mobile.data.auth.OidcDiscovery]).
     *  Built WITHOUT an [AppConfig] because at probe time no server is
     *  configured yet — the user-entered URL is the only input. Logging is on
     *  so probe failures are visible in beta logcat. JSON content negotiation
     *  is installed so callers can decode /api/healthz + /api/config + the
     *  .well-known docs; non-2xx responses are surfaced to the caller (the
     *  probe maps them onto its sealed failure kinds). */
    fun createProbe(): HttpClient = HttpClient {
        engine { readableRetryAfter() }
        install(ContentNegotiation) { json(ChinoJson) }
        install(Logging) { level = LogLevel.INFO }
        // Bound the first-run probe so a wrong host/port (firewalled IP, typo)
        // fails the Add-Server attempt in seconds instead of hanging on the
        // platform default socket timeout. Connect timeout is short (6s) because
        // probe() now tries up to TWO candidates (https then http) for a bare
        // host — two 6s connects keep an unreachable address under ~12s total
        // rather than ~20s.
        install(HttpTimeout) {
            connectTimeoutMillis = 6_000
            requestTimeoutMillis = 15_000
        }
    }

    /**
     * The client of portal-api's contribution routes
     * ([cloud.nalet.chino.mobile.data.addons.ContributionsHttp]): it carries
     * the bearer each call is given and nothing of its own, follows no
     * redirect - neither Ktor's nor the engine's own - and throws on no
     * status: a 3xx, a 4xx and a 5xx are answers the caller reads. Every
     * 2xx is the server reached ([onAnswered]), as with [create].
     */
    fun createContributions(onAnswered: () -> Unit = {}): HttpClient = HttpClient {
        engine {
            shareConnections()
            followNoRedirects()
        }
        contributionsClient(onAnswered)
    }

    /** Unauthenticated client used by [cloud.nalet.chino.mobile.data.auth.OidcDeviceClient]
     *  for the Keycloak device/token/userinfo endpoints. We can't share the
     *  authenticated client there because it would attach a
     *  Bearer header to the unauthenticated token-exchange call, which
     *  Keycloak rejects with `unauthorized_client`. */
    fun createUnauthenticated(config: AppConfig): HttpClient = HttpClient {
        engine { readableRetryAfter() }
        install(ContentNegotiation) { json(ChinoJson) }
        // Every API call waits on it when the bearer is renewed: the API's
        // budget.
        apiTimeouts()
        // A renewal runs to its end whoever stops waiting (TokenManager):
        // one with no end - a name that doesn't resolve, an answer a byte at
        // a time - is given up here, or every later one would wait on it.
        install(HttpTimeout) { requestTimeoutMillis = SIGN_IN_ANSWER_MS }
        requestLog(config.isBeta)
    }
}

/** A request that carries an account's own bearer ([asAccount]): the client
 *  neither replaces nor renews it. */
internal val AccountBearer = io.ktor.util.AttributeKey<String>("chino-account-bearer")

/** Keeps no answer on disk: no HTTP cache under the engine - an addon's
 *  pictures, sealed for a person for 24 h, leave nothing behind. */
internal expect fun HttpClientEngineConfig.keepNothingOnDisk()
