package cloud.nalet.chino.mobile.ui.auth

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.Navigator
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.ui.onboarding.AddServerScreen
import cloud.nalet.chino.mobile.ui.player.PlayerScreen

/**
 * Where the account lock holds ([lockHolds]), the app opens on who's watching
 * every time it comes back to the front after [AWAY_MS] or more away
 * (change 3.C16 of the specification, chino, section 3.5.5), so that an
 * account left open does not stay open. The account that was open stays the
 * active one until another is chosen - a cast and a download that run go on
 * - and choosing it again asks its code. A title playing in picture in
 * picture or in the background is not away ([PLAYING_IS_NOT_AWAY]). The
 * lifecycle is the app's: the activity's on Android, the hosting view
 * controller's on iOS.
 */
@Composable
fun WhosWatchingAfterAWhile(navigator: Navigator) {
    val container = LocalAppContainer.current
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { container.awayClock.left() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        val away = container.awayClock.cameBack() ?: return@LifecycleEventEffect
        if (away < AWAY_MS) return@LifecycleEventEffect
        val now = container.accountStore.snapshotBlocking()
        if (!lockHolds(now.accounts, now.nobodyIsOpen)) return@LifecycleEventEffect
        if (alreadyAsks(navigator.items)) return@LifecycleEventEffect
        navigator.replaceAll(AccountPickerScreen())
    }
}

/**
 * Where the account open now was opened without the server's word on its
 * code - the server couldn't be reached, and the account open last stayed
 * open ([WITHOUT_THE_SERVER_THE_OPEN_ACCOUNT_STAYS]) - the server's next
 * answer sends the app to who's watching (change 3.C16 of the
 * specification, chino, section 3.5.5), whichever request of the app's it
 * answers: the shell's own looks at the server too, so nothing waits for
 * the person to do something. Choosing the account there asks its code; it
 * stays the active one until another is chosen. Where the player is open
 * as the server answers, the return waits for the title playing then
 * ([PLAYING_IS_NOT_AWAY]), and comes as that title is over: the player
 * closes, the title plays to its end, another title starts in the player -
 * the next episode, by hand or by itself - or a cast starts ([TitleOver]).
 * Playing on, pausing, seeking and the title's tracks change nothing.
 */
@Composable
fun WhosWatchingOnceTheServerAnswers(navigator: Navigator) {
    val container = LocalAppContainer.current
    val store = container.accountStore
    val withoutItsCode by store.openWithoutItsCode.collectAsState(initial = remember { store.snapshotBlocking().openWithoutItsCode })
    val answers by container.serverReach.answers.collectAsState()
    val over by container.titleOver.times.collectAsState()
    val items = navigator.items
    val answeredAgain = withoutItsCode && answers > container.answersAsOpenedWithoutItsCode
    // The player on top as the server answered again, and how often a title
    // was over then: the title it plays is the one waited for.
    val waitedFor = remember(answeredAgain) {
        (items.lastOrNull() as? PlayerScreen)?.takeIf { answeredAgain && PLAYING_IS_NOT_AWAY }?.let { it to container.titleOver.times.value }
    }
    val waits = waitedFor != null && items.lastOrNull() === waitedFor.first && over == waitedFor.second
    val back = answeredAgain &&
        !onWhosWatching(items) &&
        !alreadyAsks(items) &&
        !waits
    LaunchedEffect(back) {
        if (back) navigator.replaceAll(AccountPickerScreen())
    }
}

/** Whether the screens [items] are who's watching alone. */
private fun onWhosWatching(items: List<Screen>): Boolean = items.size == 1 && items.single() is AccountPickerScreen

/** Whether the screens [items] ask already who is there: sign in, or
 *  connect to a server, with no account's screen under them - change
 *  server opened over the shell does not, and Back from it goes into the
 *  account. Who's watching itself opens anew - a code half typed before the
 *  app left is gone with its dialog. */
internal fun alreadyAsks(items: List<Screen>): Boolean =
    items.isNotEmpty() && items.all { it is AuthScreen || it is AddServerScreen }
