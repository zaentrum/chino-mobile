package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.data.api.ApiStatusException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Whether the connected server keeps dated viewings (16.C29 to 16.C31). One
 * from before them has no GET /me/viewings/months (404), records a mark as
 * today whatever day is sent with it, replaces the date where a title is
 * marked again, and marks a show alone.
 *
 * /api/config has no word for it, so the route itself is asked, and only an
 * answer counts: 404 is no. No answer, and any other failure, leaves it
 * unknown and it is asked again. What the server said stands for this start
 * of the app (the app's graph is built once in each, and anew for another
 * server), so a server updated since is noticed at the next one.
 *
 * [ask] asks the route, with the sign-in of the account it is asked for.
 */
class DatedViewings(private val ask: suspend () -> Unit) {
    private val _kept = MutableStateFlow<Boolean?>(null)

    /** Null while the server hasn't said. What could lose a date is offered
     *  only where this is true. */
    val kept: StateFlow<Boolean?> = _kept.asStateFlow()

    private val asking = Mutex()

    /** [kept], asked of the server first where it is unknown; one question
     *  at a time. */
    suspend fun check(): Boolean? {
        _kept.value?.let { return it }
        return asking.withLock {
            if (_kept.value == null) {
                try {
                    asked(ask)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Kept as [asked] left it.
                }
            }
            _kept.value
        }
    }

    /** [call] to GET /me/viewings/months, and what its answer says of the
     *  server; its failure is thrown on. */
    suspend fun <T> asked(call: suspend () -> T): T = try {
        call().also { _kept.compareAndSet(null, true) }
    } catch (e: ApiStatusException) {
        if (e.status == 404) _kept.compareAndSet(null, false)
        throw e
    }
}
