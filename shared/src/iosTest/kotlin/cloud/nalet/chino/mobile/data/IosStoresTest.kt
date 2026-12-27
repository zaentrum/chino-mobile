package cloud.nalet.chino.mobile.data

import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSUserDefaults
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The iOS stores share one NSUserDefaults suite: signing in must not cost the
 *  server config, and a relaunch must find both. */
class IosStoresTest {
    // A suite of its own per test run; the keys are removed afterwards.
    private val suite = "cloud.nalet.chino.mobile.ios-stores-test-" + Random.nextLong().toULong().toString(16)

    @AfterTest
    fun wipe() {
        val defaults = NSUserDefaults(suiteName = suite)
        for (key in listOf("blob_v1", "server_config_v1", "account_playback", "binge_auto_skip_intro", "binge_auto_skip_credits", "binge_auto_play_next", "binge_countdown_sec", "binge_countdown_picked", "audio_preferred_lang", "subtitles_preferred_lang")) defaults.removeObjectForKey(key)
    }

    private val server = ServerConfig(baseUrl = "https://media.example.org/api/", issuer = "https://id.example.org/realms/m", clientId = "chino-mobile")

    private val account = Account(
        id = "viewer-1",
        displayName = "Test Viewer",
        email = "viewer@example.org",
        accessToken = "a",
        refreshToken = "r",
        expiresAtEpochMillis = 0,
        lastUsedAt = 0,
    )

    @Test
    fun theAccountsAndTheServerConfigKeepEachOther() = runTest {
        PlatformServerConfigStoreFactory(suite).create().save(server)
        PlatformAccountStoreFactory(suite).create().addOrUpdate(account, setActive = true)

        // A relaunch: fresh stores over the same suite.
        assertEquals(server, PlatformServerConfigStoreFactory(suite).create().current())
        assertEquals("viewer-1", PlatformAccountStoreFactory(suite).create().snapshotBlocking().activeAccount?.id)
    }

    @Test
    fun aValueAsItWasFirstIsNoChoiceMadeAndTheAccountsSettingsAreKept() = runTest {
        val first = PlatformSettingsStoreFactory(suite).create()
        // One press writes every value: only the pressed one is a choice.
        first.setPreferredAudioLang("deu")
        first.updatePlaybackBook { "kept" }

        val relaunched = PlatformSettingsStoreFactory(suite).create()
        assertEquals(PlaybackChoices(audio = "de"), relaunched.chosen.first())
        assertEquals("kept", relaunched.playbackBook.first())

        relaunched.updatePlaybackBook { null }
        assertNull(PlatformSettingsStoreFactory(suite).create().playbackBook.first())
    }

    @Test
    fun change16_C4_theCountdownStartsAt3AndIsAChoiceOnlyOncePicked() = runTest {
        // As a phone from before the select: 5 written along with another value.
        NSUserDefaults(suiteName = suite).setInteger(5, "binge_countdown_sec")
        val first = PlatformSettingsStoreFactory(suite).create()
        first.setPreferredAudioLang("deu")
        assertEquals(3, first.flow.first().countdownSec)
        assertNull(first.chosen.first().countdown)

        first.setCountdownSec(5)
        val relaunched = PlatformSettingsStoreFactory(suite).create()
        assertEquals(5, relaunched.flow.first().countdownSec)
        assertEquals(5, relaunched.chosen.first().countdown)
    }

    @Test
    fun aServerConfigLeftUnderTheSharedKeyIsMovedAndAccountsThereAreNotTakenForOne() = runTest {
        val defaults = NSUserDefaults(suiteName = suite)
        defaults.setObject("""{"config":{"base_url":"https://media.example.org/api/","issuer":"https://id.example.org/realms/m","client_id":"chino-mobile"},"recents":["https://media.example.org"]}""", "blob_v1")
        val moved = PlatformServerConfigStoreFactory(suite).create()
        assertEquals("https://media.example.org/api/", moved.current()?.baseUrl)
        assertEquals(listOf("https://media.example.org"), moved.recents())

        wipe()
        NSUserDefaults(suiteName = suite).setObject("""{"accounts":[],"active_id":null}""", "blob_v1")
        assertNull(PlatformServerConfigStoreFactory(suite).create().current())
    }
}
