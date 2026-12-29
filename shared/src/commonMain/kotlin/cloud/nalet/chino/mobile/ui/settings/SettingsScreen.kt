package cloud.nalet.chino.mobile.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppSettings
import cloud.nalet.chino.mobile.data.PlaybackChoices
import cloud.nalet.chino.mobile.data.PlaybackField
import cloud.nalet.chino.mobile.data.api.LoadFailure
import cloud.nalet.chino.mobile.data.sentAudio
import cloud.nalet.chino.mobile.data.sentSubtitles
import cloud.nalet.chino.mobile.feedback.captureScreenshot
import cloud.nalet.chino.mobile.ui.components.DefaultButton
import cloud.nalet.chino.mobile.ui.components.FactLine
import cloud.nalet.chino.mobile.ui.components.GroupCard
import cloud.nalet.chino.mobile.ui.components.SelectField
import cloud.nalet.chino.mobile.ui.components.SelectOption
import cloud.nalet.chino.mobile.ui.components.SwitchLine
import cloud.nalet.chino.mobile.ui.devices.DEVICES
import cloud.nalet.chino.mobile.ui.devices.SHOW_ON_MY_OTHER_DEVICES
import cloud.nalet.chino.mobile.ui.downloads.DownloadSettings
import cloud.nalet.chino.mobile.ui.feedback.BugReportDialog
import cloud.nalet.chino.mobile.ui.onboarding.AddServerScreen
import cloud.nalet.chino.mobile.ui.shell.SETTINGS_TITLE
import cloud.nalet.chino.mobile.ui.theme.ChinoFg2
import cloud.nalet.chino.mobile.ui.theme.ChinoHeading
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import com.composables.icons.lucide.Bug
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.Lucide
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Settings tab — binge ergonomics + display preferences. Mirrors chino-
 * web's SettingsPage section. The playback settings are the account's where
 * the server keeps them ([cloud.nalet.chino.mobile.data.PlaybackSettings]),
 * else the phone's own. Lives inline in the bottom-nav so users don't lose
 * home context to reach it.
 */
