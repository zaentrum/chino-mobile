package cloud.nalet.chino.mobile.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet

/**
 * The watched writes of the app, one for all of its screens and its player:
 * the order they go in, and what the server last had of a title with writes
 * out. A write waits for those pressed before it for the same title, and a
 * show's and its episodes' for each other; nothing else. Titles are told
 * apart by [account], the one signed in at the press.
 */
class MarkOrder(private val account: () -> String?) {
    /** A title with writes out. [confirmed]: the mark the server last had,
     *  null while nobody has said; [settled] gets it once none is out. */
    private data class Title(val confirmed: Boolean?, val settled: CompletableDeferred<Boolean?>)

    private data class State(
        val out: List<Turn> = emptyList(),
        val titles: Map<String, Title> = emptyMap(),
        /** The writes taken so far, and each title's last: a read asked
         *  before it is no news of that title. */
        val taken: Int = 0,
        val takenAt: Map<String, Int> = emptyMap(),
    )

    /** The player's writes come from other threads than the screens'. */
    private val state = MutableStateFlow(State())

    internal val pending: Int get() = state.value.out.size

    private fun key(id: String) = "${account()}/$id"

    /**
     * A press's place, taken as it is pressed: the title [id] to be marked
     * [watched] or not, an episode's with its show's id [show]. [shown]: the
     * mark the presser showed before, which counts where no write is out;
     * null where it showed none. A turn taken has to be [Turn.run].
     */
    fun take(id: String, watched: Boolean, shown: Boolean? = null, show: String? = null): Turn {
        val key = key(id)
        val showKey = show?.let(::key)
        var turn: Turn? = null
        state.update { now ->
            val title = now.titles[key]?.let { if (it.confirmed == null) it.copy(confirmed = shown) else it }
                ?: Title(shown, CompletableDeferred())
            val before = now.out.filter { it.key == key || it.key == showKey || it.show == key }
            val taking = Turn(key, showKey, watched, before, title.settled)
            turn = taking
            now.copy(out = now.out + taking, titles = now.titles + (key to title))
        }
        return turn!!
    }

    /** [write], a mark nobody pressed on a screen (the player's), in its turn. */
    suspend fun <T> write(id: String, watched: Boolean = true, write: suspend () -> T): T =
        take(id, watched).run(write).getOrThrow()

    /** A write for [id] is out. */
    fun isOut(id: String): Boolean = key(id) in state.value.titles

    /** Now, for [read]: taken as a read is asked for. */
    fun stamp(): Int = state.value.taken

    /** The server said [id] is [watched], to a read asked at [asked]. */
    fun read(id: String, watched: Boolean, asked: Int) {
        val key = key(id)
        state.update { now ->
            val title = now.titles[key]
            if (title == null || (now.takenAt[key] ?: 0) > asked) now
            else now.copy(titles = now.titles + (key to title.copy(confirmed = watched)))
        }
    }

    inner class Turn internal constructor(
        internal val key: String,
        internal val show: String?,
        private val watched: Boolean,
        private val before: List<Turn>,
        private val settled: CompletableDeferred<Boolean?>,
    ) {
        private val done = CompletableDeferred<Unit>()

        /** [write], once the writes it comes after are through. */
        suspend fun <T> run(write: suspend () -> T): Result<T> =
            try {
                before.forEach { it.done.await() }
                runCatching { write() }.also { if (it.isSuccess) wasTaken() }
            } finally {
                leave()
            }

        /** What the server last had of the title, once no write for it is
         *  out: what a screen then shows. */
        suspend fun settledMark(): Boolean = settled.await() ?: false

        /** A show's mark is its episodes' too (6.C28). */
        private fun wasTaken() = state.update { now ->
            val stamp = now.taken + 1
            val marked = (now.out.filter { it.show == key }.map { it.key } + key)
                .mapNotNull { k -> now.titles[k]?.let { k to it.copy(confirmed = watched) } }
            now.copy(
                titles = now.titles + marked,
                taken = stamp,
                takenAt = now.takenAt + marked.associate { it.first to stamp },
            )
        }

        private fun leave() {
            var last: Title? = null
            state.updateAndGet { now ->
                val out = now.out - this
                last = now.titles[key].takeIf { out.none { it.key == key } }
                now.copy(out = out, titles = if (last != null) now.titles - key else now.titles)
            }
            last?.let { it.settled.complete(it.confirmed) }
            done.complete(Unit)
        }
    }
}
