package cloud.nalet.chino.mobile.data.devices

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What a device answered, shown until it is next heard of ([word]). */
internal data class Answered(
    val word: Long,
    val state: String? = null,
    /** Where its title is, in seconds, and when that was so. */
    val positionSec: Double? = null,
    val positionAtMs: Long = 0L,
    val level: Int? = null,
    val muted: Boolean? = null,
)

/** What is pressed and not answered of one device. */
internal data class Pending(
    val controls: Set<Control> = emptySet(),
    val level: Int? = null,
    val muted: Boolean? = null,
    /** The place asked for last, in the title [seekTitle], pressed at
     *  [seekAtMs]. */
    val seekSec: Int? = null,
    val seekTitle: String? = null,
    val seekAtMs: Long = 0L,
    /** The presses on back and on forward that are out or wait. */
    val back: Int = 0,
    val forward: Int = 0,
)

/** A press that did not do what it asked, said until its device is heard of
 *  again: [word] is the device's last one as the press was made. */
internal data class Notice(val said: DeviceNotice, val word: Long)

internal data class AsksState(
    val answered: Map<String, Answered> = emptyMap(),
    val pending: Map<String, Pending> = emptyMap(),
    val notice: Notice? = null,
)

/** Where [device]'s title is at [nowMs], in seconds: by what it answered
 *  since it was last heard of, else by that word, counted on while it plays
 *  and is connected, to [stoppedAtMs] at most. Null where it says no place. */
internal fun placeOf(device: KnownDevice, answered: Answered?, nowMs: Long, stoppedAtMs: Long? = null): Double? {
    val playing = device.told.playing ?: return null
    val said = answered?.positionSec
    val base = said ?: playing.positionSec?.toDouble() ?: return null
    val moving = (answered?.state ?: playing.state) == "playing"
    val until = stoppedAtMs?.let { minOf(it, nowMs) } ?: nowMs
    val from = if (said != null) answered.positionAtMs else device.heardAtMs
    val since = if (device.told.connected) (until - from).coerceAtLeast(0) else 0L
    val age = if (said != null) 0L else playing.ageMs ?: 0L
    val on = if (moving) (age + since) * (playing.rate ?: 1.0) / 1000.0 else 0.0
    val end = playing.durationSec?.takeIf { it > 0 }?.toDouble() ?: Double.MAX_VALUE
    return (base + on).coerceIn(0.0, end)
}

/**
 * What is asked of the other devices: one queue for each ([AskQueue]) for as
 * long as the app lives, so that the bar, the controls and controls opened
 * anew have one ask out between them.
 *
 * [heard]: a device as last told; null where it is not among them. [send]
 * does one ask and returns when it is answered, or given up. Used on one
 * thread, [scope]'s.
 */
