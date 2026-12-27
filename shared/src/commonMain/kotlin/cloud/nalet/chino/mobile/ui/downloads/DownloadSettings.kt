package cloud.nalet.chino.mobile.ui.downloads

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.downloads.DownloadQuality
import cloud.nalet.chino.mobile.data.downloads.qualityLine
import cloud.nalet.chino.mobile.ui.components.GroupCard
import cloud.nalet.chino.mobile.ui.components.SelectField
import cloud.nalet.chino.mobile.ui.components.SelectOption
import cloud.nalet.chino.mobile.ui.components.SwitchLine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Settings' downloads: the quality a download takes - the names the player's
 * quality menu gives a packaged title's renditions, each with what an hour
 * of video takes at it as the server's playlists say - and whether downloads
 * keep to Wi-Fi (on by default). Not where the platform keeps no downloads,
 * nor where the server offers none.
 */
@Composable
fun DownloadSettings() {
    val container = LocalAppContainer.current
    val downloads = container.downloads ?: return
    val features by container.serverReach.features.collectAsState()
    if (features?.downloads == false) return
    val prefs by downloads.preferences.collectAsState()
    val scope = rememberCoroutineScope()
    // The qualities the server's packaged titles come in, with what an hour
    // takes where enough titles say (qualityFigures) - for the audio the
    // viewer's language keeps; without an answer, the usual three, without
    // sizes.
    val offered by produceState<List<DownloadQuality>?>(null) {
        val audioPref = runCatching { container.downloadAudioAsItChanges.first() }.getOrNull()
        value = runCatching { container.downloadPlanner.qualities(audioPref) }.getOrDefault(emptyList())
    }
    val qualities = (offered?.takeIf { it.isNotEmpty() } ?: FALLBACK.map { DownloadQuality(it, null) })
        .let { list -> if (list.any { it.sizeClass == prefs.quality }) list else (list + DownloadQuality(prefs.quality, null)).sortedByDescending { it.sizeClass } }
    GroupCard(DOWNLOADS_GROUP) {
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            val options = qualities.map { SelectOption("${it.sizeClass}", it.name, qualityLine(it)) }
            SelectField(
                label = DOWNLOAD_QUALITY,
                picked = options.first { it.code == "${prefs.quality}" },
                options = options,
                onSelect = { code -> scope.launch { downloads.setQuality(code.toInt()) } },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            SwitchLine(
                label = WIFI_ONLY,
                value = prefs.wifiOnly,
                onChange = { v -> scope.launch { downloads.setWifiOnly(v) } },
            )
        }
    }
}

internal const val DOWNLOADS_GROUP = "downloads"
internal const val DOWNLOAD_QUALITY = "Download quality"
internal const val WIFI_ONLY = "Download over Wi-Fi only"

/** The qualities offered when the server's playlists could not be read. */
private val FALLBACK = listOf(1080, 720, 480)
