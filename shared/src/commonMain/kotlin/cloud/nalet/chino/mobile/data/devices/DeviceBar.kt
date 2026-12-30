package cloud.nalet.chino.mobile.data.devices

import cloud.nalet.chino.mobile.sinceBootMillis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
 *  [unreachableAtMs]: since when it has not been. [cast]: they are of this
 *  phone's own cast, which needs no server. */
internal data class ControlsOf(
    val key: String,
    val device: KnownDevice?,
    val told: Boolean,
    val unreachableAtMs: Long?,
    val answered: Answered?,
    val pending: Pending?,
    val notice: DeviceNotice?,
    val cast: CastPlays? = null,
)

/** A choice and an open list are each of the account they were made for, and
 *  say nothing under another. */
private data class Mine(val account: String?, val key: String)

/** The device the controls are open about, and what was last heard of it. */
private data class Opened(val key: String, val device: KnownDevice?)

/**
 * The bar, the list and the full controls, for the whole app: which device
 * each is about, and what is asked of it. [cast] and [plays]: this phone's
 * own cast as the bar and as the controls show it. [askCast]: an ask of it,
 * which goes to its TV; every other goes over the server.
 *
 * Used on one thread, [scope]'s; an ask of another device is sent in
 * [sending].
 */
class DeviceBar internal constructor(
    private val devices: OwnDevices,
    private val cast: StateFlow<CastHere?>,
    private val plays: StateFlow<CastPlays?>,
    askCast: suspend (Ask) -> AskReply,
    private val scope: CoroutineScope,
    now: () -> Long = ::sinceBootMillis,
    sending: CoroutineContext = EmptyCoroutineContext,
) {
    private val chosen = MutableStateFlow<Mine?>(null)
    private val asks = RemoteAsks(scope, now, ::heard) { key, ask ->
        if (key == CAST_ROW) askCast(ask) else withContext(sending) { devices.ask(key, ask) }
    }
    private val opened = MutableStateFlow<Opened?>(null)

    /** The list is open, for the account it was opened under. */
    private val list = MutableStateFlow<Mine?>(null)

    /** The cast's controls are asked for, and there is no cast yet. */
    private var awaited: Job? = null

    val state: StateFlow<DeviceBarState> =
        combine(
            combine(devices.seen, cast, plays, ::Triple),
            chosen,
            asks.state,
            list,
            opened,
        ) { (seen, here, played), choice, asked, open, controls ->
            shown(seen, here, played, choice, asked, controls?.key).copy(listOpen = open != null && open.account == seen.account)
        }.stateIn(scope, SharingStarted.Eagerly, shown(devices.seen.value, cast.value, plays.value, null, AsksState(), null))

    internal val controls: StateFlow<ControlsOf?> =
        combine(opened, devices.seen, plays, asks.state) { open, seen, played, asked -> controlsOf(open, seen, played, asked) }
            .stateIn(scope, SharingStarted.Eagerly, null)

    init {
        scope.launch {
            var account = devices.seen.value.account
            combine(devices.seen, cast, plays, ::Triple).collect { (seen, here, played) ->
                if (seen.account != null && seen.account != account) {
                    if (account != null) {
                        opened.value = null
                        asks.reset()
                        forgetAwaited()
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
                follow(seen, played)
                if (awaited != null && played?.device?.told?.playing != null) openControls(CAST_ROW)
                asks.look()
            }
        }
    }

    private fun heard(key: String): KnownDevice? =
        if (key == CAST_ROW) plays.value?.device else devices.seen.value.devices[key]

    /** The controls close when their device plays nothing any more, or has
     *  left; while the list is not the server's they stay. */
    private fun follow(seen: DevicesSeen, played: CastPlays?) {
        val open = opened.value ?: return
        if (open.key == CAST_ROW) {
            if (played?.device?.told?.playing == null) closeControls() else opened.value = Opened(CAST_ROW, played.device)
            return
        }
        val device = seen.devices[open.key]
        when {
            seen.ref != null && device?.told?.playing == null -> closeControls()
            seen.ref != null -> opened.value = Opened(open.key, device)
            // Not told: what was there stays only where the server is gone.
            seen.unreachableAtMs == null -> opened.value = Opened(open.key, null)
        }
    }

    private fun controlsOf(open: Opened?, seen: DevicesSeen, played: CastPlays?, asked: AsksState): ControlsOf? {
        if (open == null) return null
        val own = open.key == CAST_ROW
        val device = if (own) {
            played?.device
        } else {
            seen.devices[open.key] ?: open.device.takeIf { seen.unreachableAtMs != null }
        }
        return ControlsOf(
            key = open.key,
            device = device,
            told = own || seen.ref != null,
            unreachableAtMs = seen.unreachableAtMs.takeUnless { own },
            answered = asked.answered[open.key]?.takeIf { it.word == device?.word },
            pending = asked.pending[open.key],
            notice = asked.notice?.takeIf { it.said.key == open.key && it.word == device?.word }?.said,
            cast = played.takeIf { own },
        )
    }

    private fun shown(
        seen: DevicesSeen,
        here: CastHere?,
        played: CastPlays?,
        choice: Mine?,
        asked: AsksState,
        controls: String?,
    ): DeviceBarState {
        val byName = deviceRows(seen, here)
        val bar = barRow(byName, choice?.takeIf { it.account == seen.account }?.key)
        val marked = controls ?: bar?.key
        return DeviceBarState(
            rows = byName.sortedBy { if (it.key == marked) 0 else 1 },
            bar = bar,
            pressing = bar != null && asked.pending[bar.key]?.controls?.contains(Control.Toggle) == true,
            notice = asked.notice?.takeIf {
                val device = if (it.said.key == CAST_ROW) played?.device else seen.devices[it.said.key]
                device?.word == it.word
            }?.said,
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
        val device = heard(key)?.takeIf { it.told.playing != null } ?: return
        forgetAwaited()
        closeList()
        asks.open(key)
        opened.value = Opened(key, device)
    }

    /** The controls of this phone's cast, asked for from outside the app's
     *  pages: a notification, the lock screen, Google's bar. After the app was
     *  closed the cast is found again only a little later: they wait for it,
     *  [CAST_FOUND_MS] at most. */
    fun openCastControls() {
        forgetAwaited()
        if (plays.value?.device?.told?.playing != null) {
            openControls(CAST_ROW)
            return
        }
        awaited = scope.launch {
            delay(CAST_FOUND_MS)
            awaited = null
        }
    }

    private fun forgetAwaited() {
        awaited?.cancel()
        awaited = null
    }

    fun closeControls() {
        if (opened.value == null) return
        opened.value = null
        asks.close()
    }

    /** A press on the open controls, asked of their device in its turn. */
    internal fun ask(ask: Ask) {
        val key = opened.value?.key ?: return
        if (key != CAST_ROW && devices.seen.value.ref == null) return
        asks.press(key, ask)
    }

    /** The bar's button: pause what [row] plays, or play it on. One ask at a
     *  time for a device, and none is sent again. */
    fun press(row: DeviceRow) {
        if (!row.pressable) return
        asks.dismiss()
        asks.press(row.key, Ask(Control.Toggle, row.press), bar = true)
    }

    fun dismissNotice() {
        asks.dismiss()
    }
}

/** How long the cast's controls wait for a cast to be found again. */
internal const val CAST_FOUND_MS = 10_000L
