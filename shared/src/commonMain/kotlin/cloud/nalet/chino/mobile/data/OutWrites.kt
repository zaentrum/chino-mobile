package cloud.nalet.chino.mobile.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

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
     *  started. */
    fun queue(scope: CoroutineScope, key: K, write: suspend () -> Unit): Job {
        val before = latest[key]
        return scope.launch(start = CoroutineStart.LAZY) {
            before?.join()
            write()
        }.also { latest[key] = it }
    }
}
