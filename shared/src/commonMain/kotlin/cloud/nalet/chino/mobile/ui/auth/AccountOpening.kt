package cloud.nalet.chino.mobile.ui.auth

import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.api.LockAnswer
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.Learned
import cloud.nalet.chino.mobile.data.auth.keptOnThePhone
import cloud.nalet.chino.mobile.data.auth.learnLockAndCap
import cloud.nalet.chino.mobile.ui.downloads.leaveCastingOf
import cloud.nalet.chino.mobile.ui.downloads.toItsEnd
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** How an account comes to be opened: each way one becomes the active
 *  account on this phone. */
enum class OpenedBy {
    /** Chosen on who's watching. */
    Pick,

    /** Signed in just now: the first sign-in, add account, sign in again.
     *  Where another account was on the phone, the password was asked
     *  ([asksForThePassword]), which stands in for the code. */
    SignIn,
}

/** What became of an account asked to open ([openAccount]). */
sealed interface Opening {
    /** It is the active account now. */
    data object Opened : Opening

    /** It has a code - or, while the server can't be reached, may have one -
     *  and nothing opened: the dialog asks for it ([unlockAccount]).
     *  [reachable] false: the server didn't answer; who's watching dims the
     *  account, "needs the server", and asks nothing: it can't be chosen
     *  without the server. */
    data class CodeAsked(val reachable: Boolean) : Opening

    /** Its sign-in is refused (chapter 17, 17.C11): it signs in again;
     *  nothing opened. */
    data object SignInRefused : Opening

    /** It is no longer on the phone. */
    data object NotHere : Opening

    /** The phone couldn't keep it as the open one - its storage is full:
     *  nothing opened. */
    data object NotKept : Opening
}

/** What the server answered to a code typed for an account ([unlockAccount]). */
sealed interface Unlock {
    /** The code was right, or the account has none: it is the active account. */
    data object Opened : Unlock

    /** Not the code; [triesLeft] before the tries stop. */
    data class Wrong(val triesLeft: Int) : Unlock

    /** No try is taken for [seconds]. */
    data class Locked(val seconds: Int) : Unlock

    /** Not 4 to 8 digits. */
    data object CodeForm : Unlock

    /** No answer, or an answer that opens nothing: the code stays in the
     *  field for try again. */
    data object NoAnswer : Unlock

    /** The account's sign-in is refused: it signs in again. */
    data object SignInRefused : Unlock
}

/**
 * The one place where an account becomes the active one on this phone
 * (changes 3.C16 and 3.C20 of the specification, chino, section 3.5.5): a
 * pick on who's watching and the end of a sign-in alike. Nothing else makes
 * an account the active one: when the open account goes - signed out,
 * removed, its sign-in refused - nobody is active after it, and the app
 * opens on who's watching, or on sign in where no account is left.
 *
 * A pick asks the server as [target] whether it has a code, however many
 * accounts the phone holds: none, it opens; one, nothing opens until
 * the server takes its code ([unlockAccount]). Without an answer the last
 * one kept with the account decides: no code, it opens; a code, or never
 * asked, it can't be chosen - but for the account open now where
 * [WITHOUT_THE_SERVER_THE_OPEN_ACCOUNT_STAYS], which is kept as open
 * without its code: the server's next answer sends the app to who's
 * watching ([WhosWatchingOnceTheServerAnswers]). Nothing is asked for the
 * account that is open on a phone that holds no other, nor for a sign-in,
 * which asked for the password. Where the phone can't keep it as the open
 * one, nothing opens ([Opening.NotKept]).
 *
 * The account casting until now stops as another opens, its last position
 * written first, and a toast says so. Runs to its end once started.
 */
suspend fun openAccount(container: AppContainer, target: String, by: OpenedBy): Opening = toItsEnd {
    val store = container.accountStore
    val now = store.snapshotBlocking()
    // The one account of the phone, open already: there is nothing to open.
    // Behind who's watching alone, or opened without its code, it is not open
    // in that sense, though it is the active one.
    val openAlready = now.accounts.size < 2 && now.activeAccount?.id == target && !now.nobodyIsOpen
    when {
        now.accounts.none { it.id == target } -> Opening.NotHere
        by == OpenedBy.SignIn || openAlready -> activate(container, target)
        else -> when (val learned = container.learnLockAndCap(target)) {
            is Learned.Answer -> if (learned.lockAndCap.lockSet) Opening.CodeAsked(reachable = true) else activate(container, target)
            Learned.SignInRefused -> Opening.SignInRefused
            Learned.NoAnswer -> {
                val snapshot = store.snapshotBlocking()
                val kept = snapshot.accounts.firstOrNull { it.id == target }?.lockSet
                when {
                    kept == false -> activate(container, target)
                    WITHOUT_THE_SERVER_THE_OPEN_ACCOUNT_STAYS && snapshot.activeAccount?.id == target ->
                        activate(container, target, withoutItsCode = true)
                    else -> Opening.CodeAsked(reachable = false)
                }
            }
        }
    }
}

/**
 * [code], typed for [target], checked by the server with [target]'s own
 * token, counted as a try from this phone's installation id - and the
 * account opened only where the server answers that it is right, or that
 * the account has no code (people.md, Who checks). The app keeps no code:
 * [code] is sent and forgotten. A refused token is renewed once and the
 * code sent again; a busy server has it sent once more after a second.
 * All of it has one limit, [UNLOCK_ANSWER_MS]: past it there is no answer,
 * nothing more is asked, and what answers later is dropped - but for a
 * renewal on its way, whose tokens are kept (TokenManager).
 * Runs to its end once started.
 */
