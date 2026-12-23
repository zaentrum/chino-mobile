package cloud.nalet.chino.mobile.data.auth

import cloud.nalet.chino.mobile.currentTimeMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile

/**
 * Owns the access/refresh-token lifecycle of the accounts on this device.
 *
 * Every question names its account, and the answer is that account's token
 * or none, whoever is signed in: a call keeps the account it was made for,
 * through a switch and a removal (data/api/CallAccount.kt).
 *
 * A renewal runs to its end once started, whoever stops waiting for it: the
 * sign-in service gives a new refresh token with each, so a renewal cut off
 * on the way back would take the sign-in with it.
 */
class TokenManager(
    private val accounts: AccountStore,
    private val oidc: OidcDeviceClient,
    /** The app's own: a renewal runs in it ([renewing]), so that a caller
     *  who is cancelled, or past its limit, ends its wait alone. */
    private val scope: CoroutineScope,
    /** Whether [accountId]'s token may be renewed: not while the account,
     *  which the server answered deleted, is on its way off this device. */
    private val mayRenew: (accountId: String) -> Boolean = { true },
) {
    private val mutex = Mutex()

    /** The tokens renewed here, the last [KEPT_RENEWED], each with the
     *  account it was for ([accountOf]). Written under [mutex]. */
    @Volatile
    private var renewedFrom: Map<String, String> = emptyMap()

    /** The refresh tokens the sign-in service refused for good
     *  (`invalid_grant`), the last [KEPT_REFUSED]: none is asked about again
     *  - many calls whose sign-in is over would each wait for the same no,
     *  and hold up another account's renewal meanwhile. A new sign-in brings
     *  a new one. Written under [mutex]. */
    @Volatile
    private var refusedForGood: Set<String> = emptySet()

    /** Whether [accountId] is on this device. */
    fun holds(accountId: String): Boolean = accounts.snapshotBlocking().accounts.any { it.id == accountId }

    /** The account on this device whose token [token] is, or was until it
     *  was renewed here: an answer to a request sent with a token renewed
     *  meanwhile still names its account. Null for none. */
    fun accountOf(token: String): String? =
        accounts.snapshotBlocking().accounts.firstOrNull { it.accessToken == token }?.id ?: renewedFrom[token]

    /** [accountId]'s own token, valid for at least [REFRESH_SLACK_MS] longer
     *  - renewed under the mutex where it must be - whoever is active: never
     *  another account's. One that may not be renewed ([mayRenew]), or whose
     *  renewal got no answer, has the token it holds as long as that is
     *  still valid ([renewedOrStillValid]). Null where the account isn't on
     *  this device, has no refresh token, or its renewal was refused; a
     *  renewal that got no answer throws once the token has run out. */
    suspend fun validAccessTokenOf(accountId: String): String? {
        val current = accounts.accounts.first().firstOrNull { it.id == accountId } ?: return null
        if (currentTimeMillis() < current.expiresAtEpochMillis - REFRESH_SLACK_MS) {
            return current.accessToken
        }
        if (current.refreshToken in refusedForGood) return null
        return renewing {
            val target = accounts.accounts.first().firstOrNull { it.id == accountId } ?: return@renewing null
            if (currentTimeMillis() < target.expiresAtEpochMillis - REFRESH_SLACK_MS) {
                return@renewing target.accessToken
            }
            renewedOrStillValid(target)
        }
    }

    /** [accountId]'s token after [refused] was refused (401): the one it holds
     *  now where another call renewed it meanwhile, else renewed under the
     *  mutex, however long it still runs - whoever is active, never another
     *  account's. Null where the account isn't on this device, has no
     *  refresh token, may not be renewed ([mayRenew]) or the renewal was
     *  refused; a renewal that got no answer - a server error of the sign-in
     *  service among them - throws. */
    suspend fun renewedAfter(accountId: String, refused: String): String? {
        val current = accounts.accounts.first().firstOrNull { it.id == accountId } ?: return null
        if (current.accessToken == refused && current.refreshToken in refusedForGood) return null
        return renewing {
            val target = accounts.accounts.first().firstOrNull { it.id == accountId } ?: return@renewing null
            if (target.accessToken != refused) return@renewing target.accessToken
            renew(target)
        }
    }

    /** [block] under [mutex], one renewal at a time, run in [scope]: a
     *  caller that stops waiting leaves it running, the lock with it. */
    private suspend fun <T> renewing(block: suspend () -> T): T = scope.async { mutex.withLock { block() } }.await()

    /** [target]'s token renewed ([renew]), ahead of its end: where the sign-in
     *  service gives no answer - also while a pause runs ([RenewalPauses]) -,
     *  the one it holds, while that one is still valid and its account is
     *  still on the device. The one it holds, too, where it may not be
     *  renewed ([mayRenew]). */
    private suspend fun renewedOrStillValid(target: Account): String? = try {
        if (mayRenew(target.id)) renew(target) else target.accessToken.takeIf { currentTimeMillis() < target.expiresAtEpochMillis }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Nor the token of an account that has left the device meanwhile.
        if (currentTimeMillis() >= target.expiresAtEpochMillis || accounts.accounts.first().none { it.id == target.id }) throw e
        target.accessToken
    }

    /** [target]'s token renewed and kept, under [mutex]; the one it replaces
     *  is remembered with its account ([accountOf]). Null where it may not be
     *  renewed ([mayRenew]), has no refresh token, or the renewal was
     *  refused. Kept only where the account still holds the refresh token
     *  renewed: after a sign-in made meanwhile that one's token is the
     *  answer - also where the renewal was refused, which says nothing of the
     *  new sign-in -, and none where the account has left the device. */
    private suspend fun renew(target: Account): String? {
        if (!mayRenew(target.id)) return null
        val rt = target.refreshToken ?: return null
        if (rt in refusedForGood) return null
        val refreshed = oidc.refresh(rt)
        if (refreshed == null) {
            refusedForGood = (refusedForGood - rt + rt).toList().takeLast(KEPT_REFUSED).toSet()
            return accounts.accounts.first().firstOrNull { it.id == target.id && it.refreshToken != rt }?.accessToken
        }
        renewedFrom = (renewedFrom - target.accessToken + (target.accessToken to target.id))
            .entries.toList().takeLast(KEPT_RENEWED).associate { it.key to it.value }
        accounts.updateTokensForBlocking(target.id, refreshed, replacing = rt)
        return accounts.accounts.first().firstOrNull { it.id == target.id }?.accessToken
    }

    companion object {
        // Refresh once we're within 60 s of expiry. Keycloak access tokens
        // default to 5 min so this is a comfortable margin.
        private const val REFRESH_SLACK_MS = 60_000L

        /** How many renewed tokens [accountOf] still knows: those of the
         *  requests that can be on their way as a token is renewed. */
        private const val KEPT_RENEWED = 16

        /** How many refused refresh tokens are remembered: more than there
         *  are accounts on a device. */
        private const val KEPT_REFUSED = 16
    }
}
