package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.data.api.ApiStatusException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** How long a press on a mark waits for the server to say whether it keeps
 *  dated viewings, before it is today's. */
internal const val PRESS_WAIT_MS = 2_000L

/**
 * Whether the connected server keeps dated viewings (16.C29 to 16.C31). One
 * from before them has no GET /me/viewings/months (404), records a mark as
 * today whatever day is sent with it, replaces the date where a title is
 * marked again, and marks a show alone.
 *
 * /api/config has no word for it, so the route itself is asked, and only an
 * answer counts: 404 is no. No answer, and any other failure, leaves it
 * unknown and it is asked again. A yes stands for this start of the app (the
 * app's graph is built once in each, and anew for another server). A no does
 * not: the server may have been updated since, so it is asked again as a
 * title's page is shown and as the history opens, and stands where that
 * question fails.
 *
 * [ask] asks the route, with the sign-in of the account it is asked for.
 */
class DatedViewings(private val ask: suspend () -> Unit) {
    private val _kept = MutableStateFlow<Boolean?>(null)

    /** Null while the server hasn't said. What could lose a date is offered
     *  only where this is true. */
    val kept: StateFlow<Boolean?> = _kept.asStateFlow()

    private val asking = Mutex()

    /** [kept], asked of the server first unless it is yes; one question at a
     *  time. */
    suspend fun check(): Boolean? {
        if (_kept.value == true) return true
        return asking.withLock {
            if (_kept.value != true) {
                try {
                    asked(ask)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Kept as [asked] left it. The status or the kind of the
                    // failure alone: its message carries the address.
                    val status = (e as? ApiStatusException)?.status
                    if (status != 404) println("dated viewings: no answer (${status ?: e::class.simpleName})")
                }
            }
            _kept.value
        }
    }

    /** For a press on a mark: what the server has said, at once; where it
     *  has said nothing, what it says within [PRESS_WAIT_MS] in all. */
    suspend fun checkForAPress(): Boolean? =
        _kept.value ?: withTimeoutOrNull(PRESS_WAIT_MS) { check() } ?: _kept.value

    /** [call] to GET /me/viewings/months, and what its answer says of the
     *  server; its failure is thrown on. */
    suspend fun <T> asked(call: suspend () -> T): T = try {
        call().also { _kept.value = true }
    } catch (e: ApiStatusException) {
        if (e.status == 404) _kept.compareAndSet(null, false)
        throw e
    }
}
