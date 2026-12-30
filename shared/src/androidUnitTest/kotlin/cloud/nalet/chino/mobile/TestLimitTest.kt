package cloud.nalet.chino.mobile

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** The limit of each single test is in place: without its entry in
 *  META-INF/services, or off the JUnit Platform, no test would have one and
 *  nothing else would say so. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TestLimitTest {
    @Test
    fun aTestRunsUnderTheLimit() {
        assertEquals("TestLimitTest > aTestRunsUnderTheLimit", System.getProperty(TestLimit.RUNNING))
    }
}
