package cloud.nalet.chino.mobile.data.auth

import cloud.nalet.chino.mobile.currentTimeMillis
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.fromHttpToGmtDate
import io.ktor.http.parameters
import kotlinx.io.IOException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The OIDC token and userinfo calls the app makes itself: the Authorization
 * Code + PKCE exchange (iOS; Android's AppAuth does its own), the silent
 * refresh, and the userinfo lookup after a sign-in.
 *
 * The name is historical: this began as an RFC 8628 device-flow client.
 * Sign-in has since moved to the platform browser (SignInLauncher), and the
 * device flow went with it.
 */
class OidcDeviceClient(
    private val http: HttpClient,
    private val tokenEndpoint: String,
    private val userinfoEndpoint: String,
    private val clientId: String,
    /** Between renewals the sign-in service gives no answer to. */
    private val pauses: RenewalPauses = RenewalPauses(),
) {
    /**
     * Builds the standard Keycloak openid-connect endpoint paths from a realm
     * issuer. Used as the fallback when OIDC discovery hasn't populated the
     * endpoint set (e.g. a seeded build-default server) — preserves the
     * original baked-in behaviour. The discovered-endpoint primary ctor keeps
     * the client neutral against any compliant OIDC provider, not just Keycloak.
     */
    constructor(http: HttpClient, issuer: String, clientId: String) : this(
        http = http,
        tokenEndpoint = "$issuer/protocol/openid-connect/token",
        userinfoEndpoint = "$issuer/protocol/openid-connect/userinfo",
        clientId = clientId,
    )

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * OAuth 2.0 Authorization Code + PKCE token exchange. Trades the `code`
     * returned on the redirect (captured by the platform in-app browser —
     * iOS ASWebAuthenticationSession) for tokens, proving possession of the
     * PKCE `code_verifier`. Public client, so no client secret: Keycloak's
     * `chino` client is configured as public + PKCE-required.
     *
     * The Android path uses AppAuth's own performTokenRequest instead; this
     * is the iOS counterpart, sharing the same discovered [tokenEndpoint] +
     * [clientId] so both platforms hit an identical exchange. [redirectUri]
     * must byte-match the one sent on the authorize request (and registered
     * on the OIDC client) or Keycloak rejects with invalid_grant.
     */
    suspend fun exchangeAuthorizationCode(
        code: String,
        codeVerifier: String,
        redirectUri: String,
    ): Tokens {
        val response = http.submitForm(
            url = tokenEndpoint,
            formParameters = parameters {
                append("client_id", clientId)
                append("grant_type", "authorization_code")
                append("code", code)
                append("code_verifier", codeVerifier)
                append("redirect_uri", redirectUri)
            },
        )
        if (response.status.value !in 200..299) {
            // The status and the OAuth error code, never the body: the
            // sign-in screen shows these words and telemetry carries them.
            val errorCode = oauthError(response.bodyAsText())?.takeIf { ERROR_CODE.matches(it) }
            error(listOfNotNull("Code exchange failed: HTTP ${response.status.value}", errorCode).joinToString(" "))
        }
        val text = response.bodyAsText()
        // The decoder's own words quote the answer, the tokens in it with
        // them: neither said nor kept as the cause.
        val tok = readableTokens(text)
            ?: error("Code exchange failed: HTTP ${response.status.value} without readable tokens")
        return Tokens(
            accessToken = tok.accessToken,
            refreshToken = tok.refreshToken,
            expiresAtEpochMillis = currentTimeMillis() + tok.expiresIn * 1000L,
        )
    }

    /**
     * Silent renew via refresh_token. Called from [TokenManager] when the
     * cached access token is within REFRESH_SLACK_MS of expiry OR after a
     * 401.
     *
     * Null only where the sign-in service refuses the grant - a 400 or a 401
     * whose OAuth error is `invalid_grant` ([refusesTheGrant]): the refresh
     * token no longer holds, and the person signs in again.
     *
     * Every other answer that carries no tokens throws [SignInNotAnswered],
     * an IOException, as a call that got no answer throws one: a 5xx - a
     * gateway answers 502, 503 or 504 while the sign-in service restarts -,
     * a 408, a 429, a success that is no token response - a page something
     * on the way put in its place -, and any other status, a 400 or a 401 of
     * another error among them (issue 92). None of them says anything of the
     * refresh token, which still holds once the sign-in service answers
     * again: the account stays signed in, the call that needed the renewal
     * fails as one that did not reach the server, and it is tried again after
     * pauses that grow ([RenewalPauses]) (issue 20). A
     * sign-out for them would cost the person a sign-in in the browser for an
     * outage that passes by itself.
     */
    suspend fun refresh(refreshToken: String): Tokens? = pauses.renewal(of = refreshToken) { send(refreshToken) }

    /** One renewal with [refreshToken], sent now ([refresh]). */
    private suspend fun send(refreshToken: String): Tokens? {
        val response = http.submitForm(
            url = tokenEndpoint,
            formParameters = parameters {
                append("client_id", clientId)
                append("grant_type", "refresh_token")
                append("refresh_token", refreshToken)
            },
        )
        val status = response.status.value
        val text = response.bodyAsText()
        val retryAfter = retryAfter(response.headers[HttpHeaders.RetryAfter])
        if (status !in 200..299) {
            if (refusesTheGrant(status, text)) return null
            throw SignInNotAnswered(
                "the sign-in service answered HTTP $status, which refuses no grant",
                retryAfter,
                aboutService = status in SERVICE_STATUSES,
            )
        }
        val tok = readableTokens(text)
            ?: throw SignInNotAnswered("the sign-in service's HTTP $status carries no tokens", retryAfter)
        return Tokens(
            accessToken = tok.accessToken,
            // Keycloak omits refresh_token on renewal when refresh-rotation
            // is off — keep the existing one in that case so the next call
            // can still renew.
            refreshToken = tok.refreshToken ?: refreshToken,
            expiresAtEpochMillis = currentTimeMillis() + tok.expiresIn * 1000L,
        )
    }

    /** The time a Retry-After header [value] names, from now: seconds or an
     *  HTTP date (RFC 9110, section 10.2.3). Null where it names none: 0, a
     *  number below it and a date not in the future are no time either. */
    private fun retryAfter(value: String?): Duration? {
        val named = value?.trim() ?: return null
        named.toLongOrNull()?.let { return if (it > 0) it.seconds else null }
        val at = runCatching { named.fromHttpToGmtDate().timestamp }.getOrNull() ?: return null
        return (at - currentTimeMillis()).takeIf { it > 0 }?.milliseconds
    }

    /** The tokens a success of the token endpoint carries: null where [text]
     *  is no token response, or its access token is empty. An empty refresh
     *  token is none. */
    private fun readableTokens(text: String): TokenResponse? =
        runCatching { json.decodeFromString(TokenResponse.serializer(), text) }.getOrNull()
            ?.takeIf { it.accessToken.isNotBlank() }
            ?.let { it.copy(refreshToken = it.refreshToken?.takeIf(String::isNotBlank)) }

    /** Whether the token endpoint's answer [status] with [text] says the
     *  refresh token no longer holds: the OAuth error `invalid_grant` (RFC
     *  6749, section 5.2), with a 400 or a 401. Either without that error -
     *  another error, `invalid_client` say, or a page of something on the
     *  way - refuses nothing. */
    private fun refusesTheGrant(status: Int, text: String): Boolean =
        (status == 400 || status == 401) && oauthError(text) == "invalid_grant"

    /** The OAuth error [text] names, where it is such an answer. */
    private fun oauthError(text: String): String? =
        runCatching { json.decodeFromString(OauthError.serializer(), text) }.getOrNull()?.error

    /** Userinfo lookup — used to populate the Account row after a fresh
     *  sign-in (sub → account id, name → displayName, email → the
     *  avatar's colour). */
    suspend fun fetchUserInfo(accessToken: String): UserInfo? {
        val response = http.get(userinfoEndpoint) {
            header("Authorization", "Bearer $accessToken")
        }
        if (response.status.value !in 200..299) return null
        return runCatching {
            json.decodeFromString(UserInfo.serializer(), response.bodyAsText())
        }.getOrNull()
    }
}

@Serializable
data class UserInfo(
    val sub: String,
    val name: String? = null,
    @SerialName("preferred_username") val preferredUsername: String? = null,
    val email: String? = null,
    @SerialName("given_name") val givenName: String? = null,
    @SerialName("family_name") val familyName: String? = null,
) {
    /** Best-effort human label: name → preferred_username → email local-part → sub. */
    fun bestDisplayName(): String =
        name?.takeIf { it.isNotBlank() }
            ?: preferredUsername?.takeIf { it.isNotBlank() }
            ?: email?.substringBefore('@')?.takeIf { it.isNotBlank() }
            ?: sub
}

// Wall-clock epoch ms. Defined as expect/actual in Platform.kt because Kotlin 2.1's
// kotlin.time.Clock isn't stable across all KMP targets yet.

@Serializable
private data class TokenResponse(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long = 0L,
    @SerialName("token_type") val tokenType: String = "Bearer",
)

/** What an OAuth error code is written as (RFC 6749, section 5.2): anything
 *  else in its place is not repeated. */
private val ERROR_CODE = Regex("[a-z_]{1,64}")

/** An OAuth error answer of the token endpoint (RFC 6749, section 5.2). */
@Serializable
private data class OauthError(val error: String)

/**
 * A renewal the sign-in service gave no answer about the sign-in to: a
 * server error, a timeout, too many requests, a success without tokens - any
 * answer but its refusal of the grant ([OidcDeviceClient.refresh]). An
 * IOException, as a call that got no answer at all throws: the screens say
 * "Can't reach the server.", the app's background scopes take it as no
 * answer, and the account stays signed in.
 */
class SignInNotAnswered(
    message: String,
    /** The time the sign-in service named before the next try (Retry-After). */
    val retryAfter: Duration? = null,
    /** It says nothing of the one sign-in that asked - a status of the
     *  service as a whole, a page in its answer's place ([RenewalPauses]). */
    val aboutService: Boolean = true,
) : IOException(message)

/** The statuses that are about the sign-in service, whoever asks
 *  ([SignInNotAnswered.aboutService]). */
private val SERVICE_STATUSES = setOf(408, 429, 502, 503, 504)
