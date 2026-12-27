package cloud.nalet.chino.mobile.ui.player

import androidx.media3.common.TrackSelectionParameters
import cloud.nalet.chino.mobile.data.AppSettings
import cloud.nalet.chino.mobile.data.api.TrackInfo
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** What the Android player is asked for as a title opens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PreferredAudioTest {
    private val tracks = listOf(TrackInfo(language = "ger", default = true), TrackInfo(language = "jpn", original = true))

    private fun asked(setting: String, tracks: List<TrackInfo>): List<String> {
        val choice = PlayChoice()
        runBlocking { choice.settings { AppSettings(preferredAudioLang = setting) } }
        choice.firstAudio(tracks)
        return TrackSelectionParameters.Builder(RuntimeEnvironment.getApplication()).preferAudioOf(choice).build()
            .preferredAudioLanguages.toList()
    }

    @Test
    fun originalAsksForTheMarkedTracksLanguage() {
        assertEquals(listOf("ja"), asked("orig", tracks))
        assertEquals(emptyList(), asked("orig", tracks.map { it.copy(original = false) }))
        assertEquals(listOf("de"), asked("deu", tracks))
    }
}
