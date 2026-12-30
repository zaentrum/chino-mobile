package cloud.nalet.chino.mobile

import org.junit.platform.engine.TestExecutionResult
import org.junit.platform.engine.support.descriptor.MethodSource
import org.junit.platform.launcher.TestExecutionListener
import org.junit.platform.launcher.TestIdentifier
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The limit of each single test, far under the test task's: one that has not
 * ended within it is named, with where its threads stand, and interrupted -
 * it fails, and the tests after it run. One no interrupt ends takes the test
 * process with it, named all the same.
 *
 * The JUnit Platform calls it around every test of the run, so that no test
 * class has to ask for it (META-INF/services; `useJUnitPlatform` in the
 * build). The test keeps its thread, as Robolectric needs; a second thread
 * watches. The interrupt ends what waits: `runBlocking`, a latch, a sleep,
 * the main thread's turn inside a Compose test's idle check.
 */
class TestLimit : TestExecutionListener {
    private val seconds = System.getProperty("chino.test.limit")?.toLongOrNull() ?: 90L
    private var ended: CountDownLatch? = null

    override fun executionStarted(testIdentifier: TestIdentifier) {
        val test = testIdentifier.source.orElse(null) as? MethodSource ?: return
        if (!testIdentifier.isTest) return
        val name = "${test.className.substringAfterLast('.')} > ${test.methodName}"
        System.setProperty(RUNNING, name)
        val done = CountDownLatch(1).also { ended = it }
        val runner = Thread.currentThread()
        Thread { watch(name, runner, done) }.apply { isDaemon = true }.start()
    }

    override fun executionFinished(testIdentifier: TestIdentifier, testExecutionResult: TestExecutionResult) {
        if (!testIdentifier.isTest) return
        ended?.countDown()
        ended = null
        System.clearProperty(RUNNING)
    }

    private fun watch(name: String, runner: Thread, done: CountDownLatch) {
        if (done.await(seconds, TimeUnit.SECONDS)) return
        val stacks = Thread.getAllStackTraces()
        // Robolectric runs a test on a main thread of its own, and [runner]
        // waits for it; a test without Robolectric runs on [runner].
        val test = stacks.filter { (thread, frames) ->
            thread.name.endsWith("Main Thread") && frames.any { it.className.startsWith("org.junit.") }
        }.keys.ifEmpty { setOf(runner) }
        say("$name did not end within $seconds s")
        stacks.filter { (thread, frames) -> thread in test || frames.any { it.className.startsWith("cloud.nalet.") } }
            .filterKeys { it != Thread.currentThread() }
            .forEach { (thread, frames) ->
                say("\"${thread.name}\" ${thread.state}\n" + frames.take(FRAMES).joinToString("\n") { "    at $it" })
            }
        test.forEach { it.interrupt() }
        if (done.await(GRACE_SECONDS, TimeUnit.SECONDS)) return
        say("$name still runs: the test process ends here")
        // The line above has to leave the process before it ends.
        done.await(2, TimeUnit.SECONDS)
        Runtime.getRuntime().halt(EXIT)
    }

    /** Lines of the build's log: the test task passes on those that begin
     *  with [MARK], so each line does. */
    private fun say(text: String) = text.lineSequence().forEach { System.err.println("$MARK $it") }

    companion object {
        /** The test that runs now, as [TestLimit] named it: a system
         *  property, which Robolectric's class loader reads too. */
        const val RUNNING = "chino.test.running"
        private const val MARK = "TEST LIMIT:"
        private const val GRACE_SECONDS = 20L
        private const val FRAMES = 60
        private const val EXIT = 70
    }
}
