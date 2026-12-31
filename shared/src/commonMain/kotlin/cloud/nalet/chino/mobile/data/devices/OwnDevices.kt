package cloud.nalet.chino.mobile.data.devices

import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.play.PlayDevice
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

/** A connection that says nothing for this long is gone: the server comments
 *  every 20 s. */
const val DEVICE_SILENCE_MS = 45_000L

/** This long without a connection, the app says nothing of other devices. */
const val DEVICES_LOST_MS = 10_000L

/** How long an ask waits for its answer. */
const val DEVICE_ASK_MS = 3_000L

/** How long a `start` waits for its answer: the server waits 20 s. */
const val DEVICE_START_MS = 21_000L

/** How long this device's own answer may take to get there. */
private const val ANSWER_MS = 5_000L

/** The pauses before the next connection, after one that was cut or got no
 *  answer: 1, 2, 4, then 8 s. They begin at 1 s again only after a connection
 *  that stood for [STOOD_MS]. */
private const val FIRST_PAUSE_MS = 1_000L
private const val LONGEST_PAUSE_MS = 8_000L
private const val STOOD_MS = 60_000L

/** The pause after an answer that refuses: as long as its Retry-After says,
 *  within these, and [REFUSED_PAUSE_S] where it says none, or 0. The server
 *  back in reach does not cut it short. */
private const val REFUSED_PAUSE_S = 60L
private const val LONGEST_REFUSED_PAUSE_S = 300L

/** How long before the sign-in of a connection ends the next one is asked
 *  for, and the shortest time between two such looks. */
internal const val RENEW_BEFORE_MS = 45_000L
internal const val RENEW_AGAIN_MS = 10_000L

/** How near its end a connection's sign-in has to be for the connection's end
 *  to be that: the next is opened at once. */
private const val SIGN_IN_OVER_MS = 5_000L

/** The sign-in a connection is opened with: the account's token, and when it
 *  ends, by the wall clock. */
data class SignIn(val token: String, val endsAtMs: Long)

/** Whose connection is wanted, and whether this device is shown to the
 *  account's others. */
data class DevicesWanted(val account: String, val shown: Boolean)

/** A device as last told, and when that was, by this device's clock since it
 *  started. [word] grows with every word of any device, so what is newer can
 *  be told. */
data class KnownDevice(val told: ToldDevice, val heardAtMs: Long, val word: Long = 0L)

/** What [account] is told of its other devices. [ref]: this device's own.
 *  [clockOffsetMs]: how far the server's clock is ahead of this device's
 *  since it started. [unreachableAtMs]: since when there has been no
 *  connection for [DEVICES_LOST_MS], so that nothing is known; null while
 *  there is one, or it is not yet that long. */
data class DevicesSeen(
    val account: String? = null,
    val ref: String? = null,
    val devices: Map<String, KnownDevice> = emptyMap(),
    val clockOffsetMs: Long? = null,
    val unreachableAtMs: Long? = null,
)

/** What became of an ask. */
enum class AskOutcome {
    /** The device did it; what it plays now comes as an event. */
    Done,

    /** No answer in time, or none at all. Nothing is sent again. */
    NoAnswer,
    CannotPlay,
    NeedsClick,

    /** A `start`: the account plays on as many devices as it may. */
    TooManyStreams,

    /** Refused for a reason there is no word for. */
    Refused,
}

/** Why a connection ended. */
private sealed interface End {
    /** Another connection of this device took its place: none is opened until
     *  the app comes to the front. */
    data object Replaced : End

    /** A new sign-in, or the old one over: the next at once. */
    data object Next : End

    /** The server refused - that it has no devices too, which it may have
     *  again: the next after [pauseMs]. */
    data class Refused(val pauseMs: Long, val off: Boolean = false) : End

    /** Cut, or no answer: after a short pause. */
    data object Lost : End
}

/** An ask as it arrived: on a connection of [account]'s, with the server's
 *  clock [offsetMs] ahead of this device's. */
private class Queued(val ask: DeviceAsked, val account: String, val offsetMs: Long?)

