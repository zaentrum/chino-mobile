package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.data.api.callsOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The writes still out for one flag of a title: the watchlist, a like, or
 * being in one list. They go one after another in the order pressed
 * ([InTurn]), and the flag shows the latest press until the last is answered; then it shows
 * [server], so a refused press leaves no trace.
 */
internal data class OutWrites(
    /** What the server last had: as shown before the first of these presses,
     *  as read since, or as the last write it took left it. */
    val server: Boolean,
    /** How many are not answered yet. */
    val count: Int,
    /** One was taken: from then on a read, which may have been asked before
     *  it, says nothing newer. */
    val taken: Boolean,
    /** Which writes [count] counts: one queued for an entry that another
     *  account's flags have since taken the place of is not among them. */
    val entry: Any,
)

/** With one more write of [key], pressed while it showed [shown]; [entry]:
 *  the one to start where there is none. */
internal fun <K> Map<K, OutWrites>.pressed(key: K, shown: Boolean, entry: Any): Map<K, OutWrites> {
    val before = this[key] ?: OutWrites(shown, count = 0, taken = false, entry)
    return this + (key to before.copy(count = before.count + 1))
}

/** With the write queued for [entry] answered: it asked for [present], and
 *  the server [took] it or not. One of an earlier entry is not counted, but
 *  what it left on the server is what the server has. */
internal fun OutWrites.answered(entry: Any, present: Boolean, took: Boolean): OutWrites =
    copy(
        server = if (took) present else server,
        count = if (entry === this.entry) count - 1 else count,
        taken = taken || took,
    )

/** With what the server was just read to have, [has]; null for a key that
 *  read didn't cover. */
internal fun <K> Map<K, OutWrites>.read(has: (K) -> Boolean?): Map<K, OutWrites> =
    mapValues { (key, out) -> if (out.taken) out else out.copy(server = has(key) ?: out.server) }

/** Runs the writes of each key one after another, whatever the cache holds by
 *  then. Used from the main thread alone, as presses are made. */
internal class InTurn<K> {
    private val latest = mutableMapOf<K, Job>()

    /** [write] of [key], to go once the one before it is through; not yet
     *  started. It is told whether it was pressed while that one was still
     *  out, so that it waits behind it. */
    fun queue(scope: CoroutineScope, key: K, write: suspend (waits: Boolean) -> Unit): Job {
        val before = latest[key]
        val waits = before != null && !before.isCompleted
        return scope.launch(start = CoroutineStart.LAZY) {
            before?.join()
            write(waits)
        }.also { latest[key] = it }
    }
}

/**
 * Sends a press's write for [account], the one signed in as it was pressed.
 * One that goes at once carries the bearer [bearerOf] gives while that
 * account is still the one signed in, and is not sent else. One that [waits]
 * behind an earlier write goes whoever is signed in by its turn, as a call of
 * [account] ([callsOf]): with that account's own token or none, and not at
 * all once the account has left the phone.
 */
internal suspend fun sendPress(
    account: String,
    waits: Boolean,
    bearerOf: suspend (accountId: String) -> String?,
    send: suspend (bearer: String?) -> Unit,
) {
    if (waits) {
        withContext(callsOf(account)) { send(null) }
    } else {
        send(bearerOf(account) ?: throw NotSignedInNow())
    }
}
