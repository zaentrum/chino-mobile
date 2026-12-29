package cloud.nalet.chino.mobile.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.delay

/**
 * Up next's countdown, the same on Android and iOS: in the credits or near the
 * end ([atEnd]), or under a teaser ([previewActive]), it counts [seconds] down
 * into [left] and plays the next episode at its end. Leaving the part takes it
 * away, and coming back counts anew unless the card was [dismissed].
 *
 * While the title [paused] it stands, and goes on from the second it stood at:
 * paused by the person or another device, not while it waits for its stream.
 */
@Composable
internal fun UpNextCountdown(
    left: MutableState<Int?>,
    atEnd: Boolean,
    previewActive: Boolean,
    nextId: String?,
    autoPlayNext: Boolean,
    dismissed: Boolean,
    seconds: Int,
    paused: () -> Boolean,
    playNext: (String) -> Unit,
) {
    // As they are at each tick: a quality switch builds a new player under a
    // countdown that runs on.
    val stands by rememberUpdatedState(paused)
    val play by rememberUpdatedState(playNext)
    LaunchedEffect(atEnd, previewActive, nextId, autoPlayNext, dismissed) {
        if ((!atEnd && !previewActive) || nextId == null || dismissed || !autoPlayNext) {
            left.value = null
            return@LaunchedEffect
        }
        left.value = seconds.coerceAtLeast(1)
        while (true) {
            delay(1_000)
            val n = left.value ?: break
            if (stands()) continue
            if (n <= 1) {
                left.value = 0
                play(nextId)
                break
            }
            left.value = n - 1
        }
    }
}
