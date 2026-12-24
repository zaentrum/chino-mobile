package cloud.nalet.chino.mobile.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** #108: which watched writes wait for which. */
class MarkOrderTest {
    @Test
    fun issue108_aShowsAndItsEpisodesWritesKeepPressOrderAndNoOthersWait() = runTest {
        val order = MarkOrder { "viewer" }
        val sent = mutableListOf<String>()
        val answered = CompletableDeferred<Unit>()
        val presses = listOf(
            order.take("ep1", true, show = "show") to "ep1",
            order.take("show", true) to "show",
            order.take("ep2", true, show = "show") to "ep2",
            order.take("ep3", true, show = "other") to "ep3",
            order.take("film", true) to "film",
        ).map { (turn, name) ->
            launch(start = CoroutineStart.UNDISPATCHED) {
                turn.run {
                    sent += name
                    if (name == "ep1") answered.await()
                }
            }
        }
        assertEquals(listOf("ep1", "ep3", "film"), sent)
        answered.complete(Unit)
        presses.joinAll()
        assertEquals(listOf("ep1", "ep3", "film", "show", "ep2"), sent)
    }
}
