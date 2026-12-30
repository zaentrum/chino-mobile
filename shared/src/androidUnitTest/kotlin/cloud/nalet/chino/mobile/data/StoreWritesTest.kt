package cloud.nalet.chino.mobile.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.AndroidAccountStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals

/**
 * DataStore runs a write's edit in the context the write was asked from and
 * holds every later write of the file until it has run. No store's write
 * waits for the thread that asked it: one asked by a thread that does nothing
 * more - a screen whose main thread is waiting, or one that is gone - holds up
 * no other.
 */
class StoreWritesTest {
    @get:Rule val folder = TemporaryFolder()

    private val files = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After fun stop() = files.cancel()

    /** A file of this test's own: a write that never ends holds up no other test. */
    private fun dataStore(name: String) =
        PreferenceDataStoreFactory.create(scope = files) { File(folder.root, "$name.preferences_pb") }

    /** [write] asked on a thread that does nothing more after it has asked. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun askedAndLeft(write: suspend () -> Unit) {
        val thread = StandardTestDispatcher()
        CoroutineScope(thread).launch { write() }
        thread.scheduler.runCurrent()
    }

    /** What the next caller does: it waits for its own write to end. */
    private fun next(write: suspend () -> Unit) = runBlocking { withTimeout(10_000) { write() } }

    private fun account(id: String, lastUsedAt: Long) = Account(
        id = id, displayName = id, email = "", accessToken = "access", refreshToken = null,
        expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = lastUsedAt,
    )

    @Test
    fun anAccountWriteWhoseCallerNeverRunsAgainHoldsUpNoOther() {
        val store = AndroidAccountStore(dataStore("accounts"), files)
        askedAndLeft { store.addOrUpdate(account("anna", 2), setActive = true) }

        next { store.addOrUpdate(account("ben", 1), setActive = false) }

        assertEquals(listOf("anna", "ben"), store.snapshotBlocking().accounts.map { it.id })
    }

    @Test
    fun aServerWriteWhoseCallerNeverRunsAgainHoldsUpNoOther() {
        val store = AndroidServerConfigStore(dataStore("server"))
        val server = "https://media.example.com"
        askedAndLeft { store.addRecent(server) }

        next { store.saveWatchlistKinds(server, true) }

        assertEquals(listOf(server), runBlocking { store.recents() })
        assertEquals(true, store.watchlistKindsBlocking(server))
    }

    @Test
    fun aSettingsWriteWhoseCallerNeverRunsAgainHoldsUpNoOther() {
        val store = AndroidSettingsStore(dataStore("settings"))
        askedAndLeft { store.setAutoPlayNext(false) }

        next { store.setCountdownSec(5) }

        val now = runBlocking { store.flow.first() }
        assertEquals(false, now.autoPlayNext)
        assertEquals(5, now.countdownSec)
    }
}
