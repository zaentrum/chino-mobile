package cloud.nalet.chino.mobile.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * What the app holds in memory of one account - the last one something was
 * kept for - together with whose it is. It is read for the account signed
 * in ([now]) or for one named ([of]), and is [nothing] for every other: a
 * switch or a sign-out hides it at once, with nobody having to clear it.
 */
internal class KeptPerAccount<T>(private val nothing: T, private val accountNow: StateFlow<String?>) {
    private class Kept<T>(val account: String?, val value: T)

    private val kept = MutableStateFlow(Kept(null, nothing))

    private fun valueFor(k: Kept<T>, account: String?): T = if (k.account == account) k.value else nothing

    /** What is kept for [account]. */
    fun of(account: String?): T = valueFor(kept.value, account)

    /** A part of what is kept, for the account signed in now. */
    fun <P> now(part: (T) -> P): StateFlow<P> = kept.forTheAccountNow(accountNow) { k, account -> part(valueFor(k, account)) }

    /** Changes what is kept for [account]. One no longer signed in changes
     *  what is still kept of it, and never puts it in another's place. */
    fun change(account: String?, change: (T) -> T) = kept.update { k ->
        if (k.account != account && accountNow.value != account) k else Kept(account, change(valueFor(k, account)))
    }

    fun clear() {
        kept.value = Kept(null, nothing)
    }
}
