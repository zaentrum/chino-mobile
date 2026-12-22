package cloud.nalet.chino.mobile.ui.player

import cloud.nalet.chino.mobile.data.play.SessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What a beat says of a player: paused where it is set not to play, has
 *  reached the end, or has failed - with the screen not drawn, no panel is
 *  there to say it. */
internal fun saysPaused(playWhenReady: Boolean, ended: Boolean, failed: Boolean): Boolean =
    !playWhenReady || ended || failed

/**
 * What a player does by itself, at each look at it: with the phone locked, in
 * picture in picture or with its picture on a TV nothing is drawn, so nothing
 * that waits for the screen to be drawn again would ever start. Its items are
 * loaded and recovered from here, in [scope], and it stops itself once someone
 * stopped its stream.
 */
internal class PlayerDrive<T>(
    private val scope: CoroutineScope,
    /** Stops what plays. */
    private val stop: () -> Unit,
    /** Builds the item of the latest load. */
    private val load: () -> Unit,
    private val recover: suspend (T) -> Unit,
) {
    private var loaded: Int? = null
    private val recoveries = mutableListOf<Job>()
    private val turn = Mutex()

    /** Its stream was stopped: it plays no more, whoever asks. */
    var stopped = false
        private set

    /** One look: [session] where its play session stands, [loadKey] the item
     *  it is to play, [playing] whether it plays. */
    fun look(session: SessionState?, loadKey: Int, playing: Boolean = false) {
        if (stopped) {
            // Set playing from outside, the picture in picture window's own
            // button: it would play on what it had buffered.
            if (playing) stop()
            return
        }
        if (session is SessionState.Stopped) {
            stopped = true
            recoveries.forEach { it.cancel() }
            stop()
            return
        }
        if (loaded != loadKey) {
            loaded = loadKey
            load()
        }
    }

    /** [trouble] is recovered from, once what is being recovered is done: that
     *  is never cut off, and may have answered this one too. */
    fun recoverFrom(trouble: T) {
        if (stopped) return
        recoveries.removeAll { it.isCompleted }
        recoveries += scope.launch { turn.withLock { recover(trouble) } }
    }
}
