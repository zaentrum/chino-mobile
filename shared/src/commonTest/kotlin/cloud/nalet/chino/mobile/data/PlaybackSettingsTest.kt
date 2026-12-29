package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.data.api.FakeServer
import cloud.nalet.chino.mobile.data.api.TrackInfo
import cloud.nalet.chino.mobile.data.api.respondJson
import cloud.nalet.chino.mobile.data.api.respondText
import cloud.nalet.chino.mobile.ui.player.PlayChoice
import cloud.nalet.chino.mobile.ui.player.wantedAudio
import cloud.nalet.chino.mobile.ui.settings.isChosen
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Audio, subtitles, auto-skip intros, auto-play next and the countdown, kept
 * with the account (change 16.C34, section 16.4.9), against a fake chino-api
 * with the app's own client.
 */
class PlaybackSettingsTest {
    /** The phone's own store, in memory. */
    private class Store : SettingsStore {
        override val flow = MutableStateFlow(AppSettings())
        override val chosen = MutableStateFlow(PlaybackChoices())
        override val playbackBook = MutableStateFlow<String?>(null)
        override suspend fun updatePlaybackBook(change: (String?) -> String?) = playbackBook.update(change)
        override suspend fun setAutoSkipIntro(v: Boolean) = flow.update { it.copy(autoSkipIntro = v) }
        override suspend fun setAutoSkipCredits(v: Boolean) = flow.update { it.copy(autoSkipCredits = v) }
        override suspend fun setAutoPlayNext(v: Boolean) = flow.update { it.copy(autoPlayNext = v) }
        override suspend fun setCountdownSec(v: Int) = flow.update { it.copy(countdownSec = v) }
        override suspend fun setPreferredAudioLang(v: String) = flow.update { it.copy(preferredAudioLang = v) }
        override suspend fun setPreferredSubLang(v: String) = flow.update { it.copy(preferredSubLang = v) }
        override suspend fun setSessionsServer(v: String?) = flow.update { it.copy(sessionsServer = v) }
        override suspend fun setShownOnOtherDevices(v: Boolean) = flow.update { it.copy(shownOnOtherDevices = v) }
    }

    private class Phone(vararg ids: String = arrayOf("anna")) {
        var ids = ids.toList()
        val active = MutableStateFlow(ids.firstOrNull())
        val store = Store()
        val said = MutableStateFlow<Boolean?>(null)
        val answers = MutableStateFlow(0L)

        /** What /api/config says when asked; null: no answer. */
        var config: Boolean? = true
        var asked = 0
        var language = "de-CH"
        var languages: List<String>? = listOf("en", "de")
    }

    /** chino-api's settings route: what each account has chosen. */
    private class Route {
        val kept = mutableMapOf<String, MutableMap<String, String>>()
        var get: (suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData?)? = null
        var patch: (suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData?)? = null

        fun of(account: String) = kept.getOrPut(account) { mutableMapOf() }

        fun json(account: String): String = listOf(
            "audio_language", "subtitle_language", "auto_skip_intro", "auto_play_next", "countdown_seconds",
        ).joinToString(",", """{"watchlist_by_kind":false,""", "}") { "\"$it\":${of(account)[it] ?: "null"}" }

        suspend fun MockRequestHandleScope.answer(request: HttpRequestData): HttpResponseData {
            val account = request.headers[HttpHeaders.Authorization].orEmpty().removePrefix("Bearer token-of-")
            return if (request.method == HttpMethod.Patch) {
                patch?.invoke(this, request) ?: run {
                    bodyOf(request).forEach { (name, value) -> of(account)[name] = value.toString() }
                    respondJson(json(account))
                }
            } else {
                get?.invoke(this, request) ?: respondJson(json(account))
            }
        }
    }

    private fun TestScope.server(phone: Phone, route: Route) = FakeServer(
        signedIn = { phone.active.value },
        dispatcher = StandardTestDispatcher(testScheduler),
    ) { request -> with(route) { answer(request) } }

    private fun TestScope.settings(phone: Phone, server: FakeServer, flowLags: Boolean = false) = PlaybackSettings(
        api = server.api,
        store = phone.store,
        server = "https://media.example.com/api",
        scope = backgroundScope,
        said = if (flowLags) MutableStateFlow(null) else phone.said,
        saidNow = { phone.said.value },
        askServer = {
            phone.asked++
            phone.config?.let { phone.said.value = it }
        },
        answers = phone.answers,
        accounts = { phone.ids to phone.active.value },
        activeAccountId = phone.active as Flow<String?>,
        bearerOf = { id -> "token-of-$id".takeIf { phone.active.value == id } },
        serverLanguages = { phone.languages },
        askServerLanguages = {},
        phoneLanguage = { phone.language },
    )

