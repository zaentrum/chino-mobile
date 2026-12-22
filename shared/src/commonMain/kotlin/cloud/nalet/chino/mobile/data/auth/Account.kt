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
    /** Whether the account has a code (the account lock), as the server
     *  last said it when asked as this account (`GET /api/v1/me`); null
     *  while it was never asked; true after a change of the code the server
     *  answered neither to nor asked again, until it is asked. Kept for when
     *  the server can't be reached:
     *  an account whose last answer said it has a code can't be chosen
     *  then (the specification, chino, section 3.5.5). Never the code. */
    @SerialName("lock_set") val lockSet: Boolean? = null,
    /** Whether the account has a rating cap, as the server last said it
     *  (`rights.maxRating`); null while it was never asked, or where the
     *  server says nothing of rights. Never read from a token. */
    @SerialName("capped") val capped: Boolean? = null,
    /** Whether the account's rights are limited otherwise than by a rating
     *  cap - a list of libraries, downloads off - as the server last said;
     *  null while never asked. */
    @SerialName("limited") val limited: Boolean? = null,
    /** Whether this device asked the account's person once to set a code
     *  (the specification, chino, section 3.5.6): asked once, whatever the
     *  answer. */
    @SerialName("asked_for_code") val askedForCode: Boolean = false,
)

/** Persisted blob — public visibility because [BaseAccountStore]'s
 *  protected read/write helpers reference it, and the Android/iOS actuals
 *  live in a different file. */
@Serializable
data class AccountStoreBlob(
    @SerialName("accounts") val accounts: List<Account> = emptyList(),
    @SerialName("active_id") val activeId: String? = null,
    /** The app's installation id ([AccountStore.installationId]): made once,
     *  kept through every sign-out and change of server. */
    @SerialName("installation_id") val installationId: String? = null,
    /** The account that was opened without the server's word on its code
     *  (change 3.C16), while it is the active one: kept on the device, so
     *  that a start of the app doesn't lose it. */
    @SerialName("open_without_its_code") val openWithoutItsCode: String? = null,
    /** The account who's watching stands alone before, while it is the
     *  active one: it stays that - a cast and a download go on - and is not
     *  open until an account is opened. Kept on the device, as the next
     *  start asks too. */
    @SerialName("behind_whos_watching") val behindWhosWatching: String? = null,
)
