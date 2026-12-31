package cloud.nalet.chino.mobile.cast

import android.app.Application
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import cloud.nalet.chino.mobile.data.devices.Ask
import cloud.nalet.chino.mobile.data.devices.Control
import cloud.nalet.chino.mobile.data.devices.DeviceAnswer
import cloud.nalet.chino.mobile.data.devices.DeviceAsked
import cloud.nalet.chino.mobile.data.devices.Outcome
import cloud.nalet.chino.mobile.data.devices.askOwnCast
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.sinceBootMillis
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.MediaTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The phone's casting itself, with no TV: another device's asks reach it, and
 *  a title one asked for never loads after the person did something else. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChinoCastAsksTest {
    private val app = RuntimeEnvironment.getApplication() as Application
    private val asked = CopyOnWriteArrayList<String>()

    /** What each session was opened with. */
    private val opened = CopyOnWriteArrayList<String>()

    /** How many of the first links to a title are turned down. */
    private val refusals = AtomicInteger(0)

    /** The details of the title another device asked for come when this opens. */
    private val details = CountDownLatch(1)

    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val route = request.path.orEmpty().substringBefore('?')
                asked += "${request.method} $route"
                return when {
                    route == "/api/config" -> json("""{"product":"chino","features":{"devices":true,"device_moves":true}}""")
                    route == "/api/v1/me/stream-token" -> json("""{"stream_token":"t"}""")
                    route == "/api/v1/play/sessions" -> {
                        val body = request.body.readUtf8()
                        opened += body
                        val from = if ("\"from\":\"old\"" in body) ""","from":"old"""" else ""
                        json("""{"id":"s${opened.size}","stream":"pass-${opened.size}","beatSeconds":30$from}""", 201)
                    }
                    route.startsWith("/api/v1/play/sessions/") -> MockResponse().setResponseCode(204)
                    route == "/api/v1/items/next" -> {
                        details.await(30, TimeUnit.SECONDS)
                        json("""{"id":"next","title":"High Water","type":"episode"}""")
                    }
                    route.endsWith("/subtitles") -> json("""{"subtitles":[]}""")
                    route == "/api/v1/items/two" -> json("""{"id":"two","title":"High Water","type":"episode","parent_id":"pier"}""")
                    route == "/api/v1/series/pier/episodes" -> json(
                        """{"seasons":[{"season":1,"episodes":[{"id":"one","title":"Low Tide"},
                        {"id":"two","title":"High Water"},{"id":"three","title":"Slack Water"}]}]}""",
                    )
                    route == "/api/v1/items/two/segments" -> json("""{"segments":[{"kind":"intro","start_ms":0,"end_ms":30000}]}""")
                    route.endsWith("/play/master.m3u8") && refusals.getAndUpdate { maxOf(0, it - 1) } > 0 -> MockResponse().setResponseCode(401)
                    route.endsWith("/play/master.m3u8") -> MockResponse()
                        .setHeader("Content-Type", "application/vnd.apple.mpegurl")
                        .setBody("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nv0/index.m3u8\n")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }

    /** The TV's player as the phone hears it, saying what a test has it say:
     *  the second of three episodes, in its intro. */
    private inner class Heard : RemotePlayback {
        var media: MediaInfo? = null
        private var listener: RemotePlaybackListener? = null
        override val playerState = MediaStatus.PLAYER_STATE_PLAYING
        override val idleReason = MediaStatus.IDLE_REASON_NONE
        override val approximatePositionMs = 10_000L
        override val streamDurationMs = 120_000L
        override val customData get() = media?.customData
        override val hasMediaSession = true

        override fun listen(listener: RemotePlaybackListener) {
            this.listener = listener
        }

        override fun stopListening(listener: RemotePlaybackListener) {
            this.listener = null
        }

        /** It plays what [owner]'s account put there; null: media with none of
         *  the app's tag. */
        fun says(owner: String?, load: String) {
            val url = "${container.config.apiBaseUrl.trimEnd('/')}/v1/items/two/play/master.m3u8"
            media = MediaInfo.Builder(url)
                .setContentUrl(url)
                .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
                .setMetadata(
                    MediaMetadata(MediaMetadata.MEDIA_TYPE_TV_SHOW).apply {
                        putString(MediaMetadata.KEY_TITLE, "High Water")
                        putString(MediaMetadata.KEY_SERIES_TITLE, "The Long Pier")
                    },
                )
                .setMediaTracks(listOf(MediaTrack.Builder(2, MediaTrack.TYPE_AUDIO).setLanguage("en").setName("English").build()))
                .apply {
                    owner?.let {
                        val until = System.currentTimeMillis() + 86_400_000
                        setCustomData(castTagJson(CastTag("two", null, it, writesProgress = true, load = load, linksExpireAtMs = until)))
                    }
                }
                .build()
            listener?.onStatus()
        }
    }

    /** A TV of the phone's session: what it says reaches the casting, and the
     *  asks find it connected. */
    private fun onTheTv(): Heard {
        val tv = Heard()
        ChinoCast.tvMedia = { tv.media }
        ChinoCast.askedTv = object : AskedTv {
            override fun connected() = true
            override fun status() = tv.status()
            override suspend fun play() = true
            override suspend fun pause() = true
            override suspend fun seek(ms: Long) = true
            override suspend fun tracks(ids: List<Long>) = true
            override fun level(): Double? = null
            override fun muted(): Boolean? = null
            override fun turn(level: Double) = Unit
            override fun mute(quiet: Boolean) = Unit
            override fun onVolume(heard: () -> Unit): () -> Unit = {}
        }
        ChinoCast.hearFrom(tv, "Bedroom")
        return tv
    }

    /** What the phone's own controls get for [ask]. */
    private fun askOwn(ask: Ask): Outcome {
        val answer = CoroutineScope(Dispatchers.Default).async {
            askOwnCast(container.askedPlayers.cast, ask, sinceBootMillis()).outcome
        }
        await("answered ${ask.does}") { answer.isCompleted }
        return runBlocking { answer.await() }
    }

    /** The requests that are about the title on the TV. */
    private fun aboutIt() = asked.filter { "/items/two" in it || "/series/" in it || "/play/sessions" in it || "/progress" in it }

    private fun json(body: String, status: Int = 200) =
        MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    private lateinit var container: AppContainer
    private val sdkTv = ChinoCast.askedTv
    private val sdkSession = ChinoCast.hasSession
    private val sdkMedia = ChinoCast.tvMedia

    private fun account(id: String) = Account(
        id = id, displayName = id, email = "$id@example.com", accessToken = "access", refreshToken = null,
        expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = 0,
    )

    @Before
    fun setUp() {
        runBlocking {
            PlatformServerConfigStoreFactory(app).create().save(
                ServerConfig(baseUrl = web.url("/api/").toString(), issuer = web.url("/auth").toString(), clientId = "chino"),
            )
        }
        container = AppContainer(
            buildConfig = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino"),
            accountStoreFactory = PlatformAccountStoreFactory(app),
            tokenStoreFactory = PlatformTokenStoreFactory(app),
            settingsStoreFactory = PlatformSettingsStoreFactory(app),
            serverConfigStoreFactory = PlatformServerConfigStoreFactory(app),
            deviceStaticContext = emptyMap(),
        )
        runBlocking {
            container.accountStore.snapshotBlocking().accounts.forEach { container.accountStore.remove(it.id) }
            container.accountStore.addOrUpdate(account("anna"), setActive = true)
        }
        // The casting is one for the process: it knows this server's owner id
        // once it is another than the test before left.
        val before = ChinoCast.castOwner
        ChinoCast.attach(app, container)
        ChinoCast.hasSession = { true }
        await("knew who casts") { ChinoCast.castOwner.let { it != null && it != before } }
    }

    @After
    fun tearDown() {
        details.countDown()
        ChinoCast.stopCasting()
        ChinoCast.detachSession(0)
        ChinoCast.tvMedia = sdkMedia
        ChinoCast.askedTv = sdkTv
        ChinoCast.hasSession = sdkSession
        web.shutdown()
    }

    /** Waits for [done], a state, the main thread's work done meanwhile. */
    private fun await(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 30_000
        while (!done()) {
            assertTrue(System.currentTimeMillis() < end, "never $what; asked: ${asked.joinToString("\n")}")
            ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
    }

    private fun ask(what: String, itemId: String? = null, session: String? = null): DeviceAnswer? {
        val ask = DeviceAsked(
            id = "a-1", from = "Alex's phone", what = what, positionSec = null, part = null,
            track = null, level = null, muted = null, cast = true, trackSaid = false,
            itemId = itemId, session = session, endsAtMs = sinceBootMillis() + 20_000,
        )
        val answer = CoroutineScope(Dispatchers.Default).async { container.askedPlayers.take(ask, "anna") { true } }
        await("answered $what") { answer.isCompleted }
        return runBlocking { answer.await() }
    }

    @Test
    fun anAskForTheCastReachesTheTvThisPhoneCastsTo() {
        val told = mutableListOf<String>()
        ChinoCast.askedTv = object : AskedTv {
            override fun connected() = true
            override fun status() = RemoteMediaStatus(
                tag = CastTag("one", null, ChinoCast.castOwner.orEmpty(), writesProgress = true, load = "l1", linksExpireAtMs = 0),
                state = RemotePlayerState.Playing,
                positionMs = 60_000,
                durationMs = 120_000,
            )
            override suspend fun play() = true
            override suspend fun pause(): Boolean {
                told += "pause"
                return true
            }
            override suspend fun seek(ms: Long) = true
            override suspend fun tracks(ids: List<Long>) = true
            override fun level(): Double? = null
            override fun muted(): Boolean? = null
            override fun turn(level: Double) = Unit
            override fun mute(quiet: Boolean) = Unit
            override fun onVolume(heard: () -> Unit): () -> Unit = {}
        }
        assertEquals(DeviceAnswer.done("playing", 60), ask("pause"))
        assertEquals(listOf("pause"), told)
        // Cut off from the TV, nothing is asked of it.
        ChinoCast.connectionCut()
        assertEquals(DeviceAnswer.notNow, ask("pause"))
        assertEquals(listOf("pause"), told)
    }

    /** The same title on the TV, first this account's cast, then another's:
     *  what this phone read of it counts for the first alone, and "next" loads
     *  nothing in place of the other's. */
    @Test
    fun whatIsKeptOfATitleDoesNotCountOnAnotherAccountsCast() {
        val tv = onTheTv()
        tv.says(ChinoCast.castOwner, "l1")
        await("read what it needs") { container.castPlays.value?.hasNext == true && ChinoCast.controls.own().namesRead() }
        val ours = checkNotNull(container.castPlays.value)
        assertTrue(ours.hasPrevious)
        assertEquals("intro", ours.device.told.playing?.part)
        assertEquals("three", ChinoCast.controls.own().title("two")?.nextId)

        tv.says("someone-else", "l2")
        val theirs = checkNotNull(container.castPlays.value)
        // The TV's own word stays: the title and its tracks.
        assertEquals("High Water", theirs.device.told.playing?.title)
        assertEquals(ours.audio, theirs.audio)
        assertEquals(ours.device.told.can, theirs.device.told.can)
        assertFalse(theirs.hasPrevious || theirs.hasNext)
        assertEquals(null, theirs.device.told.playing?.part)
        assertEquals(null, ChinoCast.controls.own().title("two"))
        assertFalse(ChinoCast.controls.own().namesRead())
        assertEquals(Outcome.Refused, askOwn(Ask(Control.Next, "next")))
        assertEquals(Outcome.Refused, askOwn(Ask(Control.Previous, "previous")))
        assertFalse(ChinoCast.controls.coming("three") || ChinoCast.controls.coming("one"))
        // It does what the TV does by itself.
        assertEquals(Outcome.Done, askOwn(Ask(Control.Toggle, "pause")))
        // Another device's asks are not for it.
        assertEquals(DeviceAnswer.notNow, ask("pause"))
    }

    /** Nothing is read of another account's cast, no position of it written
     *  and no stream of it taken up. */
    @Test
    fun nothingOfAnotherAccountsCastIsReadOrKept() {
        val tv = onTheTv()
        tv.says("someone-else", "l1")
        // Time for anything that would be read or written to be asked.
        repeat(20) {
            ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
            Thread.sleep(20)
        }
        assertEquals(emptyList(), aboutIt())
        assertFalse(ChinoCast.keepAliveNow())
        // The same of this account's cast is.
        tv.says(ChinoCast.castOwner, "l2")
        await("read the title") { container.castPlays.value?.hasNext == true }
        assertTrue(aboutIt().isNotEmpty())
        assertTrue(ChinoCast.keepAliveNow())
    }

    /** What something without the app's tag put there: play, pause, stop. */
    @Test
    fun mediaWithoutTheTagIsOfferedPlayPauseAndStop() {
        val tv = onTheTv()
        tv.says(null, "l1")
        assertEquals(listOf("play", "pause", "stop"), container.castPlays.value?.device?.told?.can)
        assertEquals(DeviceAnswer.notNow, ask("pause"))
        assertEquals(Outcome.Done, askOwn(Ask(Control.Toggle, "pause")))
    }

    /** Waits for [done] with the clock standing: what a title's details are
     *  given to come in cannot run out meanwhile and pass for its end. */
    private fun awaitStill(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 30_000
        while (!done()) {
            assertTrue(System.currentTimeMillis() < end, "never $what; asked: ${asked.joinToString("\n")}")
            ShadowLooper.idleMainLooper()
            Thread.sleep(5)
        }
    }

    /** Another device asks for the next title, whose details are slow to come. */
    private fun askedForNext() {
        ChinoCast.controls.load("next")
        awaitStill("read its details") { "GET /api/v1/items/next" in asked }
        assertTrue(ChinoCast.controls.coming("next"))
    }

    private fun masters() = asked.filter { it.endsWith("/play/master.m3u8") }

    private fun itStaysAway() {
        awaitStill("dropped it") { !ChinoCast.controls.coming("next") }
        details.countDown()
        await("came to rest") { !ChinoCast.keepAliveNow() }
        ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
        assertFalse(masters().any { "/next/" in it }, "loaded after all: ${masters()}")
    }

    /** The person has [itemId] cast. */
    private fun picks(itemId: String): Deferred<CastLoadResult> {
        val base = container.config.apiBaseUrl.trimEnd('/')
        return CoroutineScope(Dispatchers.Main).async(start = CoroutineStart.UNDISPATCHED) {
            ChinoCast.load(
                CastMediaInput(
                    apiBase = base,
                    itemId = itemId,
                    phoneMasterUrl = "$base/v1/items/$itemId/play/master.m3u8",
                    item = Item(id = itemId, title = "Harbour Lights", kind = "movie"),
                    seriesTitle = null,
                    durationMs = 120_000,
                    startMs = 0,
                    autoplay = true,
                    sidecars = emptyList(),
                    audioLang = null,
                    audioPref = null,
                    subtitleStart = CastSubtitleStart.Auto(null),
                    writesProgress = true,
                    restart = true,
                ),
            )
        }
    }

    @Test
    fun theTitleThePersonPickedIsTheLastLoaded() {
        askedForNext()
        val picked = picks("picked")
        // Ended by the picking itself, not by what comes of the pick.
        assertFalse(ChinoCast.controls.coming("next"))
        await("loaded what was picked") { picked.isCompleted }
        itStaysAway()
        assertTrue(masters().last().contains("/picked/"), "the loads, in order: ${masters()}")
    }

    @Test
    fun castingStoppedEndsIt() {
        askedForNext()
        ChinoCast.stopCasting()
        itStaysAway()
    }

    @Test
    fun theSessionLeftEndsIt() {
        askedForNext()
        ChinoCast.detachSession(0)
        itStaysAway()
    }

    @Test
    fun theAccountChangedEndsIt() {
        askedForNext()
        runBlocking { container.accountStore.addOrUpdate(account("ben"), setActive = true) }
        itStaysAway()
    }

    @Test
    fun anotherDevicesStopEndsIt() {
        askedForNext()
        ChinoCast.controls.stop()
        itStaysAway()
    }

    /** Its place goes to the server once, and what the TV says after that is
     *  no place of this phone's. */
    @Test
    fun handedOverTheTitlesPlaceIsSavedOnceAndCastingStops() {
        val tv = onTheTv()
        tv.says(ChinoCast.castOwner, "l1")
        assertEquals(DeviceAnswer.notNow, ask("handover", itemId = "one"))
        assertEquals(DeviceAnswer.done("playing", 10), ask("handover", itemId = "two"))
        await("saved its place") { asked.any { it == "POST /api/v1/items/two/progress" } }
        tv.says(ChinoCast.castOwner, "l1")
        ChinoCast.detachSession(0)
        await("said no more") { !ChinoCast.keepAliveNow() }
        assertEquals(1, asked.count { it == "POST /api/v1/items/two/progress" })
        assertEquals(0, asked.count { it.startsWith("DELETE /api/v1/play/sessions") })
    }

    /** The server ends the session as it moves: the phone says no end of it. */
    @Test
    fun handedOverTheCastsSessionIsNotEndedFromHere() {
        val tv = onTheTv()
        tv.says(ChinoCast.castOwner, "l1")
        val picked = picks("two")
        await("loaded it") { picked.isCompleted }
        assertEquals(1, opened.size)
        assertEquals(0, asked.count { it.startsWith("DELETE /api/v1/play/sessions") })

        assertEquals(DeviceAnswer.done("playing", 10), ask("handover", itemId = "two"))
        ChinoCast.detachSession(0)
        await("said no more") { !ChinoCast.keepAliveNow() }
        repeat(20) {
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }
        assertEquals(0, asked.count { it.startsWith("DELETE /api/v1/play/sessions") })
    }

    /** The first link of a start is turned down: the session opened in its
     *  place is to take the same one over. */
    @Test
    fun aStartWhoseFirstLinkIsRefusedStillTakesTheOtherDevicesTitle() {
        runBlocking { container.serverReach.check() }
        container.devicesInFront.value = true
        refusals.set(1)
        ask("start", itemId = "two", session = "old")
        assertEquals(2, opened.size, "$opened")
        assertTrue(opened.all { "\"from\":\"old\"" in it }, "$opened")
    }

    /** With no TV behind the framework the load ends at once: the start says
     *  so, no warning shows, and nothing was taken from the other device. */
    @Test
    fun aStartThatTheTvDoesntTakeIsSaidToTheOneWhoAsked() {
        runBlocking { container.serverReach.check() }
        container.devicesInFront.value = true
        assertEquals(DeviceAnswer.notNow, ask("start", itemId = "two", session = "old"))
        assertTrue(asked.any { it == "POST /api/v1/play/sessions" })
        assertEquals(0, asked.count { it.endsWith("/take") })
        assertEquals(null, ChinoCast.failure.value)
        await("ended its session") { asked.any { it.startsWith("DELETE /api/v1/play/sessions") } }
    }
}