    private fun TestScope.start(settings: PlaybackSettings) {
        settings.refresh()
        runCurrent()
    }

    private fun TestScope.press(settings: PlaybackSettings, change: PlaybackChoices, onPhone: suspend () -> Unit = {}) {
        settings.press(change, onPhone)
        runCurrent()
    }

    private val FakeServer.patches get() = requests.filter { it.method == HttpMethod.Patch }
    private val FakeServer.sent get() = patches.map { bodyText(it) }
    private fun FakeServer.tokens() = patches.map { it.headers[HttpHeaders.Authorization] }

    // ---- First values and the server's --------------------------------

    @Test
    fun aFirstValueIsShownAndNeverSent() = runTest {
        val phone = Phone()
        val server = server(phone, Route())
        val settings = settings(phone, server)
        start(settings)

        assertEquals(
            AppSettings(preferredAudioLang = "orig", preferredSubLang = "de", countdownSec = 3),
            settings.of("anna"),
        )
        assertTrue(server.patches.isEmpty())
    }

    @Test
    fun subtitlesAreFirstThePhonesLanguageOnlyWhereTheServerOffersIt() {
        assertEquals("de", firstSubtitles("de-CH", listOf("en", "de")))
        assertEquals("de", firstSubtitles("de-CH", listOf("ger")))
        // An empty list offers nothing.
        assertEquals("off", firstSubtitles("de-CH", emptyList()))
        assertEquals("off", firstSubtitles("de-CH", listOf("en", "fr")))
        // Never heard: not known to be offered.
        assertEquals("off", firstSubtitles("de-CH", null))
        assertEquals("zh-Hant", firstSubtitles("zh-TW", listOf("zh-Hant")))
        assertEquals("off", firstSubtitles("zh-TW", listOf("zh-Hans")))
    }

    @Test
    fun whatTheAccountHasShowsAfterARead() = runTest {
        val phone = Phone()
        val route = Route()
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)
        // Another device of the account.
        route.of("anna").putAll(
            mapOf(
                "audio_language" to "\"en\"", "subtitle_language" to "\"off\"",
                "auto_skip_intro" to "false", "auto_play_next" to "false", "countdown_seconds" to "9",
            ),
        )
        start(settings)

