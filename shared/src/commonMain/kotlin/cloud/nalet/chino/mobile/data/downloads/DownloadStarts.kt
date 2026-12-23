package cloud.nalet.chino.mobile.data.downloads

import cloud.nalet.chino.mobile.data.api.callsOf
import cloud.nalet.chino.mobile.data.forTheAccountNow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Downloads asked for on a page, worked out and handed to the platform in
 * the app's [scope]: a page left before the server answered - a season of
 * twenty episodes takes a while - still gets every one of them. What is
 * being worked out ([working]) and why one could not start ([failed])
 * outlive the page as well, so its controls say so when it is opened again.
 * A download is the account's that asked for it, from its first request to
 * its place on the phone, whoever is signed in by then; so is what is kept
 * here of it: two accounts may each ask for the same title.
 */
class DownloadStarts(
    private val scope: CoroutineScope,
    /** The account signed in now; null for nobody. */
    private val account: StateFlow<String?>,
    /** Works [itemId]'s download out and starts it; why it could not, or
     *  null once it is on its way. */
    private val startOne: suspend (itemId: String) -> DownloadFailure?,
) {
    private val allWorking = MutableStateFlow<Map<String?, Set<String>>>(emptyMap())

    /** The titles being worked out now for the account signed in: their
     *  controls show them queued. */
    val working: StateFlow<Set<String>> = allWorking.forTheAccountNow(account) { all, id -> all[id].orEmpty() }

    private val allFailed = MutableStateFlow<Map<String?, Map<String, DownloadFailure>>>(emptyMap())

    /** Why a title the account signed in asked for could not start, until
     *  it is asked for again. */
    val failed: StateFlow<Map<String, DownloadFailure>> = allFailed.forTheAccountNow(account) { all, id -> all[id].orEmpty() }

    /** The titles being worked out now for [accountId], whoever is signed in. */
    internal fun workingFor(accountId: String?): Set<String> = allWorking.value[accountId].orEmpty()

    fun start(itemId: String) = startAll(listOf(itemId))

    /** Starts [ids]' downloads, one after the other in their order - the
     *  order the platform's manager runs them in. One already being worked
     *  out for the same account is not asked for twice. */
    fun startAll(ids: List<String>) {
        val asking = account.value
        var fresh = emptyList<String>()
        allWorking.update { all ->
            val now = all[asking].orEmpty()
            fresh = ids.distinct().filterNot { it in now }
            all + (asking to now + fresh)
        }
        if (fresh.isEmpty()) return
        allFailed.update { all -> all + (asking to all[asking].orEmpty() - fresh.toSet()) }
        scope.launch(callsOf(asking)) {
            try {
                for (id in fresh) {
                    val failure = try {
                        startOne(id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failureOf(e)
                    }
                    // Said to the account that asked alone.
                    if (failure != null && account.value == asking) {
                        allFailed.update { all -> all + (asking to all[asking].orEmpty() + (id to failure)) }
                    }
                    worked(asking, setOf(id))
                }
            } finally {
                worked(asking, fresh.toSet())
            }
        }
    }

    private fun worked(asking: String?, ids: Set<String>) {
        allWorking.update { all -> all + (asking to all[asking].orEmpty() - ids) }
    }
}
