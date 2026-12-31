package cloud.nalet.chino.mobile.cast

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle

/**
 * Where the system's ways to the cast's controls lead: the notification and
 * the lock screen of the Cast framework, its bar on a server without devices,
 * and our own notification. It draws nothing: it asks for the controls, which
 * are a part of the app's pages, brings the app to the front - running, put
 * away or closed - and is gone.
 */
class CastControlsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ChinoCast.askForControls()
        bringTheAppToTheFront(this)
        finish()
    }
}

/** The task the app's icon began comes to the front as it stands, whatever
 *  lies on top of it, so its page stays and back goes where it went. Starting
 *  what the icon starts would put a second page on a task that something else
 *  brought up again. With no such task, the app starts as from its icon. */
internal fun bringTheAppToTheFront(context: Context) {
    val icon = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component ?: return
    val task = context.getSystemService(ActivityManager::class.java).appTasks
        .firstOrNull { it.taskInfo.baseIntent.component == icon }
    if (task != null) task.moveToFront() else context.startActivity(asFromTheIcon(icon))
}

private fun asFromTheIcon(activity: ComponentName): Intent =
    Intent(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER)
        .setComponent(activity)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
