package cloud.nalet.chino.mobile

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.espresso.IdlingRegistry
import androidx.test.espresso.IdlingResource
import androidx.test.ext.junit.rules.ActivityScenarioRule
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher

/*
 * The rules every drawn test sets its screens with.
 *
 * On a phone, a screen's coroutines go on on the main thread: one that waited
 * for work on another thread comes back to the main thread before it writes
 * what the screen shows. The rules' own dispatcher lets such a coroutine go
 * on on the thread that finished the work, so it writes the screen's state,
 * and moves between screens, from that thread while the test's thread draws.
 * These rules hand the screens' coroutines a dispatcher that runs them on the
 * test's thread, as the phone does: each time the test's clock moves, and
 * each time the test waits for the screen to be idle ([MainThreadTurn]).
 *
 * [onTestThread] false keeps the rules' own dispatcher, for a test whose
 * steps are written for coroutines that run at once; it still gets the
 * main thread's turn at what the screens wrote.
 */

/** A rule for a test that sets its own content. */
@OptIn(ExperimentalTestApi::class)
fun drawnComposeRule(onTestThread: Boolean = true): ComposeContentTestRule =
    MainThreadTurn.next(onTestThread)?.let { createComposeRule(it) } ?: createComposeRule()

/** A rule for a test that needs the activity, as for the system's back. */
@OptIn(ExperimentalTestApi::class)
inline fun <reified A : ComponentActivity> drawnActivityRule(onTestThread: Boolean = true):
    AndroidComposeTestRule<ActivityScenarioRule<A>, A> =
    MainThreadTurn.next(onTestThread)?.let { createAndroidComposeRule(A::class.java, it) }
        ?: createAndroidComposeRule(A::class.java)

/** [ComposeTestRule.waitUntil] - and a wait that runs out says what the
 *  screen showed then. */
fun ComposeTestRule.waitUntilOrSay(timeoutMillis: Long, done: () -> Boolean) {
    try {
        waitUntil(timeoutMillis, done)
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("${e.message}. The screen showed: ${saidOnScreen()}", e)
    }
}

/** Every text and description on the screen, in the tree's order. */
private fun ComposeTestRule.saidOnScreen(): String = runCatching {
    onAllNodes(SemanticsMatcher("any node") { true }, useUnmergedTree = true).fetchSemanticsNodes().flatMap { node ->
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            listOfNotNull(node.config.getOrNull(SemanticsProperties.EditableText)?.text)
    }.joinToString(" | ").ifEmpty { "nothing" }
}.getOrElse { "not readable: $it" }

/**
 * The main thread's turn while a test waits for the screen to be idle, as
 * the main thread of a phone takes it between frames:
 *
 * - The screens' coroutines that are due run. Without it one that is due but
 *   not yet run, such as a scroll a test asked for, would wait for the clock
 *   to move, and a test that waits for the scroll would wait for ever.
 * - What was written to the screens' state is handed on to them. On a phone
 *   the main thread does that each time something was written. In the tests
 *   that turn of the main thread is a message to it; one written as a test
 *   ended was dropped with the messages the test left, and from then on no
 *   write was handed on: no screen got idle again, in that test and every
 *   later one in the same run.
 */
object MainThreadTurn : IdlingResource {
    @Volatile private var dispatcher: TestDispatcher? = null

    /** The dispatcher for the next test, [onTestThread] or none (the
     *  rules' own); the turn is taken from now on. */
    fun next(onTestThread: Boolean): TestDispatcher? {
        val d = if (onTestThread) StandardTestDispatcher() else null
        dispatcher = d
        val registry = IdlingRegistry.getInstance()
        if (this !in registry.resources) registry.register(this)
        return d
    }

    override fun getName(): String = "the main thread's turn"

    override fun isIdleNow(): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            dispatcher?.scheduler?.runCurrent()
            if (Snapshot.current.hasPendingChanges()) Snapshot.sendApplyNotifications()
        }
        return true
    }

    override fun registerIdleTransitionCallback(callback: IdlingResource.ResourceCallback?) = Unit
}
