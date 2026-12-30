package cloud.nalet.chino.mobile.data.devices

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.transformLatest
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
 *  plays (as the player says, else [playing], asked while it is put away), or
 *  was paused there for no longer than [pausedKeptMs]. [replaced]: another
 *  connection of this device took its place, so none is opened before the app
 *  is in front again, which [front] is told. */
@OptIn(ExperimentalCoroutinesApi::class)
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
            // What the player says, and whether one paused since it played is
            // still kept: in one, so that neither is seen without the other.
            var played = false
            val said = rules.player.distinctUntilChanged().transformLatest { plays ->
                if (plays == true) played = true
                if (plays == null) played = false
                val kept = plays == false && played && pausedKeptMs > 0
                emit(plays to kept)
                if (kept) {
                    delay(pausedKeptMs)
                    emit(plays to false)
                }
            }
            // Put away: connected only while a title plays, and again when one
            // paused since is resumed.
            val look = flow {
                while (true) {
                    emit(Unit)
                    delay(PLAYING_LOOK_MS)
                }
            }
            combine(said, rules.held, look) { (plays, kept), held, _ -> plays to (kept || held) }
                .collect { (plays, kept) ->
                    // While the player says it plays it is wanted at once, and
                    // one that says it is paused outweighs what was last seen
                    // playing. What it does not say is looked at.
                    val up = plays ?: playing()
                    want(wanted.takeIf { (up || kept) && !replaced() })
                }
        }
    }
}
