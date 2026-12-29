package cloud.nalet.chino.mobile.data.devices

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** How long after a player last said it plays the app still counts as
 *  playing, and how often it is looked at once the app is put away. */
internal const val PLAYED_LATELY_MS = 10_000L
private const val PLAYING_LOOK_MS = 5_000L

/** What says whether the app is to be connected to the account's other
 *  devices. [inFront]: the app is in front; [casting]: this phone casts;
 *  [signedIn]: an account is in use, past sign-in and who's watching;
 *  [offered]: the server says features.devices. */
data class DevicesWhen(
    val inFront: Flow<Boolean>,
    val casting: Flow<Boolean>,
    val signedIn: Flow<String?>,
    val offered: Flow<Boolean>,
    val shown: Flow<Boolean>,
)

/** Keeps [want] as [rules] say, for as long as it runs: connected only when
 *  signed in on a server that has devices, while the app is in front, casts,
 *  or plays ([playing], asked while it is put away). */
suspend fun followDevices(rules: DevicesWhen, playing: () -> Boolean, want: (DevicesWanted?) -> Unit) {
    combine(rules.inFront, rules.casting, rules.signedIn, rules.offered, rules.shown) { front, casting, account, offered, shown ->
        (front || casting) to account?.takeIf { offered }?.let { DevicesWanted(it, shown) }
    }.distinctUntilChanged().collectLatest { (held, wanted) ->
        if (held || wanted == null) {
            want(wanted)
        } else {
            // Put away: held on to only while a title plays on.
            while (playing()) {
                want(wanted)
                delay(PLAYING_LOOK_MS)
            }
            want(null)
        }
    }
}
