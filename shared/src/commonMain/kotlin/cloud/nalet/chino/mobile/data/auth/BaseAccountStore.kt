package cloud.nalet.chino.mobile.data.auth

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

/**
 * Platform-agnostic AccountStore logic — owns JSON encode/decode, accounts-
 * list sorting, active-id maintenance, and the legacy migration. Sub-classes
 * supply the raw String storage (Android DataStore Preferences, iOS
 * NSUserDefaults).
 *
 * Concurrency: the underlying platform storage is single-writer per-process
 * and atomic at the file level on both Android (DataStore commit) and iOS
 * (NSUserDefaults synchronize). Each change reads the blob and writes it
 * whole, one change at a time ([changing]): what one decides from the blob
 * it read - which account was signed in, say - holds for what it writes.
 * The "blob is one big JSON string" model means every mutation is a full
 * rewrite — fine because account changes happen at human-tap cadence, never
 * in hot paths.
 */
abstract class BaseAccountStore : AccountStore {
    protected val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** One change of the blob at a time: each reads it and writes it whole. */
    private val changing = Mutex()

    /** Synchronous read used by snapshotBlocking + currentAccessTokenBlocking +
     *  the addOrUpdate / remove / setActive read-modify-write cycle. Platform
     *  storages (DataStore prefs, NSUserDefaults) all expose a synchronous
     *  read path that's fast enough for these call sites. */
    protected abstract fun readBlobBlocking(): AccountStoreBlob

    /** Asynchronous write — DataStore's edit{} is suspending on Android; the
     *  iOS impl wraps an NSUserDefaults set + MutableStateFlow emit in a
     *  no-op suspend so the signature lines up. */
    protected abstract suspend fun writeBlob(blob: AccountStoreBlob)

    /** Hot flow of the current blob — emits on every successful write so the
     *  navigator + picker stay in sync. */
    protected abstract val blobFlow: Flow<AccountStoreBlob>

    // Lazy because the base-class constructor runs BEFORE the subclass
    // initializes its `override val blobFlow` — eager init here would
    // dereference a null blobFlow and crash on first collect (observed:
    // BaseAccountStore$special$$inlined$map$2 NPE in AppContainer.init
    // when collecting activeAccountId for the Telemetry / stream-token
    // wiring). Deferring to first access lets the subclass finish init
    // first.
    override val accounts: Flow<List<Account>> by lazy {
        blobFlow.map { it.accounts }.distinctUntilChanged()
    }
    override val activeAccountId: Flow<String?> by lazy {
        blobFlow.map { it.activeId }.distinctUntilChanged()
    }
    override val activeAccount: Flow<Account?> by lazy {
        blobFlow.map { b -> b.accounts.firstOrNull { it.id == b.activeId } }.distinctUntilChanged()
    }
    override val openWithoutItsCode: Flow<Boolean> by lazy {
        blobFlow.map { it.activeOpenWithoutItsCode() }.distinctUntilChanged()
    }

    override suspend fun addOrUpdate(account: Account, setActive: Boolean) = changing.withLock {
        val blob = readBlobBlocking()
        val before = blob.accounts.firstOrNull { it.id == account.id }
        val without = blob.accounts.filter { it.id != account.id }
        // A sign-in says nothing of the code or the cap: what the server
        // said of them last stays until it is asked again.
        val kept = account.copy(
            lockSet = account.lockSet ?: before?.lockSet,
            capped = account.capped ?: before?.capped,
            limited = account.limited ?: before?.limited,
            askedForCode = account.askedForCode || before?.askedForCode == true,
        )
        val updated = (without + kept).sortedByDescending { it.lastUsedAt }
        writeBlob(blob.copy(
            accounts = updated,
            activeId = if (setActive) account.id else blob.activeId,
            openWithoutItsCode = if (setActive) null else blob.openWithoutItsCode,
            behindWhosWatching = if (setActive) null else blob.behindWhosWatching,
        ))
    }

    override suspend fun remove(id: String) = changing.withLock {
        val blob = readBlobBlocking()
        val updated = blob.accounts.filter { it.id != id }
        // Nobody is active after the active account goes: not the next one,
        // which may be another person's (change 3.C20). Who's watching
        // follows, or sign in where nobody is left.
        val newActive = blob.activeId.takeUnless { it == id }
        writeBlob(blob.copy(accounts = updated, activeId = newActive, openWithoutItsCode = blob.openWithoutItsCode.takeUnless { it == id }))
    }

    override suspend fun keepLockAndCap(id: String, lockSet: Boolean?, capped: Boolean?, limited: Boolean?) = changing.withLock {
        val blob = readBlobBlocking()
        if (blob.accounts.none { it.id == id }) return@withLock
        writeBlob(blob.copy(accounts = blob.accounts.map {
            if (it.id == id) it.copy(lockSet = lockSet, capped = capped, limited = limited ?: it.limited) else it
        }))
    }

    override suspend fun markAskedForCode(id: String) = changing.withLock {
        val blob = readBlobBlocking()
        if (blob.accounts.none { it.id == id }) return@withLock
        writeBlob(blob.copy(accounts = blob.accounts.map { if (it.id == id) it.copy(askedForCode = true) else it }))
    }

