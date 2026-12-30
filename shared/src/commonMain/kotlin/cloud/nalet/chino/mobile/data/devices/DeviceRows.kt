package cloud.nalet.chino.mobile.data.devices

/*
 * What the bar and the list of the devices show (14.7), worked out of what the
 * server told and of what this phone casts.
 */

enum class PlayState { Playing, Paused, Loading }

/** What this phone casts, as the platform's cast says it. [session]: the
 *  play session of the cast, by which the server's word of it is known.
 *  [heardAtMs] and [startedAtMs]: by this device's clock since it started.
 *  [show]: an episode's show. [connected]: false while the TV doesn't
 *  answer. */
data class CastHere(
    val name: String,
    val session: String?,
    val itemId: String?,
    val title: String?,
    val state: PlayState,
    val positionMs: Long,
    val durationMs: Long?,
    val heardAtMs: Long,
    val startedAtMs: Long,
    val show: String? = null,
    val connected: Boolean = true,
)

/** The cast as it is shown once its TV stops answering at [nowMs]: not
 *  connected, its line where it stands then. */
fun CastHere.cutOff(nowMs: Long): CastHere {
    if (!connected) return this
    val on = if (state == PlayState.Playing) (nowMs - heardAtMs).coerceAtLeast(0) else 0L
    val at = positionMs + on
    return copy(connected = false, positionMs = durationMs?.let { minOf(at, it) } ?: at, heardAtMs = nowMs)
}

/** What a row's device plays. [title]: with the episode's code; null where
 *  none is named. [itemId]: the title's, whose poster the bar shows.
 *  [positionMs]: where it was at [heardAtMs]. [rate]: how fast it goes on
 *  from there, 0 while its device is not connected. [startedAtMs]: by the
 *  server's clock. [show]: the title without its code, an episode's show. */
data class RowPlaying(
    val itemId: String?,
    val title: String?,
    val state: PlayState,
    val positionMs: Long?,
    val durationMs: Long?,
    val rate: Double,
    val heardAtMs: Long,
    val startedAtMs: Long,
    val show: String? = null,
) {
    /** How far into the title the device is at [nowMs], from 0 to 1; null
     *  where its place or its length is not said. */
    fun progress(nowMs: Long): Float? {
        val at = positionMs ?: return null
        val length = durationMs?.takeIf { it > 0 } ?: return null
        val on = if (state == PlayState.Playing) ((nowMs - heardAtMs).coerceAtLeast(0) * rate).toLong() else 0L
        return ((at + on).toDouble() / length).toFloat().coerceIn(0f, 1f)
    }
}

/** The key of the row of this phone's own cast. */
const val CAST_ROW = "cast"

/** A device that is not this phone. [key]: its ref, or [CAST_ROW]. */
data class DeviceRow(
    val key: String,
    val name: String,
    val kind: String,
    val connected: Boolean,
    val playing: RowPlaying?,
    val canPlay: Boolean,
    val canPause: Boolean,
) {
    /** What a press of the bar's button asks for. */
    val press: String get() = if (playing?.state == PlayState.Paused) "play" else "pause"

    /** Whether that press can be made. */
    val pressable: Boolean
        get() = connected && playing != null && (if (playing.state == PlayState.Paused) canPlay else canPause)
}

/** The other devices, by name: those the server told of, and what this phone
 *  casts in place of the server's word of that cast. */
