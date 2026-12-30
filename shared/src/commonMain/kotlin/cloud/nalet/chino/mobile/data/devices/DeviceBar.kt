package cloud.nalet.chino.mobile.data.devices

import cloud.nalet.chino.mobile.sinceBootMillis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** A press that did not do what it asked, of the device [name]. */
data class DeviceNotice(val key: String, val name: String, val outcome: AskOutcome)

/** What the bar and the list show. [rows]: the other devices, the [marked]
 *  one first, then by name. [bar]: the bar's device, null for no bar.
 *  [pressing]: its play or pause has no answer yet. [marked]: the device the
 *  list marks, the controls' while they are open, else the bar's. */
data class DeviceBarState(
    val rows: List<DeviceRow> = emptyList(),
    val bar: DeviceRow? = null,
    val pressing: Boolean = false,
    val notice: DeviceNotice? = null,
    val listOpen: Boolean = false,
    val marked: String? = null,
)

/** The open full controls, of the device [key]. [device]: it as last heard
 *  of, kept while there is no connection to the server; null: nothing of what
 *  it plays is drawn. [told]: the server's list is there now.
 *  [unreachableAtMs]: since when it has not been. */
internal data class ControlsOf(
    val key: String,
    val device: KnownDevice?,
    val told: Boolean,
    val unreachableAtMs: Long?,
    val answered: Answered?,
    val pending: Pending?,
    val notice: DeviceNotice?,
)

/** A choice and an open list are each of the account they were made for, and
 *  say nothing under another. */
private data class Mine(val account: String?, val key: String)

/** The device the controls are open about, and what was last heard of it. */
private data class Opened(val key: String, val device: KnownDevice?)

/**
 * The bar, the list and the full controls, for the whole app: which device
 * each is about, and what is asked of it. [pressCast]: play or pause of this
 * phone's own cast, which the platform does.
 *
 * Used on one thread, [scope]'s; an ask is sent in [sending].
 */
class DeviceBar(
    private val devices: OwnDevices,
    private val cast: StateFlow<CastHere?>,
    private val pressCast: (play: Boolean) -> Unit,
    private val scope: CoroutineScope,
    now: () -> Long = ::sinceBootMillis,
    sending: CoroutineContext = EmptyCoroutineContext,
) {
    private val chosen = MutableStateFlow<Mine?>(null)
    private val asks = RemoteAsks(scope, now, { devices.seen.value.devices[it] }) { key, ask ->
        withContext(sending) { devices.ask(key, ask) }
    }
    private val opened = MutableStateFlow<Opened?>(null)

    /** The list is open, for the account it was opened under. */
    private val list = MutableStateFlow<Mine?>(null)

    val state: StateFlow<DeviceBarState> =
        combine(
            combine(devices.seen, cast, ::Pair),
            chosen,
            asks.state,
            list,
            opened,
        ) { (seen, here), choice, asked, open, controls ->
            shown(seen, here, choice, asked, controls?.key).copy(listOpen = open != null && open.account == seen.account)
        }.stateIn(scope, SharingStarted.Eagerly, shown(devices.seen.value, cast.value, null, AsksState(), null))

    internal val controls: StateFlow<ControlsOf?> =
        combine(opened, devices.seen, asks.state) { open, seen, asked -> controlsOf(open, seen, asked) }
            .stateIn(scope, SharingStarted.Eagerly, null)

    init {
        scope.launch {
            var account = devices.seen.value.account
            combine(devices.seen, cast, ::Pair).collect { (seen, here) ->
                if (seen.account != null && seen.account != account) {
                    if (account != null) {
                        opened.value = null
                        asks.reset()
                    }
                    account = seen.account
                }
                // A choice ends when its device leaves, and doesn't come back
                // with it (14.7.3). While the app has no connection, no device
                // has left.
                chosen.update { choice ->
                    choice?.takeUnless {
                        it.account == seen.account &&
                            if (it.key == CAST_ROW) here == null else seen.ref != null && it.key !in seen.devices
                    }
                }
                follow(seen)
                asks.look()
            }
        }
    }

    /** The controls close when their device plays nothing any more, or has
     *  left; while the list is not the server's they stay. */
    private fun follow(seen: DevicesSeen) {
        val open = opened.value ?: return
        val device = seen.devices[open.key]
        when {
            seen.ref != null && device?.told?.playing == null -> closeControls()
            seen.ref != null -> opened.value = Opened(open.key, device)
            // Not told: what was there stays only where the server is gone.
            seen.unreachableAtMs == null -> opened.value = Opened(open.key, null)
        }
    }

    private fun controlsOf(open: Opened?, seen: DevicesSeen, asked: AsksState): ControlsOf? {
        if (open == null) return null
        val told = seen.ref != null
        val device = seen.devices[open.key] ?: open.device.takeIf { seen.unreachableAtMs != null }
        return ControlsOf(
            key = open.key,
            device = device,
            told = told,
            unreachableAtMs = seen.unreachableAtMs,
            answered = asked.answered[open.key]?.takeIf { it.word == device?.word },
            pending = asked.pending[open.key],
            notice = asked.notice?.takeIf { it.said.key == open.key && it.word == device?.word }?.said,
        )
    }

    private fun shown(seen: DevicesSeen, here: CastHere?, choice: Mine?, asked: AsksState, controls: String?): DeviceBarState {
        val byName = deviceRows(seen, here)
        val bar = barRow(byName, choice?.takeIf { it.account == seen.account }?.key)
        val marked = controls ?: bar?.key
        return DeviceBarState(
            rows = byName.sortedBy { if (it.key == marked) 0 else 1 },
            bar = bar,
            pressing = bar != null && asked.pending[bar.key]?.controls?.contains(Control.Toggle) == true,
            notice = asked.notice?.takeIf { seen.devices[it.said.key]?.word == it.word }?.said,
            marked = marked,
        )
    }

    fun openList() {
        list.value = Mine(devices.seen.value.account, "")
    }

    fun closeList() {
        list.value = null
    }

    /** A tap on a row of the list that plays another title: the bar turns to
     *  it, the controls too where they are open, and the list closes. */
    fun choose(key: String) {
        chosen.value = Mine(devices.seen.value.account, key)
        closeList()
        if (opened.value != null) openControls(key)
    }

    /** The full controls of the device [key], where it plays. */
    fun openControls(key: String) {
        val device = devices.seen.value.devices[key]?.takeIf { it.told.playing != null } ?: return
        closeList()
        asks.open(key)
        opened.value = Opened(key, device)
    }

    fun closeControls() {
        if (opened.value == null) return
        opened.value = null
        asks.close()
    }

    /** A press on the open controls, asked of their device in its turn. */
    internal fun ask(ask: Ask) {
        val key = opened.value?.key ?: return
        if (devices.seen.value.ref == null) return
        asks.press(key, ask)
    }

    /** The bar's button: pause what [row] plays, or play it on. One ask at a
     *  time for a device, and none is sent again. */
    fun press(row: DeviceRow) {
        if (!row.pressable) return
        val play = row.press == "play"
        asks.dismiss()
        if (row.key == CAST_ROW) {
            pressCast(play)
            return
        }
        asks.press(row.key, Ask(Control.Toggle, row.press), bar = true)
    }

    fun dismissNotice() {
        asks.dismiss()
    }
}
