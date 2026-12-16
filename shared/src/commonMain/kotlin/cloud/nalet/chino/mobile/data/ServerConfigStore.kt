package cloud.nalet.chino.mobile.data

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The server this client is connected to. For the neutral self-host client
 * the user enters their own server URL on first run and the OIDC config is
 * discovered from it ([ServerBootstrap]); the build-flavor values become only
 * the prefilled Add-Server default + an in-memory fallback.
 *
 * baseUrl / issuer / clientId are NOT secrets (tokens live in [AccountStore]),
 * so the same plaintext-but-sandboxed storage the AccountStore uses (DataStore
 * Preferences on Android, NSUserDefaults on iOS) is fine here too. The
 * discovered endpoints stay null until OIDC discovery has run; when null,
 * [cloud.nalet.chino.mobile.data.auth.OidcDeviceClient] falls back to building
 * the Keycloak openid-connect endpoint paths from the issuer (the original
 * behaviour).
 *
 * Mirrors chino-androidtv's ServerConfig field-for-field so the two clients
 * are easy to reason about together.
 */
@Serializable
data class ServerConfig(
    @SerialName("base_url") val baseUrl: String,
    @SerialName("issuer") val issuer: String,
    @SerialName("client_id") val clientId: String,
    @SerialName("auth_endpoint") val authEndpoint: String? = null,
    @SerialName("device_auth_endpoint") val deviceAuthEndpoint: String? = null,
    @SerialName("token_endpoint") val tokenEndpoint: String? = null,
    @SerialName("userinfo_endpoint") val userinfoEndpoint: String? = null,
) {
    val isConfigured: Boolean get() = baseUrl.isNotBlank()
}

/** Persisted blob — accounts the stored [ServerConfig] (or null when none
 *  connected yet) plus the most-recently-connected server URLs (newest first,
 *  max 5) for the Add-Server quick-connect list. Public visibility because
 *  [BaseServerConfigStore]'s protected read/write helpers reference it and the
 *  per-platform actuals live in a different module dir. */
@Serializable
data class ServerConfigBlob(
    @SerialName("config") val config: ServerConfig? = null,
    @SerialName("recents") val recents: List<String> = emptyList(),
    /** The subtitle languages the connected server named last
     *  ([ServerConfigStore.subtitleLanguagesBlocking]). */
    @SerialName("subtitle_languages") val subtitleLanguages: KeptSubtitleLanguages? = null,
    /** Separate movies and shows of the connected server's accounts, as it
     *  last answered for each ([ServerConfigStore.watchlistByKindBlocking]). */
    @SerialName("watchlist_by_kind") val watchlistByKind: KeptAccountChoices? = null,
    /** The rows of home the connected server's accounts switched off, as it
     *  last answered for each ([ServerConfigStore.homeRowsHiddenBlocking]). */
    @SerialName("home_rows_hidden") val homeRowsHidden: KeptAccountRows? = null,
    /** What the connected server said of its features the last time it
     *  answered /api/config ([ServerConfigStore.watchlistKindsBlocking]). */
    @SerialName("features") val features: KeptServerFeatures? = null,
    /** The list of what the server's addons add, of one server and one
     *  account: the one connected and signed in when it was answered
     *  ([ServerConfigStore.contributionsBlocking]). */
    @SerialName("contributions") val contributions: KeptContributions? = null,
)

/** The list of what the server at [baseUrl]'s addons add for the account
 *  [accountId], as it was answered - its ETag ([tag]) and its body - kept so
 *  that it is drawn at once while it is asked again. Every field has a
 *  default, as [KeptServerFeatures]' do. */
@Serializable
data class KeptContributions(
    @SerialName("base_url") val baseUrl: String = "",
    @SerialName("account") val accountId: String = "",
    @SerialName("tag") val tag: String = "",
    @SerialName("body") val body: String = "",
)

/** What the server at [baseUrl] said of its features the last time it
 *  answered /api/config: [watchlistKinds], features.watchlist_kinds. Every
 *  field has a default: a blob written before a field was added, or with one
 *  missing, still reads, the server's address and the rest of it with it. */
@Serializable
data class KeptServerFeatures(
    @SerialName("base_url") val baseUrl: String = "",
    @SerialName("watchlist_kinds") val watchlistKinds: Boolean = false,
)

/** Each account's Separate movies and shows as the server at [baseUrl]
 *  last answered it, by the account's id. Every field has a default, as
 *  [KeptServerFeatures]' do. */
@Serializable
data class KeptAccountChoices(
    @SerialName("base_url") val baseUrl: String = "",
    @SerialName("accounts") val accounts: Map<String, Boolean> = emptyMap(),
)

/** Each account's rows of home switched off as the server at [baseUrl] last
 *  answered them, by the account's id. */
