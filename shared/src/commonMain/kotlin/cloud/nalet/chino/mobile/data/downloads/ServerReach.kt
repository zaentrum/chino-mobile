package cloud.nalet.chino.mobile.data.downloads

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Whether the connected server answers. */
enum class Reach {
    /** Not asked yet. */
    Unknown,
    Reachable,

    /** It did not answer: the phone has no connection, or the server is
     *  down. The app opens on the downloads then. */
    Unreachable,
}

/** What the server's /api/config says it offers (`features`). A server
 *  from before a feature leaves it out: [downloads] is on unless the server
 *  says false, as its own default is. */
@Serializable
data class ServerFeatures(
    val downloads: Boolean = true,
    val feedback: Boolean = false,
    /** The account keeps Separate movies and shows, and a list is answered
     *  by kind (changes 8.C18 and 16.C25 of the specification); off where
     *  the server doesn't say. */
    @SerialName("watchlist_kinds") val watchlistKinds: Boolean = false,
    /** The server serves what its addons add to the apps, at portal-api's
     *  /api/portal/contributions/chino (19.4.1): without it the app asks
     *  nothing of them. Off where the server doesn't say. */
    val extensions: Boolean = false,
    /** The account keeps the rows of home it switched off, and settings
     *  offers the group home (change 16.C28); off where the server doesn't
     *  say: no group, and home shows every row. */
    @SerialName("home_rows") val homeRows: Boolean = false,
    /** The server orders movies and shows by how often they were watched and
     *  says the number (change 5.C23): without it the two sorts aren't
     *  offered. Off where the server doesn't say. */
    @SerialName("most_watched") val mostWatched: Boolean = false,
    /** The server ranks an account's watch history by how often each title
     *  was watched (change 16.C32): without it the watch history offers no
     *  "most watched". Off where the server doesn't say. */
    @SerialName("history_most_watched") val historyMostWatched: Boolean = false,
    /** The account keeps audio, subtitles, auto-skip intros, auto-play next
     *  and the countdown (change 16.C34): without it they are the phone's. */
    @SerialName("playback_settings") val playbackSettings: Boolean = false,
    /** The server tells a person's devices of each other (change 14.C19):
     *  without it the app connects to nothing, and shows no bar, list or
     *  switch of it. Off where the server doesn't say. */
    val devices: Boolean = false,
    /** A title can be started on another of the person's devices, and moved
     *  there (change 14.C24). Off where the server doesn't say. */
    @SerialName("device_moves") val deviceMoves: Boolean = false,
    /** A person can say that a title is the wrong one (change 6.C31): without
     *  it no title's page has the menu. The server writes this one in camel
     *  case. */
    val wrongTitle: Boolean = false,
)

@Serializable
private data class ConfigDoc(val product: String? = null, val features: ServerFeatures? = null)

private val configJson = Json { ignoreUnknownKeys = true; coerceInputValues = true }

/**
 * Whether the connected server can be reached, and what it offers. [fetch]
 * asks its unauthenticated /api/config - the one request every chino
 * server answers without a sign-in - and gives its text, or throws when no
 * answer came; [networkUp] is the platform's word on whether the phone has
 * a connection at all (null where it cannot tell), so a phone in airplane
 * mode is unreachable at once, without a request that has to time out.
 *
 * Whether the server fills lists by kind is known from the start
 * ([watchlistKinds]): [keptWatchlistKinds] is what the server said the last
 * time it answered, kept on the device with the server, and every answer is
 * kept again through [keepWatchlistKinds].
 */
