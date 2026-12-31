package cloud.nalet.chino.mobile.data.devices

import cloud.nalet.chino.mobile.cast.TvTrack
import cloud.nalet.chino.mobile.cast.castPlays
import kotlinx.coroutines.awaitCancellation

/** What the controls of this phone's cast are told while the bar shows [here]:
 *  the TV's [word], with its [tracks] and those [active]. [title]: as the TV's
 *  media has it. */
internal fun shownBy(
    here: CastHere,
    word: Long = 1,
    tracks: List<TvTrack> = emptyList(),
    active: List<Long> = emptyList(),
    title: String? = here.title,
    tagged: Boolean = true,
): CastPlays = castPlays(
    here = here,
    extraId = null,
    title = title,
    series = here.show,
    tracks = tracks,
    active = active,
    rate = 1.0,
    volume = 0.5,
    muted = false,
    part = null,
    hasPrevious = false,
    hasNext = false,
    word = word,
    tagged = tagged,
)

/** The TV of a cast, as this phone's own controls reach it: it answers with
 *  [says], or says nothing while that is null. */
internal class StandInTv(var says: DeviceAnswer? = DeviceAnswer.done()) : AskedCast {
    val asked = mutableListOf<DeviceAsked>()
    val does: List<String> get() = asked.map { it.what }

    override suspend fun take(ask: DeviceAsked, from: AskedBy, holds: () -> Boolean): DeviceAnswer? = null

    override suspend fun takeOwn(ask: DeviceAsked): DeviceAnswer? {
        asked += ask
        return says ?: awaitCancellation()
    }
}
