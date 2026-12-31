package cloud.nalet.chino.mobile.data.devices

import cloud.nalet.chino.mobile.sinceBootMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** A press that did not do what it asked, of the device [name], or of this
 *  phone itself ([thisDevice]). */
data class DeviceNotice(val key: String, val name: String, val outcome: AskOutcome, val thisDevice: Boolean = false)

/** What the bar and the list show. [rows]: the other devices, the [marked]
 *  one first, then by name. [bar]: what the bar draws, null for no bar: the
 *  title that is being started elsewhere, else the device that plays, else the
 *  chosen one, which plays nothing. [acts]: the device its button and the full
 *  controls are about; null where none plays. [pressing]: its play or pause
 *  has no answer yet. [marked]: the device the list marks, the controls' while
 *  they are open, else the bar's. [chosen]: the person's choice. [starting]:
 *  the start that is out. [moves]: the server moves titles. */
data class DeviceBarState(
    val rows: List<DeviceRow> = emptyList(),
    val bar: DeviceRow? = null,
    val acts: DeviceRow? = null,
    val pressing: Boolean = false,
    val notice: DeviceNotice? = null,
    val listOpen: Boolean = false,
    val marked: String? = null,
    val chosen: String? = null,
    val starting: Starting? = null,
    val moves: Boolean = false,
) {
    /** The list as it is open over a page, or in a player. */
    fun list(inPlayer: Boolean): ListCase =
        ListCase(if (inPlayer) null else rows.firstOrNull { it.key == marked }, chosen, inPlayer)
}

/** **play**, **resume** or **start over** on a title's page, pressed on its
 *  [button]. [title] and [show] as a row has them. [over]: from its start.
 *  [positionSec]: where the page says it resumes. */
data class PagePress(
    val button: String,
    val itemId: String,
    val title: String?,
    val show: String?,
    val over: Boolean,
    val positionSec: Int? = null,
)

/** The tracks this phone would take for a title, by their names; null and not
 *  said: the other device's own choice. */
data class ChosenTracks(val audio: String? = null, val subtitle: String? = null, val subtitleSaid: Boolean = false)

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

/** What there is to show, as it is told. [idle]: the name of the TV this phone
 *  is connected to while that plays nothing. */
private data class Heard(val seen: DevicesSeen, val here: CastHere?, val played: CastPlays?, val idle: String?, val moves: Boolean) {
    val idleCast: String? get() = idle.takeIf { moves && here == null }
}

