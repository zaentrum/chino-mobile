package cloud.nalet.chino.mobile.data

import kotlinx.coroutines.CompletableDeferred

/**
 * The order watched marks are written in, one for the app, so it holds from
 * one screen to the next. A write waits for those pressed before it for the
 * same title, and a show's and its episodes' for each other; nothing else.
 * Used from the main thread alone.
 */
class MarkOrder {
    private val out = mutableListOf<Turn>()

    /** A press's place, taken as it is pressed: the title [id], an episode's
     *  with its show's id [show]. */
    fun take(id: String, show: String? = null): Turn {
        val before = out.filter { it.id == id || it.id == show || it.show == id }
        return Turn(id, show, before).also { out += it }
    }

    inner class Turn internal constructor(
        internal val id: String,
        internal val show: String?,
        private val before: List<Turn>,
    ) {
        private val done = CompletableDeferred<Unit>()

        /** [write], once the writes it comes after are through. */
        suspend fun <T> run(write: suspend () -> T): T =
            try {
                before.forEach { it.done.await() }
                write()
            } finally {
                out -= this
                done.complete(Unit)
            }
    }
}
