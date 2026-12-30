package cloud.nalet.chino.mobile.data.devices

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** How long after a player last said it plays the app still counts as
 *  playing, and how often it is looked at once the app is put away. */
internal const val PLAYED_LATELY_MS = 10_000L
private const val PLAYING_LOOK_MS = 5_000L

/** How long a player paused while the app is put away keeps the connection,
 *  so that the device that paused it can go on. */
internal const val PAUSED_KEPT_MS = 60_000L

/** What says whether the app is to be connected to the account's other
 *  devices. [inFront]: the app is in front; [casting]: this phone casts;
 *  [signedIn]: an account is in use, past sign-in and who's watching;
 *  [offered]: the server says features.devices; [player]: whether the player
 *  that is up plays, null without one; [held]: the system lets a pause be
 *  answered a while (iOS). */
data class DevicesWhen(
    val inFront: Flow<Boolean>,
    val casting: Flow<Boolean>,
    val signedIn: Flow<String?>,
    val offered: Flow<Boolean>,
    val shown: Flow<Boolean>,
    val player: Flow<Boolean?> = flowOf(null),
    val held: Flow<Boolean> = flowOf(false),
)

/** Keeps [want] as [rules] say, for as long as it runs: connected only when
 *  signed in on a server that has devices, while the app is in front, casts,
 *  plays ([playing], asked while it is put away), or was paused there for no
 *  longer than [pausedKeptMs]. [replaced]: another connection of this device
 *  took its place, so none is opened before the app is in front again, which
 *  [front] is told. */
suspend fun followDevices(
    rules: DevicesWhen,
    playing: () -> Boolean,
    replaced: () -> Boolean = { false },
    front: () -> Unit = {},
    pausedKeptMs: Long = 0,
    want: (DevicesWanted?) -> Unit,
) = coroutineScope {
    launch { rules.inFront.distinctUntilChanged().filter { it }.collect { front() } }
    combine(rules.inFront, rules.casting, rules.signedIn, rules.offered, rules.shown) { front, casting, account, offered, shown ->
        (front || casting) to account?.takeIf { offered }?.let { DevicesWanted(it, shown) }
    }.distinctUntilChanged().collectLatest { (held, wanted) ->
        if (held || wanted == null) {
            want(wanted)
        } else {
            coroutineScope {
                // Paused since the app was put away: kept a while.
                val paused = MutableStateFlow(false)
                launch {
                    var played = false
                    rules.player.distinctUntilChanged().collectLatest { plays ->
                        paused.value = false
                        if (plays == true) {
                            played = true
                        } else if (plays == false && played && pausedKeptMs > 0) {
                            paused.value = true
                            delay(pausedKeptMs)
                            paused.value = false
                        } else if (plays == null) {
                            played = false
                        }
                    }
                }
                // Put away: connected only while a title plays, and again when
                // one paused since is resumed.
                val look = flow {
                    while (true) {
                        emit(Unit)
                        delay(PLAYING_LOOK_MS)
                    }
                }
                combine(paused, rules.held, rules.player, look) { kept, held, plays, _ -> (kept || held) to plays }
                    .collect { (kept, plays) ->
                        // A player that says it is paused outweighs what was
                        // last seen playing: it keeps nothing by that.
                        want(wanted.takeIf { ((plays != false && playing()) || kept) && !replaced() })
                    }
            }
        }
    }
}
