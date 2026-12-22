package cloud.nalet.chino.mobile.data.auth

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * An account signed in again with no refresh token, or an empty one, keeps
 * the one the phone has of it: an empty one never takes its place.
 */
class RefreshTokenKeptTest {
    /** The store as the phone has it, its blob kept in memory. */
    private class MemoryStore : BaseAccountStore() {
        val blob = MutableStateFlow(AccountStoreBlob())
        override fun readBlobBlocking(): AccountStoreBlob = blob.value
        override suspend fun writeBlob(blob: AccountStoreBlob) { this.blob.value = blob }
        override val blobFlow: Flow<AccountStoreBlob> get() = blob
    }

    private fun viewer(accessToken: String, refreshToken: String?) = Account(
        id = "viewer", displayName = "Viewer", email = "", accessToken = accessToken, refreshToken = refreshToken,
        expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
    )

    @Test
    fun anAccountSignedInAgainWithoutARefreshTokenKeepsTheOneItHad() = runTest {
        val store = MemoryStore()
        fun kept() = store.snapshotBlocking().accounts.single()
        store.addOrUpdate(viewer("access-1", "refresh-1"))
        for (none in listOf(null, "", " ")) {
            store.addOrUpdate(viewer("again", none))
            assertEquals("again", kept().accessToken)
            assertEquals("refresh-1", kept().refreshToken)
        }
        store.addOrUpdate(viewer("access-2", "refresh-2"))
        assertEquals("refresh-2", kept().refreshToken)
    }
}