internal class RemoteAsks(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val heard: (key: String) -> KnownDevice?,
    private val send: suspend (key: String, ask: Ask) -> AskReply,
) {
    private val _state = MutableStateFlow(AsksState())
    val state: StateFlow<AsksState> = _state.asStateFlow()

    private val queues = HashMap<String, AskQueue>()
    private val timers = HashMap<String, Job>()

    /** The word of each device its queue has been told of. */
    private val told = HashMap<String, Long>()

    /** The devices whose bar's button is out or waits. */
    private val fromBar = HashSet<String>()

    /** The presses on back and forward that are out or wait, by device. */
    private val steps = HashMap<Pair<String, Control>, Int>()
    private val seekAt = HashMap<String, Long>()

    /** A `start` in a device's queue: behind the ask that is out, and before
     *  all that waits. */
    private class Lane {
        val turn = CompletableDeferred<Unit>()
        var sending: Job? = null
        var givenUp = false
    }

    private val lanes = HashMap<String, Lane>()

    /** Counts the accounts: an answer to an ask of one before is nothing. */
    private var generation = 0

    /** The device whose controls are open. */
    var controls: String? = null
        private set

    /** Another account: nothing of the one before. */
    fun reset() {
        generation++
        lanes.keys.toList().forEach(::giveUp)
        timers.values.forEach { it.cancel() }
        timers.clear()
        queues.clear()
        told.clear()
        fromBar.clear()
        steps.clear()
        seekAt.clear()
        controls = null
        _state.value = AsksState()
    }

    /** A word of the devices, or none of them any more: what waits is looked
     *  at. */
    fun look() {
        for (key in queues.keys.toList()) {
            val queue = queues.getValue(key)
            val device = heard(key)
            val playing = device?.told?.playing
            if (device == null || !device.told.connected || playing == null) {
                queue.lost()
                timers.remove(key)?.cancel()
                told.remove(key)
            } else if (told[key] != device.word) {
                told[key] = device.word
                queue.heard(playing.titleKey, playing.state, playing.muted)
                pump(key)
            }
        }
        publish()
    }

    /** The full controls open, about [key]; what waits for another device's
     *  controls is left but its level. */
    fun open(key: String) {
        if (controls != key) close()
        controls = key
        _state.update { it.copy(notice = it.notice?.takeIf { notice -> notice.said.key == key }) }
    }

    /** The controls close: what waits is left but the level. */
    fun close() {
        val key = controls ?: return
        controls = null
        queues[key]?.closed()
        _state.update { it.copy(notice = null) }
        publish()
    }

    fun dismiss() {
        _state.update { it.copy(notice = null) }
    }

    /** [send], a `start` of the device [key], in its turn; nothing else is
     *  asked of the device meanwhile. Null where a stop gave it up. */
    suspend fun <T : Any> start(key: String, send: suspend () -> T): T? {
        if (key in lanes) return null
        val lane = Lane()
        lanes[key] = lane
        return try {
            coroutineScope {
                val sending = async(start = CoroutineStart.UNDISPATCHED) {
                    if (queues[key]?.out != null) lane.turn.await()
                    send()
                }
                lane.sending = sending
                try {
                    sending.await()
                } catch (e: CancellationException) {
                    if (lane.givenUp) null else throw e
                }
            }
        } finally {
            if (lanes[key] === lane) {
                lanes.remove(key)
                pump(key)
                publish()
            }
        }
    }

    private fun giveUp(key: String) {
        val lane = lanes.remove(key) ?: return
        lane.givenUp = true
        lane.sending?.cancel()
    }

    /** A press, asked of [key] in its turn. [bar]: it is the bar's button.
     *  False where nothing is asked. */
    fun press(key: String, ask: Ask, bar: Boolean = false): Boolean {
        val device = heard(key) ?: return false
        if (!device.told.connected || device.told.playing == null) return false
        // A stop ends a start of it, and goes out at once.
        if (ask.control == Control.Stop) giveUp(key)
        val queue = queues.getOrPut(key) { AskQueue() }
        if (!queue.press(ask.copy(word = device.word))) return false
        val control = ask.control
        if (control.step) steps[key to control] = (steps[key to control] ?: 0) + 1
        if (control == Control.Seek) seekAt[key] = now()
        if (bar) fromBar += key
        _state.update { it.copy(notice = null) }
        pump(key)
        publish()
        return true
    }

    private fun pump(key: String) {
        val queue = queues[key] ?: return
        if (key in lanes) return
        val device = heard(key) ?: return
        val playing = device.told.playing ?: return
        if (!device.told.connected) return
        // What it is known to do: its own word, or its answer since.
        val answer = _state.value.answered[key]?.takeIf { it.word == device.word }
        timers.remove(key)?.cancel()
        val turn = queue.turn(now(), playing.titleKey, answer?.state ?: playing.state, answer?.muted ?: playing.muted)
        when (turn) {
            Turn.None -> Unit
            is Turn.Wait -> timers[key] = scope.launch {
                delay(turn.ms)
                timers.remove(key)
                pump(key)
                publish()
            }
            is Turn.Send -> out(key, turn.ask, device.word)
        }
    }

    private fun out(key: String, ask: Ask, wordAtSend: Long) {
        val of = generation
        scope.launch {
            val reply = try {
                send(key, ask)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AskReply(Outcome.NoAnswer)
            }
            if (of == generation) answered(key, ask, reply, wordAtSend)
        }
    }

    private fun answered(key: String, ask: Ask, reply: AskReply, wordAtSend: Long) {
        val queue = queues[key] ?: return
        if (queue.out != ask) return
        // Of the device the controls are about, or of the bar's button.
        val says = controls == key || key in fromBar
        val twin = queue.answered(reply.outcome)
        lanes[key]?.turn?.complete(Unit)
        if (!queue.busy(Control.Toggle)) fromBar -= key
        if (ask.control.step) steps[key to ask.control]?.let { steps[key to ask.control] = it - 1 }
        val device = heard(key)
        if (reply.outcome == Outcome.Done && device != null && device.word == wordAtSend) keep(key, device, ask, reply)
        val trouble = when (reply.outcome) {
            Outcome.NoAnswer -> AskOutcome.NoAnswer
            Outcome.CannotPlay -> AskOutcome.CannotPlay
            Outcome.NeedsClick -> AskOutcome.NeedsClick
            Outcome.Done, Outcome.Refused -> null
        }
        // A refused track says nothing: the mark stays with what plays.
        val silent = twin || (ask.control == Control.Audio || ask.control == Control.Subtitles) && reply.outcome == Outcome.CannotPlay
        if (trouble != null && !silent && says && device != null) {
            _state.update { it.copy(notice = Notice(DeviceNotice(key, device.told.name, trouble), ask.word)) }
        }
        pump(key)
        publish()
    }

    /** What [device] answered to [ask], shown until it is next heard of. */
    private fun keep(key: String, device: KnownDevice, ask: Ask, reply: AskReply) {
        val before = _state.value.answered[key]?.takeIf { it.word == device.word }
        val at = now()
        // After another episode or a stop, the answer's place says nothing.
        val placed = ask.control != Control.Next && ask.control != Control.Previous && ask.control != Control.Stop
        // An answer without a place keeps the one there was, counted on to
        // here.
        val place = if (placed) reply.positionSec ?: placeOf(device, before, at) else null
        val answer = Answered(
            word = device.word,
            state = reply.state ?: before?.state,
            positionSec = place,
            positionAtMs = at,
            level = ask.level ?: before?.level,
            muted = if (ask.level != null && ask.level > 0) false else ask.muted ?: before?.muted,
        )
        _state.update { it.copy(answered = it.answered + (key to answer)) }
    }

    /** What is out and what waits, as the bar and the controls show it. */
    private fun publish() {
        val pending = HashMap<String, Pending>()
        for ((key, queue) in queues) {
            val back = stepsOf(queue, key, Control.Back)
            val forward = stepsOf(queue, key, Control.Forward)
            if (queue.idle) continue
            val (level, muted) = queue.sound()
            val seek = queue.latest(Control.Seek)
            pending[key] = Pending(queue.controls, level, muted, seek?.positionSec, seek?.title, seekAt[key] ?: 0L, back, forward)
        }
        _state.update { it.copy(pending = pending) }
    }

    /** How many presses on [control] are out or wait. */
    private fun stepsOf(queue: AskQueue, key: String, control: Control): Int {
        val latest = queue.latest(control)
        val count = when {
            latest == null -> 0
            // None waits: the one that is out.
            latest === queue.out -> 1
            else -> steps[key to control] ?: 1
        }
        steps[key to control] = count
        return count
    }
}
