package cloud.nalet.chino.mobile.ui.auth

import android.app.Application
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Change 3.C16 at a start without the server, on the account's downloads
 * (the specification, chino, section 3.5.5): the account open last is open
 * without its code where it has one, or may have one, and the server's next
 * answer sends the app to who's watching. An account the server last said
 * has no code is left alone. What the app's start does, on the phone's own
 * storage; the accounts are invented: Alex is open, Mia beside.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OpenedWithoutTheServerTest {
    private val app = RuntimeEnvironment.getApplication() as Application
    private val server = WhosWatchingServer()

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun change3_C16_startedWithoutTheServerAnAccountWithoutACodeIsLeftAlone() = runBlocking {
        val c = server.phone(app, "alex", "mia")
        c.accountStore.keepLockAndCap("alex", lockSet = false, capped = false)
        c.accountStore.keepLockAndCap("mia", lockSet = true, capped = false)

        keepOpenedWithoutTheServer(c)

        assertFalse(c.accountStore.snapshotBlocking().openWithoutItsCode)
    }

    @Test
    fun change3_C16_startedWithoutTheServerAnAccountWithACodeIsOpenWithoutIt() = runBlocking {
        val c = server.phone(app, "alex", "mia")
        c.accountStore.keepLockAndCap("alex", lockSet = true, capped = false)

        keepOpenedWithoutTheServer(c)

        assertTrue(c.accountStore.snapshotBlocking().openWithoutItsCode)
    }

    @Test
    fun change3_C16_startedWithoutTheServerTheOneAccountBehindWhosWatchingIsOpenWithoutItsCode() = runBlocking {
        val c = server.phone(app, "alex")
        c.accountStore.keepLockAndCap("alex", lockSet = true, capped = false)
        c.accountStore.keepBehindWhosWatching()

        keepOpenedWithoutTheServer(c)

        assertTrue(c.accountStore.snapshotBlocking().openWithoutItsCode)
    }

    @Test
    fun change3_C16_startedWithoutTheServerAnAccountTheServerNeverAnsweredForIsOpenWithoutItsCode() = runBlocking {
        // Nothing known of Alex's code: it may have one.
        val c = server.phone(app, "alex", "mia")

        keepOpenedWithoutTheServer(c)

        assertTrue(c.accountStore.snapshotBlocking().openWithoutItsCode)
    }
}
