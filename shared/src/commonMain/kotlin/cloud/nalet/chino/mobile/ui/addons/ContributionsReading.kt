package cloud.nalet.chino.mobile.ui.addons

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.addons.ContributionsView
import cloud.nalet.chino.mobile.data.addons.keepReading
import kotlinx.coroutines.CancellationException

/**
 * Asks for the list of what the server's addons add once the person is
 * signed in, when the app is in front again, and every five minutes while
 * it is (19.8); nothing where the server doesn't say features.extensions,
 * and a copy kept from before it stopped saying it goes. Once, for the
 * whole app, beside the navigator.
 */
@Composable
fun ContributionsReading() {
    val container = LocalAppContainer.current
    val accountId by container.accountStore.activeAccountId.collectAsState(initial = null)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val signedIn = accountId ?: return
    LaunchedEffect(signedIn, lifecycle) {
        val store = container.contributions
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            keepReading({
                try {
                    store.read()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // A read that broke keeps what shows; the next one asks again.
                }
            })
        }
    }
}

/** The list of what the server's addons add, for the account signed in:
 *  drawn at once from the copy, and corrected by each answer. */
@Composable
fun contributionsView(): ContributionsView {
    val view by LocalAppContainer.current.contributions.view.collectAsState()
    return view
}
