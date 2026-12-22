package cloud.nalet.chino.mobile.data.auth

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow

/**
 * Multi-account replacement for [TokenStore]. Persists a list of [Account]
 * records + the active account id, all in a single JSON blob.
 *
 * Mirrors chino-androidtv's AccountStore semantics so the two clients pick
 * the same start-destination heuristic ("zero accounts → auth, ≥2 accounts
 * → picker, 1 healthy account → library"). The interface is platform-
 * agnostic — concrete storage is per-platform:
 *
 *   Android — DataStore Preferences (single string entry, plaintext).
 *   iOS     — NSUserDefaults (single string entry, plaintext).
 *
 * Both are app-sandboxed and match the existing single-token TokenStore's
 * security level; pre-prod hardening to EncryptedSharedPreferences (Android)
 * + Keychain (iOS) is tracked in the shared module README.
 */
interface AccountStore {
    /** All known accounts, sorted by lastUsedAt DESC (most-recent first). */
    val accounts: Flow<List<Account>>
    val activeAccountId: Flow<String?>
    val activeAccount: Flow<Account?>

    /** Append a new account or update tokens of an existing one (matched by
     *  id), keeping what the server last said of its code and its cap where
     *  [account] says nothing of them. [setActive] makes it the active one at
     *  once: for a test's setup and the legacy migration only. In the app an
     *  account becomes the active one in one place, where the code is asked
     *  ([cloud.nalet.chino.mobile.ui.auth.openAccount], change 3.C20). */
    suspend fun addOrUpdate(account: Account, setActive: Boolean = false)

    /** Removes [id]. Where it was the active account, nobody is active after
     *  it: never the next account on the device (change 3.C20). The caller
     *  opens who's watching, or sign in where nobody is left. */
    suspend fun remove(id: String)

    /** Removes [id], an account the server deleted, and says which it was,
     *  under the store's own lock: [RemovedAccount.WasActive] - nobody is
     *  signed in after it, not the next account (who's watching follows) -
     *  or [RemovedAccount.WasOther]; null where it is not here. */
    suspend fun removeDeleted(id: String): RemovedAccount?

    /** Makes [id] the active account. Called by
     *  [cloud.nalet.chino.mobile.ui.auth.openAccount] alone, the one place
     *  where an account opens (change 3.C20). [withoutItsCode]: it opened
     *  without the server's word on its code (3.C16), and is kept so
     *  ([Snapshot.openWithoutItsCode]) until an account opens otherwise. */
    suspend fun setActive(id: String, withoutItsCode: Boolean = false)

    /** Keeps of [id], the account open now, that it is open without the
     *  server's word on its code: the app started without the server on it.
     *  Nothing where [id] isn't the active account. */
    suspend fun keepOpenWithoutItsCode(id: String)

    /** Keeps of the active account that who's watching stands alone before
     *  it: it stays the active one and is not open, until an account is
     *  opened ([setActive]). Nothing where nobody is active. */
    suspend fun keepBehindWhosWatching()

    /** Takes [keepBehindWhosWatching] and [keepOpenWithoutItsCode] back,
     *  where the active account is known to have no code: nothing is asked
     *  for it. */
    suspend fun forgetNotOpen()

    /** Whether the account open now was opened without the server's word on
     *  its code ([setActive], [keepOpenWithoutItsCode]). */
    val openWithoutItsCode: Flow<Boolean>

    /** Keeps what the server said, asked as [id], of the account's code and
     *  its rating cap ([Account.lockSet], [Account.capped]); nothing else of
     *  the account changes. Nothing where [id] isn't on the device. */
    suspend fun keepLockAndCap(id: String, lockSet: Boolean?, capped: Boolean?, limited: Boolean? = null)

    /** Keeps that this device asked [id]'s person to set a code
     *  ([Account.askedForCode]): it asks no more. */
    suspend fun markAskedForCode(id: String)

    /** The app's installation id: 16 random bytes as 32 lower-case hex
     *  digits, made the first time it is asked for and kept with the
     *  accounts, through every sign-out, removal and change of server. It is
     *  the `device` the account lock counts wrong tries by (people.md, What
     *  chino-api keeps and checks). */
    suspend fun installationId(): String

    /** Synchronous snapshot of the current state — used by the navigator on
     *  its very first composition to pick the right start destination
     *  without flickering through the auth screen for one frame. */
    fun snapshotBlocking(): Snapshot

    data class Snapshot(
        val accounts: List<Account>,
        val activeAccount: Account?,
        /** The account open now was opened without the server's word on its
         *  code. */
        val openWithoutItsCode: Boolean = false,
        /** Who's watching stands alone before the active account: it is not
         *  open ([keepBehindWhosWatching]). */
        val behindWhosWatching: Boolean = false,
    ) {
        /** No account is open with its code given or not needed: none is
         *  active, who's watching stands alone before the one that is, or it
         *  was opened without the server's word on its code. */
        val nobodyIsOpen: Boolean get() = activeAccount == null || behindWhosWatching || openWithoutItsCode
    }

    /** Ktor `Auth` plugin loadTokens hook — runs on dispatcher threads,
     *  blocking IO on the storage is fine here. */
    fun currentAccessTokenBlocking(): String?

    /** Replaces just the token fields on the named account; preserves
     *  displayName / email / id. Called by the token refresher after a
     *  silent renew — scoped by accountId rather than "active" because the
     *  user could have switched accounts in the picker mid-refresh, and a
     *  blind "write to active" would corrupt the new account's tokens with
     *  the old account's refreshed values. [replacing]: only where the
     *  account still holds that refresh token - none is written over a
     *  sign-in made meanwhile. An account no longer on the device is not
     *  brought back. */
    suspend fun updateTokensForBlocking(accountId: String, tokens: Tokens, replacing: String? = null)

    /** One-shot import from the legacy single-token [TokenStore] on first
     *  launch after the multi-account roll-out. Creates a single account
     *  with a synthetic id ("legacy") and the existing tokens; the next
     *  userinfo round-trip replaces the synthetic id with the real
     *  Keycloak sub. Idempotent: a second call with an empty source store
     *  is a no-op. */
    suspend fun migrateFromTokenStoreIfPresent(legacy: TokenStore)
}

/** [write], a change to the store: false where the phone couldn't keep it -
 *  its storage is full - and nothing changed. */
internal suspend fun keptOnThePhone(write: suspend () -> Unit): Boolean = try {
    write()
    true
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    false
}

/** What [AccountStore.removeDeleted] removed: the account signed in, or
 *  another one. */
enum class RemovedAccount { WasActive, WasOther }

/** Per-platform factory — Android gives us a Context, iOS gives us a suite
 *  name (mirrors PlatformTokenStoreFactory's split). The host app wires the
 *  right constructor at startup. */
expect class PlatformAccountStoreFactory {
    fun create(): AccountStore
}
