package cloud.nalet.chino.mobile.cast

import cloud.nalet.chino.mobile.data.devices.LEFT_MS
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A title another device asked for, on its way to the TV. It is a load of its
 *  own, not the person's: whatever the person does ends it ([drop]), and
 *  nothing of it loads later. [read]: what the TV is told of it, given
 *  [LEFT_MS] at most. [put]: the TV is told. [over]: it ended, however it did,
 *  without the title being on the TV. */
internal class CastOpening(
    private val scope: CoroutineScope,
    private val read: suspend (itemId: String) -> CastMediaInput?,
    private val put: suspend (CastMediaInput) -> CastLoadResult,
    private val over: () -> Unit,
) {
    private var job: Job? = null
    private var itemId: String? = null
    private var reading = false

    /** A title is on its way: read, or being loaded. */
    val underWay: Boolean get() = job?.isActive == true

    /** It is being read: the TV was told nothing of it yet. */
    val isReading: Boolean get() = underWay && reading

    fun coming(itemId: String): Boolean = underWay && this.itemId == itemId

    /** Puts [itemId] on the TV, in [context]; what was on its way is dropped. */
    fun open(itemId: String, context: CoroutineContext) {
        drop()
        this.itemId = itemId
        reading = true
        var arrived = false
        val started = scope.launch(context) {
            val input = try {
                withTimeoutOrNull(LEFT_MS) { read(itemId) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } ?: return@launch
            // Ended while it was read: the TV hears nothing of it.
            ensureActive()
            reading = false
            arrived = put(input) == CastLoadResult.Playing
        }
        job = started
        started.invokeOnCompletion { if (!arrived) scope.launch { over() } }
    }

    fun drop() {
        job?.cancel()
        job = null
    }
}