/**
 * The bar, the list and the full controls, for the whole app: which device
 * each is about, and what is asked of it. [cast] and [plays]: this phone's
 * own cast as the bar and as the controls show it. [askCast]: an ask of it,
 * which goes to its TV; every other goes over the server. [idle]: the TV it is
 * connected to while that plays nothing. [moves]: the server moves titles.
 * [here]: a title is moved to this phone, or to what it casts.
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
    private val now: () -> Long = ::sinceBootMillis,
    sending: CoroutineContext = EmptyCoroutineContext,
    private val idle: StateFlow<String?> = MutableStateFlow(null),
    private val moves: StateFlow<Boolean> = MutableStateFlow(false),
    here: suspend (StartWish, onCast: Boolean) -> DeviceAnswer? = { _, _ -> DeviceAnswer.notNow },
) {
    private val chosen = MutableStateFlow<Mine?>(null)
    private val asks = RemoteAsks(scope, now, ::heard) { key, ask ->
        if (key == CAST_ROW) askCast(ask) else withContext(sending) { devices.ask(key, ask) }
    }
    private val opened = MutableStateFlow<Opened?>(null)
    private val starts = DeviceMoves(
        word = { heard(it)?.word },
        send = { key, wish -> asks.start(key) { withContext(sending) { devices.start(key, wish) } } },
        here = here,
        choose = { chosen.value = Mine(devices.seen.value.account, it) },
    )

    private val _waiting = MutableStateFlow<PagePress?>(null)

    /** The button of a title's page that waits for the chosen device, or for
     *  the server's list. */
    val waiting: StateFlow<PagePress?> = _waiting.asStateFlow()

    /** A press that waits for the server's list. */
    private var listWait: Job? = null

    /** The list is open, for the account it was opened under. */
    private val list = MutableStateFlow<Mine?>(null)

    /** The cast's controls are asked for, and there is no cast yet. */
    private var awaited: Job? = null

    val state: StateFlow<DeviceBarState> =
        combine(
            combine(devices.seen, cast, plays, idle, moves, ::Heard),
            chosen,
            combine(asks.state, starts.state, ::Pair),
            list,
            opened,
        ) { heard, choice, (asked, starting), open, controls ->
            shown(heard, choice, asked, starting, controls?.key).copy(listOpen = open != null && open.account == heard.seen.account)
        }.stateIn(scope, SharingStarted.Eagerly, shown(heardNow(), null, AsksState(), MovesState(), null))

    internal val controls: StateFlow<ControlsOf?> =
        combine(opened, devices.seen, plays, asks.state) { open, seen, played, asked -> controlsOf(open, seen, played, asked) }
            .stateIn(scope, SharingStarted.Eagerly, null)

    init {
        scope.launch {
            var account = devices.seen.value.account
            combine(devices.seen, cast, plays, idle, moves, ::Heard).collect { heard ->
                val (seen, here, played) = heard
                if (seen.account != null && seen.account != account) {
                    if (account != null) {
                        stopWaiting()
                        opened.value = null
                        asks.reset()
                        starts.reset()
                        _waiting.value = null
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
                            if (it.key == CAST_ROW) here == null && heard.idleCast == null else seen.ref != null && it.key !in seen.devices
                    }
                }
                follow(seen, played)
                if (awaited != null && played?.device?.told?.playing != null) openControls(CAST_ROW)
                asks.look()
            }
        }
    }

    private fun heardNow() = Heard(devices.seen.value, cast.value, plays.value, idle.value, moves.value)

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

    private fun shown(heard: Heard, choice: Mine?, asked: AsksState, start: MovesState, controls: String?): DeviceBarState {
        val seen = heard.seen
        val byName = deviceRows(seen, heard.here, heard.idleCast, heard.moves)
        val mine = choice?.takeIf { it.account == seen.account }?.key
        val acts = barRow(byName, mine)
        val ready = if (acts == null && heard.moves) byName.firstOrNull { it.key == mine } else null
        val starting = start.starting
        val marked = controls ?: acts?.key ?: ready?.key
        fun wordOf(key: String) = (if (key == CAST_ROW) heard.played?.device else seen.devices[key])?.word
        return DeviceBarState(
            rows = byName.sortedBy { if (it.key == marked) 0 else 1 },
            bar = starting?.let {
                DeviceRow(it.key, it.name, "", connected = true, playing = it.playing, canPlay = false, canPause = false)
            } ?: acts ?: ready,
            acts = acts,
            pressing = acts != null && asked.pending[acts.key]?.controls?.contains(Control.Toggle) == true,
            notice = asked.notice?.takeIf { wordOf(it.said.key) == it.word }?.said
                // A device that didn't answer and is heard of again takes that
                // away, and so does its leaving.
                ?: start.said?.takeIf { it.notice.outcome != AskOutcome.NoAnswer || wordOf(it.notice.key) == it.word }?.notice,
            marked = marked,
            chosen = mine,
            starting = starting,
            moves = heard.moves,
        )
    }

    fun openList() {
        stopWaiting()
        list.value = Mine(devices.seen.value.account, "")
    }

    fun closeList() {
        list.value = null
    }

    /** A row of the list was pressed, over a page or the full controls, and
     *  meant [meant]: nothing is done where it means something else by now, or
     *  while a start is out. */
    fun pick(meant: RowMeans) {
        stopWaiting()
        val shown = state.value
        val list = shown.list(inPlayer = false)
        val row = meant.key?.let { key -> shown.rows.firstOrNull { it.key == key } ?: return }
        if (starts.out || rowMeans(row, list, shown.moves) != meant) return
        starts.dismiss()
        when (meant.does) {
            RowDoes.Turn, RowDoes.Choose -> choose(meant.key!!)
            RowDoes.Unchoose -> {
                chosen.value = null
                closeList()
            }
            RowDoes.Move, RowDoes.Here -> {
                val about = list.about ?: return
                val playing = about.playing ?: return
                val wish = wishOf(about.key) ?: return
                closeList()
                closeControls()
                if (row != null) {
                    scope.launch { starts.startElsewhere(row.key, row.name, playing.loadingFrom(now())) { wish } }
                } else {
                    chosen.value = null
                    scope.launch { starts.moveHere(about.key, about.name, wish) }
                }
            }
        }
    }

    /** The start that moves what the device [key] plays, from where it stands
     *  now. */
    private fun wishOf(key: String): StartWish? {
        val device = heard(key) ?: return null
        val playing = device.told.playing ?: return null
        val at = placeOf(device, asks.state.value.answered[key]?.takeIf { it.word == device.word }, now())
        // A TV whose tracks aren't read yet says no subtitle, and means nothing
        // by it.
        val known = key != CAST_ROW || plays.value?.subtitles?.isNotEmpty() == true
        return moveWish(playing, at, subtitleSaid = known)
    }

    /** This phone's own title, [playing], moves to the device a row of the
     *  player's list is of; [wish] is made at the press. True once it plays
     *  there. */
    suspend fun moveFromPlayer(meant: RowMeans, playing: RowPlaying, wish: suspend () -> StartWish?): Boolean {
        val shown = state.value
        val row = shown.rows.firstOrNull { it.key == meant.key } ?: return false
        if (starts.out || rowMeans(row, shown.list(inPlayer = true), shown.moves) != meant) return false
        closeList()
        // The player may close before the answer is there.
        return scope.async { starts.startElsewhere(row.key, row.name, playing, wish) }.await()
    }

    /** This phone's player hands [itemId] over. */
    fun handedOver(itemId: String) = starts.handedOver(itemId)

    /** A press on a title's page. False: no other device is chosen, or it can't
     *  do it, and the title starts here. True: it is the chosen device's, or
     *  one before is not answered yet; or the server's list is not there, after
     *  the app was put away or the connection was lost, and the press waits for
     *  it, [LIST_WAIT_MS] at most. The list then decides; where it says no, or
     *  doesn't come, [here] starts the title on this phone. [tracks]: those
     *  this phone would take, as far as they can be read. */
    fun startsOnChosen(press: PagePress, tracks: suspend (itemId: String) -> ChosenTracks, here: () -> Unit = {}): Boolean {
        // The last press counts.
        stopWaiting()
        val choice = chosen.value?.takeIf { moves.value && it.key != CAST_ROW } ?: return false
        val seen = devices.seen.value
        // Told, or another account's by now: there is nothing to wait for.
        if (seen.ref != null || (seen.account != null && seen.account != choice.account)) return startsThere(press, tracks)
        if (starts.out || _waiting.value != null) return true
        _waiting.value = press
        starts.dismiss()
        listWait = scope.launch {
            val told = withTimeoutOrNull(LIST_WAIT_MS) { devices.seen.first { it.account == choice.account && it.ref != null } }
            listWait = null
            _waiting.value = null
            if (told == null || !startsThere(press, tracks)) here()
        }
        return true
    }

    /** Back, another press, the page left or the app put away: nothing comes
     *  of a press that waits for the server's list. */
    fun stopWaiting() {
        val wait = listWait ?: return
        listWait = null
        wait.cancel()
        _waiting.value = null
    }

    /** [press] on the chosen device, as the server's list has it now. */
    private fun startsThere(press: PagePress, tracks: suspend (itemId: String) -> ChosenTracks): Boolean {
        // Read anew: [state] may be a step behind a list that just came.
        val shown = shown(heardNow(), chosen.value, asks.state.value, starts.state.value, opened.value?.key)
        // What this phone casts takes a title as it ever did.
        val key = shown.chosen?.takeIf { shown.moves && it != CAST_ROW } ?: return false
        val row = shown.rows.firstOrNull { it.key == key }?.takeIf { it.connected } ?: return false
        val has = !press.over && row.playing?.itemId == press.itemId && row.playing.extraId == null
        if (if (has) !row.canPlay else !row.canStart) return false
        if (starts.out || _waiting.value != null) return true
        _waiting.value = press
        starts.dismiss()
        scope.launch {
            try {
                if (has) playOn(key) else startOn(key, row.name, press, tracks)
            } finally {
                if (_waiting.value === press) _waiting.value = null
            }
        }
        return true
    }

    private suspend fun playOn(key: String) {
        asks.press(key, Ask(Control.Toggle, "play"), bar = true)
        asks.state.first { it.pending[key]?.controls?.contains(Control.Toggle) != true }
    }

    private suspend fun startOn(key: String, name: String, press: PagePress, tracks: suspend (itemId: String) -> ChosenTracks) {
        val choice = chosen.value
        val own = try {
            tracks(press.itemId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ChosenTracks()
        }
        // Another choice since, or none: the last one counts.
        if (chosen.value != choice || choice?.account != devices.seen.value.account) return
        val wish = StartWish(
            itemId = press.itemId,
            // None: the title's own saved place, there.
            positionSec = if (press.over) 0 else press.positionSec,
            audio = own.audio,
            subtitle = own.subtitle,
            subtitleSaid = own.subtitleSaid,
        )
        val title = RowPlaying(press.itemId, press.title, PlayState.Loading, null, null, 0.0, now(), 0, show = press.show)
        starts.startElsewhere(key, name, title) { wish }
    }

    /** A tap on a row of the list that plays another title: the bar turns to
     *  it, the controls too where they are open, and the list closes. The same
     *  for one that plays nothing: the next title starts there. */
    fun choose(key: String) {
        stopWaiting()
        chosen.value = Mine(devices.seen.value.account, key)
        closeList()
        if (opened.value != null) openControls(key)
    }

    /** The full controls of the device [key], where it plays. */
    fun openControls(key: String) {
        stopWaiting()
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
        stopWaiting()
        if (!row.pressable || starts.state.value.starting != null) return
        asks.dismiss()
        starts.dismiss()
        asks.press(row.key, Ask(Control.Toggle, row.press), bar = true)
    }

    fun dismissNotice() {
        asks.dismiss()
        starts.dismiss()
    }
}

/** How long a press on a title's page waits for the server's list. */
internal const val LIST_WAIT_MS = 2_000L

/** How long the cast's controls wait for a cast to be found again. */
internal const val CAST_FOUND_MS = 10_000L