@Composable
fun SettingsSection(
    /** Its name over the page, as the web's h1: false where the phone's
     *  back bar has it (16.3.2, 13.4.1). */
    titled: Boolean = true,
) {
    val container = LocalAppContainer.current
    val nav = LocalNavigator.currentOrThrow
    val scope = rememberCoroutineScope()
    // The account's where the server keeps them, else the phone's own; read
    // again as settings open.
    val playback = container.playbackSettings
    val s: AppSettings by playback.current.collectAsState(initial = AppSettings())
    LaunchedEffect(container) { playback.refresh() }
    val refused by playback.refused.collectAsState()
    val activeAccount by container.accountStore.activeAccount.collectAsState(initial = null)
    // Current connected-server origin for the "Change server" row subtitle.
    val serverHost = container.serverConfig?.baseUrl
        ?.substringAfter("://")
        ?.substringBefore("/")
        ?.takeIf { it.isNotBlank() }

    // Manual bug-report dialog. The screenshot is captured BEFORE the dialog
    // mounts (a dialog over the screen would only ever show itself); non-null
    // draft = dialog open. Plain holder class, not data — ByteArray equality
    // is identity anyway.
    var bugReportDraft by remember { mutableStateOf<BugReportDraft?>(null) }

    // What the server offers: a bug report goes only where it takes them.
    val features by container.serverReach.features.collectAsState()
    // The server's subtitle languages (GET /subtitles/languages), asked once
    // a session as the player's menu asks; null until it answers - and
    // while it doesn't (offline, a 5xx), never taken for a server that
    // names none: asked again as the server answers again.
    val reach by container.serverReach.state.collectAsState()
    val serverSubtitleLanguages by produceState<List<String>?>(initialValue = null, container, reach) {
        container.subtitleLanguages.answered()?.let { value = it }
    }
    // Separate movies and shows: the account's, kept on the server. Read
    // again as settings open - it may have been changed on another device -
    // where the server keeps it; meanwhile the switch is busy and shows the
    // choice last known on the phone.
    // Whether the server offers it is known from the first frame: what it
    // said before is kept on the phone. Where that says it does, the choice
    // is read at once, beside asking the server where it hasn't answered in
    // this process; else once the server has said it does.
    val watchlistKinds by container.serverReach.watchlistKinds.collectAsState()
    val watchlistSwitch = remember(container) { WatchlistSwitch(container.accountSettings, scope) }
    val watchlistGroup by watchlistSwitch.state.collectAsState()
    // The group home only where the server says it keeps the rows (change
    // 16.C28: features.home_rows), as the watchlist group is.
    val serverFeatures by container.serverReach.features.collectAsState()
    val homeRows = serverFeatures?.homeRows == true
    val homeSwitch = remember(container) { HomeRowsSwitch(container.accountSettings, scope) }
    val homeGroup by homeSwitch.state.collectAsState()
    // The app back in the front reads the choice again, as another device
    // may have changed it (section 16.4.8); settings opening is read below.
    var wentAway by remember { mutableStateOf(false) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { wentAway = true }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        if (wentAway) {
            wentAway = false
            if (container.serverReach.watchlistKinds.value || container.serverReach.features.value?.homeRows == true) watchlistSwitch.opened()
        }
    }
    // "manage home" opened settings at the group home.
    val atHome by container.settingsAtHome.collectAsState()
    val homeInView = remember { BringIntoViewRequester() }
    LaunchedEffect(atHome, homeRows, homeGroup != null) {
        if (atHome && homeRows && homeGroup != null) {
            homeInView.bringIntoView()
            container.settingsAtHome.value = false
        }
    }
    LaunchedEffect(container) {
        if (container.serverReach.watchlistKinds.value) {
            watchlistSwitch.opened()
            container.watchlistKindsOffered()
        } else if (container.watchlistKindsOffered() || container.serverReach.features.value?.homeRows == true) {
            watchlistSwitch.opened()
        }
    }

    val uriHandler = LocalUriHandler.current
    val refusedField = refused[activeAccount?.id]

    // Outer Box so the bug-report dialog can scrim the whole content area
    // (same overlay pattern as AccountPicker's ConfirmRemoveDialog).
    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // Room for two columns: a phone held sideways, a tablet (16.3.3).
        val two = maxWidth >= TWO_COLUMNS_FROM
        Column(
            modifier = Modifier
                .fillMaxSize()
                // The groups outgrow one screen: without this the overflow is
                // silently clipped (no scrollbar, no crash).
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(GROUP_GAP),
        ) {
            // The web's h1, in the heading face; on a phone the back bar has
            // the name in its place.
            if (titled) {
                Text(
                    text = SETTINGS_TITLE,
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    style = ChinoHeading,
                    modifier = Modifier.semantics { heading() },
                )
            }
            Columns(
                two = two,
                first = {
                    GroupCard(LANGUAGE_GROUP) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val audio = audioSettingChoices(s.preferredAudioLang, cloud.nalet.chino.mobile.preferredLanguageTags().firstOrNull())
                            LanguageSetting(
                                name = AUDIO_LABEL,
                                value = s.preferredAudioLang,
                                choices = audio,
                                onSelect = { code ->
                                    playback.press(PlaybackChoices(audio = sentAudio(code))) { container.settings.setPreferredAudioLang(code) }
                                },
                            )
                            if (refusedField == PlaybackField.Audio) SettingNotSaved(LoadFailure.NotAccepted)
                            // The server's subtitle languages, read from its
                            // configuration as the player's menu reads them;
                            // every language where it names none, the one set
                            // and the phone's first.
                            LanguageSetting(
                                name = SUBTITLES_LABEL,
                                value = s.preferredSubLang,
                                choices = subtitleSettingChoices(serverSubtitleLanguages, s.preferredSubLang, cloud.nalet.chino.mobile.preferredLanguageTags().firstOrNull()),
                                onSelect = { code ->
                                    playback.press(PlaybackChoices(subtitles = sentSubtitles(code))) { container.settings.setPreferredSubLang(code) }
                                },
                            )
                            if (refusedField == PlaybackField.Subtitles) SettingNotSaved(LoadFailure.NotAccepted)
                        }
                    }
                },
                second = {
                    GroupCard(BINGE_GROUP) {
                        Column(modifier = Modifier.padding(vertical = 8.dp)) {
                            SwitchLine(
                                label = AUTO_SKIP_INTROS,
                                value = s.autoSkipIntro,
                                onChange = { v -> playback.press(PlaybackChoices(skipIntro = v)) { container.settings.setAutoSkipIntro(v) } },
                            )
                            SwitchLine(
                                label = AUTO_PLAY_NEXT,
                                value = s.autoPlayNext,
                                onChange = { v -> playback.press(PlaybackChoices(playNext = v)) { container.settings.setAutoPlayNext(v) } },
                            )
                            SelectField(
                                label = COUNTDOWN_LABEL,
                                picked = countdownOption(s.countdownSec.coerceIn(1, 15)),
                                options = (1..15).map(::countdownOption),
                                onSelect = { code ->
                                    val seconds = code.toInt()
                                    playback.press(PlaybackChoices(countdown = seconds)) { container.settings.setCountdownSec(seconds) }
                                },
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                compact = true,
                            )
                            refusedField
                                ?.takeIf { it == PlaybackField.SkipIntro || it == PlaybackField.PlayNext || it == PlaybackField.Countdown }
                                ?.let { Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { SettingNotSaved(LoadFailure.NotAccepted) } }
                        }
                    }
                    // Where the server keeps Separate movies and shows and
                    // fills a list by kind (section 16.4.7): the account's
                    // choice, read again as settings open.
                    if (watchlistKinds) {
                        watchlistGroup?.let { WatchlistGroup(state = it, onChange = watchlistSwitch::press) }
                    }
                    // Then home's rows (change 16.C28): a switch for each.
                    if (homeRows) homeGroup?.let { HomeGroup(state = it, onChange = homeSwitch::press, modifier = Modifier.bringIntoViewRequester(homeInView)) }
                    // Downloads: their quality and whether they use mobile data -
                    // where the platform keeps downloads and the server offers them.
                    DownloadSettings()

                    // Only where the server tells a person's devices of each
                    // other (features.devices, change 14.C19): whether they
                    // are told of this one.
                    if (features?.devices == true) {
                        val shown by remember(container) { container.settings.flow.map { it.shownOnOtherDevices } }
                            .collectAsState(initial = true)
                        GroupCard(DEVICES) {
                            Column(modifier = Modifier.padding(vertical = 8.dp)) {
                                SwitchLine(
                                    label = SHOW_ON_MY_OTHER_DEVICES,
                                    value = shown,
                                    onChange = { v -> scope.launch { container.settings.setShownOnOtherDevices(v) } },
                                )
                            }
                        }
                    }

                    GroupCard(SERVER_GROUP) {
                        Column(modifier = Modifier.padding(vertical = 8.dp)) {
                            serverHost?.let { FactLine(CONNECTED_TO, it) }
                            // Re-opens Add-Server prefilled with the current
                            // server. A different server deletes this one's
                            // downloads and signs its accounts out: asked once
                            // the new server answers (AddServerScreen).
                            DefaultButton(
                                label = CHANGE_SERVER_ACTION,
                                onClick = { nav.push(AddServerScreen(changeServer = true)) },
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }

                    // Only where the server takes reports (its features.feedback,
                    // as chino-web reads it): the button promises a recipient.
                    if (features?.feedback == true) {
                        GroupCard(FEEDBACK_GROUP) {
                            // Capture the screenshot FIRST (the dialog would only
                            // ever photograph itself), then mount the dialog with
                            // the bytes. captureScreenshot is best-effort; null
                            // just means a text-only report.
                            DefaultButton(
                                label = REPORT_A_BUG,
                                icon = Lucide.Bug,
                                onClick = {
                                    scope.launch {
                                        bugReportDraft = BugReportDraft(screenshot = captureScreenshot())
                                    }
                                },
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }

                    // What the server's addons add (19.10): before about.
                    AddonsGroup()

                    GroupCard(ABOUT_GROUP) {
                        Column(modifier = Modifier.padding(vertical = 8.dp)) {
                            container.appVersion?.let { FactLine(VERSION, it) }
                            ActionRow(
                                label = PRIVACY_POLICY,
                                // No browser on the phone: the press does nothing.
                                onClick = { runCatching { uriHandler.openUri(PRIVACY_ADDRESS) } },
                            )
                        }
                    }
                },
            )
        }

        bugReportDraft?.let { draft ->
            BugReportDialog(
                screenshot = draft.screenshot,
                context = mapOf("screen" to "settings"),
                onDismiss = { bugReportDraft = null },
            )
        }
    }
}

/** The page's groups in one column, [first] over [second]; with [two], side by
 *  side. One layout either way: what is in them stays as it was - a list open,
 *  a question asked - as the phone turns (section 16.6). */
@Composable
private fun Columns(two: Boolean, first: @Composable () -> Unit, second: @Composable () -> Unit) {
    Layout(
        contents = listOf(
            { Column(verticalArrangement = Arrangement.spacedBy(GROUP_GAP)) { first() } },
            { Column(verticalArrangement = Arrangement.spacedBy(GROUP_GAP)) { second() } },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) { (left, right), constraints ->
        val gap = GROUP_GAP.roundToPx()
        val width = constraints.maxWidth
        val column = if (two) (width - gap) / 2 else width
        val room = Constraints(minWidth = column, maxWidth = column)
        val a = left.map { it.measure(room) }
        val b = right.map { it.measure(room) }
        val aHeight = a.maxOfOrNull { it.height } ?: 0
        val bHeight = b.maxOfOrNull { it.height } ?: 0
        layout(width, if (two) maxOf(aHeight, bHeight) else aHeight + gap + bHeight) {
            a.forEach { it.placeRelative(0, 0) }
            b.forEach { if (two) it.placeRelative(column + gap, 0) else it.placeRelative(0, aHeight + gap) }
        }
    }
}

/** The room from which the groups stand in two columns. */
private val TWO_COLUMNS_FROM = 520.dp

/** Between two groups. */
private val GROUP_GAP = 12.dp

private fun countdownOption(seconds: Int) = SelectOption("$seconds", "$seconds s")

/* The page's words (section 16.9). */
internal const val LANGUAGE_GROUP = "language"
internal const val AUDIO_LABEL = "Audio"
internal const val SUBTITLES_LABEL = "Subtitles"
internal const val BINGE_GROUP = "binge watching"
internal const val AUTO_SKIP_INTROS = "Auto-skip intros"
internal const val AUTO_PLAY_NEXT = "Auto-play next episode"
internal const val COUNTDOWN_LABEL = "Countdown before skip or next episode"
internal const val SERVER_GROUP = "server"
internal const val CONNECTED_TO = "Connected to"
internal const val CHANGE_SERVER_ACTION = "change server"
internal const val FEEDBACK_GROUP = "feedback"
internal const val REPORT_A_BUG = "report a bug"
internal const val ABOUT_GROUP = "about"
internal const val VERSION = "Version"
internal const val PRIVACY_POLICY = "Privacy policy"

/** Where the apps' privacy policy is published. */
internal const val PRIVACY_ADDRESS = "https://zaentrum.github.io/docs/privacy/"

/** Holder for the pre-captured screenshot while the dialog is open. Plain
 *  class on purpose — a data class would lint on ByteArray equals/hashCode. */
private class BugReportDraft(val screenshot: ByteArray?)

/** A row that opens something: its label and the chevron icon every screen
 *  draws. */
@Composable
internal fun ActionRow(
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(start = 16.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, color = ChinoFg2, fontSize = 14.sp, modifier = Modifier.weight(1f))
        // The chevron every other screen draws, an icon - not a typed ">".
        Icon(imageVector = Lucide.ChevronRight, contentDescription = null, tint = ChinoMuted, modifier = Modifier.size(20.dp))
    }
}

/**
 * A language setting, the design system's select whatever the server says:
 * [choices] by name in their order (LanguageSettings.kt: the person's own
 * first where every language is offered), the one set picked. Picking one
 * writes the preference.
 */
@Composable
internal fun LanguageSetting(
    /** The field's label, and its name to a screen reader: "Subtitles". */
    name: String,
    value: String,
    choices: List<LanguageChoice>,
    onSelect: (String) -> Unit,
) {
    val picked = choices.firstOrNull { isChosen(value, it.code) } ?: choices.first()
    SelectField(
        label = name,
        picked = SelectOption(picked.code, picked.name),
        options = choices.map { SelectOption(it.code, it.name) },
        onSelect = onSelect,
    )
}
