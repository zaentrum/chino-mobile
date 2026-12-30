package cloud.nalet.chino.mobile

import android.os.Handler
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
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
 * The one exception is a picture drawn alone ([drawnPictureRule]).
 */

/** A rule for a test that sets its own content. */
@OptIn(ExperimentalTestApi::class)
fun drawnComposeRule(): ComposeContentTestRule = createComposeRule(MainThreadTurn.next())

/** A rule for a test that needs the activity, as for the system's back. */
@OptIn(ExperimentalTestApi::class)
inline fun <reified A : ComponentActivity> drawnActivityRule():
    AndroidComposeTestRule<ActivityScenarioRule<A>, A> = createAndroidComposeRule(A::class.java, MainThreadTurn.next())

/**
 * A rule for a test of one picture loaded over the network, and nothing with
 * a list: it keeps the rules' own dispatcher. On the test's thread the image
 * loader reaches for the network on that thread, which Android refuses, and
 * the picture is never asked for. A list drawn under this dispatcher could
 * be written from another thread while it measures, and be asked for an item
 * it never had.
 */
fun drawnPictureRule(): ComposeContentTestRule {
    MainThreadTurn.ownDispatcher()
    return createComposeRule()
}

/** [ComposeTestRule.waitUntil] for what no look at the screen says, such as
 *  a request at the server: each look takes the main thread's turn first, as
 *  a look at the screen does. */
fun ComposeTestRule.waitUntilIdle(timeoutMillis: Long, done: () -> Boolean) = waitUntil(timeoutMillis) {
    waitForIdle()
    done()
}

/**
 * [work] done for the test while the screens' coroutines go on. In place of
 * `runBlocking` where [work] may wait for one of them - for a lock a screen
 * holds until the main thread is its own again: `runBlocking` holds that
 * thread, and neither ever goes on.
 */
fun <T> ComposeTestRule.whileTheScreensGoOn(work: suspend () -> T): T {
    val done = CoroutineScope(Dispatchers.Default).async { work() }
    waitUntilIdle(10_000) { done.isCompleted }
    return runBlocking { done.await() }
}

/** [millis] on a test's clock moved by hand, a frame at a time, with the
 *  main thread's turn before each and after the last: what a screen's
 *  coroutine wrote in one frame is drawn in the next. */
fun ComposeTestRule.advanceFrames(millis: Long) {
    var left = millis
    while (left > 0) {
        waitForIdle()
        mainClock.advanceTimeByFrame()
        left -= FRAME_MS
    }
    waitForIdle()
}

private const val FRAME_MS = 16L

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
 *
 * A write is handed on without a test waiting for idle as well: a wait for
 * what no look at the screen says - a request at the server - needs the
 * screens to go on by themselves. So a write asks the main thread for a turn
 * of these rules' own, wherever none is waiting in its queue: nothing kept
 * here says one is, so one that was dropped is asked for again.
 */
object MainThreadTurn : IdlingResource {
    @Volatile private var dispatcher: TestDispatcher? = null

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val handOn = Runnable { Snapshot.sendApplyNotifications() }
    private val atEveryWrite by lazy {
        Snapshot.registerGlobalWriteObserver { if (!main.hasCallbacks(handOn)) main.post(handOn) }
    }

    /** The dispatcher for the next test, on its thread; the turn is taken
     *  from now on. */
    fun next(): TestDispatcher = StandardTestDispatcher().also {
        dispatcher = it
        take()
    }

    /** The next test keeps the rules' own dispatcher; the turn is taken all
     *  the same, at what its screen wrote. */
    fun ownDispatcher() {
        dispatcher = null
        take()
    }

    private fun take() {
        atEveryWrite // from the first rule on, in this run
        val registry = IdlingRegistry.getInstance()
        if (this !in registry.resources) registry.register(this)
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
