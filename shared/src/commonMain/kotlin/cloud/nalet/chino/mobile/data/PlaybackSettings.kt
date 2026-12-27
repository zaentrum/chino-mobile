package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.api.ChinoApi
import cloud.nalet.chino.mobile.ui.player.languageTag
import cloud.nalet.chino.mobile.ui.player.normalizeLang
import cloud.nalet.chino.mobile.ui.player.scriptFor
import cloud.nalet.chino.mobile.ui.settings.AUDIO_ORIGINAL
import cloud.nalet.chino.mobile.ui.settings.SUBTITLES_OFF
import cloud.nalet.chino.mobile.ui.settings.phoneLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/*
 * Audio, subtitles, auto-skip intros, auto-play next and the countdown, kept
 * with the account (change 16.C34, section 16.4.9 of the specification).
 */

/**
 * The five fields, each in the form the server takes it: [audio] "original"
 * or a language tag, [subtitles] "off" or a language tag, [countdown] 1 to
 * 15. Null where nothing was chosen - or, of a change, where the field is
 * not part of it.
 */
@Serializable
data class PlaybackChoices(
    val audio: String? = null,
    val subtitles: String? = null,
    val skipIntro: Boolean? = null,
    val playNext: Boolean? = null,
    val countdown: Int? = null,
) {
    /** These, with [change]'s value for each field that is in both. */
    fun replacedBy(change: PlaybackChoices) = PlaybackChoices(
        audio?.let { change.audio ?: it },
        subtitles?.let { change.subtitles ?: it },
        skipIntro?.let { change.skipIntro ?: it },
        playNext?.let { change.playNext ?: it },
        countdown?.let { change.countdown ?: it },
    )

    /** These, and [other]'s where nothing is chosen here. */
    fun or(other: PlaybackChoices) = PlaybackChoices(
        audio ?: other.audio,
        subtitles ?: other.subtitles,
        skipIntro ?: other.skipIntro,
        playNext ?: other.playNext,
        countdown ?: other.countdown,
    )

    operator fun get(field: PlaybackField): JsonPrimitive? = when (field) {
        PlaybackField.Audio -> audio?.let(::JsonPrimitive)
        PlaybackField.Subtitles -> subtitles?.let(::JsonPrimitive)
        PlaybackField.SkipIntro -> skipIntro?.let(::JsonPrimitive)
        PlaybackField.PlayNext -> playNext?.let(::JsonPrimitive)
        // An Int: written 3, never 3.0.
        PlaybackField.Countdown -> countdown?.let(::JsonPrimitive)
    }

    fun without(field: PlaybackField) = PlaybackChoices(
        audio.takeUnless { field == PlaybackField.Audio },
        subtitles.takeUnless { field == PlaybackField.Subtitles },
        skipIntro.takeUnless { field == PlaybackField.SkipIntro },
        playNext.takeUnless { field == PlaybackField.PlayNext },
        countdown.takeUnless { field == PlaybackField.Countdown },
    )
}

/** A field, by the name it has on the wire. */
enum class PlaybackField(val wire: String) {
    Audio("audio_language"),
    Subtitles("subtitle_language"),
    SkipIntro("auto_skip_intro"),
    PlayNext("auto_play_next"),
    Countdown("countdown_seconds"),
}

/** What the server calls the original audio; the app keeps [AUDIO_ORIGINAL]. */
private const val SERVER_ORIGINAL = "original"

/** [code], an audio setting as the app keeps it, as it is sent: "orig" is
 *  "original", a language its shortest tag; null where it names none. */
fun sentAudio(code: String): String? =
    if (code.equals(AUDIO_ORIGINAL, ignoreCase = true)) SERVER_ORIGINAL else sentLanguage(code)

/** [code], a subtitle setting, as it is sent: "off", or the language's
 *  shortest tag; null where it names none. */
fun sentSubtitles(code: String): String? =
    if (code.equals(SUBTITLES_OFF, ignoreCase = true)) SUBTITLES_OFF else sentLanguage(code)

private fun sentLanguage(code: String): String? = languageTag(code).takeIf { it.isNotEmpty() && it.length <= 35 }

/** What an app that writes every setting at once (iOS) has a choice in: only
 *  what differs from [first], its first values before this change. */
