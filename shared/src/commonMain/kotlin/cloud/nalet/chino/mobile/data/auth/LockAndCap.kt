package cloud.nalet.chino.mobile.data.auth

import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.model.Me
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What the server said of an account's code and its rating cap. */
data class LockAndCap(
    /** The account has a code. */
    val lockSet: Boolean,
    /** The account has a rating cap; null where the server says nothing of
     *  rights (one older than them). */
    val capped: Boolean?,
    /** The server keeps codes: false for a chino-api older than the lock,
     *  whose answer says nothing of one. */
    val keepsCodes: Boolean = true,
)

/** What [learnLockAndCap] learned: the answer, or why there is none. */
sealed interface Learned {
    data class Answer(val lockAndCap: LockAndCap) : Learned

    /** The server didn't answer, or failed: what was kept stands. */
    data object NoAnswer : Learned

    /** The account's sign-in is refused, or it has none left to renew. */
    data object SignInRefused : Learned
}

/**
 * Asks the server, as [accountId] - with its own token, renewed where it
 * must be, whoever is signed in - whether the account has a code and a
 * rating cap (`GET /api/v1/me`), and keeps the answer with the account for
 * when the server can't be reached (people.md, In the apps). A server older
 * than the lock says nothing of a code: none, then. Where no answer came
 * within [LOCK_ANSWER_MS], what was kept stands.
 */
suspend fun AppContainer.learnLockAndCap(accountId: String): Learned {
    val me = when (val asked = withinTheLimit(LOCK_ANSWER_MS) { askAs(accountId) } ?: Asked.Not(Learned.NoAnswer)) {
        is Asked.Not -> return asked.learned
        is Asked.Got -> asked.me
    }
    // An answer for another account than asked is no answer for this one.
    if (me.sub != accountId) return Learned.NoAnswer
    val learned = LockAndCap(lockSet = me.lock?.set == true, capped = me.rights?.let { it.maxRating != null }, keepsCodes = me.lock != null)
    val limited = me.rights?.let { it.libraries != null || it.downloads == false }
    accountStore.keepLockAndCap(accountId, learned.lockSet, learned.capped, limited)
    return Learned.Answer(learned)
}

/**
 * How long the app waits for the server's word on an account's code - the
 * token renewed where it must be and the server's answer together, or a
 * code set - before it counts as no answer: the state "without the server"
 * of the specification (chino, section 3.5.5). A code typed to open an
 * account has one limit of its own for the whole unlock. The API client's
 * own limits bound the wait for a connection and for each byte, not a name
 * the network doesn't resolve or an answer that comes a byte at a time.
 */
const val LOCK_ANSWER_MS: Long = 10_000L

/** What [block] came to within [limitMs], or null past it: the limit on a
 *  question of the account lock, counted on [AppContainer.limitsOn]. */
internal suspend fun <T> AppContainer.withinTheLimit(limitMs: Long, block: suspend () -> T): T? =
    withContext(limitsOn) { withTimeoutOrNull(limitMs) { block() } }

/** What `GET /api/v1/me` as [accountId] came to: its answer, or why none. */
private sealed interface Asked {
    data class Got(val me: Me) : Asked

    data class Not(val learned: Learned) : Asked
}

private suspend fun AppContainer.askAs(accountId: String): Asked {
    val bearer = try {
        tokenManager.validAccessTokenOf(accountId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return Asked.Not(Learned.NoAnswer)
    } ?: return Asked.Not(Learned.SignInRefused)
    return try {
        Asked.Got(chinoApi.me(bearer))
    } catch (e: CancellationException) {
        throw e
    } catch (e: ApiStatusException) {
        Asked.Not(if (e.status == 401) Learned.SignInRefused else Learned.NoAnswer)
    } catch (e: Exception) {
        Asked.Not(Learned.NoAnswer)
    }
}
