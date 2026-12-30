package cloud.nalet.chino.mobile.data.devices

import kotlinx.coroutines.withTimeoutOrNull

/*
 * This phone's own cast as its full controls show and work it (14.9): the TV's
 * word, as a server tells another device's, and what such a word does not
 * carry. No server takes part.
 */

/** A track of what the TV loaded. [name]: what it is asked for by. [title]:
 *  what the TV calls it. [own]: a subtitle of the file's own. */
data class CastTrack(
    val name: String,
    val language: String?,
    val title: String?,
    val sdh: Boolean = false,
    val own: Boolean = false,
)

/** [device]: the TV and what it plays, its ref [CAST_ROW]. [ours]: the title
 *  is one the account signed in put there; another's cast is stopped, not
 *  "stop casting". [subtitles]: without the foreign-language parts. */
data class CastPlays(
    val device: KnownDevice,
    val ours: Boolean,
    val audio: List<CastTrack> = emptyList(),
    val subtitles: List<CastTrack> = emptyList(),
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
)

/** [ask] of this phone's own cast, done by what does another device's asks of
 *  it, to the TV directly and [DEVICE_ASK_MS] at most. A TV that says no is
 *  "not now", one that says nothing is no answer. [nowMs]: by the clock of
 *  [DeviceAsked.endsAtMs]. */
internal suspend fun askOwnCast(cast: AskedCast?, ask: Ask, nowMs: Long): AskReply {
    val asked = DeviceAsked(
        id = "",
        what = ask.does,
        positionSec = ask.positionSec?.toDouble(),
        part = ask.part,
        track = ask.track,
        trackSaid = ask.does == "subtitles",
        level = ask.level?.toDouble(),
        muted = ask.muted,
        endsAtMs = nowMs + DEVICE_ASK_MS,
    )
    val answer = cast?.let { withTimeoutOrNull(DEVICE_ASK_MS) { it.takeOwn(asked) } } ?: return AskReply(Outcome.NoAnswer)
    if (answer.done) return AskReply(Outcome.Done, answer.state, answer.positionSec?.toDouble())
    return AskReply(
        when (answer.reason) {
            "cannot_play" -> Outcome.CannotPlay
            "needs_click" -> Outcome.NeedsClick
            else -> Outcome.Refused
        },
    )
}
