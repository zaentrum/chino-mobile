package cloud.nalet.chino.mobile.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private val Context.settingsDataStore by preferencesDataStore(name = "chino_settings")

actual class PlatformSettingsStoreFactory(private val context: Context) {
    actual fun create(): SettingsStore = AndroidSettingsStore(context.applicationContext.settingsDataStore)
}

/** The phone's settings in [ds]; a test hands in an empty one of its own. */
internal class AndroidSettingsStore(private val ds: DataStore<Preferences>) : SettingsStore {
    override val flow: Flow<AppSettings> = ds.data.map { p ->
        AppSettings(
            autoSkipIntro = p[KEY_SKIP_INTRO] ?: true,
            autoSkipCredits = p[KEY_SKIP_CREDITS] ?: true,
            autoPlayNext = p[KEY_AUTOPLAY_NEXT] ?: true,
            countdownSec = p[KEY_COUNTDOWN_SEC] ?: 3,
            preferredAudioLang = p[KEY_AUDIO_LANG] ?: "eng",
            preferredSubLang = p[KEY_SUB_LANG] ?: "off",
            sessionsServer = p[KEY_SESSIONS_SERVER],
            shownOnOtherDevices = p[KEY_SHOWN_ON_OTHER_DEVICES] ?: true,
        )
    }

    // A key is there once the person set it: a choice.
    override val chosen: Flow<PlaybackChoices> = ds.data.map { p ->
        PlaybackChoices(
            audio = p[KEY_AUDIO_LANG]?.let(::sentAudio),
            subtitles = p[KEY_SUB_LANG]?.let(::sentSubtitles),
            skipIntro = p[KEY_SKIP_INTRO],
            playNext = p[KEY_AUTOPLAY_NEXT],
            countdown = p[KEY_COUNTDOWN_SEC]?.coerceIn(1, 15),
        )
    }

    override val playbackBook: Flow<String?> = ds.data.map { it[KEY_PLAYBACK_BOOK] }

    /** As the account store's: DataStore runs [change] in the context it was
     *  asked from and holds every later write until it has, so a write never
     *  waits for the caller's thread. */
    private suspend fun edit(change: (MutablePreferences) -> Unit) {
        withContext(Dispatchers.Unconfined) { ds.edit { change(it) } }
    }

    override suspend fun updatePlaybackBook(change: (String?) -> String?) {
        edit { p ->
            val before = p[KEY_PLAYBACK_BOOK]
            val after = change(before)
            if (after != before) {
                if (after == null) p.remove(KEY_PLAYBACK_BOOK) else p[KEY_PLAYBACK_BOOK] = after
            }
        }
    }

    override suspend fun setAutoSkipIntro(v: Boolean) { edit { it[KEY_SKIP_INTRO] = v } }
    override suspend fun setAutoSkipCredits(v: Boolean) { edit { it[KEY_SKIP_CREDITS] = v } }
    override suspend fun setAutoPlayNext(v: Boolean) { edit { it[KEY_AUTOPLAY_NEXT] = v } }
    override suspend fun setCountdownSec(v: Int) { edit { it[KEY_COUNTDOWN_SEC] = v.coerceIn(1, 15) } }
    override suspend fun setPreferredAudioLang(v: String) { edit { it[KEY_AUDIO_LANG] = v } }
    override suspend fun setPreferredSubLang(v: String) { edit { it[KEY_SUB_LANG] = v } }
    override suspend fun setSessionsServer(v: String?) {
        edit { if (v == null) it.remove(KEY_SESSIONS_SERVER) else it[KEY_SESSIONS_SERVER] = v }
    }
    override suspend fun setShownOnOtherDevices(v: Boolean) { edit { it[KEY_SHOWN_ON_OTHER_DEVICES] = v } }

    private companion object {
        val KEY_SKIP_INTRO = booleanPreferencesKey("binge_auto_skip_intro")
        val KEY_SKIP_CREDITS = booleanPreferencesKey("binge_auto_skip_credits")
        val KEY_AUTOPLAY_NEXT = booleanPreferencesKey("binge_auto_play_next")
        val KEY_COUNTDOWN_SEC = intPreferencesKey("binge_countdown_sec")
        val KEY_AUDIO_LANG = stringPreferencesKey("audio_preferred_lang")
        val KEY_SUB_LANG = stringPreferencesKey("subtitles_preferred_lang")
        val KEY_SESSIONS_SERVER = stringPreferencesKey("play_sessions_server")
        val KEY_PLAYBACK_BOOK = stringPreferencesKey("account_playback")
        val KEY_SHOWN_ON_OTHER_DEVICES = booleanPreferencesKey("shown_on_other_devices")
    }
}