    override suspend fun installationId(): String = changing.withLock {
        val blob = readBlobBlocking()
        blob.installationId?.takeIf { INSTALLATION_ID.matches(it) } ?: newInstallationId().also {
            writeBlob(blob.copy(installationId = it))
        }
    }

    override suspend fun removeDeleted(id: String): RemovedAccount? = changing.withLock {
        val blob = readBlobBlocking()
        if (blob.accounts.none { it.id == id }) return@withLock null
        val wasActive = blob.activeId == id
        // Nobody signed in after the account signed in: not the next one,
        // whose name the deleted account's screens would write in.
        writeBlob(blob.copy(
            accounts = blob.accounts.filter { it.id != id },
            activeId = blob.activeId.takeUnless { wasActive },
            openWithoutItsCode = blob.openWithoutItsCode.takeUnless { it == id },
        ))
        if (wasActive) RemovedAccount.WasActive else RemovedAccount.WasOther
    }

    override suspend fun setActive(id: String, withoutItsCode: Boolean) = changing.withLock {
        val blob = readBlobBlocking()
        if (blob.accounts.none { it.id == id }) return@withLock
        // Bump lastUsedAt so the picker preserves recency ordering across
        // sessions — most-recent shows leftmost.
        val now = cloud.nalet.chino.mobile.currentTimeMillis()
        val updated = blob.accounts.map { if (it.id == id) it.copy(lastUsedAt = now) else it }
        // Opened without its code, or not: what was kept of the account open
        // until now goes with it.
        writeBlob(blob.copy(accounts = updated, activeId = id, openWithoutItsCode = id.takeIf { withoutItsCode }, behindWhosWatching = null))
    }

    override suspend fun keepBehindWhosWatching() = changing.withLock {
        val blob = readBlobBlocking()
        val active = blob.activeId ?: return@withLock
        writeBlob(blob.copy(behindWhosWatching = active))
    }

    override suspend fun forgetNotOpen() = changing.withLock {
        writeBlob(readBlobBlocking().copy(behindWhosWatching = null, openWithoutItsCode = null))
    }

    override suspend fun keepOpenWithoutItsCode(id: String) = changing.withLock {
        val blob = readBlobBlocking()
        if (blob.activeId != id || blob.accounts.none { it.id == id }) return@withLock
        writeBlob(blob.copy(openWithoutItsCode = id))
    }

    override fun snapshotBlocking(): AccountStore.Snapshot {
        val blob = readBlobBlocking()
        val active = blob.accounts.firstOrNull { it.id == blob.activeId }
        return AccountStore.Snapshot(
            accounts = blob.accounts,
            activeAccount = active,
            openWithoutItsCode = blob.activeOpenWithoutItsCode(),
            behindWhosWatching = active != null && blob.behindWhosWatching == active.id,
        )
    }

    override fun currentAccessTokenBlocking(): String? {
        val blob = readBlobBlocking()
        return blob.accounts.firstOrNull { it.id == blob.activeId }?.accessToken
    }

    override suspend fun updateTokensForBlocking(accountId: String, tokens: Tokens, replacing: String?) = changing.withLock {
        val blob = readBlobBlocking()
        val updated = blob.accounts.map {
            if (it.id == accountId && (replacing == null || it.refreshToken == replacing)) {
                it.copy(
                    accessToken = tokens.accessToken,
                    refreshToken = tokens.refreshToken ?: it.refreshToken,
                    expiresAtEpochMillis = tokens.expiresAtEpochMillis,
                )
            } else it
        }
        writeBlob(blob.copy(accounts = updated))
    }

    override suspend fun migrateFromTokenStoreIfPresent(legacy: TokenStore) {
        // Skip when we already have accounts — running this on every launch
        // is fine because the no-op branch is a single read.
        if (readBlobBlocking().accounts.isNotEmpty()) return
        val tokens = legacy.current() ?: return
        // Synthetic id; will be replaced by the real `sub` after the next
        // userinfo round-trip in the AuthScreenModel.
        val synthetic = Account(
            id = "legacy",
            displayName = "Account",
            email = "",
            accessToken = tokens.accessToken,
            refreshToken = tokens.refreshToken,
            expiresAtEpochMillis = tokens.expiresAtEpochMillis,
            lastUsedAt = cloud.nalet.chino.mobile.currentTimeMillis(),
        )
        addOrUpdate(synthetic, setActive = true)
        legacy.clear()
    }
}

/** Whether the account open now was opened without its code. */
private fun AccountStoreBlob.activeOpenWithoutItsCode(): Boolean =
    activeId != null && openWithoutItsCode == activeId && accounts.any { it.id == activeId }

/** An installation id as chino-api takes one: 32 hex digits. */
private val INSTALLATION_ID = Regex("^[0-9a-f]{32}$")

/** A new installation id: 16 random bytes from the platform's secure
 *  source, as 32 lower-case hex digits. */
internal fun newInstallationId(): String =
    cloud.nalet.chino.mobile.secureRandomBytes(16).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
