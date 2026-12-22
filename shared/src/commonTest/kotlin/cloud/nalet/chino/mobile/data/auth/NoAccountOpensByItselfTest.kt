package cloud.nalet.chino.mobile.data.auth

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Change 3.C20 (the specification, chino, section 3.5.5): when the account
 * that is open goes - it signs out, is removed, or its sign-in is refused,
 * each of which takes it off the phone through [AccountStore.remove] - the
 * store makes no other account the active one: nobody is active after it,
 * and the app opens on who's watching. Its groundwork beside it: what the
 * server said of each account's code and cap is kept with the account, and
 * the app's installation id stays through every removal.
 */
class NoAccountOpensByItselfTest {
    /** The store as the phone has it, its blob kept in memory. */
    private class MemoryStore(initial: AccountStoreBlob = AccountStoreBlob()) : BaseAccountStore() {
        val blob = MutableStateFlow(initial)
        override fun readBlobBlocking(): AccountStoreBlob = blob.value
        override suspend fun writeBlob(blob: AccountStoreBlob) { this.blob.value = blob }
        override val blobFlow: Flow<AccountStoreBlob> get() = blob
    }

    private fun account(id: String, lastUsedAt: Long = 0) = Account(
        id = id, displayName = id, email = "", accessToken = "tok-$id", refreshToken = null,
        expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = lastUsedAt,
    )

    /** Mia (capped, a child), then Alex, on the phone, [open] the active one. */
    private suspend fun phone(open: String): MemoryStore = MemoryStore().also {
        it.addOrUpdate(account("mia", lastUsedAt = 1))
        it.addOrUpdate(account("alex", lastUsedAt = 2))
        it.setActive(open)
    }

    @Test
    fun change3_C20_theOpenAccountGoneNobodyIsOpenNotTheNextAccount() = runTest {
        // Mia, whose account is capped, signs out: the next account on the
        // phone, Alex's, does not open by itself.
        val store = phone(open = "mia")
        store.remove("mia")
        assertNull(store.snapshotBlocking().activeAccount)
        assertEquals(listOf("alex"), store.snapshotBlocking().accounts.map { it.id })
    }

    @Test
    fun change3_C20_anotherAccountGoneTheOpenOneStaysOpen() = runTest {
        val store = phone(open = "alex")
        store.remove("mia")
        assertEquals("alex", store.snapshotBlocking().activeAccount?.id)
    }

    @Test
    fun change3_C20_theLastAccountGoneNobodyIsLeft() = runTest {
        val store = phone(open = "alex")
        store.remove("alex")
        store.remove("mia")
        assertNull(store.snapshotBlocking().activeAccount)
        assertTrue(store.snapshotBlocking().accounts.isEmpty())
    }

    @Test
    fun change3_C20_whatTheServerSaidOfTheCodeAndTheCapIsKeptThroughASignIn() = runTest {
        val store = phone(open = "alex")
        store.keepLockAndCap("alex", lockSet = true, capped = false)
        store.keepLockAndCap("mia", lockSet = false, capped = true)
        // Alex signs in again: new tokens, and nothing said of the code.
        store.addOrUpdate(account("alex", lastUsedAt = 3).copy(accessToken = "new"))
        val alex = store.snapshotBlocking().accounts.single { it.id == "alex" }
        assertEquals("new", alex.accessToken)
        assertEquals(true, alex.lockSet)
        assertEquals(false, alex.capped)
        // Asked again, the answer replaces what was kept.
        store.keepLockAndCap("alex", lockSet = false, capped = false)
        assertEquals(false, store.snapshotBlocking().accounts.single { it.id == "alex" }.lockSet)
        // An account not on the phone: nothing.
        store.keepLockAndCap("ben", lockSet = true, capped = true)
        assertEquals(listOf("alex", "mia"), store.snapshotBlocking().accounts.map { it.id })
        // Never asked: unknown, not "no code".
        store.addOrUpdate(account("ben"))
        assertNull(store.snapshotBlocking().accounts.single { it.id == "ben" }.lockSet)
    }

    @Test
    fun change3_C16_behindWhosWatchingTheActiveAccountStaysThatUntilAnAccountOpens() = runTest {
        val store = phone(open = "alex")
        assertFalse(store.snapshotBlocking().behindWhosWatching)

        store.keepBehindWhosWatching()
        // Still the active one, and so after the next start.
        assertEquals("alex", store.snapshotBlocking().activeAccount?.id)
        assertTrue(MemoryStore(store.blob.value).snapshotBlocking().behindWhosWatching)

        store.setActive("alex")
        assertFalse(store.snapshotBlocking().behindWhosWatching)
    }

    @Test
    fun change3_C20_theInstallationIdIs32HexDigitsAndStaysThroughEveryRemoval() = runTest {
        val store = phone(open = "alex")
        val id = store.installationId()
        assertTrue(Regex("^[0-9a-f]{32}$").matches(id), id)
        store.remove("alex")
        store.remove("mia")
        assertEquals(id, store.installationId())
        // Kept with the accounts' blob: a store read from it again has it.
        assertEquals(id, MemoryStore(store.blob.value).installationId())
        // Another installation has another one.
        assertNotEquals(id, MemoryStore().installationId())
    }
}
