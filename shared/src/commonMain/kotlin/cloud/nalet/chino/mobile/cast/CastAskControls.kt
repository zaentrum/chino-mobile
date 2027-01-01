package cloud.nalet.chino.mobile.cast

import cloud.nalet.chino.mobile.data.api.AudioPick
import cloud.nalet.chino.mobile.data.api.SubtitlePick
import cloud.nalet.chino.mobile.data.devices.StartOrder
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlinx.coroutines.suspendCancellableCoroutine

/** Two levels of the TV this close are one. */
private const val VOLUME_STEP = 0.005

/** The TV, as another device's asks work it: each command says whether the TV
 *  did it. */
internal interface AskedTv {
    /** Whether a session with it is connected. */
    fun connected(): Boolean

    /** What it plays; null with no media. */
    fun status(): RemoteMediaStatus?

    suspend fun play(): Boolean

    suspend fun pause(): Boolean

    suspend fun seek(ms: Long): Boolean

    suspend fun tracks(ids: List<Long>): Boolean

    /** Its level, from 0 to 1; null where it can't be read. */
    fun level(): Double?

    /** Whether it is mute; null where it can't be read. */
    fun muted(): Boolean?

    fun turn(level: Double)

    fun mute(quiet: Boolean)

    /** [heard] each time it says its level or mute changed; returns what ends
     *  that. */
    fun onVolume(heard: () -> Unit): () -> Unit
}

/** What the asks need of the phone that casts. */
internal interface AskedPhone {
    /** The TV doesn't answer for now. */
    fun cut(): Boolean

    /** This phone's owner id of the account signed in. */
    fun owner(): String?

    /** A title of this phone's is on the TV, or on its way there. */
    fun underWay(): Boolean

    /** Whether what [status] says is loaded is meant to play or wait. */
    fun meantToPlay(status: RemoteMediaStatus): Boolean?

    fun title(itemId: String): CastTitle?

    /** The TV's tracks, as far as those of [tag]'s title can be named. */
    fun tracks(tag: CastTag): CastTracksSeen

    /** Whether all that names them is read. */
    fun namesRead(tag: CastTag): Boolean = true

    fun coming(itemId: String): Boolean

    fun load(itemId: String)

    fun stop()

    /** [CastControls.start], with the cast as asks work it. */
    suspend fun start(order: StartOrder, tv: CastControls) = order.fail("cannot_play")

    /** [CastControls.placeMs] of what [status] says. */
    fun placeMs(status: RemoteMediaStatus): Long = status.positionMs

    /** [CastControls.handOver]. */
    fun handOver(atMs: Long) = stop()

    /** [CastControls.askSoon]. */
    fun askSoon() = Unit

    /** The viewer picked a track of the title [itemId] on the TV. */
    fun picked(itemId: String, audio: AudioPick? = null, subtitle: SubtitlePick? = null) = Unit
}

/** The cast as another device's asks work it ([CastAsked]): the TV [tv], and
 *  the phone [phone] that casts to it. [anyOwner]: as this phone's own
 *  controls do, which work whatever its TV plays. */
internal class CastAskControls(
    private val tv: () -> AskedTv,
    private val phone: AskedPhone,
    private val anyOwner: Boolean = false,
) : CastControls {
    // A TV that doesn't answer can't be asked to stop either.
    override fun casting(): Boolean = !phone.cut() && tv().connected() && (anyOwner || phone.underWay())

    override fun own(): CastControls = if (anyOwner) this else CastAskControls(tv, phone, anyOwner = true)

    override fun namesRead(): Boolean {
        val tag = tv().status()?.tag ?: return true
        return phone.namesRead(tag)
    }

    override fun now(): CastNow? {
        if (phone.cut() || !tv().connected()) return null
        val status = tv().status() ?: return null
        // What another account put there, or something that leaves no tag,
        // is not this one's to work, for another device.
        val tag = status.tag
        if (!anyOwner && (tag == null || tag.owner != phone.owner())) return null
        val ended = status.state == RemotePlayerState.Idle && status.idleReason == RemoteIdleReason.Finished
        val state = when (status.state) {
            RemotePlayerState.Playing -> "playing"
            RemotePlayerState.Paused -> "paused"
            RemotePlayerState.Loading -> "loading"
            RemotePlayerState.Buffering -> if (phone.meantToPlay(status) == false) "paused" else "loading"
            else -> if (ended) "paused" else return null
        }
        return CastNow(tag?.itemId.orEmpty(), tag?.extraId, state, ended, status.positionMs, status.durationMs.takeIf { it > 0 })
    }

    override fun title(itemId: String): CastTitle? = phone.title(itemId)

    override fun coming(itemId: String): Boolean = phone.coming(itemId)

    override suspend fun play() = tv().play()

    override suspend fun pause() = tv().pause()

    override suspend fun seek(ms: Long) = tv().seek(ms)

    override fun audio(track: String): List<Long>? {
        val tag = tv().status()?.tag ?: return null
        return castAudioIds(phone.tracks(tag), track)
    }

    override fun subtitles(track: String?): List<Long>? {
        val tag = tv().status()?.tag ?: return null
        return castSubtitleIds(phone.tracks(tag), track)
    }

    override suspend fun tracks(ids: List<Long>) = tv().tracks(ids)

    // Of a title only: an extra keeps nothing.
    override fun pickedAudio(track: String) {
        val tag = tv().status()?.tag?.takeIf { it.extraId == null } ?: return
        castAudioPick(phone.tracks(tag), track)?.let { phone.picked(tag.itemId, audio = it) }
    }

    override fun pickedSubtitle(track: String?) {
        val tag = tv().status()?.tag?.takeIf { it.extraId == null } ?: return
        castSubtitlePick(phone.tracks(tag), track)?.let { phone.picked(tag.itemId, subtitle = it) }
    }

    override suspend fun volume(level: Int?, muted: Boolean?): Boolean {
        val set = tv()
        if (!set.connected()) return false
        // A level above nothing brings a muted TV's sound back.
        val quiet = muted ?: false.takeIf { level != null && level > 0 && set.muted() == true }
        if (level != null) {
            val to = level / 100.0
            val from = set.level() ?: return false
            // The TV has the level asked for, or has gone toward it since.
            val there = {
                val at = set.level()
                at != null && (abs(at - to) < VOLUME_STEP || abs(at - to) < abs(from - to) - VOLUME_STEP)
            }
            if (!turned(set, there) { set.turn(to) }) return false
        }
        if (quiet != null && !turned(set, { set.muted() == quiet }) { set.mute(quiet) }) return false
        return true
    }

    /** Turns the TV and waits until it says it is [there]; true at once where
     *  it is already. Any other change it says is no answer: it goes on
     *  waiting, for as long as the ask holds. */
    private suspend fun turned(set: AskedTv, there: () -> Boolean, turn: () -> Unit): Boolean {
        if (there()) return true
        var remove: (() -> Unit)? = null
        return try {
            suspendCancellableCoroutine { cont ->
                try {
                    remove = set.onVolume { if (cont.isActive && there()) cont.resume(true) }
                    turn()
                } catch (e: Exception) {
                    if (cont.isActive) cont.resume(false)
                }
            }
        } finally {
            remove?.invoke()
        }
    }

    override fun stop() = phone.stop()

    override fun load(itemId: String) = phone.load(itemId)

    override suspend fun start(order: StartOrder) = phone.start(order, this)

    override fun placeMs(): Long? = now()?.let { tv().status()?.let(phone::placeMs) }

    override fun handOver(atMs: Long) = phone.handOver(atMs)

    override fun askSoon() = phone.askSoon()
}
