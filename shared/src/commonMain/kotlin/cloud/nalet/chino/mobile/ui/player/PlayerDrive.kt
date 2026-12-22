package cloud.nalet.chino.mobile.ui.player

import cloud.nalet.chino.mobile.data.play.SessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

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
    private var recovering: Job? = null

    /** Its stream was stopped: it plays no more, whoever asks. */
    var stopped = false
        private set

    /** One look: [session] where its play session stands, [loadKey] the item
     *  it is to play. */
    fun look(session: SessionState?, loadKey: Int) {
        if (stopped) return
        if (session is SessionState.Stopped) {
            stopped = true
            recovering?.cancel()
            stop()
            return
        }
        if (loaded != loadKey) {
            loaded = loadKey
            load()
        }
    }

    /** [trouble] is recovered from, in place of what was being recovered. */
    fun recoverFrom(trouble: T) {
        if (stopped) return
        recovering?.cancel()
        recovering = scope.launch { recover(trouble) }
    }
}