/**
 * The app's one connection to the account's other devices (14.C11, 14.C19):
 * open while it is [want]ed, closed when it is not, another account's closed
 * before the next is opened. Nothing waits for it.
 *
 * [device] and [client]: who connects. [signInOf]: an account's sign-in, a
 * new one where the old is about to end. [sinceBoot]: this device's clock,
 * which goes on while it sleeps; [epochNow]: the wall clock, which a
 * sign-in's end is said by. [can]: what this device may be asked for, and
 * [take] does it ([AskedPlayers]): one ask after the other - a `start`, which
 * takes its time, beside them -, the answer sent with the sign-in of the
 * account whose connection brought it.
 */
class OwnDevices(
    private val server: DevicesServer,
    private val scope: CoroutineScope,
    private val device: suspend () -> PlayDevice,
    private val client: String,
    private val signInOf: suspend (accountId: String) -> SignIn?,
    private val sinceBoot: () -> Long,
    private val epochNow: () -> Long,
    private val jitter: (upToMs: Long) -> Long = { if (it > 0) Random.nextLong(it) else 0 },
    private val can: () -> List<String> = { DEVICE_CAN },
    private val take: suspend (DeviceAsked, account: String, holds: () -> Boolean) -> DeviceAnswer? = { _, _, _ -> null },
) {
    private val wanted = MutableStateFlow<DevicesWanted?>(null)
    private val _seen = MutableStateFlow(DevicesSeen())
    val seen: StateFlow<DevicesSeen> = _seen.asStateFlow()

    /** Whether the server gave this device's place to another connection of
     *  it. No other is opened until the app is in front again. */
    var replaced = false
        private set

    /** How often the server went out of reach, and came back into it, and how
     *  often the app came to the front. */
    private val lost = MutableStateFlow(0)
    private val back = MutableStateFlow(0)
    private val front = MutableStateFlow(0)

    private val asks = Channel<Queued>(Channel.UNLIMITED)

    private var words = 0L

    init {
        scope.launch { wanted.collectLatest { w -> if (w != null) keep(w) } }
        scope.launch {
            for (queued in asks) {
                // Begun before the next one is looked at.
                if (queued.ask.what == "start") scope.launch(start = CoroutineStart.UNDISPATCHED) { carryOut(queued) } else carryOut(queued)
            }
        }
    }

    /** The app came to the front: a connection that was replaced is opened
     *  anew, also one of a phone that casts and so never let go of it. */
    fun cameToFront() {
        front.update { it + 1 }
    }

    /** One ask, done and answered. One of a connection that is no longer the
     *  account's gets nothing, and neither does one that is late. */
    private suspend fun carryOut(queued: Queued) {
        if (wanted.value?.account != queued.account) return
        val holds = { queued.ask.holds(sinceBoot(), queued.offsetMs) }
        if (!holds()) return
        val ends = queued.ask.until?.let { until -> queued.offsetMs?.let { until - it } }
        val answer = try {
            take(queued.ask.copy(endsAtMs = ends), queued.account, holds)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DeviceAnswer.notNow
        } ?: return
        // On its way while the next one is done.
        scope.launch {
            withTimeoutOrNull(ANSWER_MS) {
                try {
                    server.answer(queued.account, queued.ask.id, answer)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Nobody waits for it any more, or it can't get there.
                }
            }
        }
    }

    /** [next]'s connection from now on; null: none. What another account was
     *  told is gone with this call, and so is everything once none is wanted. */
    fun want(next: DevicesWanted?) {
        val before = wanted.value
        if (before == next) return
        // First what is known: a connection still on its way out writes only
        // while the account it is for is the one known.
        if (before?.account != next?.account) _seen.value = DevicesSeen(account = next?.account)
        wanted.value = next
    }

    /** The server stopped answering the app, or answers it again. */
    fun serverReached(reached: Boolean) {
        if (reached) back.update { it + 1 } else lost.update { it + 1 }
    }

    /** Asks the device [ref] for [ask] once, waiting [DEVICE_ASK_MS] for its
     *  answer. */
    internal suspend fun ask(ref: String, ask: Ask): AskReply {
        val account = wanted.value?.account ?: return AskReply(Outcome.NoAnswer)
        val by = _seen.value.ref
        return withTimeoutOrNull(DEVICE_ASK_MS) {
            try {
                doneReply(server.ask(account, ref, askBody(by, ask)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiStatusException) {
                AskReply(
                    when {
                        e.status == 409 -> when (refusalReason(e.body)) {
                            "cannot_play" -> Outcome.CannotPlay
                            "needs_click" -> Outcome.NeedsClick
                            else -> Outcome.Refused
                        }
                        e.status == 429 -> Outcome.Refused
                        else -> Outcome.NoAnswer
                    },
                )
            } catch (e: Exception) {
                AskReply(Outcome.NoAnswer)
            }
        } ?: AskReply(Outcome.NoAnswer)
    }

    /** Asks the device [ref] to start [wish], waiting [DEVICE_START_MS] for
     *  it. */
    internal suspend fun start(ref: String, wish: StartWish): AskOutcome {
        val account = wanted.value?.account ?: return AskOutcome.NoAnswer
        val by = _seen.value.ref
        return withTimeoutOrNull(DEVICE_START_MS) {
            try {
                server.ask(account, ref, startBody(by, wish), waitMs = DEVICE_START_MS)
                AskOutcome.Done
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiStatusException) {
                if (e.status == 409) startOutcomeOf(refusalReason(e.body)) else AskOutcome.NoAnswer
            } catch (e: Exception) {
                AskOutcome.NoAnswer
            }
        } ?: AskOutcome.NoAnswer
    }

    /** [w]'s connection, opened again whenever it ends, until cancelled. */
    private suspend fun keep(w: DevicesWanted) = coroutineScope {
        var pauses = 0
        var forgetting: Job? = null
        fun forgetSoon() {
            if (forgetting == null) {
                forgetting = launch {
                    delay(DEVICES_LOST_MS)
                    forget(w.account, unreachable = true)
                }
            }
        }
        replaced = false
        while (true) {
            val backBefore = back.value
            forgetSoon()
            var greetedAt: Long? = null
            val end = connect(w) {
                greetedAt = sinceBoot()
                forgetting?.cancel()
                forgetting = null
            }
            if (greetedAt?.let { sinceBoot() - it >= STOOD_MS } == true) pauses = 0
            when (end) {
                End.Replaced -> {
                    val before = front.value
                    replaced = true
                    forgetting?.cancel()
                    forgetting = null
                    forget(w.account)
                    front.first { it != before }
                    replaced = false
                    pauses = 0
                }
                End.Next -> forgetSoon()
                is End.Refused -> {
                    if (end.off) {
                        forgetting?.cancel()
                        forgetting = null
                        forget(w.account)
                    } else {
                        forgetSoon()
                    }
                    // What the server said is waited out, never more than the
                    // longest it could say.
                    delay(minOf(end.pauseMs + jitter(end.pauseMs / 5), LONGEST_REFUSED_PAUSE_S * 1000))
                }
                End.Lost -> {
                    forgetSoon()
                    val pause = pauseAfter(pauses++)
                    // The server back in reach cuts the pause short.
                    withTimeoutOrNull(pause + jitter(pause / 5)) { back.first { it != backBefore } }
                }
            }
        }
    }

    private fun pauseAfter(pauses: Int): Long = minOf(FIRST_PAUSE_MS shl minOf(pauses, 3), LONGEST_PAUSE_MS)

    /** Nothing is known of [account]'s devices any more. [unreachable]: as
     *  there is no connection to say it. */
    private fun forget(account: String, unreachable: Boolean = false) {
        val at = if (unreachable) sinceBoot() else null
        _seen.update { if (it.account == account) DevicesSeen(account = account, unreachableAtMs = at) else it }
    }

    /** One connection, to its end. [greeted]: its hello arrived. */
    private suspend fun connect(w: DevicesWanted, greeted: () -> Unit): End {
        val signIn = try {
            signInOf(w.account)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return End.Lost
        val lostBefore = lost.value
        var end: End = End.Lost
        var greetedAt: Long? = null
        coroutineScope {
            val reading = async {
                try {
                    val body = DevicesConnect(device(), client, shown = w.shown, can = can())
                    val sentAt = sinceBoot()
                    server.connect(w.account, body) { stream ->
                        read(w.account, stream, sentAt, {
                            greetedAt = sinceBoot()
                            greeted()
                        }, { why -> if (why == "replaced") end = End.Replaced })
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ApiStatusException) {
                    end = refused(e)
                } catch (e: Exception) {
                    // No answer, or the connection broke.
                }
            }
            // Out of reach, the connection is not waited on.
            val outOfReach = launch {
                lost.first { it != lostBefore }
                reading.cancel()
            }
            // The next sign-in before this one ends.
            val renewing = launch {
                while (true) {
                    delay(maxOf(signIn.endsAtMs - RENEW_BEFORE_MS - epochNow(), RENEW_AGAIN_MS))
                    val next = try {
                        signInOf(w.account)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                    if (next != null && next.token != signIn.token) {
                        end = End.Next
                        reading.cancel()
                    }
                }
            }
            reading.join()
            outOfReach.cancel()
            renewing.cancel()
        }
        currentCoroutineContext().ensureActive()
        // The connection ended with its sign-in: the next at once. Only one
        // that lasted, so that no clock or sign-in makes the app ask without
        // end.
        val stood = greetedAt?.let { sinceBoot() - it >= RENEW_AGAIN_MS } == true
        if (end == End.Lost && stood && epochNow() >= signIn.endsAtMs - SIGN_IN_OVER_MS) end = End.Next
        return end
    }

    /** A 401 has had its new bearer and one more try by now, as every request
     *  of the app's. The server's own word that it has no devices is waited
     *  on for a minute: it may have them again. */
    private fun refused(e: ApiStatusException): End {
        if (e.status == 404 && saysDevicesOff(e.body)) return End.Refused(REFUSED_PAUSE_S * 1000, off = true)
        val seconds = e.retryAfter?.toLongOrNull()?.takeIf { it > 0 }?.coerceAtMost(LONGEST_REFUSED_PAUSE_S) ?: REFUSED_PAUSE_S
        return End.Refused(seconds * 1000)
    }

    /** Reads [stream] to its end, or to its silence. */
    private suspend fun read(
        account: String,
        stream: ByteReadChannel,
        sentAt: Long,
        greeted: () -> Unit,
        said: (comment: String) -> Unit,
    ) {
        val lines = EventLines()
        var hello = false
        while (true) {
            val line = withTimeoutOrNull(DEVICE_SILENCE_MS) { stream.readUTF8Line() } ?: return
            when (val got = lines.line(line)) {
                null -> Unit
                is EventLines.Said.Comment -> said(got.text)
                is EventLines.Said.Event -> when (val event = deviceEvent(got.name, got.data)) {
                    is DeviceEvent.Hello -> {
                        hello = true
                        greet(account, event.hello, sentAt)
                        greeted()
                    }
                    is DeviceEvent.Device -> if (hello) tell(account, event.device)
                    is DeviceEvent.Gone -> if (hello) gone(account, event.ref)
                    // One asked before the greeting, or of another account's
                    // connection, is not taken up.
                    is DeviceEvent.Ask -> if (hello && _seen.value.account == account) {
                        asks.trySend(Queued(event.ask, account, _seen.value.clockOffsetMs))
                    }
                    null -> Unit
                }
            }
        }
    }

    /** The whole list: nothing of an earlier one stays. */
    private fun greet(account: String, hello: DevicesHello, sentAt: Long) {
        val now = sinceBoot()
        val said = hello.devices.associate { it.ref to KnownDevice(it, now, ++words) }
        _seen.update { seen ->
            if (seen.account != account) return@update seen
            DevicesSeen(
                account = account,
                ref = hello.ref,
                devices = said,
                clockOffsetMs = hello.arrived?.let { it - sentAt },
            )
        }
    }

    private fun tell(account: String, device: ToldDevice) {
        val known = KnownDevice(device, sinceBoot(), ++words)
        _seen.update { if (it.account != account) it else it.copy(devices = it.devices + (device.ref to known)) }
    }

    private fun gone(account: String, ref: String) {
        _seen.update { if (it.account != account) it else it.copy(devices = it.devices - ref) }
    }
}
