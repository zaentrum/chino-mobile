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
class MarkOrder(
    /** Whether the server marks a show's episodes with the show (6.C28). */
    private val marksEpisodes: () -> Boolean = { true },
    /** Called once the server has taken an unmark of [id] - with its
     *  episodes where [episodes] - and before the writes after it go. */
    private val unmarked: suspend (account: String, id: String, episodes: Boolean) -> Unit = { _, _, _ -> },
    private val account: () -> String?,
) {
    /** A title with writes out. [confirmed]: the mark the server last had,
     *  null while nobody has said; [settled] gets it once none is out. */
    private data class Title(val confirmed: Boolean?, val settled: CompletableDeferred<Boolean?>)

    /** A title's last write taken: which one of all, and its mark. */
    private data class Taken(val stamp: Int, val watched: Boolean)

    private data class State(
        val out: List<Turn> = emptyList(),
        val titles: Map<String, Title> = emptyMap(),
        /** The writes taken so far, and each title's last: a read asked
         *  before it is no news of that title. */
        val taken: Int = 0,
        val last: Map<String, Taken> = emptyMap(),
    )

    /** The player's writes come from other threads than the screens'. */
    private val state = MutableStateFlow(State())

    internal val pending: Int get() = state.value.out.size

    /** Those of [pending] that wait for one taken before them. */
    internal val waiting: Int get() = state.value.out.count { turn -> turn.before.any { !it.done.isCompleted } }

    private fun key(id: String) = "${account()}/$id"

    /**
     * A press's place, taken as it is pressed: the title [id] to be marked
     * [watched] or not, an episode's with its show's id [show]. [shown]: the
     * mark the presser showed before, which counts where no write is out;
     * null where it showed none. A turn taken has to be [Turn.run], or
     * [Turn.release]d.
     */
    fun take(id: String, watched: Boolean, shown: Boolean? = null, show: String? = null): Turn {
        val key = key(id)
        val showKey = show?.let(::key)
        val by = account()
        var turn: Turn? = null
        state.update { now ->
            val title = now.titles[key]?.let { if (it.confirmed == null) it.copy(confirmed = shown) else it }
                ?: Title(shown, CompletableDeferred())
            val before = now.out.filter { it.key == key || it.key == showKey || it.show == key }
            val taking = Turn(by, id, key, showKey, watched, before, title.settled)
            turn = taking
            now.copy(out = now.out + taking, titles = now.titles + (key to title))
        }
        return turn!!
    }

    /** A write for [id] is out. */
    fun isOut(id: String): Boolean = key(id) in state.value.titles

    /** Now, for [read] and [takenSince]: taken as a read is asked for. */
    fun stamp(): Int = state.value.taken

    /** The mark of [id]'s last write taken since [asked], which a read asked
     *  then may not know of; null where none was. */
    fun takenSince(id: String, asked: Int): Boolean? =
        state.value.last[key(id)]?.takeIf { it.stamp > asked }?.watched

    /** The server said [id] is [watched], to a read asked at [asked]. */
    fun read(id: String, watched: Boolean, asked: Int) {
        val key = key(id)
        state.update { now ->
            val title = now.titles[key]
            if (title == null || (now.last[key]?.stamp ?: 0) > asked) now
            else now.copy(titles = now.titles + (key to title.copy(confirmed = watched)))
        }
    }

    inner class Turn internal constructor(
        private val account: String?,
        private val id: String,
        internal val key: String,
        internal val show: String?,
        private val watched: Boolean,
        internal val before: List<Turn>,
        private val settled: CompletableDeferred<Boolean?>,
    ) {
        internal val done = CompletableDeferred<Unit>()

        /** [write], once the writes it comes after are through. */
        suspend fun <T> run(write: suspend () -> T): Result<T> =
            try {
                before.forEach { it.done.await() }
                runCatching { write() }.also {
                    if (it.isSuccess) {
                        if (!watched) account?.let { by -> runCatching { unmarked(by, id, marksEpisodes()) } }
                        wasTaken()
                    }
                }
            } finally {
                leave()
            }

        /** Gives the turn up where nothing is written in it; after [run],
         *  or a second time, it does nothing. */
        fun release() = leave()

        /** What the server last had of the title, once no write for it is
         *  out: what a screen then shows. */
        suspend fun settledMark(): Boolean = settled.await() ?: false

        /** A show's mark is its episodes' too (6.C28), where the server
         *  marks them with it. */
        private fun wasTaken() = state.update { now ->
            val stamp = now.taken + 1
            val episodes = if (marksEpisodes()) now.out.filter { it.show == key }.map { it.key } else emptyList()
            val marked = (episodes + key)
                .mapNotNull { k -> now.titles[k]?.let { k to it.copy(confirmed = watched) } }
            now.copy(
                titles = now.titles + marked,
                taken = stamp,
                last = now.last + marked.associate { it.first to Taken(stamp, watched) },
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
