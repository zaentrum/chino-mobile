package cloud.nalet.chino.mobile.data

import kotlinx.coroutines.flow.Flow

/**
 * The playback settings as they apply. The phone's own, as [SettingsStore]
 * holds them, where the server keeps none; else the account's
 * ([PlaybackSettings]), all but auto-skip credits.
 */
data class AppSettings(
    val autoSkipIntro: Boolean = true,
    val autoSkipCredits: Boolean = true,
    val autoPlayNext: Boolean = true,
    val countdownSec: Int = 3,
    /** ISO 639 code (eng, deu, …) or "orig" to leave the source default. The
     *  player feeds this to ExoPlayer's preferredAudioLanguage so the closest
     *  matching audio track is auto-selected on first load. Mirrors chino-
     *  web's audio.preferredLang (default 'eng'). */
    val preferredAudioLang: String = "eng",
    /** ISO 639 code (eng, deu, …) or "off" to disable subtitle auto-pick. */
    val preferredSubLang: String = "off",
    /** The server known to keep play sessions, by its API base URL. */
    val sessionsServer: String? = null,
    /** Show on my other devices (change 14.C19): the phone's own, on at
     *  first. */
    val shownOnOtherDevices: Boolean = true,
)

interface SettingsStore {
    val flow: Flow<AppSettings>
    suspend fun setAutoSkipIntro(v: Boolean)
    suspend fun setAutoSkipCredits(v: Boolean)
    suspend fun setAutoPlayNext(v: Boolean)
    suspend fun setCountdownSec(v: Int)
    suspend fun setPreferredAudioLang(v: String)
    suspend fun setPreferredSubLang(v: String)
    suspend fun setSessionsServer(v: String?)
    suspend fun setShownOnOtherDevices(v: Boolean)

    /** The choice made on this phone, in the form the server takes it
     *  (section 16.4.9, "A choice made before"): a value that is only the
     *  default is none. */
    val chosen: Flow<PlaybackChoices>

    /** What the phone keeps for the settings of the accounts, as text
     *  ([PlaybackBook]); null before anything was kept. */
    val playbackBook: Flow<String?>

    suspend fun updatePlaybackBook(change: (String?) -> String?)
}

expect class PlatformSettingsStoreFactory {
    fun create(): SettingsStore
}
