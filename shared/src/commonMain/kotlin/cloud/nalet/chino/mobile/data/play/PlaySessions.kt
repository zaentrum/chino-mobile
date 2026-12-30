package cloud.nalet.chino.mobile.data.play

import cloud.nalet.chino.mobile.currentTimeMillis
import cloud.nalet.chino.mobile.data.api.ChinoApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** This screen, as its sessions name it: [name] the one its owner gave it,
 *  else its model; [kind] "phone" or "tablet". */
data class PlayScreenName(val name: String, val kind: String)

/**
 * The app's play sessions, each for the account signed in as it is made: its
 * requests go with that account's sign-in, another one signed in by then or
 * not.
 */
class PlaySessions internal constructor(
    private val api: ChinoApi,
    private val scope: CoroutineScope,
    private val accountNow: () -> String?,
    private val bearerOf: suspend (accountId: String) -> String?,
    private val installationId: suspend () -> String,
    private val screen: () -> PlayScreenName,
    private val client: String,
    private val now: () -> Long = { currentTimeMillis() },
    private val server: SessionsKept = SessionsKeptInMemory(),
    /** The server has devices ([PlaySession]). */
    private val tellsMore: () -> Boolean = { false },
) {
    private val openings = PlayOpenings()

    /** The sessions made and not ended: whose pass a link may carry. */
    private val made = MutableStateFlow<List<PlaySession>>(emptyList())

    /** The open session [pass] is of; null where it is none's, as the stream
     *  token is. */
    fun holding(pass: String): PlaySession? = made.value.firstOrNull { it.pass() == pass }

    /** A player's, of a title or one of its extras. [hidden]: the app is not
     *  in front, and it opens once it is. */
    fun play(itemId: String, extraId: String? = null, hidden: Boolean = false): PlaySession =
        session("play", itemId, extraId, castTo = null, hidden = hidden)

    /** One visit to Zap's. */
    fun zap(itemId: String, hidden: Boolean = false): PlaySession = session("zap", itemId, null, castTo = null, hidden = hidden)

    /** A cast's: the screen [castTo] plays the stream by itself, a screen of
     *  its own beside this one. [takesOver]: in place of one of a title it
     *  plays already. [account]: the one that casts, whoever is signed in by
     *  now. */
    fun cast(itemId: String, extraId: String?, castTo: String, takesOver: Boolean = false, account: String? = accountNow()): PlaySession =
        session("play", itemId, extraId, castTo, takesOver, account = account)

    /** A cast's that was opened before the app was started again, as [was]. */
    fun castResume(was: SessionState.Open, itemId: String, extraId: String?, castTo: String): PlaySession =
        session("play", itemId, extraId, castTo, takesOver = true, was = was)

    private fun session(
        kind: String,
        itemId: String,
        extraId: String?,
        castTo: String?,
        takesOver: Boolean = false,
        hidden: Boolean = false,
        was: SessionState.Open? = null,
        account: String? = accountNow(),
    ): PlaySession =
        PlaySession(
            port = AccountSessions(api, account, accountNow, bearerOf),
            kind = kind,
            device = {
                val id = installationId()
                if (castTo != null) {
                    PlayDevice("$id/cast", castTo, "tv")
                } else {
                    screen().let { PlayDevice(id, it.name, it.kind) }
                }
            },
            client = client,
            scope = scope,
            openings = openings,
            now = now,
            itemId = itemId,
            extraId = extraId,
            server = server,
            takesOver = takesOver,
            hidden = hidden,
            was = was,
            tellsMore = tellsMore,
        ).also { session -> made.update { held -> held.filter { it.state.value != SessionState.Closed } + session } }
}

/** One account's requests: with the sign-in of whoever is signed in while
 *  that is [account], else with [account]'s own. */
private class AccountSessions(
    private val api: ChinoApi,
    private val account: String?,
    private val accountNow: () -> String?,
    private val bearerOf: suspend (accountId: String) -> String?,
) : PlaySessionPort {
    private suspend fun bearer(): String? {
        if (account == null || accountNow() == account) return null
        // Its sign-in left the phone: nothing goes out as somebody else.
        return bearerOf(account) ?: error("the account is no longer on this phone")
    }

    override suspend fun open(body: OpenPlaySession): OpenedPlaySession = api.openPlaySession(body, bearer())

    override suspend fun beat(id: String, body: PlayBeat) = api.beatPlaySession(id, body, bearer())

    override suspend fun end(id: String) = api.endPlaySession(id, bearer())
}
