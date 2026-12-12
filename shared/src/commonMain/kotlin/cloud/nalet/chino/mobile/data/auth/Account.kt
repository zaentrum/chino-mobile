package cloud.nalet.chino.mobile.data.auth

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A single signed-in OIDC user. `id` is the Keycloak `sub` claim — stable
 * across logins for the same user so signing in again on an existing
 * account updates the tokens in place rather than creating a duplicate row
 * in the picker.
 *
 * `email` also picks the avatar's colour, here on the phone: it is sent
 * nowhere for that. Empty string means "no email claim" — the colour then
 * comes from the name.
 *
 * Mirrors chino-androidtv's Account so the two clients can share account
 * concepts in design discussions; the storage layer underneath is necessarily
 * platform-specific (DataStore Preferences on Android, NSUserDefaults on
 * iOS — both flagged for pre-prod hardening to EncryptedSharedPreferences /
 * Keychain respectively).
 */
@Serializable
data class Account(
    val id: String,
    val displayName: String,
    val email: String,
    val accessToken: String,
    val refreshToken: String?,
    val expiresAtEpochMillis: Long,
    val lastUsedAt: Long,
)

/** Persisted blob — public visibility because [BaseAccountStore]'s
 *  protected read/write helpers reference it, and the Android/iOS actuals
 *  live in a different file. */
@Serializable
data class AccountStoreBlob(
    @SerialName("accounts") val accounts: List<Account> = emptyList(),
    @SerialName("active_id") val activeId: String? = null,
)