fun choicesDifferingFrom(kept: AppSettings, first: AppSettings = AppSettings()) = PlaybackChoices(
    audio = kept.preferredAudioLang.takeIf { it != first.preferredAudioLang }?.let(::sentAudio),
    subtitles = kept.preferredSubLang.takeIf { it != first.preferredSubLang }?.let(::sentSubtitles),
    skipIntro = kept.autoSkipIntro.takeIf { it != first.autoSkipIntro },
    playNext = kept.autoPlayNext.takeIf { it != first.autoPlayNext },
    countdown = kept.countdownSec.takeIf { it != first.countdownSec }?.coerceIn(1, 15),
)

/** The first subtitle setting (change 16.C18): the phone's language where the
 *  server's subtitle languages name it, else off - also where the list is
 *  empty, or was never heard ([server] null): never a guess. */
fun firstSubtitles(phone: String?, server: List<String>?): String {
    val own = phoneLanguage(phone)
    if (server == null || languageTag(own).isEmpty()) return SUBTITLES_OFF
    val script = scriptFor(own)
    val offered = server.any {
        normalizeLang(it) == normalizeLang(own) && (scriptFor(it).isEmpty() || script.isEmpty() || scriptFor(it) == script)
    }
    return if (offered) own else SUBTITLES_OFF
}

/** What the phone keeps of one account: what the server last answered, and
 *  the changes the person made that it has not taken yet. */
@Serializable
data class KeptPlayback(
    val known: PlaybackChoices = PlaybackChoices(),
    val waiting: PlaybackChoices = PlaybackChoices(),
)

/**
 * Everything the phone keeps for change 16.C34. [takeOver]: the accounts that
 * may still take over the choice made on this phone before; null until the
 * app first finds a server that keeps the settings. [firstToSignIn]: there
 * was no account then, so the first one is. [taken]: an account has taken the
 * choice over. [reopened]: with nobody having taken it, a claimant signed out
 * of a server that keeps no settings, so those signed in when one is found
 * again have the claim too. [accounts] by server and account; [offered]:
 * whether each server said it keeps the settings, the last time it said.
 */
@Serializable
data class PlaybackBook(
    val takeOver: List<String>? = null,
    val firstToSignIn: Boolean = false,
    val reopened: Boolean = false,
    val taken: Boolean = false,
    val accounts: Map<String, KeptPlayback> = emptyMap(),
    val offered: Map<String, Boolean> = emptyMap(),
) {
    /** The accounts on the phone, [active] among them, heard of; [keeps]:
     *  whether the connected server keeps the settings. */
    fun noting(ids: List<String>, active: String?, keeps: Boolean): PlaybackBook = when {
        // Those signed in as the app first finds that the server keeps them.
        takeOver == null -> if (keeps) copy(takeOver = ids, firstToSignIn = ids.isEmpty()) else this
        reopened && keeps -> {
            val claim = (takeOver + ids).distinct()
            copy(takeOver = claim, firstToSignIn = claim.isEmpty(), reopened = false)
        }
        firstToSignIn && ids.isNotEmpty() -> copy(takeOver = listOf(active ?: ids.first()), firstToSignIn = false)
        else -> this
    }

    fun mayTakeOver(accountId: String): Boolean =
        firstToSignIn || takeOver?.contains(accountId) == true || reopened

    /** [accountId]'s claim ended by its leaving the phone. While nobody has
     *  taken the choice over, a sign-out from a server that keeps no settings
     *  ([keeps] false) leaves it to be taken; a deleted account's claim, and a
     *  sign-out from one that keeps them, end that account's part alone. */
    fun without(accountId: String, keeps: Boolean, deleted: Boolean): PlaybackBook = copy(
        takeOver = takeOver?.minus(accountId),
        reopened = reopened || (!deleted && !keeps && !taken && mayTakeOver(accountId)),
    )

    /** An account has taken the choice over: it opens for no one else. */
    fun markTaken() = copy(taken = true, reopened = false)
}

private val bookJson = Json { ignoreUnknownKeys = true }

internal fun readBook(text: String?): PlaybackBook =
    text?.let { runCatching { bookJson.decodeFromString(PlaybackBook.serializer(), it) }.getOrNull() } ?: PlaybackBook()

/** The five fields of the server's answer; null where one is not in it: a
 *  server that keeps none, whatever it said before. */
internal fun playbackAnswer(answer: JsonObject): PlaybackChoices? {
    fun field(f: PlaybackField): JsonPrimitive? = (answer[f.wire] as? JsonPrimitive)?.takeUnless { it is JsonNull }
    if (PlaybackField.entries.any { it.wire !in answer }) return null
    return PlaybackChoices(
        audio = field(PlaybackField.Audio)?.content,
        subtitles = field(PlaybackField.Subtitles)?.content,
        skipIntro = field(PlaybackField.SkipIntro)?.booleanOrNull,
        playNext = field(PlaybackField.PlayNext)?.booleanOrNull,
        countdown = field(PlaybackField.Countdown)?.intOrNull,
    )
}