fun deviceRows(seen: DevicesSeen, cast: CastHere?): List<DeviceRow> {
    val offset = seen.clockOffsetMs ?: 0L
    // The server's word of this phone's cast: its title and its start are
    // said as every other row's.
    var ofCast: DevicePlaying? = null
    val rows = seen.devices.values.mapNotNull { known ->
        val told = known.told
        val playing = told.playing
        if (cast?.session != null && playing?.session == cast.session) {
            ofCast = playing
            return@mapNotNull null
        }
        DeviceRow(
            key = told.ref,
            name = told.name,
            kind = told.kind,
            connected = told.connected,
            playing = playing?.let { p ->
                val state = when (p.state) {
                    "playing" -> PlayState.Playing
                    "paused" -> PlayState.Paused
                    else -> PlayState.Loading
                }
                val rate = p.rate ?: 1.0
                RowPlaying(
                    itemId = p.itemId,
                    title = titled(p),
                    state = state,
                    // As old as it was when written, and as far on since.
                    positionMs = p.positionSec?.let { sec ->
                        sec * 1000L + if (state == PlayState.Playing) ((p.ageMs ?: 0L) * rate).toLong() else 0L
                    },
                    durationMs = p.durationSec?.let { it * 1000L },
                    // A device that isn't connected: its line stands.
                    rate = if (told.connected) rate else 0.0,
                    heardAtMs = known.heardAtMs,
                    startedAtMs = p.startedAt?.let(::epochMillis) ?: 0L,
                    show = p.title,
                )
            },
            canPlay = "play" in told.can,
            canPause = "pause" in told.can,
        )
    }
    val here = cast?.let {
        DeviceRow(
            key = CAST_ROW,
            name = it.name,
            kind = "tv",
            connected = it.connected,
            playing = RowPlaying(
                itemId = it.itemId ?: ofCast?.itemId,
                title = ofCast?.let(::titled) ?: it.title,
                state = it.state,
                positionMs = it.positionMs,
                durationMs = it.durationMs,
                rate = if (it.connected) 1.0 else 0.0,
                heardAtMs = it.heardAtMs,
                startedAtMs = ofCast?.startedAt?.let(::epochMillis) ?: (it.startedAtMs + offset),
                show = ofCast?.title ?: it.show ?: it.title,
            ),
            canPlay = true,
            canPause = true,
        )
    }
    return (rows + listOfNotNull(here)).sortedWith(compareBy<DeviceRow>({ it.name.lowercase() }, { it.name }, { it.key }))
}

/** A title with its episode's code; null where none is named. */
private fun titled(p: DevicePlaying): String? = p.title?.let { title -> p.code?.let { "$title — $it" } ?: title }

/** A cast's own title ("Pioneer One · S01E03") said as the server's are
 *  ("Pioneer One — S01E03"): [series] the show's name, where it is an
 *  episode's. */
fun castTitle(title: String?, series: String?): String? = castCode(title, series)?.let { "$series — $it" } ?: title

/** The episode's code in a cast's own title; null where it is none's. */
internal fun castCode(title: String?, series: String?): String? {
    if (title == null || series.isNullOrEmpty()) return null
    val code = title.removePrefix("$series · ")
    return code.takeIf { it != title && EPISODE_CODE.matches(it) }
}

private val EPISODE_CODE = Regex("""S\d+E\d+([–-]\d+)?""")

/** The device the bar shows: the [chosen] one while it plays, else the one
 *  that began last. Null while none plays. */
fun barRow(rows: List<DeviceRow>, chosen: String?): DeviceRow? {
    val playing = rows.filter { it.playing != null }
    return playing.firstOrNull { it.key == chosen } ?: playing.maxByOrNull { it.playing!!.startedAtMs }
}

/** A time as chino-api writes one, `2026-11-15T18:42:00Z`, in milliseconds of
 *  1970; null for one not written so. */
internal fun epochMillis(utc: String): Long? {
    val m = Regex("""(\d{4})-(\d\d)-(\d\d)T(\d\d):(\d\d):(\d\d)(\.\d+)?Z""").matchEntire(utc) ?: return null
    val (year, month, day, hour, minute, second) = m.destructured
    // Days since 1970-01-01, the year counted from March.
    val y = year.toLong() - if (month.toInt() <= 2) 1 else 0
    val era = y / 400
    val yoe = y - era * 400
    val mp = (month.toInt() + 9) % 12
    val doy = (153 * mp + 2) / 5 + day.toInt() - 1
    val days = era * 146097 + yoe * 365 + yoe / 4 - yoe / 100 + doy - 719468
    return ((days * 24 + hour.toInt()) * 60 + minute.toInt()) * 60_000 + second.toInt() * 1000L
}
