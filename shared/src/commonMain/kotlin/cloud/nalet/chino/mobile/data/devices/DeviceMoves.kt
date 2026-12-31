package cloud.nalet.chino.mobile.data.devices

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/*
 * A title this phone starts on another of the person's devices, or moves from
 * one to another, itself among them (casting.md 14.7.3 and 14.7.7): one at a
 * time, and what is said where nothing came of it.
 */

/** A start that is out: on the device [key], of the title as the bar writes it
 *  meanwhile. */
data class Starting(val key: String, val name: String, val playing: RowPlaying)

/** A start that came to nothing. [word]: the device's last one as this was
 *  said. */
internal data class StartSaid(val notice: DeviceNotice, val word: Long?)

internal data class MovesState(val starting: Starting? = null, val said: StartSaid? = null)

/** What came of a start here: null where the person ended it, and there is
 *  nothing to say. */
internal fun startOutcomeOf(answer: DeviceAnswer?): AskOutcome? = when {
    answer == null -> null
    answer.done -> AskOutcome.Done
    else -> startOutcomeOf(answer.reason)
}

/** A start that is refused always says something (14.7.11). */
internal fun startOutcomeOf(reason: String?): AskOutcome = when (reason) {
    "needs_click" -> AskOutcome.NeedsClick
    "too_many_streams" -> AskOutcome.TooManyStreams
    "cannot_play", "title_not_found" -> AskOutcome.CannotPlay
    else -> AskOutcome.NoAnswer
}

/** The `start` that moves what [playing] is, from where that stands
 *  ([atSec]); null where the server doesn't say which title or stream it is.
 *  [subtitleSaid]: no subtitle means none, not that nobody knows. */
internal fun moveWish(playing: DevicePlaying, atSec: Double?, subtitleSaid: Boolean = true): StartWish? {
    val itemId = playing.itemId ?: return null
    if (playing.session.isEmpty()) return null
    return StartWish(
        itemId = itemId,
        extraId = playing.extraId,
        positionSec = atSec?.toInt(),
        audio = playing.audio,
        subtitle = playing.subtitle,
        subtitleSaid = subtitleSaid || playing.subtitle != null,
        paused = playing.state == "paused",
        session = playing.session,
    )
}

/**
 * [word]: a device's last one. [send]: asks another device, in its one queue;
 * null where a stop asked of it gave the start up. [here]: carries one out on
 * this phone, or on what it casts; null where the person ended it. [choose]:
 * the title is on that device now. Used on one thread, the main one.
 */
internal class DeviceMoves(
    private val word: (key: String) -> Long?,
    private val send: suspend (key: String, wish: StartWish) -> AskOutcome?,
    private val here: suspend (wish: StartWish, onCast: Boolean) -> DeviceAnswer?,
    private val choose: (key: String) -> Unit,
) {
    private val _state = MutableStateFlow(MovesState())
    val state: StateFlow<MovesState> = _state.asStateFlow()

    private var movingHere = false

    /** Counts the accounts: what comes of a start of one before is nothing. */
    private var generation = 0

    /** Whether a start is under way, to another device or here: until it is
     *  answered a second press does nothing. */
    val out: Boolean get() = movingHere || _state.value.starting != null

    fun dismiss() {
        _state.update { it.copy(said = null) }
    }

    /** Another account: nothing of the one before. */
    fun reset() {
        generation++
        movingHere = false
        _state.value = MovesState()
    }

    /** This phone's player hands [itemId] over: where that is the title being
     *  started elsewhere, the person has moved it there. */
    fun handedOver(itemId: String) {
        _state.value.starting?.takeIf { it.playing.itemId == itemId }?.let { choose(it.key) }
    }

    /** Starts a title on the device [key]. [wish] is made at the press, and
     *  may take a moment; null: it can't be made. True once it plays
     *  there. */
    suspend fun startElsewhere(key: String, name: String, playing: RowPlaying, wish: suspend () -> StartWish?): Boolean {
        if (out) return false
        val of = generation
        _state.value = MovesState(starting = Starting(key, name, playing))
        var outcome: AskOutcome? = AskOutcome.NoAnswer
        try {
            wish()?.let { outcome = if (key == CAST_ROW) startOutcomeOf(here(it.copy(local = true), true)) else send(key, it) }
        } finally {
            if (of == generation) {
                if (outcome == AskOutcome.Done) choose(key)
                val trouble = outcome?.takeIf { it != AskOutcome.Done }
                _state.value = MovesState(said = trouble?.let { StartSaid(DeviceNotice(key, name, it), word(key)) })
            }
        }
        return outcome == AskOutcome.Done
    }

    /** The title of the device [from] moves to this phone: its player opens
     *  and takes over, as for another device's start. */
    suspend fun moveHere(from: String, name: String, wish: StartWish) {
        if (out) return
        val of = generation
        movingHere = true
        _state.value = MovesState()
        try {
            val outcome = startOutcomeOf(here(wish.copy(local = true), false))
            if (of != generation || outcome == null || outcome == AskOutcome.Done) return
            // This phone's reason, else that the device the title is on
            // doesn't answer.
            val notice = if (outcome == AskOutcome.NoAnswer) DeviceNotice(from, name, outcome) else DeviceNotice(from, "", outcome, thisDevice = true)
            _state.value = MovesState(said = StartSaid(notice, word(from)))
        } finally {
            if (of == generation) movingHere = false
        }
    }
}
