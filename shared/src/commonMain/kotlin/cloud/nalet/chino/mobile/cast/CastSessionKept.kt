package cloud.nalet.chino.mobile.cast

/**
 * The id of the cast's play session, with the cast's own data on the phone,
 * so that the session is heard from again once the app was started again. It
 * is in no log, and the app's data is in no backup.
 */
internal class CastSessionKept(private val store: CastOwnerStore) {
    /** The one kept for [accountId]; null where there is none of its own. */
    fun read(accountId: String): String? =
        store.read(ID)?.takeIf { it.isNotEmpty() && store.read(ACCOUNT) == accountId }

    fun write(accountId: String, sessionId: String) {
        store.write(ACCOUNT, accountId)
        store.write(ID, sessionId)
    }

    fun clear() {
        store.write(ID, "")
        store.write(ACCOUNT, "")
    }

    private companion object {
        const val ID = "session"
        const val ACCOUNT = "session-account"
    }
}