/**
 * The five settings of each account, on a server that says
 * features.playback_settings; on any other they are the phone's own, as
 * [store] holds them.
 *
 * An account's value is the change still waiting to be sent, else what the
 * server last answered, else - for an account that may still take it over -
 * the choice made on this phone before, else the first value. Nothing waits
 * for the server. A change applies at once and is sent after; each request
 * carries the token of the account it is of ([bearerOf]), one request at a
 * time for an account.
 *
 * The choice taken over from the phone is never a waiting change: it is sent
 * only right after a read that still answers null for the field, and the
 * account is done with it only once each such field was answered.
 */
class PlaybackSettings(
    private val api: ChinoApi,
    private val store: SettingsStore,
    /** The connected server. */
    private val server: String,
    private val scope: CoroutineScope,
    /** What the server said in this process of keeping the settings; null
     *  until it has. */
    private val said: StateFlow<Boolean?>,
    /** Asks the server what it offers, again. */
    private val askServer: suspend () -> Unit,
    /** The server's answers in this process, counted: one more is the server
     *  answering again. */
    private val answers: StateFlow<Long>,
    /** The accounts on the phone and the active one. */
    private val accounts: () -> Pair<List<String>, String?>,
    private val activeAccountId: Flow<String?>,
    /** [accountId]'s bearer while it is the account signed in; else null. */
    private val bearerOf: suspend (accountId: String) -> String?,
    /** The server's subtitle languages as far as known; null where never. */
    private val serverLanguages: () -> List<String>?,
    private val askServerLanguages: suspend () -> Unit,
    private val phoneLanguage: () -> String?,
    /** [said] as of this moment, where the flow comes after it. */
    private val saidNow: () -> Boolean? = { said.value },
) {
    /** One write of the book at a time, in the order asked. */
    private val writes = Mutex()

    /** One account's requests in turn. */
    private val turns = MutableStateFlow<Map<String, Mutex>>(emptyMap())

    /** Counted up as an account leaves the phone: an answer for a request
     *  sent before is dropped. */
    private val left = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** The accounts whose last send got no answer, by the count of the
     *  server's answers then. */
    private val unanswered = MutableStateFlow<Map<String, Long>>(emptyMap())

    private val languagesHeard = MutableStateFlow(0)

    /** The [refresh]es under way. */
    private val refreshing = MutableStateFlow(0)

    private val _refused = MutableStateFlow<Map<String, PlaybackField>>(emptyMap())

    /** By account, the field whose change the server refused, until that
     *  account changes a setting again. */
    val refused: StateFlow<Map<String, PlaybackField>> = _refused

    private val book: Flow<PlaybackBook> = store.playbackBook.map(::readBook)

    init {
        // What the server says of the settings is kept, for a start without it.
        scope.launch {
            said.filterNotNull().collect { on ->
                edit { it.copy(offered = it.offered + (server to on)) }
                noteAccounts()
                // Heard late, or updated while the app runs: read at once,
                // unless a refresh, which reads, asked.
                if (on && refreshing.value == 0) accounts().second?.let(::read)
            }
        }
        // The server answering again: what got no answer goes now.
        scope.launch {
            answers.collect { count ->
                val active = accounts().second ?: return@collect
                val then = unanswered.value[active] ?: return@collect
                if (count > then) {
                    unanswered.update { it - active }
                    sync(active, read = true)
                }
            }
        }
    }

    private fun key(accountId: String) = "$server\n$accountId"

    private fun offeredIn(book: PlaybackBook): Boolean = saidNow() ?: book.offered[server] ?: false

    private fun resolve(accountId: String?, own: AppSettings, older: PlaybackChoices, book: PlaybackBook): AppSettings {
        // With nobody chosen no account's settings apply: the phone's, which a
        // press then sets.
        if (accountId == null || !offeredIn(book)) return own
        val kept = book.accounts[key(accountId)] ?: KeptPlayback()
        val before = if (book.mayTakeOver(accountId)) older else PlaybackChoices()
        val values = kept.waiting.or(kept.known).or(before)
        return AppSettings(
            autoSkipIntro = values.skipIntro ?: true,
            // The phone's until it goes (change 16.C4): no field for it.
            autoSkipCredits = own.autoSkipCredits,
            autoPlayNext = values.playNext ?: true,
            countdownSec = (values.countdown ?: 3).coerceIn(1, 15),
            preferredAudioLang = values.audio?.let { if (it == SERVER_ORIGINAL) AUDIO_ORIGINAL else it } ?: AUDIO_ORIGINAL,
            preferredSubLang = values.subtitles ?: firstSubtitles(phoneLanguage(), serverLanguages()),
        )
    }

    /** What applies for the account signed in, as it changes. */
    val current: Flow<AppSettings> = combine(
        combine(store.flow, store.chosen, ::Pair),
        book,
        activeAccountId,
        said,
        languagesHeard,
    ) { (own, older), book, active, _, _ -> resolve(active, own, older, book) }.distinctUntilChanged()

    /** What applies for [accountId] now, asking the server nothing: what a
     *  play, a cast and a download go by. */
    suspend fun of(accountId: String?): AppSettings =
        resolve(accountId, store.flow.first(), store.chosen.first(), book.first())

    private suspend fun edit(change: (PlaybackBook) -> PlaybackBook) = writes.withLock { write(change) }

    private suspend fun write(change: (PlaybackBook) -> PlaybackBook) = store.updatePlaybackBook { text ->
        val before = readBook(text)
        val after = change(before)
        if (after == before) text else bookJson.encodeToString(PlaybackBook.serializer(), after)
    }

    /** Changes what is kept of [accountId] - nothing where it has left the
     *  phone since [since]. */
    private suspend fun keep(accountId: String, since: Int, change: (KeptPlayback) -> KeptPlayback) = edit { book ->
        if ((left.value[accountId] ?: 0) != since) return@edit book
        val key = key(accountId)
        book.copy(accounts = book.accounts + (key to change(book.accounts[key] ?: KeptPlayback())))
    }

    /** Notes who is on the phone ([PlaybackBook.noting]), asking nothing. */
    suspend fun noteAccounts() {
        val (ids, active) = accounts()
        edit { it.noting(ids, active, offeredIn(it)) }
    }

    /**
     * [change], made by the person on the settings screen for the account
     * signed in: kept for it and sent, where the server keeps the settings;
     * else [onPhone] sets it as the phone's own - also where the server is
     * found to keep none as this change is sent.
     */
    fun press(change: PlaybackChoices, onPhone: suspend () -> Unit): Job =
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val account = accounts().second
            // Taken in the order pressed.
            val kept = writes.withLock {
                if (account == null) return@withLock false
                val offered = offeredIn(book.first())
                if (offered) _refused.update { it - account }
                write { b ->
                    val key = key(account)
                    val before = b.accounts[key] ?: if (offered) KeptPlayback() else return@write b
                    // On the phone's own setting, what still waits of the field
                    // is this later choice.
                    val waiting = if (offered) change.or(before.waiting) else before.waiting.replacedBy(change)
                    b.copy(accounts = b.accounts + (key to before.copy(waiting = waiting)))
                }
                offered
            }
            if (!kept) return@launch onPhone()
            sync(account!!, read = false).join()
            val after = book.first()
            val waiting = after.accounts[key(account)]?.waiting ?: PlaybackChoices()
            // Found as it went that the server keeps none: the screen shows the
            // phone's own again, which is to hold this choice - unless a later
            // one has taken its place.
            if (!offeredIn(after) && PlaybackField.entries.all { waiting[it] == null || change[it] == null || waiting[it] == change[it] }) {
                onPhone()
            }
        }

    /** At the app's start, its return to the front, another account chosen
     *  and settings opening: asks the server what it offers, then sends what
     *  waits for the account signed in and reads its settings. */
    fun refresh(): Job {
        refreshing.update { it + 1 }
        val job = scope.launch {
            val active = accounts().second ?: return@launch
            askServer()
            if (!offeredIn(book.first())) return@launch
            // Where nobody was there as the server was found: this one.
            noteAccounts()
            read(active).join()
        }
        job.invokeOnCompletion { refreshing.update { it - 1 } }
        return job
    }

    private fun read(accountId: String): Job = scope.launch {
        launch {
            askServerLanguages()
            languagesHeard.update { it + 1 }
        }
        sync(accountId, read = true).join()
    }

    private fun turn(accountId: String): Mutex =
        turns.updateAndGet { if (accountId in it) it else it + (accountId to Mutex()) }.getValue(accountId)

    private fun sync(accountId: String, read: Boolean): Job = scope.launch {
        turn(accountId).withLock {
            if (!offeredIn(book.first())) return@withLock
            val since = left.value[accountId] ?: 0
            // What waits goes before the server's answer is taken up.
            if (!sendWaiting(accountId, since) || !read) return@withLock
            val bearer = bearer(accountId) ?: return@withLock
            val answer = try {
                playbackAnswer(api.playbackSettings(bearer))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                noAnswer(accountId, e)
                return@withLock
            }
            if (answer == null) {
                askServer()
                return@withLock
            }
            keep(accountId, since) { it.copy(known = answer) }
            if (book.first().mayTakeOver(accountId) && !takeOver(accountId, since, answer)) return@withLock
            // Changed while the others were out.
            sendWaiting(accountId, since)
        }
    }

    /** The phone's earlier choice for what [answer], just read, has none of.
     *  True once every such field was answered: the account is done. */
    private suspend fun takeOver(accountId: String, since: Int, answer: PlaybackChoices): Boolean {
        val older = store.chosen.first()
        var known = answer
        for (field in PlaybackField.entries) {
            val value = older[field] ?: continue
            // What the account has stays; a change made meanwhile is newer.
            if (known[field] != null || book.first().accounts[key(accountId)]?.waiting?.get(field) != null) continue
            when (val sent = send(accountId, field, value)) {
                is Sent.Kept -> {
                    edit { it.markTaken() }
                    known = sent.settings
                    keep(accountId, since) { it.copy(known = sent.settings) }
                }
                Sent.Refused -> Unit
                Sent.NotTaken -> return false
            }
        }
        edit { b ->
            if ((left.value[accountId] ?: 0) != since) b
            else b.markTaken().copy(takeOver = b.takeOver.orEmpty() - accountId, firstToSignIn = false)
        }
        return true
    }

    /** Sends what waits for [accountId], a field a request. False where one
     *  was not taken: it and the rest wait. */
    private suspend fun sendWaiting(accountId: String, since: Int): Boolean {
        while (true) {
            if ((left.value[accountId] ?: 0) != since) return false
            val waiting = book.first().accounts[key(accountId)]?.waiting ?: return true
            val field = PlaybackField.entries.firstOrNull { waiting[it] != null } ?: return true
            val value = waiting[field]!!
            val sent = send(accountId, field, value)
            if (sent == Sent.NotTaken) return false
            keep(accountId, since) { kept ->
                // A later change of the field stays waiting.
                val same = kept.waiting[field] == value
                if (same && sent == Sent.Refused) _refused.update { it + (accountId to field) }
                KeptPlayback(
                    known = (sent as? Sent.Kept)?.settings ?: kept.known,
                    waiting = if (same) kept.waiting.without(field) else kept.waiting,
                )
            }
        }
    }

    private sealed interface Sent {
        data class Kept(val settings: PlaybackChoices) : Sent

        /** 400 `<field>_invalid`: dropped, and said. */
        data object Refused : Sent

        /** No answer, or one of a server that keeps no settings: waits. */
        data object NotTaken : Sent
    }

    private suspend fun bearer(accountId: String): String? = try {
        bearerOf(accountId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        noAnswer(accountId, e)
        null
    }

    private suspend fun send(accountId: String, field: PlaybackField, value: JsonPrimitive): Sent {
        val bearer = bearer(accountId) ?: return Sent.NotTaken
        return try {
            val answer = playbackAnswer(api.changePlaybackSettings(JsonObject(mapOf(field.wire to value)), bearer))
            if (answer == null) {
                askServer()
                Sent.NotTaken
            } else {
                Sent.Kept(answer)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiStatusException) {
            if (e.status == 400 && e.serverMessage == "${field.wire}_invalid") {
                Sent.Refused
            } else {
                noAnswer(accountId, e)
                Sent.NotTaken
            }
        } catch (e: Exception) {
            noAnswer(accountId, e)
            Sent.NotTaken
        }
    }

    /** A request that was not answered as a server that keeps the settings
     *  answers: the server is asked what it offers. */
    private suspend fun noAnswer(accountId: String, e: Exception) {
        askServer()
        if (e is IOException) unanswered.update { it + (accountId to answers.value) }
    }

    /** [accountId] left the phone - [deleted], or signed out: its values and
     *  what waits go ([PlaybackBook.without]). */
    suspend fun forget(accountId: String, deleted: Boolean = false) {
        left.update { it + (accountId to (it[accountId] ?: 0) + 1) }
        _refused.update { it - accountId }
        unanswered.update { it - accountId }
        edit { b -> b.without(accountId, offeredIn(b), deleted).let { it.copy(accounts = it.accounts - key(accountId)) } }
    }
}
