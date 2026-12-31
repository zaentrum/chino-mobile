package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.data.api.ChinoApi
import cloud.nalet.chino.mobile.data.api.WRONG_ANSWER_MS
import cloud.nalet.chino.mobile.data.api.callsOf
import cloud.nalet.chino.mobile.data.model.WrongState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What a title's page shows of one title, for one account. */
data class WrongShown(
    /** Never [WrongState.Unsaid]. */
    val state: WrongState = WrongState.None,
    /** The last press didn't arrive: the state is as before it, so the next
     *  press asks the same again. */
    val notSent: Boolean = false,
)

/**
 * Each account's word that a title is the wrong one (change 6.C31), by account
 * and title, for as long as the app runs: whatever page or row is drawn anew,
 * it says the same. A press and its answer belong to the account that pressed;
 * another one on the phone starts empty. Nothing of a press is logged.
 */
class WrongTitles(
    private val api: ChinoApi,
    /** Application-lifetime: a press is sent though its page is left. */
    private val scope: CoroutineScope,
    /** The account signed in now; null for nobody. */
    private val accountNow: StateFlow<String?>,
    /** After a press that didn't arrive: asks the server whether it is there,
     *  so that a page left open hears that the network went. */
    private val lookAtServer: suspend () -> Unit = {},
) {
    private data class Key(val account: String, val id: String)

    /** A press on its way: the state before it, and the one that stands where
     *  it doesn't arrive - [before], or what a read said meanwhile. */
    private data class Press(val before: WrongState, val stands: WrongState = before)

    private data class Title(
        val shown: WrongShown = WrongShown(),
        val press: Press? = null,
        /** [answers] as the newest answer to a press of it came: a read asked
         *  before that can't know it. */
        val takenAt: Int = 0,
    )

    private val titles = MutableStateFlow<Map<Key, Title>>(emptyMap())

    /** The answers to presses taken, of any title. */
    private val answers = MutableStateFlow(0)

    /** By title id, those of the account signed in. */
    val shown: StateFlow<Map<String, WrongShown>> = titles.forTheAccountNow(accountNow) { all, account ->
        all.entries.filter { it.key.account == account }.associate { it.key.id to it.value.shown }
    }

    /** Asks [read] as the account signed in now, and keeps for that account
     *  what its answer [said] of each title. */
    suspend fun <T> reading(said: (T) -> List<Pair<String, WrongState>>, read: suspend () -> T): T {
        val account = accountNow.value
        val asked = answers.value
        val answer = withContext(callsOf(account)) { read() }
        if (account != null) said(answer).forEach { (id, state) -> heard(Key(account, id), state, asked) }
        return answer
    }

    /** While a press is on its way a read is only kept for its failure. One
     *  that says another state than the one shown leaves no failed press
     *  behind; the same one keeps "not sent". */
    private fun heard(key: Key, said: WrongState, asked: Int) {
        if (said == WrongState.Unsaid) return
        change(key) { title ->
            when {
                asked < title.takenAt -> title
                title.press != null -> title.copy(press = title.press.copy(stands = said))
                said != title.shown.state -> title.copy(shown = WrongShown(said))
                else -> title
            }
        }
    }

    /**
     * A press on the item of [id], for the account signed in: a reported
     * title's word is taken back, anything else reports it. It shows that at
     * once and then what the server answers; one that doesn't arrive goes back
     * and says so. One at a time for a title: a press while one is on its way
     * does nothing.
     */
    fun press(id: String) {
        val account = accountNow.value ?: return
        val key = Key(account, id)
        var report: Boolean? = null
        titles.update { all ->
            val title = all[key] ?: Title()
            if (title.press != null) {
                report = null
                all
            } else {
                val before = title.shown.state
                report = before != WrongState.Reported
                val asks = WrongShown(if (before == WrongState.Reported) WrongState.None else WrongState.Reported)
                all + (key to title.copy(shown = asks, press = Press(before)))
            }
        }
        val put = report ?: return
        // With the token of the account that pressed, whoever is signed in by
        // the time it goes.
        scope.launch(callsOf(account)) {
            val answer = withTimeoutOrNull(WRONG_ANSWER_MS) {
                try {
                    if (put) api.putWrong(id) else api.deleteWrong(id)
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    null
                }
            }
            answered(key, answer)
            if (answer == null) lookAtServer()
        }
    }

    private fun answered(key: Key, answer: WrongState?) {
        if (answer != null) {
            val takenAt = answers.updateAndGet { it + 1 }
            change(key) { Title(shown = WrongShown(answer), takenAt = takenAt) }
            return
        }
        change(key) { title ->
            val press = title.press ?: return@change title
            title.copy(shown = WrongShown(press.stands, notSent = press.stands == press.before), press = null)
        }
    }

    private fun change(key: Key, to: (Title) -> Title) = titles.update { it + (key to to(it[key] ?: Title())) }
}