suspend fun unlockAccount(container: AppContainer, target: String, code: String): Unlock = toItsEnd {
    val store = container.accountStore
    // No code is sent from a phone that can't keep its id: the server counts
    // the tries by it.
    val device = runCatching { store.installationId() }.getOrElse { return@toItsEnd Unlock.NoAnswer }
    // The limit is on the questions alone: an account the server's answer
    // opens in time is opened to the end.
    val answer = withTimeoutOrNull(UNLOCK_ANSWER_MS) { checkCode(container, target, code, device) } ?: LockAnswer.NoAnswer
    // Opened once the answer about the code is kept with the account.
    suspend fun openWith(lockSet: Boolean): Unlock {
        val kept = keptOnThePhone { store.keepLockAndCap(target, lockSet, capped = capOf(store.snapshotBlocking().accounts, target)) }
        return if (kept && activate(container, target) == Opening.Opened) Unlock.Opened else Unlock.NoAnswer
    }
    when (answer) {
        LockAnswer.Done -> openWith(lockSet = true)
        LockAnswer.NoCode -> openWith(lockSet = false)
        is LockAnswer.Wrong -> Unlock.Wrong(answer.triesLeft)
        is LockAnswer.Locked -> Unlock.Locked(answer.retryAfterSeconds)
        LockAnswer.CodeForm -> Unlock.CodeForm
        LockAnswer.SignInRefused -> Unlock.SignInRefused
        // Busy twice, no answer, and anything that opens nothing.
        else -> Unlock.NoAnswer
    }
}

/**
 * Whether the account lock holds on this phone now: one of its accounts has a
 * code, or may have one - the server was never asked about it - and it holds
 * two or more, or [nobodyIsOpen], where the one account left asks its code
 * too. Then the app opens on who's watching every time it starts and every
 * time it comes back after [AWAY_MS] or more away.
 */
fun lockHolds(accounts: List<Account>, nobodyIsOpen: Boolean = false): Boolean =
    (accounts.size >= 2 || nobodyIsOpen) && accounts.any { it.lockSet != false }

/** [target] made the active account: the one casting until now stops, its
 *  last position written first, and a toast says so. [withoutItsCode]: it
 *  opens without the server's word on its code, which is kept with it,
 *  with the server's answers until now. */
private suspend fun activate(container: AppContainer, target: String, withoutItsCode: Boolean = false): Opening {
    val store = container.accountStore
    if (store.snapshotBlocking().accounts.none { it.id == target }) return Opening.NotHere
    val from = store.snapshotBlocking().activeAccount?.id
    accountLeavingFor(from, target)?.let { leaveCastingOf(container, it) }
    if (withoutItsCode) container.answersAsOpenedWithoutItsCode = container.serverReach.answers.value
    return if (keptOnThePhone { store.setActive(target, withoutItsCode) }) Opening.Opened else Opening.NotKept
}

/**
 * The app started without the server, on the downloads of the account open
 * last ([WITHOUT_THE_SERVER_THE_OPEN_ACCOUNT_STAYS]): where the phone holds
 * two accounts or more, or who's watching stood alone before it, and that one
 * has a code, or may have one, it is kept as open without its code, as a pick
 * without the server keeps it ([openAccount]). False where that had to be
 * kept and the phone couldn't: the account is not to open then.
 */
suspend fun keepOpenedWithoutTheServer(container: AppContainer): Boolean {
    val now = container.accountStore.snapshotBlocking()
    val open = now.activeAccount ?: return true
    if ((now.accounts.size < 2 && !now.behindWhosWatching) || open.lockSet == false) return true
    container.answersAsOpenedWithoutItsCode = container.serverReach.answers.value
    return keptOnThePhone { container.accountStore.keepOpenWithoutItsCode(open.id) }
}

/** The server's answer to [code] for [target], asked as [unlockAccount]
 *  says: with [target]'s own token, renewed once where the server refuses
 *  it, and once more where it is busy. */
private suspend fun checkCode(container: AppContainer, target: String, code: String, device: String): LockAnswer {
    val first = tokenOf(container, target) ?: return LockAnswer.SignInRefused
    val bearer = first.getOrElse { return LockAnswer.NoAnswer }
    var answer = container.chinoApi.checkLock(bearer, code, device)
    if (answer == LockAnswer.SignInRefused) {
        val renewed = try {
            container.tokenManager.renewedAfter(target, bearer)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return LockAnswer.NoAnswer
        }
        if (renewed != null && renewed != bearer) answer = container.chinoApi.checkLock(renewed, code, device)
    }
    if (answer == LockAnswer.Busy) {
        delay(BUSY_RETRY_MS)
        answer = tokenOf(container, target)?.getOrNull()?.let { container.chinoApi.checkLock(it, code, device) } ?: LockAnswer.NoAnswer
    }
    return answer
}

/** [target]'s own token, renewed where it must be: null where its sign-in is
 *  refused or it has none to renew; a failure where the sign-in service
 *  didn't answer. */
private suspend fun tokenOf(container: AppContainer, target: String): Result<String>? = try {
    container.tokenManager.validAccessTokenOf(target)?.let { Result.success(it) }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

private fun capOf(accounts: List<Account>, id: String): Boolean? = accounts.firstOrNull { it.id == id }?.capped

/** How long a whole unlock waits for the server - the token, the checks, a
 *  renewal and the wait for a busy server together - before it counts as no
 *  answer (chino, section 3.5.5, which names no time). */
private const val UNLOCK_ANSWER_MS = 15_000L

/** How long the app waits before it sends a code again that found the
 *  server's checks busy: chino-api's `Retry-After: 1`. */
private const val BUSY_RETRY_MS = 1_000L
