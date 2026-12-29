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

/** What the bar and the list show. [rows]: the other devices, the bar's
 *  first, then by name. [bar]: the bar's device, null for no bar. [pressing]:
 *  its press has no answer yet. */
data class DeviceBarState(
    val rows: List<DeviceRow> = emptyList(),
    val bar: DeviceRow? = null,
    val pressing: Boolean = false,
    val notice: DeviceNotice? = null,
    val listOpen: Boolean = false,
)

/** A choice, a press out and a notice are each of the account they were made
 *  for, and say nothing under another. */
private data class Mine(val account: String?, val key: String)

/** A notice, and what was last heard of the device it names as the press was
 *  made: anything heard since takes it away, and so does the device's
 *  leaving. */
private data class Said(val account: String?, val notice: DeviceNotice, val heard: KnownDevice?)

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

    /** The list is open, for the account it was opened under. */
    private val list = MutableStateFlow<Mine?>(null)

    val state: StateFlow<DeviceBarState> =
        combine(
            combine(devices.seen, cast, ::Pair),
            chosen,
            pressing,
            said,
            list,
        ) { (seen, here), choice, out, notice, open ->
            shown(seen, here, choice, out, notice).copy(listOpen = open != null && open.account == seen.account)
        }.stateIn(scope, SharingStarted.Eagerly, shown(devices.seen.value, cast.value, null, emptySet(), null))

    init {
        // A choice ends when its device leaves, and doesn't come back with it
        // (14.7.3). While the app has no connection, no device has left.
        scope.launch {
            combine(devices.seen, cast, ::Pair).collect { (seen, here) ->
                chosen.update { choice ->
                    choice?.takeUnless {
                        it.account == seen.account &&
                            if (it.key == CAST_ROW) here == null else seen.ref != null && it.key !in seen.devices
                    }
                }
            }
        }
    }

    private fun shown(seen: DevicesSeen, here: CastHere?, choice: Mine?, out: Set<Mine>, notice: Said?): DeviceBarState {
        val byName = deviceRows(seen, here)
        val bar = barRow(byName, choice?.takeIf { it.account == seen.account }?.key)
        return DeviceBarState(
            rows = listOfNotNull(bar) + byName.filter { it.key != bar?.key },
            bar = bar,
            pressing = bar != null && Mine(seen.account, bar.key) in out,
            notice = notice?.takeIf {
                it.account == seen.account && it.heard != null && seen.devices[it.notice.key] === it.heard
            }?.notice,
        )
    }

    fun openList() {
        list.value = Mine(devices.seen.value.account, "")
    }

    fun closeList() {
        list.value = null
    }

    /** A tap on a row of the list that plays another title: the bar turns to
     *  it, and the list closes. */
    fun choose(key: String) {
        chosen.value = Mine(devices.seen.value.account, key)
        closeList()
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
        // What the device had last said of itself as it was pressed: what it
        // says from here on answers the press, whenever the answer comes.
        val heard = devices.seen.value.devices[row.key]
        scope.launch {
            val outcome = try {
                devices.ask(row.key, row.press)
            } finally {
                pressing.update { it - mine }
            }
            if (outcome != AskOutcome.Done && outcome != AskOutcome.Refused) {
                said.value = Said(account, DeviceNotice(row.key, row.name, outcome), heard)
            }
        }
    }

    fun dismissNotice() {
        said.value = null
    }
}
