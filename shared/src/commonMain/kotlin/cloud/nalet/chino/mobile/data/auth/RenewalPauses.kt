package cloud.nalet.chino.mobile.data.auth

import cloud.nalet.chino.mobile.sinceBootMillis
import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * The pauses after a renewal the sign-in service gave no answer to (issue 92):
 * 5 s, 15 s, 30 s, then 60 s each, and from the start again after an answer.
 * Where the service names a time (Retry-After), that one instead, 5 minutes at
 * the most, and it is no step of the others. While a pause runs no renewal is
 * sent: it fails as the last one did. A person's press ([personPressed]) ends
 * the wait: what they ask for is asked of the sign-in service at once. One
 * renewal is under way at a time already, under [TokenManager]'s lock.
 *
 * A pause about the service ([SignInNotAnswered.aboutService], and no answer
 * at all) holds every renewal; any other holds the renewals of the one sign-in
 * it was about, and another account's is sent.
 */
class RenewalPauses(private val time: TimeSource = SinceBoot) {
    /** A pause after a renewal without an answer, the [steps]th step of the
     *  pauses taken, [press] the count of presses as that one was sent. */
    private class Pause(
        val steps: Int,
        val since: TimeMark,
        val length: Duration,
        val press: Int,
        val failure: Exception,
    )

    /** The pauses, under [SERVICE] the one that holds every renewal, else
     *  under the sign-in it holds. */
    @Volatile
    private var pauses: Map<String, Pause> = emptyMap()

    /** [send]'s renewal of the sign-in [of] (its refresh token). While a pause
     *  holds it, and nothing was pressed since the renewal before was sent,
     *  that one's failure instead, nothing sent. */
    suspend fun <T> renewal(of: String = ONE, send: suspend () -> T): T {
        val press = presses
        val before = pauses
        listOfNotNull(before[SERVICE], before[of])
            .firstOrNull { it.press == press && it.since.elapsedNow() < it.length }
            ?.let { throw it.failure }
        val answered = try {
            send()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val under = if ((e as? SignInNotAnswered)?.aboutService != false) SERVICE else of
            val steps = before[under]?.steps ?: 0
            val named = (e as? SignInNotAnswered)?.retryAfter?.coerceAtMost(LONGEST_NAMED)
            pauses = pauses + (
                under to Pause(
                    steps = if (named == null) steps + 1 else steps,
                    since = time.markNow(),
                    length = named ?: PAUSES[minOf(steps, PAUSES.lastIndex)],
                    press = press,
                    failure = e,
                )
                )
            throw e
        }
        pauses = pauses - SERVICE - of
        return answered
    }

    companion object {
        private val PAUSES = listOf(5.seconds, 15.seconds, 30.seconds, 60.seconds)
        private val LONGEST_NAMED = 5.minutes

        /** No sign-in's refresh token is empty. */
        private const val SERVICE = ""

        /** The one sign-in of a caller that names none. */
        private const val ONE = "-"

        /** How often a person has pressed something in this process. */
        @Volatile
        private var presses = 0

        /** A person pressed something: what follows is asked for at once. */
        fun personPressed() {
            presses += 1
        }
    }
}

/** The time since the device started, its sleep counted in
 *  ([sinceBootMillis]): a pause goes on running while the device sleeps. */
private object SinceBoot : TimeSource {
    override fun markNow(): TimeMark {
        val at = sinceBootMillis()
        return object : TimeMark {
            override fun elapsedNow(): Duration = (sinceBootMillis() - at).milliseconds
        }
    }
}