@Serializable
data class KeptAccountRows(
    @SerialName("base_url") val baseUrl: String = "",
    @SerialName("accounts") val accounts: Map<String, List<String>> = emptyMap(),
)

/** The subtitle languages a server named (GET /subtitles/languages), kept
 *  with the server they are of. */
@Serializable
data class KeptSubtitleLanguages(
    @SerialName("base_url") val baseUrl: String,
    @SerialName("languages") val languages: List<String>,
)

/**
 * Platform-agnostic interface for the connected-server config. Concrete
 * storage is per-platform (Android DataStore Preferences, iOS NSUserDefaults)
 * — the SAME split as [AccountStore]. Wired into [AppContainer] via
 * [PlatformServerConfigStoreFactory].
 */
interface ServerConfigStore {
    /** Hot flow of the stored config; emits null when no server connected. */
    val config: Flow<ServerConfig?>

    /** The stored config, or null when no server has been connected yet
     *  (a fresh neutral install before Add-Server). */
    suspend fun current(): ServerConfig?

    /** Blocking read of the stored config (null if no server connected yet).
     *  Runs once while the lazy AppContainer graph materialises off the main
     *  thread; mirrors [AccountStore.snapshotBlocking]. Does NOT persist a
     *  default — seeding existing installs is the boot gate's job. */
    fun currentBlocking(): ServerConfig?

    /** Most-recently-connected server URLs (newest first, max 5). */
    suspend fun recents(): List<String>

    suspend fun addRecent(url: String)

    suspend fun save(config: ServerConfig)

    /** Forgets the connected server — used by Settings "Change server". */
    suspend fun clear()

    /** The subtitle languages the server at [baseUrl] named the last time it
     *  answered (GET /subtitles/languages) - none where it names none - kept
     *  so that a title played from the phone has its menu as online, with no
     *  server to ask; null where it never answered. */
    fun subtitleLanguagesBlocking(baseUrl: String): List<String>? = null

    /** Keeps what the server at [baseUrl] named ([subtitleLanguagesBlocking]):
     *  one server's, the one connected. */
    suspend fun saveSubtitleLanguages(baseUrl: String, languages: List<String>) {}

    /** Separate movies and shows of [accountId] on the server at [baseUrl],
     *  as that server last answered it - read or saved - kept so that the
     *  switch shows it while it is read again, and where it couldn't be; null
     *  where the server never answered it for that account. A copy of the
     *  account's choice, which the server keeps (change 16.C25). */
    fun watchlistByKindBlocking(baseUrl: String, accountId: String): Boolean? = null

    /** Keeps what the server at [baseUrl] answered for [accountId]
     *  ([watchlistByKindBlocking]); [on] null forgets it. */
    suspend fun saveWatchlistByKind(baseUrl: String, accountId: String, on: Boolean?) {}

    /** The ids of the rows of home [accountId] switched off on the server at
     *  [baseUrl], as it last answered them (change 16.C28); null where it
     *  never did for that account. */
    fun homeRowsHiddenBlocking(baseUrl: String, accountId: String): List<String>? = null

    /** Keeps what the server at [baseUrl] answered for [accountId]
     *  ([homeRowsHiddenBlocking]); [hidden] null forgets it. */
    suspend fun saveHomeRowsHidden(baseUrl: String, accountId: String, hidden: List<String>?) {}

    /** Whether the server at [baseUrl] said, the last time it answered
     *  /api/config, that it keeps Separate movies and shows and fills a list
     *  by kind (features.watchlist_kinds) - kept so that settings and the
     *  watchlist know it from their first frame after a start, before the
     *  server answers again, and where it doesn't; null where it never
     *  answered. Another server saved, or the server forgotten, takes it
     *  with it. */
    fun watchlistKindsBlocking(baseUrl: String): Boolean? = null

    /** Keeps what the server at [baseUrl] said ([watchlistKindsBlocking]):
     *  one server's, the one connected. */
    suspend fun saveWatchlistKinds(baseUrl: String, on: Boolean) {}

    /** The one list of what a server's addons add the phone keeps, of
     *  whichever server and account it was answered for; null for none.
     *  Another server saved, or the server forgotten, takes it with it. */
    fun contributionsBlocking(): KeptContributions? = null

    /** Keeps [kept] in the place of any other list; null drops the one kept. */
    suspend fun saveContributions(kept: KeptContributions?) {}
}

/** Per-platform factory — Android gives us a Context, iOS gives us a suite
 *  name (mirrors [PlatformAccountStoreFactory]'s split). The host app wires
 *  the right constructor at startup. */
expect class PlatformServerConfigStoreFactory {
    fun create(): ServerConfigStore
}
