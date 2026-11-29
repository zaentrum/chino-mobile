package cloud.nalet.chino.mobile.feedback

import android.content.Context
import cloud.nalet.chino.mobile.downloads.AppContainerHost
import kotlinx.coroutines.CoroutineExceptionHandler

/**
 * [backgroundFailures] for a scope that is the process's, not one graph's -
 * the downloads' engine, a service: what it reports goes to the reporter of
 * the graph the app has now, read as it fails (a service has no application
 * yet as it is made); nowhere before the app has built one.
 */
internal fun Context.backgroundFailures(scope: String): CoroutineExceptionHandler =
    backgroundFailures(scope) { (applicationContext as? AppContainerHost)?.container?.bugReporter }