class ServerReach(
    private val fetch: suspend () -> String?,
    private val networkUp: () -> Boolean? = { null },
    /** features.watchlist_kinds as the server said it the last time it
     *  answered, kept on the device with the server; null where it never
     *  did. */
    keptWatchlistKinds: Boolean?,
    /** Keeps features.watchlist_kinds as the server says it now. */
    private val keepWatchlistKinds: suspend (Boolean) -> Unit,
) {
    private val _state = MutableStateFlow(Reach.Unknown)
    val state: StateFlow<Reach> = _state.asStateFlow()

    private val _answers = MutableStateFlow(0L)

    /** How many answers the server gave in this process: /api/config looked
     *  at ([check]) and every request of the app's that had a 2xx. One more
     *  is the server answering again - after the account lock opened an
     *  account without the server's word on its code, say (3.C16). */
    val answers: StateFlow<Long> = _answers.asStateFlow()

    private val _features = MutableStateFlow<ServerFeatures?>(null)

    /** What the server said it offers the last time it answered; null
     *  before it has. */
    val features: StateFlow<ServerFeatures?> = _features.asStateFlow()

    /** What is kept on the device of features.watchlist_kinds. */
    private var kept: Boolean? = keptWatchlistKinds

    private val _watchlistKinds = MutableStateFlow(keptWatchlistKinds ?: false)

    /** Whether the server keeps Separate movies and shows and fills a list
     *  by kind (features.watchlist_kinds): as it said the last time it
     *  answered - in this process, else before, as kept on the device - so
     *  known from the start, before the server answers and where it
     *  doesn't; off where it never said. */
    val watchlistKinds: StateFlow<Boolean> = _watchlistKinds.asStateFlow()

    /** Asks the server now. */
    suspend fun check(): Reach {
        if (networkUp() == false) return set(Reach.Unreachable)
        val doc = try {
            fetch()?.let { configJson.decodeFromString(ConfigDoc.serializer(), it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (doc == null) return set(Reach.Unreachable)
        val features = doc.features ?: ServerFeatures()
        _features.value = features
        _watchlistKinds.value = features.watchlistKinds
        keep(features.watchlistKinds)
        set(Reach.Reachable)
        answered()
        return Reach.Reachable
    }

    /** [on] kept on the device where it isn't yet. The copy is a
     *  convenience: the answer stands without it. */
    private suspend fun keep(on: Boolean) {
        if (kept == on) return
        try {
            keepWatchlistKinds(on)
            kept = on
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Unit
        }
    }

    /** What another request found: it was answered, or not. */
    fun report(answered: Boolean) {
        set(if (answered) Reach.Reachable else Reach.Unreachable)
        if (answered) answered()
    }

    /**
     * A request of the app's to the server had its answer (a 2xx): the
     * server can be reached, from now on - the downloads, "check needed" and
     * the bell follow at once, not only at the next look at /api/config.
     * True where it was out of reach until now: what waited for it can go.
     */
    fun requestAnswered(): Boolean {
        val was = _state.value
        set(Reach.Reachable)
        answered()
        return was == Reach.Unreachable
    }

    private fun answered() {
        _answers.update { it + 1 }
    }

    private fun set(r: Reach): Reach {
        _state.value = r
        return r
    }
}

/** How often the shell looks at the server while it shows, the server
 *  answering or not: a server that stops is noticed within one look, and
 *  one that is back again too. */
const val SERVER_LOOK_MS = 15_000L

/**
 * Looks at the server every [everyMs] for as long as it is let run - while
 * the shell shows, the app in front: Home, Movies and Shows hear at once
 * that it stopped - the banner over what they show, the bell gone - or that
 * it answers again, wherever the person is, without a tab change.
 */
suspend fun ServerReach.keepLooking(everyMs: Long = SERVER_LOOK_MS) {
    while (true) {
        delay(everyMs)
        check()
    }
}

/** Where the app opens. */
enum class StartScreen {
    AddServer,
    SignIn,
    AccountPicker,
    Home,

    /** The shell, on its downloads: the server cannot be reached. */
    Downloads,

    /** "Who's watching?", then the shell on its downloads: the server
     *  cannot be reached and the phone has several accounts - each sees its
     *  own downloads, and the picker needs no server. */
    AccountPickerThenDownloads,
}

/**
 * Where the app opens: without a server, where one is added; with one that
 * cannot be reached, on the account's downloads - which play without it -
 * after "Who's watching?" where the phone has several accounts. Downloads
 * are an account's: nobody signed in sees none, and the sign-in waits for
 * the server. Else as before: the sign-in, the account picker for several
 * accounts, the shell. Accounts on the phone with none of them signed in -
 * the one signed in deleted - open on the account picker too.
 * [downloadsSupported]: the platform keeps downloads (Android); without them
 * the server's reach changes nothing. [offlineOpensTheOpenAccount]: without
 * the server, several accounts open on the downloads of the one open last,
 * where one is, and who's watching is not asked first - no account with a
 * code can be chosen there without the server (the account lock's rule
 * that waits for the owner's word).
 */
fun startScreen(
    serverConfigured: Boolean,
    accounts: Int,
    hasActiveAccount: Boolean,
    reach: Reach,
    downloadsSupported: Boolean,
    offlineOpensTheOpenAccount: Boolean = false,
): StartScreen {
    val offline = reach == Reach.Unreachable && downloadsSupported
    return when {
        !serverConfigured -> StartScreen.AddServer
        accounts == 0 -> StartScreen.SignIn
        offline && hasActiveAccount && offlineOpensTheOpenAccount -> StartScreen.Downloads
        offline && (accounts >= 2 || !hasActiveAccount) -> StartScreen.AccountPickerThenDownloads
        offline -> StartScreen.Downloads
        accounts >= 2 || !hasActiveAccount -> StartScreen.AccountPicker
        else -> StartScreen.Home
    }
}
