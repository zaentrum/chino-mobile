package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.data.auth.RenewalPauses
import cloud.nalet.chino.mobile.data.auth.SignInNotAnswered
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import kotlin.test.assertEquals

/** The pauses between sign-in renewals are counted by a clock that runs while
 *  the phone sleeps (issue 92). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RenewalPauseSleepTest {
    @Test
    fun issue92_aPauseGoesOnRunningWhileThePhoneSleeps() = runBlocking {
        val pauses = RenewalPauses()
        var sent = 0
        suspend fun renew() {
            runCatching { pauses.renewal<Unit> { sent++; throw SignInNotAnswered("none") } }
        }
        renew()
        renew()
        assertEquals(1, sent, "no pause runs")
        ShadowSystemClock.simulateDeepSleep(Duration.ofSeconds(6))
        renew()
        assertEquals(2, sent, "held after the phone slept the pause out")
    }
}
