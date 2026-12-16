package cloud.nalet.chino.mobile.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.unit.sp
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cloud.nalet.chino.mobile.data.AccountSetting
import cloud.nalet.chino.mobile.data.AccountSettings
import cloud.nalet.chino.mobile.data.api.AccountSettingsChange
import cloud.nalet.chino.mobile.data.api.LoadFailure
import cloud.nalet.chino.mobile.ui.home.HomeRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** The home group's heading, in the case of settings' other groups. */
internal const val HOME_GROUP = "Home"

/** The one line under the group's heading (section 16.4.8). */
internal const val HOME_GROUP_LINE =
    "Choose which rows home shows. Your choice goes with your account, to every device you sign in on."

/**
 * The home group as it shows (change 16.C28), for [accountId]: [hidden], the
 * ids of the rows switched off - the account's, the ones last known on the
 * device while they are read, or the ones being saved; [busy] while they are
 * read or saved, when the switches show their choice and take no press;
 * [failure], why the last save of one of them failed, until a switch is used
 * again.
 */
data class HomeGroupState(
    val accountId: String,
    val hidden: List<String>,
    val busy: Boolean,
    val failure: LoadFailure? = null,
)

/**
 * The switches of the home group: what they show of [settings] - the account
 * signed in's - and what a press does. A press saves the rows still switched
 * off for the account whose choice the switches show; a press while it is
 * busy does nothing. The saves run in [settings]' own scope, as the
 * watchlist switch's do.
 */
class HomeRowsSwitch(private val settings: AccountSettings, scope: CoroutineScope) {
    val state: StateFlow<HomeGroupState?> =
        combine(settings.setting, settings.saveFailed, settings.failedChange) { setting, failed, changes ->
            stateOf(setting, failed, changes)
        }.stateIn(scope, SharingStarted.Eagerly, stateOf(settings.setting.value, settings.saveFailed.value, settings.failedChange.value))

    private fun stateOf(
        setting: AccountSetting?,
        failed: Map<String, LoadFailure>,
        changes: Map<String, AccountSettingsChange>,
    ): HomeGroupState? {
        setting ?: return null
        // The setting already holds a change not yet saved, and goes back to
        // the last saved choice where its save fails; the switches are busy
        // only while the choice is read.
        return HomeGroupState(
            accountId = setting.accountId,
            hidden = setting.homeRowsHidden,
            busy = setting.reading,
            failure = failed[setting.accountId]?.takeIf { changes[setting.accountId]?.homeRowsHidden != null },
        )
    }

    /** The switch of [row] pressed, to [on]: shown at once, saved as that
     *  row alone for the account whose choice the switches show. While the
     *  choice is read, nothing. */
    fun press(row: HomeRow, on: Boolean) {
        val shown = state.value ?: return
        if (shown.busy) return
        settings.pressHomeRow(row.id, hide = !on, under = shown.accountId)
    }
}

/**
 * The home group (change 16.C28): its heading, then a switch for each row of
 * home, named as the row is, with its line, on where the row shows. Busy, the
 * switches show their choice and take no press. A save that failed shows the
 * error banner of the watchlist group under them.
 */
@Composable
internal fun HomeGroup(state: HomeGroupState, onChange: (HomeRow, Boolean) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Box(modifier = Modifier.padding(top = 12.dp))
        SectionHeading(HOME_GROUP)
        Text(
            text = HOME_GROUP_LINE,
            color = ChinoMuted,
            fontSize = 12.sp,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        for (row in HomeRow.entries) {
            ToggleRow(
                label = row.rowName,
                value = row.id !in state.hidden,
                onChange = { on -> onChange(row, on) },
                enabled = !state.busy,
            )
        }
        state.failure?.let { SettingNotSaved(it) }
    }
}