        val shown = settings.of("anna")
        assertEquals(AppSettings(false, true, false, 9, "en", "off"), shown)
        // The menu's own spelling of it is the chosen one.
        assertTrue(isChosen(shown.preferredAudioLang, "eng"))
        route.of("anna")["audio_language"] = "\"original\""
        start(settings)
        assertEquals("orig", settings.of("anna").preferredAudioLang)
    }

    // ---- Sending -----------------------------------------------------

    @Test
    fun aChangeSendsItsFieldAloneInTheServersForm() = runTest {
        val phone = Phone()
        val server = server(phone, Route())
        val settings = settings(phone, server)
        start(settings)

        press(settings, PlaybackChoices(audio = sentAudio("eng")))
        press(settings, PlaybackChoices(audio = sentAudio("orig")))
        press(settings, PlaybackChoices(subtitles = sentSubtitles("ger")))
        press(settings, PlaybackChoices(subtitles = sentSubtitles("OFF")))
        press(settings, PlaybackChoices(skipIntro = false))
        press(settings, PlaybackChoices(playNext = false))
        press(settings, PlaybackChoices(countdown = 3))

        assertEquals(
            listOf(
                """{"audio_language":"en"}""",
                """{"audio_language":"original"}""",
                """{"subtitle_language":"de"}""",
                """{"subtitle_language":"off"}""",
                """{"auto_skip_intro":false}""",
                """{"auto_play_next":false}""",
                """{"countdown_seconds":3}""",
            ),
            server.sent,
        )
    }

    @Test
    fun aLaterChangeOfAFieldWhileTheEarlierIsOutIsSentAfterIt() = runTest {
        val phone = Phone()
        val route = Route()
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)
        val held = CompletableDeferred<Unit>()
        route.patch = { held.await(); null }

        press(settings, PlaybackChoices(audio = "en"))
        press(settings, PlaybackChoices(audio = "de"))
        // One request at a time for an account.
        assertEquals(1, server.patches.size)
        assertEquals("de", settings.of("anna").preferredAudioLang)

        held.complete(Unit)
        runCurrent()
        assertEquals(listOf("""{"audio_language":"en"}""", """{"audio_language":"de"}"""), server.sent)
        assertEquals("\"de\"", route.of("anna")["audio_language"])
        assertEquals("de", settings.of("anna").preferredAudioLang)
    }

    @Test
    fun eachAccountsChangeGoesWithItsOwnTokenAlsoWhileAnotherIsOut() = runTest {
        val phone = Phone("anna", "ben")
        val route = Route()
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)
        val held = CompletableDeferred<Unit>()
        route.patch = { if (it.headers[HttpHeaders.Authorization] == "Bearer token-of-anna") held.await(); null }

        press(settings, PlaybackChoices(audio = "en"))
        phone.active.value = "ben"
        start(settings)
        press(settings, PlaybackChoices(audio = "fr"))
        held.complete(Unit)
        runCurrent()

        assertEquals(listOf<String?>("Bearer token-of-anna", "Bearer token-of-ben"), server.tokens())
        assertEquals("en", settings.of("anna").preferredAudioLang)
        assertEquals("fr", settings.of("ben").preferredAudioLang)
        assertEquals("\"en\"", route.of("anna")["audio_language"])
        assertEquals("\"fr\"", route.of("ben")["audio_language"])
    }

    @Test
    fun whatWaitsForAnAccountDoesNotGoWithAnothersTokenAfterASwitch() = runTest {
        val phone = Phone("anna", "ben")
        val route = Route()
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)
        val held = CompletableDeferred<Unit>()
        route.patch = { held.await(); null }

        press(settings, PlaybackChoices(audio = "en"))
        press(settings, PlaybackChoices(playNext = false))
        phone.active.value = "ben"
        runCurrent()
        held.complete(Unit)
        runCurrent()

        assertEquals(listOf<String?>("Bearer token-of-anna"), server.tokens())
        assertEquals(null, route.of("ben")["auto_play_next"])
        assertEquals(false, settings.of("anna").autoPlayNext)
    }

    @Test
    fun anAnswerForAnAccountThatLeftThePhoneIsDropped() = runTest {
        val phone = Phone("anna", "ben")
        val route = Route()
        route.of("anna")["audio_language"] = "\"en\""
        val server = server(phone, route)
        val settings = settings(phone, server)
        val held = CompletableDeferred<Unit>()
        route.get = { held.await(); null }
        start(settings)

        phone.ids = listOf("ben")
        phone.active.value = "ben"
        settings.forget("anna")
        held.complete(Unit)
        runCurrent()

        assertTrue("anna" !in readBook(phone.store.playbackBook.value).accounts.keys.joinToString())
    }

    @Test
    fun anAccountThatLeavesTakesItsValuesAndWaitingChangesAlong() = runTest {
        val phone = Phone()
        val route = Route()
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)
        route.patch = { throw IOException("no connection") }
        press(settings, PlaybackChoices(audio = "en"))

        settings.forget("anna")
        assertEquals("orig", settings.of("anna").preferredAudioLang)
        assertTrue(readBook(phone.store.playbackBook.value).accounts.isEmpty())
    }

    // ---- Without a connection, and refusals ----------------------------

    @Test
    fun withoutAConnectionTheChangeWaitsAndGoesBeforeTheAnswerIsTaken() = runTest {
        val phone = Phone()
        val route = Route()
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)
        route.patch = { throw IOException("no connection") }
        phone.config = null

        press(settings, PlaybackChoices(audio = "en"))
        assertEquals("en", settings.of("anna").preferredAudioLang)
        // Kept over a restart, with no server to ask.
        val again = settings(phone.also { it.said.value = null }, server)
        runCurrent()
        assertEquals("en", again.of("anna").preferredAudioLang)

        route.patch = null
        route.of("anna")["audio_language"] = "\"fr\""
        server.requests.clear()
        start(again)
        assertEquals(listOf(HttpMethod.Patch, HttpMethod.Get), server.requests.map { it.method })
        assertEquals("en", again.of("anna").preferredAudioLang)
        assertEquals("\"en\"", route.of("anna")["audio_language"])
    }

    @Test
    fun whatGotNoAnswerGoesWhenTheServerAnswersAgain() = runTest {
        val phone = Phone()
        val route = Route()
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)
        route.patch = { throw IOException("no connection") }
        press(settings, PlaybackChoices(audio = "en"))
        route.patch = null
        server.requests.clear()

        phone.answers.value++
        runCurrent()

        assertEquals(listOf("""{"audio_language":"en"}"""), server.sent)
    }

    @Test
    fun aRefusedChangeGoesBackAndIsSaid() = runTest {
        val phone = Phone()
        val route = Route()
        route.of("anna")["audio_language"] = "\"fr\""
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)
        route.patch = { respondJson("""{"error":"audio_language_invalid"}""", HttpStatusCode.BadRequest) }

        press(settings, PlaybackChoices(audio = "en"))

        assertEquals("fr", settings.of("anna").preferredAudioLang)
        assertEquals(mapOf("anna" to PlaybackField.Audio), settings.refused.value)
        assertEquals(1, server.patches.size)
        // Said until the account changes a setting again.
        route.patch = null
        press(settings, PlaybackChoices(playNext = false))
        assertTrue(settings.refused.value.isEmpty())
    }

    // ---- A server without the settings ----------------------------------

    @Test
    fun withoutTheFlagTheSettingsAreThePhonesAndNothingIsSent() = runTest {
        val phone = Phone()
        phone.config = false
        val server = server(phone, Route())
        val settings = settings(phone, server)
        start(settings)

        assertEquals(AppSettings(), settings.of("anna"))
        press(settings, PlaybackChoices(audio = "de")) { phone.store.setPreferredAudioLang("deu") }
        assertEquals("deu", settings.of("anna").preferredAudioLang)
        assertTrue(server.requests.isEmpty())
    }

    /** A rolled back server: every answer it can give to a change or a read
     *  that is no refusal of a value. */
    @Test
    fun whatIsNoRefusalKeepsEverything() = runTest {
        val answers = listOf<Pair<String, suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData>>(
            "setting_unknown" to { _ -> respondJson("""{"error":"setting_unknown"}""", HttpStatusCode.BadRequest) },
            "another field's" to { _ -> respondJson("""{"error":"language_invalid"}""", HttpStatusCode.BadRequest) },
            "plain 400" to { _ -> respondText("bad request", HttpStatusCode.BadRequest) },
            "404" to { _ -> respondText("not found", HttpStatusCode.NotFound) },
            "500" to { _ -> respondText("oops", HttpStatusCode.InternalServerError) },
            "no five keys" to { _ -> respondJson("""{"watchlist_by_kind":false}""") },
        )
        for ((name, answer) in answers) {
            val phone = Phone()
            phone.store.chosen.value = PlaybackChoices(subtitles = "off")
            val route = Route()
            route.of("anna")["audio_language"] = "\"fr\""
            val server = server(phone, route)
            val settings = settings(phone, server)
            route.patch = { throw IOException("not yet") }
            start(settings)
            press(settings, PlaybackChoices(playNext = false))
            val before = phone.store.playbackBook.value

            route.patch = answer
            route.get = answer
            val asked = phone.asked
            start(settings)

            assertEquals(before, phone.store.playbackBook.value, name)
            assertTrue(settings.refused.value.isEmpty(), name)
            assertTrue(readBook(before).mayTakeOver("anna"), name)
            // Asked at the start of the read, and again for the answer.
            assertEquals(asked + 2, phone.asked, name)
        }
    }

    @Test
    fun aReadWithoutTheFiveKeysOverwritesNothing() = runTest {
        val phone = Phone()
        val route = Route()
        route.of("anna")["audio_language"] = "\"fr\""
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)
        route.get = { respondJson("""{"watchlist_by_kind":false}""") }
        start(settings)
        assertEquals("fr", settings.of("anna").preferredAudioLang)
    }

    @Test
    fun aServerUpdatedWhileTheAppRunsGetsTheChoiceMadeMeanwhile() = runTest {
        val phone = Phone()
        phone.config = false
        val route = Route()
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)
        phone.store.chosen.value = PlaybackChoices(audio = "de")

        phone.config = true
        start(settings)

        assertEquals(listOf("""{"audio_language":"de"}"""), server.sent)
    }

    @Test
    fun theFirstReadDoesNotWaitForTheFlowToFollowTheServersAnswer() = runTest {
        val phone = Phone()
        phone.config = true
        val route = Route()
        route.of(phone.active.value!!)["audio_language"] = "\"de\""
        val server = server(phone, route)
        val settings = settings(phone, server, flowLags = true)

        start(settings)

        assertEquals("de", settings.of(phone.active.value).preferredAudioLang)
    }

    // ---- The choice made before -----------------------------------------

    private val older = PlaybackChoices(audio = "de", subtitles = "off", playNext = false)

    @Test
    fun theChoiceMadeBeforeGoesOnceForTheFieldsNobodyChose() = runTest {
        val phone = Phone()
        phone.store.chosen.value = older
        val route = Route()
        route.of("anna")["subtitle_language"] = "\"en\""
        val server = server(phone, route)
        val settings = settings(phone, server)

        start(settings)
        assertEquals(listOf("""{"audio_language":"de"}""", """{"auto_play_next":false}"""), server.sent)
        assertEquals("en", settings.of("anna").preferredSubLang)

        // Cleared elsewhere: it is not sent again.
        route.of("anna").clear()
        start(settings)
        assertEquals(2, server.patches.size)
    }

    @Test
    fun theChoiceMadeBeforeShowsBeforeTheServerHasTakenIt() = runTest {
        val phone = Phone()
        phone.store.chosen.value = older
        val route = Route()
        route.patch = { throw IOException("no connection") }
        val server = server(phone, route)
        val settings = settings(phone, server)

        // The read answers, all null; the change does not go through.
        start(settings)

        assertEquals("de", settings.of("anna").preferredAudioLang)
        assertEquals("off", settings.of("anna").preferredSubLang)
    }

    @Test
    fun aFailedSendOfTheChoiceMadeBeforeReadsAgainAndLeavesWhatTheAccountGot() = runTest {
        val phone = Phone()
        phone.store.chosen.value = older
        val route = Route()
        route.patch = { throw IOException("no connection") }
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)

        // Meanwhile another device chooses the audio.
        route.of("anna")["audio_language"] = "\"fr\""
        route.patch = null
        server.requests.clear()
        start(settings)

        assertEquals(HttpMethod.Get, server.requests.first().method)
        assertEquals(listOf("""{"subtitle_language":"off"}""", """{"auto_play_next":false}"""), server.sent)
        assertEquals("fr", settings.of("anna").preferredAudioLang)
    }

    @Test
    fun theAccountsThereAsTheServerIsFirstFoundTakeItAndOneAddedLaterDoesNot() = runTest {
        val phone = Phone("anna", "ben")
        phone.store.chosen.value = older
        val route = Route()
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)

        phone.ids = listOf("anna", "ben", "carl")
        phone.active.value = "carl"
        start(settings)
        assertTrue(route.of("carl").isEmpty())
        assertEquals("orig", settings.of("carl").preferredAudioLang)

        phone.active.value = "ben"
        start(settings)
        assertEquals("\"de\"", route.of("ben")["audio_language"])
    }

    @Test
    fun withNobodyThereTheFirstToSignInTakesIt() = runTest {
        val phone = Phone(ids = arrayOf())
        phone.store.chosen.value = older
        val route = Route()
        val server = server(phone, route)
        val settings = settings(phone, server)
        // Found keeping them with nobody signed in.
        phone.said.value = true
        runCurrent()

        phone.ids = listOf("anna")
        phone.active.value = "anna"
        start(settings)
        assertEquals("\"de\"", route.of("anna")["audio_language"])

        phone.ids = listOf("anna", "ben")
        phone.active.value = "ben"
        start(settings)
        assertTrue(route.of("ben").isEmpty())
    }

    @Test
    fun anAccountAddedOnAnOlderServerBeforeOneThatKeepsIsFoundTakesItToo() = runTest {
        val phone = Phone("anna")
        phone.config = false
        phone.store.chosen.value = older
        val route = Route()
        val server = server(phone, route)
        val settings = settings(phone, server)
        settings.noteAccounts()
        start(settings)
        phone.ids = listOf("anna", "ben")
        phone.active.value = "ben"
        start(settings)

        phone.config = true
        start(settings)
        assertEquals("\"de\"", route.of("ben")["audio_language"])
        phone.active.value = "anna"
        start(settings)
        assertEquals("\"de\"", route.of("anna")["audio_language"])
    }

    @Test
    fun withNobodyThereAsItIsFoundTheFirstAloneHasItAlsoWhereItsSendFails() = runTest {
        val phone = Phone(ids = arrayOf())
        phone.store.chosen.value = older
        val route = Route()
        val server = server(phone, route)
        val settings = settings(phone, server)
        phone.said.value = true
        runCurrent()

        phone.ids = listOf("anna")
        phone.active.value = "anna"
        route.patch = { throw IOException("no connection") }
        start(settings)
        phone.ids = listOf("anna", "ben")
        phone.active.value = "ben"
        route.patch = null
        start(settings)

        assertTrue(route.of("ben").isEmpty())
        assertEquals("orig", settings.of("ben").preferredAudioLang)
    }

    @Test
    fun anAppThatWroteEverySettingSendsOnlyWhatDiffersFromItsFirstValue() {
        assertEquals(PlaybackChoices(), choicesDifferingFrom(AppSettings()))
        assertEquals(
            PlaybackChoices(audio = "original", subtitles = "de", skipIntro = false, playNext = false, countdown = 10),
            choicesDifferingFrom(AppSettings(false, false, false, 10, "orig", "deu")),
        )
    }

    // ---- Signing out on a server without the settings --------------------

    /** A server that keeps no settings, as it answers the route. */
    private fun Route.older() {
        get = { respondJson("""{"watchlist_by_kind":false}""") }
        patch = { respondJson("""{"error":"setting_unknown"}""", HttpStatusCode.BadRequest) }
    }

    private fun Route.newer() {
        get = null
        patch = null
    }

    /** Found keeping them by the accounts on [phone], none of whose sends
     *  arrives; then set back to an earlier version. */
    private fun TestScope.foundThenRolledBack(phone: Phone, route: Route, settings: PlaybackSettings) {
        route.patch = { throw IOException("no connection") }
        start(settings)
        phone.config = false
        route.older()
        start(settings)
    }

    private fun TestScope.upgraded(phone: Phone, route: Route, settings: PlaybackSettings) {
        phone.config = true
        route.newer()
        start(settings)
    }

    @Test
    fun aSignOutBeforeTheServerIsFoundUsesNothingUp() = runTest {
        val phone = Phone("anna")
        phone.config = false
        phone.store.chosen.value = older
        val route = Route()
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)

        // Anna signs out, Ben in, all on the older server.
        phone.ids = emptyList()
        phone.active.value = null
        settings.forget("anna")
        phone.ids = listOf("ben")
        phone.active.value = "ben"
        start(settings)

        upgraded(phone, route, settings)
        assertEquals("\"de\"", route.of("ben")["audio_language"])
    }

    @Test
    fun aSignOutFromARolledBackServerUsesNothingUpWhereNobodyHasTakenIt() = runTest {
        val phone = Phone("anna")
        phone.store.chosen.value = older
        val route = Route()
        val server = server(phone, route)
        val settings = settings(phone, server)
        foundThenRolledBack(phone, route, settings)

        phone.ids = emptyList()
        phone.active.value = null
        settings.forget("anna")
        phone.ids = listOf("ben")
        phone.active.value = "ben"
        start(settings)

        upgraded(phone, route, settings)
        assertEquals("\"de\"", route.of("ben")["audio_language"])
    }

    @Test
    fun withNobodyLeftTheFirstToSignInAfterwardsTakesIt() = runTest {
        val phone = Phone("anna")
        phone.store.chosen.value = older
        val route = Route()
        val server = server(phone, route)
        val settings = settings(phone, server)
        foundThenRolledBack(phone, route, settings)
        phone.ids = emptyList()
        phone.active.value = null
        settings.forget("anna")

        phone.config = true
        route.newer()
        phone.said.value = true
        runCurrent()
        phone.ids = listOf("carl")
        phone.active.value = "carl"
        start(settings)
        assertEquals("\"de\"", route.of("carl")["audio_language"])
    }

    @Test
    fun aDeletedAccountEndsOnlyItsOwnClaim() = runTest {
        val phone = Phone("anna", "ben")
        phone.store.chosen.value = older
        val route = Route()
        val server = server(phone, route)
        val settings = settings(phone, server)
        foundThenRolledBack(phone, route, settings)
        phone.ids = listOf("ben", "carl")
        phone.active.value = "carl"
        settings.forget("anna", deleted = true)

        upgraded(phone, route, settings)
        assertTrue(route.of("carl").isEmpty())
        phone.active.value = "ben"
        start(settings)
        assertEquals("\"de\"", route.of("ben")["audio_language"])
    }

    // ---- Once taken over -------------------------------------------------

    /** Rolled back, Ben (who was there) signs out, Carl (who was not) is in,
     *  and the server is updated: whether Carl got anything. */
    private suspend fun TestScope.carlGetsSomethingAfterARollback(
        phone: Phone,
        route: Route,
        settings: PlaybackSettings,
    ): Boolean {
        phone.config = false
        route.older()
        start(settings)
        phone.ids = listOf("anna", "carl")
        phone.active.value = "carl"
        settings.forget("ben")
        start(settings)
        upgraded(phone, route, settings)
        return route.of("carl").isNotEmpty()
    }

    @Test
    fun onceAnAccountHasTakenItASignOutOpensItToNobody() = runTest {
        val phone = Phone("anna", "ben")
        phone.store.chosen.value = older
        val route = Route()
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)

        assertFalse(carlGetsSomethingAfterARollback(phone, route, settings))
    }

    @Test
    fun anAccountThatHadTheServerKeepOneValueHasTakenIt() = runTest {
        val phone = Phone("anna", "ben")
        phone.store.chosen.value = older
        val route = Route()
        route.patch = { if ("audio" in bodyText(it)) null else throw IOException("no connection") }
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)

        assertFalse(carlGetsSomethingAfterARollback(phone, route, settings))
    }

    @Test
    fun anAccountReadWithNothingToSendHasTakenIt() = runTest {
        val phone = Phone("anna", "ben")
        phone.store.chosen.value = older
        val route = Route()
        route.of("anna").putAll(
            mapOf("audio_language" to "\"fr\"", "subtitle_language" to "\"fr\"", "auto_play_next" to "true"),
        )
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)

        assertFalse(carlGetsSomethingAfterARollback(phone, route, settings))
    }

    @Test
    fun aValueKeptForAnAccountThatLeftMeanwhileHasBeenTaken() = runTest {
        val phone = Phone("anna", "ben")
        phone.store.chosen.value = older
        val route = Route()
        val held = CompletableDeferred<Unit>()
        route.patch = { held.await(); null }
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)
        phone.ids = listOf("ben")
        phone.active.value = "ben"
        settings.forget("anna")
        held.complete(Unit)
        runCurrent()

        assertTrue(readBook(phone.store.playbackBook.value).taken)
    }

    @Test
    fun aSignOutOnAServerWithTheSettingsForgetsAndGivesNoNewClaim() = runTest {
        val phone = Phone("anna", "ben")
        phone.store.chosen.value = older
        val route = Route()
        route.patch = { throw IOException("no connection") }
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)
        phone.ids = listOf("ben", "carl")
        phone.active.value = "carl"
        settings.forget("anna")
        route.patch = null
        start(settings)
        assertTrue(route.of("carl").isEmpty())
    }

    // ---- A press with nobody chosen --------------------------------------

    @Test
    fun aPressWithTheAccountSignedOutMeanwhileIsKeptOnThePhone() = runTest {
        val phone = Phone()
        val server = server(phone, Route())
        val settings = settings(phone, server)
        start(settings)
        phone.active.value = null

        press(settings, PlaybackChoices(audio = "de")) { phone.store.setPreferredAudioLang("deu") }

        // Kept, and shown.
        assertEquals("deu", settings.of(null).preferredAudioLang)
    }

    // ---- A server set back to an earlier version -------------------------

    @Test
    fun aPressThatFindsTheServerSetBackStaysOnTheScreen() = runTest {
        val phone = Phone()
        val route = Route()
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)
        phone.config = false
        route.older()

        press(settings, PlaybackChoices(audio = "fr")) { phone.store.setPreferredAudioLang("fra") }

        assertEquals("fra", settings.of("anna").preferredAudioLang)
    }

    @Test
    fun aLaterPressOnThePhonesSettingWinsAfterTheUpdate() = runTest {
        val phone = Phone()
        val route = Route()
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)
        phone.config = false
        route.older()
        press(settings, PlaybackChoices(audio = "fr")) { phone.store.setPreferredAudioLang("fra") }

        press(settings, PlaybackChoices(audio = "es")) { phone.store.setPreferredAudioLang("spa") }
        // A field with nothing waiting is the phone's alone.
        press(settings, PlaybackChoices(playNext = false)) { phone.store.setAutoPlayNext(false) }
        assertEquals("spa", settings.of("anna").preferredAudioLang)

        upgraded(phone, route, settings)
        assertEquals("\"es\"", route.of("anna")["audio_language"])
        assertNull(route.of("anna")["auto_play_next"])
        assertEquals("es", settings.of("anna").preferredAudioLang)
    }

    @Test
    fun thePressThatFindsTheServerSetBackDoesNotUndoALaterOne() = runTest {
        val phone = Phone()
        val route = Route()
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)
        val held = CompletableDeferred<Unit>()
        route.patch = { held.await(); respondJson("""{"error":"setting_unknown"}""", HttpStatusCode.BadRequest) }
        press(settings, PlaybackChoices(audio = "fr")) { phone.store.setPreferredAudioLang("fra") }

        // Heard meanwhile that it keeps none; the person presses again.
        phone.config = false
        phone.said.value = false
        runCurrent()
        press(settings, PlaybackChoices(audio = "es")) { phone.store.setPreferredAudioLang("spa") }
        held.complete(Unit)
        runCurrent()

        assertEquals("spa", settings.of("anna").preferredAudioLang)
    }

    // ---- The server heard late ------------------------------------------

    @Test
    fun aFirstAnswerThatComesLateIsFollowedByARead() = runTest {
        val phone = Phone()
        phone.config = null
        val route = Route()
        route.of("anna")["audio_language"] = "\"en\""
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)
        assertTrue(server.requests.isEmpty())

        phone.said.value = true
        runCurrent()

        assertEquals("en", settings.of("anna").preferredAudioLang)
    }

    @Test
    fun aServerUpdatedWhileTheAppRunsIsReadAtOnce() = runTest {
        val phone = Phone()
        phone.config = false
        val route = Route()
        route.of("anna")["audio_language"] = "\"en\""
        val server = server(phone, route)
        val settings = settings(phone, server)
        start(settings)

        phone.said.value = true
        runCurrent()

        assertEquals("en", settings.of("anna").preferredAudioLang)
    }

    @Test
    fun aRefreshThatHearsTheServerReadsOnce() = runTest {
        val phone = Phone()
        val server = server(phone, Route())
        val settings = settings(phone, server)
        start(settings)

        assertEquals(1, server.requests.count { it.method == HttpMethod.Get })
    }

    // ---- What plays -----------------------------------------------------

    @Test
    fun theFirstSubtitleValueIsFixedAsATitleStarts() = runTest {
        val phone = Phone()
        phone.languages = null
        val server = server(phone, Route())
        val settings = settings(phone, server)
        start(settings)
        val playing = PlayChoice()
        assertEquals("off", playing.settings { settings.of("anna") }.preferredSubLang)

        phone.languages = listOf("de")

        assertEquals("off", playing.settings { settings.of("anna") }.preferredSubLang)
        assertEquals("de", PlayChoice().settings { settings.of("anna") }.preferredSubLang)
    }

    private val dubFirst = listOf(
        TrackInfo(language = "ger", default = true),
        TrackInfo(language = "jpn", original = true),
    )

    @Test
    fun originalPlaysTheMarkedTrackAndTheDefaultWhereNoneIs() = runTest {
        val choice = PlayChoice()
        choice.settings { AppSettings(preferredAudioLang = "orig") }
        assertEquals("jpn", choice.firstAudio(dubFirst)?.language)
        assertEquals("jpn", wantedAudio("orig", dubFirst))
        val unmarked = dubFirst.map { it.copy(original = false) }
        assertEquals("ger", PlayChoice().firstAudio(unmarked)?.language)
        assertEquals("orig", wantedAudio("orig", unmarked))
        assertEquals("deu", wantedAudio("deu", dubFirst))
    }

    @Test
    fun whatIsPlayingKeepsItsSettingsAndItsAudioOverALaterLoad() = runTest {
        val choice = PlayChoice()
        choice.settings { AppSettings(preferredAudioLang = "orig") }
        assertEquals("jpn", choice.firstAudio(dubFirst)?.language)

        // Loaded again: the settings changed meanwhile, and no play info.
        assertEquals("orig", choice.settings { AppSettings(preferredAudioLang = "eng") }.preferredAudioLang)
        assertEquals("jpn", choice.firstAudio(emptyList())?.language)
        assertEquals("jpn", choice.wanted())
    }

    @Test
    fun aPlayWithoutAChoiceYetAsksForNoLanguage() {
        assertNull(PlayChoice().firstAudio(emptyList()))
    }
}

private fun bodyText(request: HttpRequestData): String = (request.body as TextContent).text

private fun bodyOf(request: HttpRequestData): JsonObject = Json.parseToJsonElement(bodyText(request)).jsonObject
