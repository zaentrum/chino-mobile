package cloud.nalet.chino.mobile.ui.auth

import android.app.Application
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.ui.downloads.signOutOfThisPhone
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Change 3.C16 (the specification, chino, section 3.5.5) with one account on
 * the phone and nobody open: one person signed out, and the other's account
 * is the one left. Its code is asked whenever it is chosen. The accounts are
 * invented: Alex signs out, Mia has a code.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OneAccountLeftTest {
    private val app = RuntimeEnvironment.getApplication() as Application
    private val server = WhosWatchingServer().apply { codes = mapOf("mia" to true) }

    @After
    fun tearDown() = server.shutdown()

    private fun AppContainer.open() = accountStore.snapshotBlocking().activeAccount?.id

    /** Mia's account the one left: Alex, open until now, signed out. */
    private fun miaLeft(): AppContainer = server.phone(app, "alex", "mia").also {
        runBlocking { signOutOfThisPhone(it, "alex") }
    }

    @Test
    fun change3_C16_theOneAccountLeftAsksItsCode() = runBlocking {
        val c = miaLeft()

        assertEquals(Opening.CodeAsked(reachable = true), openAccount(c, "mia", OpenedBy.Pick))

        assertNull(c.open())
    }

    @Test
    fun change3_C16_theOneAccountLeftNeverAskedCantBeChosenWithoutTheServer() = runBlocking {
        val c = miaLeft()
        server.down = true

        assertEquals(Opening.CodeAsked(reachable = false), openAccount(c, "mia", OpenedBy.Pick))

        assertNull(c.open())
    }

    @Test
    fun change3_C16_theAccountOpenOnAPhoneWithNoOtherIsNotAsked() = runBlocking {
        val c = server.phone(app, "mia")

        assertEquals(Opening.Opened, openAccount(c, "mia", OpenedBy.Pick))

        assertEquals("mia", c.open())
        assertTrue(server.meAsked.isEmpty())
    }

    @Test
    fun change3_C16_a404OnTheAccountIsNoAnswerNotNoCode() = runBlocking {
        val c = miaLeft()
        server.me = { MockResponse().setResponseCode(404) }

        assertEquals(Opening.CodeAsked(reachable = false), openAccount(c, "mia", OpenedBy.Pick))

        assertNull(c.open())
        assertNull(c.accountStore.snapshotBlocking().accounts.single().lockSet)
    }

    @Test
    fun change3_C16_theTimeAwayIsMeasuredSinceBootNotOnThePhonesClock() {
        val c = miaLeft()
        c.awayClock.left()

        // The time since boot goes on; the phone's clock, which a person can
        // set back, is not looked at.
        ShadowSystemClock.advanceBy(Duration.ofMillis(AWAY_MS))

        assertTrue(assertNotNull(c.awayClock.cameBack()) >= AWAY_MS)
    }

    @Test
    fun change3_C16_noInstallationIdIsHandedOutThatCouldNotBeKept() = runBlocking {
        // The server counts wrong codes by this id: one made anew each time
        // would be a new device each time.
        val store = DiskStore().apply { writesLeft = 0 }

        val handedOut = List(2) { runCatching { store.installationId() }.getOrNull() }

        assertEquals(listOf<String?>(null, null), handedOut)
    }

    @Test
    fun change3_C16_aSecondPickWithoutTheServerKeepsItOpenWithoutItsCode() = runBlocking {
        val c = server.phone(app, "mia")
        c.accountStore.keepLockAndCap("mia", lockSet = true, capped = false)
        c.accountStore.keepBehindWhosWatching()
        server.down = true
        assertEquals(Opening.Opened, openAccount(c, "mia", OpenedBy.Pick))
        assertTrue(c.accountStore.snapshotBlocking().openWithoutItsCode)

        assertEquals(Opening.Opened, openAccount(c, "mia", OpenedBy.Pick))

        assertTrue(c.accountStore.snapshotBlocking().openWithoutItsCode, "the second pick forgot that no code was given")
    }

    @Test
    fun change3_C16_aPickAfterTheOtherAccountWentKeepsItOpenWithoutItsCode() = runBlocking {
        // Started without the server on Mia's downloads, Alex removed, Mia
        // chosen.
        val c = server.phone(app, "mia", "alex")
        c.accountStore.keepLockAndCap("mia", lockSet = true, capped = false)
        server.down = true
        keepOpenedWithoutTheServer(c)
        signOutOfThisPhone(c, "alex")

        assertEquals(Opening.Opened, openAccount(c, "mia", OpenedBy.Pick))

        assertTrue(c.accountStore.snapshotBlocking().openWithoutItsCode, "the pick forgot that no code was given")
    }

    /** Mia's account the one left, on a disk the test fills up. */
    private suspend fun miaLeftOn(disk: DiskStore): AppContainer = server.phone(app, "alex", "mia", disk = disk).also {
        signOutOfThisPhone(it, "alex")
    }

    @Test
    fun change3_C16_onAFullDiskNoCodeIsSentAndNothingOpens() = runBlocking {
        val disk = DiskStore()
        val c = miaLeftOn(disk)
        disk.writesLeft = 0

        assertEquals(Unlock.NoAnswer, unlockAccount(c, "mia", "4821"))

        assertTrue(server.lockRequests.isEmpty())
        assertNull(c.open())
    }

    @Test
    fun change3_C16_onAFullDiskARightCodeOpensNothing() = runBlocking {
        val disk = DiskStore()
        val c = miaLeftOn(disk)
        c.accountStore.installationId()
        disk.writesLeft = 0

        assertEquals(Unlock.NoAnswer, unlockAccount(c, "mia", "4821"))

        assertEquals(1, server.lockRequests.size)
        assertNull(c.open())
    }

    @Test
    fun change3_C16_onAFullDiskAPickOpensNothing() = runBlocking {
        server.codes = emptyMap()
        val disk = DiskStore()
        val c = miaLeftOn(disk)
        disk.writesLeft = 0

        assertNotEquals<Opening>(Opening.Opened, openAccount(c, "mia", OpenedBy.Pick))

        assertNull(c.open())
    }
}
