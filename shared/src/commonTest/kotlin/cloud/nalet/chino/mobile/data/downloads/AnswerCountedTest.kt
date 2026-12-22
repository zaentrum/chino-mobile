package cloud.nalet.chino.mobile.data.downloads

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * An answer of the server is counted ([ServerReach.answers]) once the server
 * is said to be reached: whoever has seen it counted can say afterwards that
 * the server can't be reached, and that stands.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AnswerCountedTest {
    private val config = """{"product":"chino","features":{"watchlist_kinds":true}}"""

    private fun looked() =
        ServerReach(fetch = { config }, keptWatchlistKinds = null, keepWatchlistKinds = {})

    /** The state as each answer [answer] brings is counted, as whoever
     *  watches the count sees it then. */
    private suspend fun TestScope.statesAsCounted(reach: ServerReach, answer: suspend () -> Unit): List<Reach> {
        val states = mutableListOf<Reach>()
        val watching = launch(UnconfinedTestDispatcher(testScheduler)) {
            reach.answers.collect { if (it > 0) states += reach.state.value }
        }
        answer()
        watching.cancel()
        return states
    }

    @Test
    fun aLookIsCountedOnceTheServerIsSaidToBeReached() = runTest {
        val reach = looked()
        assertEquals(listOf(Reach.Reachable), statesAsCounted(reach) { reach.check() })
    }

    @Test
    fun aRequestsAnswerIsCountedOnceTheServerIsSaidToBeReached() = runTest {
        val reach = looked()
        assertEquals(listOf(Reach.Reachable), statesAsCounted(reach) { reach.requestAnswered() })
    }

    @Test
    fun aReportedAnswerIsCountedOnceTheServerIsSaidToBeReached() = runTest {
        val reach = looked()
        assertEquals(listOf(Reach.Reachable), statesAsCounted(reach) { reach.report(true) })
    }
}
