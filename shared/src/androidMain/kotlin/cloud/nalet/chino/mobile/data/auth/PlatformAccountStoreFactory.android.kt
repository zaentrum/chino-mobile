package cloud.nalet.chino.mobile.data.auth

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import cloud.nalet.chino.mobile.feedback.backgroundFailures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

private val Context.accountDataStore by preferencesDataStore(name = "chino_accounts")

actual class PlatformAccountStoreFactory internal constructor(private val make: () -> AccountStore) {
    constructor(context: Context) : this({
        val app = context.applicationContext
        AndroidAccountStore(
            store = app.accountDataStore,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + app.backgroundFailures("AccountStore")),
        )
    })

    actual fun create(): AccountStore = make()
}

/**
 * Single-string-entry DataStore-backed account store. The whole blob (accounts
 * list + active id) is one JSON value under [KEY_BLOB]. Matches the storage
 * pattern in chino-androidtv/AccountStore so the two clients are easy to
 * reason about together; the difference is we use DataStore here instead of
 * EncryptedSharedPreferences (security-level parity with the existing
 * TokenStore — pre-prod hardening is tracked in the README).
 *
 * In-memory MutableStateFlow caches the latest blob so [readBlobBlocking],
 * [currentAccessTokenBlocking], and [snapshotBlocking] are O(1) sync reads.
 * The cache is seeded by a one-time runBlocking on construction (DataStore's
 * file decode runs in well under 5 ms even on a cold launch) and follows
 * every write of this store. It also follows DataStore's own flow, for a
 * write by another instance on the same file, but only to a value that is
 * not older than the cache's: each write numbers itself in the file
 * ([KEY_WRITE], one above the number before it), and DataStore's emission
 * for a write may come after a later write has landed. Such a late emission
 * is never taken, so the cache never goes back to the tokens from before a
 * renewal or an account as it was before a change.
 */
internal class AndroidAccountStore(
    private val store: DataStore<Preferences>,
    scope: CoroutineScope,
) : BaseAccountStore() {
    private val key: Preferences.Key<String> = stringPreferencesKey(KEY_BLOB)
    private val writeKey: Preferences.Key<Long> = longPreferencesKey(KEY_WRITE)

    /** A blob and the number of the write that put it in the file (0: a
     *  file from before writes were numbered, or no file). */
    private data class Written(val number: Long, val blob: AccountStoreBlob)

    // Seed synchronously — runs once at factory.create() and the cost is the
    // first DataStore file read. Subsequent reads come from the cache.
    private val state: MutableStateFlow<Written> = MutableStateFlow(
        runBlocking { read(store.data.first()) },
    )

    init {
        scope.launch {
            store.data.collect { prefs -> take(read(prefs)) }
        }
    }

    override val blobFlow: Flow<AccountStoreBlob> = state.map { it.blob }.distinctUntilChanged()

    override fun readBlobBlocking(): AccountStoreBlob = state.value.blob

    /** A change runs on the caller's thread until it has to wait, then on
     *  DataStore's, and never waits to be given the caller's thread back.
     *  DataStore runs a write's edit in the context it was asked from and
     *  holds every later write of the file until it has: a write asked from a
     *  screen must not need the screen's thread to get done. */
    override suspend fun <T> change(block: suspend () -> T): T =
        withContext(Dispatchers.Unconfined) { super.change(block) }

    override suspend fun writeBlob(blob: AccountStoreBlob) {
        var number = 0L
        store.edit { prefs ->
            number = (prefs[writeKey] ?: 0L) + 1
            prefs[key] = json.encodeToString(AccountStoreBlob.serializer(), blob)
            prefs[writeKey] = number
        }
        take(Written(number, blob))
    }

    /** The cache moves to [written] unless it holds a later write already. */
    private fun take(written: Written) {
        state.update { cached -> if (written.number >= cached.number) written else cached }
    }

    private fun read(prefs: Preferences): Written =
        Written(prefs[writeKey] ?: 0L, prefs[key]?.let { decode(it) } ?: AccountStoreBlob())

    private fun decode(raw: String): AccountStoreBlob =
        runCatching { json.decodeFromString(AccountStoreBlob.serializer(), raw) }
            .getOrElse { AccountStoreBlob() }
}

private const val KEY_BLOB = "blob_v1"

/** The number of the last write, in the same file as the blob. */
private const val KEY_WRITE = "write_v1"
