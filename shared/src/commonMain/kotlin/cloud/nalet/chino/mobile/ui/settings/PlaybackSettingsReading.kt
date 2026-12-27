package cloud.nalet.chino.mobile.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import cloud.nalet.chino.mobile.LocalAppContainer

/**
 * Reads the playback settings of the account signed in (change 16.C34) at
 * the app's start, as it returns to the front and as another account is
 * chosen. Once, for the whole app, beside the navigator.
 */
@Composable
fun PlaybackSettingsReading() {
    val container = LocalAppContainer.current
    val accountId by container.accountStore.activeAccountId.collectAsState(initial = null)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val signedIn = accountId ?: return
    LaunchedEffect(signedIn, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { container.playbackSettings.refresh() }
    }
}
