package cloud.nalet.chino.mobile

import cloud.nalet.chino.mobile.data.AppContainer
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.rules.ExternalResource

/**
 * The app graphs a test builds, ended with it.
 *
 * The phone's stores are one to a process, so every test of a run writes the
 * same files. A graph left alive goes on acting on them: once the next test
 * takes this one's account off the phone, it drops the list of addons it
 * kept - and writes the server it was connected to back with it, over the
 * one the next test just saved. The next test's app then asks a server that
 * is gone, and waits for what never comes.
 */
class AppGraphs : ExternalResource() {
    private val built = mutableListOf<AppContainer>()

    /** [graph], ended when the test is. */
    fun ends(graph: AppContainer): AppContainer = graph.also { built += it }

    override fun after() = end()

    /** Ends every graph now, and waits for what each still did. */
    fun end() {
        built.forEach { graph ->
            graph.close()
            runBlocking { withTimeoutOrNull(5_000) { graph.appScope.coroutineContext.job.cancelAndJoin() } }
        }
        built.clear()
    }
}
