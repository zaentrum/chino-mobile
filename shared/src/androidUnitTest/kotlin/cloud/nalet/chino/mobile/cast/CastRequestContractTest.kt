package cloud.nalet.chino.mobile.cast

import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.mobile.data.api.SidecarSubtitle
import cloud.nalet.chino.mobile.data.model.Item
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The request of section 14.6.1 in the Cast SDK's own load request, against
 * the chapter's table: every value in its place, and the person's stream pass
 * nowhere in what the phone hands over - not in an address, not in the
 * artwork, not in a track. Under Robolectric, so the SDK's MediaMetadata keeps
 * its artwork as on a device. And the build value: empty by default, today's
 * receiver; set, the product's application, Android receiver compatible.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CastRequestContractTest {
    private val base = "https://media.example.com/api"
    private val phonePass = "phone-stream-pass-7f3a"

    private val episode = Item(
        id = "e3",
        title = "The Well",
        kind = "episode",
        parentId = "s1",
        seasonNumber = 1,
        episodeNumber = 3,
        durationMs = 2_640_000,
        backdropUrl = "/api/v1/items/e3/backdrop?stream=$phonePass",
    )

    private fun input() = CastMediaInput(
        apiBase = base,
        itemId = episode.id,
        phoneMasterUrl = "$base/v1/items/e3/play/master.m3u8?stream=$phonePass&caps=hvc:2160,aac&q=high",
        item = episode,
        seriesTitle = "The Quiet Orchard",
        durationMs = episode.durationMs,
        startMs = 754_000,
        autoplay = false,
        sidecars = listOf(
            SidecarSubtitle(id = "s1", label = "English", lang = "eng", url = "$base/v1/play/subs/s1.vtt?stream=$phonePass", format = "webvtt"),
        ),
        subtitleStart = CastSubtitleStart.Sidecar("s1", "eng", forced = false),
        writesProgress = true,
    )

    private val request = CastRequest(
        itemId = "e3",
        pass = "cpass_q3Vexample",
        server = castServerAddress("$base/"),
        device = "Alex's phone",
    )

    private fun loadRequest() = castRequestMediaFor(input(), request, "L1").toLoadRequest(owner = "owner-a")

    @Test
    fun change14_C7_everyValueOfTheRequestIsInItsPlace() {
        val load = loadRequest()
        val media = load.mediaInfo!!

        // The title: the media's content id, the title's id as the server gives it.
        assertEquals("e3", media.contentId)
        // The cast pass: credentials, with credentialsType chino-cast-pass.
        assertEquals("cpass_q3Vexample", load.credentials)
        assertEquals("chino-cast-pass", load.credentialsType)
        // The server's address, the phone's name, the version: customData.
        val custom = load.customData!!
        assertEquals("https://media.example.com", custom.getString("server"))
        assertEquals("Alex's phone", custom.getString("device"))
        assertEquals(1, custom.getInt("v"))
        assertEquals(setOf("server", "device", "v"), custom.keys().asSequence().toSet())
        // Where the TV starts, and whether it plays: the load's own.
        assertEquals(754_000, load.currentTime)
        assertEquals(false, load.autoplay)
        // The title's line and its artwork stay in the metadata.
        assertEquals("The Quiet Orchard · S01E03", media.metadata!!.getString(com.google.android.gms.cast.MediaMetadata.KEY_TITLE))
        assertEquals(2, media.metadata!!.images.size)
    }

    @Test
    fun change14_C7_nothingHandedOverCarriesTheStreamPass() {
        val load = loadRequest()
        val media = load.mediaInfo!!

        assertNull(media.contentUrl)
        assertTrue(media.mediaTracks.isNullOrEmpty())
        assertNull(load.activeTrackIds)
        media.metadata!!.images.forEach { image ->
            val url = image.url.toString()
            assertTrue(url.startsWith("https://media.example.com/api/v1/items/"), url)
            assertFalse("stream=" in url, url)
        }
        // The whole load request as it goes to the TV.
        val wire = load.toJson().toString()
        assertFalse(phonePass in wire, wire)
        assertFalse("stream=" in wire, wire)
        assertFalse("master.m3u8" in wire, wire)
        assertFalse(".vtt" in wire, wire)
    }

    @Test
    fun change14_C7_theMediaKeepsThePhonesMarker() {
        val tag = castTagOf(loadRequest().mediaInfo!!.customData)
        assertEquals("e3", tag?.itemId)
        assertEquals("owner-a", tag?.owner)
        assertEquals("L1", tag?.load)
    }

    @Test
    fun change14_C7_anEmptyBuildValueKeepsTodaysReceiver() {
        val app = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals("", castApplicationId(app))
        val receiver = castReceiverFor(castApplicationId(app))
        assertEquals(CastReceiver(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID, androidReceiverCompatible = false), receiver)

        val options = castOptions(receiver)
        assertEquals(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID, options.receiverApplicationId)
        assertFalse(options.launchOptions.androidReceiverCompatible)
    }

    @Test
    fun change14_C7_aBuildValueAsksForTheProductsApplicationAndTheAndroidTvApp() {
        val options = castOptions(castReceiverFor(" MADEUP01 "))

        assertEquals("MADEUP01", options.receiverApplicationId)
        assertTrue(options.launchOptions.androidReceiverCompatible)
    }

    @Test
    fun change14_C7_withoutTheRequestTheMediaIsTodays() {
        val media = castMediaFor(input(), CastToken("tv456", 1_800_000_000_000), null, "L1")
        val info: MediaInfo = media.toMediaInfo(owner = "k")

        assertNull(media.request)
        assertEquals("e3", info.contentId)
        assertTrue(info.contentUrl!!.contains("stream=tv456"))
        assertEquals(1, info.mediaTracks!!.size)
        val load = media.toLoadRequest(owner = "k")
        assertNull(load.credentials)
        assertNull(load.customData)
    }

    @Test
    fun change14_C7_theLoadsErrorCarriesTheRefusal() {
        assertEquals(CastRefusal("cast_pass_used", 409), castRefusalIn(JSONObject().put("reason", "cast_pass_used 409")))
        assertEquals(CastRefusal("version"), castRefusalIn(JSONObject().put("reason", "version")))
        assertEquals(CastRefusal("title_not_allowed", 403), castRefusalIn(JSONObject().put("reason", "title_not_allowed").put("status", 403)))
        assertNull(castRefusalIn(JSONObject().put("other", 1)))
        assertNull(castRefusalIn(null))
    }
}
