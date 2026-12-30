package cloud.nalet.chino.mobile.cast

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle

/**
 * Where the system's ways to the cast's controls lead: the notification and
 * the lock screen of the Cast framework, its bar on a server without devices,
 * and our own notification. It draws nothing: it asks for the controls, which
 * are a part of the app's pages, brings the app to the front as its icon does
 * - running, put away or closed - and is gone.
 */
class CastControlsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ChinoCast.askForControls()
        appIntent(this)?.let(::startActivity)
        finish()
    }
}

/** What the app's icon starts: the app's task comes to the front as it was. */
internal fun appIntent(context: Context): Intent? =
    context.packageManager.getLaunchIntentForPackage(context.packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
