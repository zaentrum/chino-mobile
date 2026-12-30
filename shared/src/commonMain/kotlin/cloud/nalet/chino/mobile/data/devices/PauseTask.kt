package cloud.nalet.chino.mobile.data.devices

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** How long the task is held of the 25 s it may be, and the time the closed
 *  connection has to go before the task is given back. */
internal const val PAUSE_TASK_MS = 23_000L
internal const val PAUSE_TASK_CLOSE_MS = 1_000L

/** The system's task that keeps an app running a while in the background
 *  (iOS: beginBackgroundTask). */
fun interface BackgroundTasks {
    /** Begins one; [expired] is called where the system takes it back. The
     *  returned function gives it back. */
    fun begin(expired: () -> Unit): () -> Unit
}

/**
 * The task of a pause from another device while the app is put away: in it the
 * answer and the paused beat go out, and play can still come. It ends when its
 * time does, when the system takes it back, or when the app comes to the
 * front; where the app is then still put away and paused, the connection is
 * closed before ([close]), so that the others read "no connection" and not a
 * device that never answers.
 */
class PauseTask(
    private val scope: CoroutineScope,
    private val tasks: BackgroundTasks,
    private val inFront: () -> Boolean,
    private val playing: () -> Boolean,
    private val close: () -> Unit,
) {
    private val _held = MutableStateFlow(false)

    /** A task is held: the connection is kept. */
    val held: StateFlow<Boolean> = _held.asStateFlow()

    private var giveBack: (() -> Unit)? = null
    private var timer: Job? = null

    /** A pause from another device was done. */
    fun paused() {
        if (inFront() || giveBack != null) return
        _held.value = true
        giveBack = tasks.begin(expired = { finish(now = true) })
        timer = scope.launch {
            delay(PAUSE_TASK_MS)
            finish(now = false)
        }
    }

    /** The app is in front again. */
    fun front() {
        if (giveBack != null) finish(now = true)
    }

    /** [now]: the task is given back at once, as the system asks; else the
     *  closed connection is given a moment first. */
    private fun finish(now: Boolean) {
        val end = giveBack ?: return
        giveBack = null
        timer?.cancel()
        timer = null
        _held.value = false
        val closes = !inFront() && !playing()
        if (closes) close()
        if (now || !closes) {
            end()
        } else {
            scope.launch {
                delay(PAUSE_TASK_CLOSE_MS)
                end()
            }
        }
    }
}
