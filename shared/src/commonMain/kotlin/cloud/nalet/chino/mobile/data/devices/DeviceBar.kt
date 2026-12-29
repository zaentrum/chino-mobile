package cloud.nalet.chino.mobile.data.devices

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A press that did not do what it asked, of the device [name]. */
data class DeviceNotice(val key: String, val name: String, val outcome: AskOutcome)

/** What the bar and the list show. [bar]: the bar's device, null for no bar.
 *  [pressing]: its press has no answer yet. */
data class DeviceBarState(
    val rows: List<DeviceRow> = emptyList(),
    val bar: DeviceRow? = null,
    val pressing: Boolean = false,
    val notice: DeviceNotice? = null,
)

/** A choice, a press out and a notice are each of the account they were made
 *  for, and say nothing under another. */
private data class Mine(val account: String?, val key: String)

/** A notice, and when the device it names had last been heard of as it came:
 *  newer word of that device takes it away. */
private data class Said(val account: String?, val notice: DeviceNotice, val heardAtMs: Long?)

/**
 * The bar and the list, for the whole app: which device the bar shows, and
 * what its button does. [pressCast]: play or pause of this phone's own cast,
 * which the platform does.
 */
class DeviceBar(
    private val devices: OwnDevices,
    private val cast: StateFlow<CastHere?>,
    private val pressCast: (play: Boolean) -> Unit,
    private val scope: CoroutineScope,
) {
    private val chosen = MutableStateFlow<Mine?>(null)
    private val pressing = MutableStateFlow<Set<Mine>>(emptySet())
    private val said = MutableStateFlow<Said?>(null)

    val state: StateFlow<DeviceBarState> =
        combine(devices.seen, cast, chosen, pressing, said) { seen, here, choice, out, notice ->
            shown(seen, here, choice, out, notice)
        }.stateIn(scope, SharingStarted.Eagerly, shown(devices.seen.value, cast.value, null, emptySet(), null))

    private fun shown(seen: DevicesSeen, here: CastHere?, choice: Mine?, out: Set<Mine>, notice: Said?): DeviceBarState {
        val rows = deviceRows(seen, here)
        val bar = barRow(rows, choice?.takeIf { it.account == seen.account }?.key)
        return DeviceBarState(
            rows = rows,
            bar = bar,
            pressing = bar != null && Mine(seen.account, bar.key) in out,
            notice = notice?.takeIf {
                it.account == seen.account && it.heardAtMs == seen.devices[it.notice.key]?.heardAtMs
            }?.notice,
        )
    }

    /** A tap on a row of the list that plays: the bar turns to it. */
    fun choose(key: String) {
        chosen.value = Mine(devices.seen.value.account, key)
    }

    /** The bar's button: pause what [row] plays, or play it on. One ask at a
     *  time for a device, and none is sent again. */
    fun press(row: DeviceRow) {
        if (!row.pressable) return
        val play = row.press == "play"
        said.value = null
        if (row.key == CAST_ROW) {
            pressCast(play)
            return
        }
        val account = devices.seen.value.account
        val mine = Mine(account, row.key)
        if (mine in pressing.value) return
        pressing.update { it + mine }
        scope.launch {
            val outcome = try {
                devices.ask(row.key, row.press)
            } finally {
                pressing.update { it - mine }
            }
            if (outcome != AskOutcome.Done && outcome != AskOutcome.Refused) {
                said.value = Said(account, DeviceNotice(row.key, row.name, outcome), devices.seen.value.devices[row.key]?.heardAtMs)
            }
        }
    }

    fun dismissNotice() {
        said.value = null
    }
}
