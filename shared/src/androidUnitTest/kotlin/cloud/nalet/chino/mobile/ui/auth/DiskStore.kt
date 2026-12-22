package cloud.nalet.chino.mobile.ui.auth

import cloud.nalet.chino.mobile.data.auth.AccountStoreBlob
import cloud.nalet.chino.mobile.data.auth.BaseAccountStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.IOException

/** The accounts' store on a phone whose storage can fill up: it takes
 *  [writesLeft] more writes, and after them none, as a full disk does. Kept
 *  in the test, so that a new process finds what the last one left. */
internal class DiskStore : BaseAccountStore() {
    @Volatile var writesLeft = Int.MAX_VALUE
    private val kept = MutableStateFlow(AccountStoreBlob())

    override fun readBlobBlocking(): AccountStoreBlob = kept.value

    override suspend fun writeBlob(blob: AccountStoreBlob) {
        if (writesLeft <= 0) throw IOException("no space")
        writesLeft--
        kept.value = blob
    }

    override val blobFlow: Flow<AccountStoreBlob> get() = kept
}
