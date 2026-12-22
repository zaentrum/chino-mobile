package cloud.nalet.chino.mobile.data.auth

import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * The pauses after a renewal the sign-in service gave no answer to (issue 92):
 * 5 s, 15 s, 30 s, then 60 s each, and from the start again after an answer.
 * Where the service names a time (Retry-After), that one instead, 5 minutes at
 * the most. While a pause runs no renewal is sent: it fails as the last one
 * did. A person's press ([personPressed]) ends the wait: what they ask for is
 * asked of the sign-in service at once. One renewal is under way at a time
 * already, under [TokenManager]'s lock.
 */
class RenewalPauses(private val time: TimeSource = TimeSource.Monotonic) {
    /** The pause after the [unanswered]th renewal in a row without an answer,
     *  [press] the count of presses as that one was sent. */
    private class Pause(
        val unanswered: Int,
        val since: TimeMark,
        val length: Duration,
        val press: Int,
        val failure: Exception,
    )

    @Volatile
    private var pause: Pause? = null

    /** [send]'s renewal. While a pause runs, and nothing was pressed since the
     *  renewal before was sent, that one's failure instead, nothing sent. */
    suspend fun <T> renewal(send: suspend () -> T): T {
        val press = presses
        val before = pause
        if (before != null && before.press == press && before.since.elapsedNow() < before.length) throw before.failure
        val answered = try {
            send()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val unanswered = before?.unanswered ?: 0
            val named = (e as? SignInNotAnswered)?.retryAfter?.coerceAtMost(LONGEST_NAMED)
            pause = Pause(unanswered + 1, time.markNow(), named ?: PAUSES[minOf(unanswered, PAUSES.lastIndex)], press, e)
            throw e
        }
        pause = null
        return answered
    }

    companion object {
        private val PAUSES = listOf(5.seconds, 15.seconds, 30.seconds, 60.seconds)
        private val LONGEST_NAMED = 5.minutes

        /** How often a person has pressed something in this process. */
        @Volatile
        private var presses = 0

        /** A person pressed something: what follows is asked for at once. */
        fun personPressed() {
            presses += 1
        }
    }
}
