package cloud.nalet.chino.mobile.data.addons

import cloud.nalet.chino.mobile.data.notices.parseInstant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.floor

/*
 * A progress in what an addon adds (docs/chino, addons in the apps, 19.C21;
 * sections 19.6, 19.8, 19.12 and 19.13): how far something on its way is, on
 * a list's row and on a page for one thing - as chino-web reads it.
 *
 * portal-api passes a progress on as numbers - its state always, the share,
 * the bytes done and in all, or the episodes, the speed and the seconds left,
 * each only where the addon gave one in its range - and the addon's text. The
 * app reads it again as if it hadn't: a value of the wrong kind, below 0 or
 * past its limit is left out, never guessed. The app writes the value line
 * itself, its numbers in the person's language ([NumberForm]): the share,
 * then the size or the episodes, the speed and the time left, then the
 * addon's text, joined by " · ". The failed count and the
 * last report are facts of their own beside it, each a label and then a
 * value, never joined into the line.
 */

/** A progress's state: on its way, waiting, or failed. Drawn blue, grey, red. */
enum class ProgressState(val wire: String) { Active("active"), Waiting("waiting"), Failed("failed") }

/** The limits of a progress (19.3.5). */
object ProgressLimits {
    const val TEXT = 40
    const val SHARE = 100.0

    /** 30 days, in seconds. */
    const val LEFT = 30.0 * 24 * 60 * 60
    const val EPISODES = 9_999.0

    /** The failed count of a progress and a row's "more". */
    const val COUNTS = 9_999.0
}

data class Episodes(val done: Int, val of: Int)

data class Progress(
    val state: ProgressState,
    /** From 0 to 100; null where it isn't known. */
    val share: Double?,
    /** Bytes done and bytes in all; null where not given. */
    val done: Double?,
    val total: Double?,
    /** The episodes of a show that are there, and of how many. */
    val episodes: Episodes?,
    /** Bytes a second. */
    val speed: Double?,
    /** Seconds still to go. */
    val left: Double?,
    /** The addon's own words after the numbers; "" for none. */
    val text: String,
    /** How many parts failed: a whole number, 0 kept; null where not given. */
    val failed: Int?,
    /** When the client last reported, RFC 3339; "" where not given. */
    val lastReport: String,
)

private val REPORT_TIME = Regex("^\\d{4}-\\d{2}-\\d{2}[Tt]\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?(?:[Zz]|[+-]\\d{2}:\\d{2})$")

/** A time as RFC 3339 gives it - date, time and a zone (Z or an offset, in
 *  either case), on a day that exists - else "". Not trimmed: a trailing
 *  space makes it none, as the web reads it. */
private fun reportTimeOf(v: JsonElement?): String {
    val s = (v as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return ""
    return if (REPORT_TIME.matches(s) && parseInstant(s) != null) s else ""
}

private const val MAX_SAFE = 9_007_199_254_740_991.0

/** A number in its range, else null: no number, below 0, or past [most]. */
private fun amount(v: JsonElement?, most: Double = MAX_SAFE): Double? {
    val p = v as? JsonPrimitive ?: return null
    if (p.isString || p.booleanOrNull != null) return null
    val d = p.doubleOrNull ?: return null
    return if (d.isFinite() && d >= 0.0 && d <= most) d else null
}

private fun whole(d: Double?): Int? = d?.takeIf { floor(it) == it }?.toInt()

/** A count of episodes: a whole number in its range, else null. */
private fun count(v: JsonElement?): Int? = whole(amount(v, ProgressLimits.EPISODES))

/** A count of anything: a whole number from 0 to 9,999, else null. 0 stays 0. */
fun wholeCount(v: JsonElement?): Int? = whole(amount(v, ProgressLimits.COUNTS))

/**
 * A progress as portal-api gives it on a list's row or a page for one thing,
 * read defensively; null where there is none to draw: no object, or one
 * without a value and without a text. A state it doesn't know is active.
 * Done more than total leaves out the size; the episodes take its place
 * where both of theirs are given.
 */
fun progressOf(v: JsonElement?): Progress? {
    val o = v as? JsonObject ?: return null
    val stateName = (o["state"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    val state = ProgressState.entries.firstOrNull { it.wire == stateName } ?: ProgressState.Active
    val share = amount(o["share"], ProgressLimits.SHARE)
    var done = amount(o["done"])
    var total = amount(o["total"])
    if (done != null && total != null && done > total) {
        done = null
        total = null
    }
    val ep = o["episodes"] as? JsonObject
    val epDone = ep?.let { count(it["done"]) }
    // Episodes of none are none (19.C21).
    val epOf = ep?.let { count(it["of"])?.takeIf { n -> n >= 1 } }
    val episodes = if (epDone != null && epOf != null) Episodes(epDone, epOf) else null
    if (episodes != null) {
        done = null
        total = null
    }
    val speed = amount(o["speed"])
    val left = amount(o["left"], ProgressLimits.LEFT)
    val text = plainText(o["text"], ProgressLimits.TEXT)
    if (share == null && done == null && total == null && episodes == null && speed == null && left == null && text.isEmpty()) return null
    return Progress(state, share, done, total, episodes, speed, left, text, wholeCount(o["failed"]), reportTimeOf(o["lastReport"]))
}

// ─── the facts of a progress, each of its own ────────────────────────────────

const val FAILED_LABEL = "failed"
const val LAST_REPORT_LABEL = "last report"

/** The label of the count of how many more asked, on a list's row. */
const val MORE_LABEL = "more"

/** A fact of a progress or a row: its label, then its value. */
data class ProgressFact(val label: String, val value: String)

/** How long ago a time was, as the app writes it ([agoText]); "" for none. */
typealias Ago = (String) -> String

/** A fact as a screen reader hears it, a name and a value: "failed: 1". */
fun factSaid(f: ProgressFact): String = "${f.label}: ${f.value}"

/** A list row's "more" as a fact (0 as 0); null where the row has none. */
fun moreFact(more: Int?, numbers: NumberForm): ProgressFact? = more?.let { ProgressFact(MORE_LABEL, numbers.whole(it.toLong())) }

/**
 * The facts a progress holds beside its value line, each its own, label then
 * value: how many failed (0 as 0) and the time since the last report. One
 * that isn't given is left out; so is a last report when no [ago] is.
 */
fun progressFacts(p: Progress, numbers: NumberForm, ago: Ago? = null): List<ProgressFact> {
    val facts = mutableListOf<ProgressFact>()
    p.failed?.let { facts += ProgressFact(FAILED_LABEL, numbers.whole(it.toLong())) }
    if (p.lastReport.isNotEmpty() && ago != null) {
        val value = ago(p.lastReport)
        if (value.isNotEmpty()) facts += ProgressFact(LAST_REPORT_LABEL, value)
    }
    return facts
}

// ─── the value line ──────────────────────────────────────────────────────────

/** What the value line's parts are joined by. */
const val VALUE_JOIN = " · "

/** Half up, as a person rounds. */
private fun rounded(x: Double): Long = floor(x + 0.5).toLong()

/** [x] with [places] digits after the point (0 or 1), all of them kept. */
private fun fixed(x: Double, places: Int, numbers: NumberForm): String =
    if (places == 0) numbers.whole(rounded(x)) else numbers.tenths(rounded(x * 10))

/** One digit after the point below 10, none from 10 on, a ".0" left out. */
private fun digits(n: Double, numbers: NumberForm): String {
    if (n >= 10) return numbers.whole(rounded(n))
    val tenths = rounded(n * 10)
    return if (tenths % 10 == 0L) numbers.whole(tenths / 10) else numbers.tenths(tenths)
}

/**
 * The share as it is written: a whole percent, in the person's language -
 * "62%", in German "62 %". It never says 100% before the work is done, as
 * the design system's bar has it: the last percent stays open until it is.
 */
fun shareText(share: Double, numbers: NumberForm): String {
    val shown = if (share >= 100) 100L else minOf(99L, rounded(share))
    return numbers.percent(shown.toInt())
}

/** What stands before the byte's symbol, a unit a thousand apart. */
private val PREFIXES = listOf("", "k", "M", "G", "T")

/** The unit a number of bytes is written in (an index into [PREFIXES]): the
 *  next one up once it would round to a thousand. */
private fun unitOf(bytes: Double): Int {
    var i = 0
    while (i < PREFIXES.size - 1 && rounded(bytes / stepOf(i)) >= 1_000) i++
    return i
}

private fun stepOf(unit: Int): Double {
    var s = 1.0
    repeat(unit) { s *= 1_000 }
    return s
}

private const val UNIT_GAP = ' '

/** A written number with its unit, the two kept together. */
private fun withUnit(number: String, unit: Int, numbers: NumberForm): String =
    "$number$UNIT_GAP${PREFIXES[unit]}${numbers.byteSymbol}"

/** A number of bytes: "2.2 GB", "512 kB". */
fun bytesText(bytes: Double, numbers: NumberForm): String {
    val u = unitOf(bytes)
    return withUnit(digits(bytes / stepOf(u), numbers), u, numbers)
}

/** The bytes done of the bytes in all, in the unit of the whole: "1.4 of 2.2 GB". */
fun sizeText(done: Double, total: Double, numbers: NumberForm): String {
    val u = unitOf(total)
    val step = stepOf(u)
    val n = total / step
    // Below 10, both with one digit after the point where either has one:
    // "1.0 of 1.6 GB", "1.4 of 2.0 GB", "3 of 15 GB". Bytes have none.
    fun fraction(v: Double) = rounded(v * 10) % 10 != 0L
    val places = if (n < 10 && u > 0 && (fraction(n) || fraction(done / step))) 1 else 0
    return "${fixed(done / step, places, numbers)} of ${withUnit(fixed(n, places, numbers), u, numbers)}"
}

/** Bytes a second: "12 MB/s". */
fun speedText(bytesPerSecond: Double, numbers: NumberForm): String = "${bytesText(bytesPerSecond, numbers)}/s"

/** The episodes there, of how many: "3 of 8 episodes". */
fun episodesText(done: Int, of: Int, numbers: NumberForm): String =
    "${numbers.whole(done.toLong())} of ${numbers.whole(of.toLong())} ${if (of == 1) "episode" else "episodes"}"

/**
 * The time still to go, rounded as people say it: "less than a minute left",
 * "about 4 minutes left", "about 1 hour left", "about 3 days left".
 */
fun leftText(seconds: Double, numbers: NumberForm): String {
    if (seconds < 60) return "less than a minute left"
    fun about(n: Long, one: String, many: String) = "about ${numbers.whole(n)} ${if (n == 1L) one else many} left"
    val minutes = rounded(seconds / 60)
    if (minutes < 60) return about(minutes, "minute", "minutes")
    val hours = rounded(seconds / 3600)
    if (hours < 24) return about(hours, "hour", "hours")
    return about(rounded(seconds / 86_400), "day", "days")
}

/** Whether a speed and a time left mean something: only while it moves - on
 *  its way, at a speed that isn't 0. */
private fun moves(p: Progress): Boolean = p.state == ProgressState.Active && p.speed != 0.0

/** The amount: the size, the bytes done alone, or the episodes; "" for none. */
private fun amountText(p: Progress, numbers: NumberForm): String = when {
    p.episodes != null -> episodesText(p.episodes.done, p.episodes.of, numbers)
    p.done != null && p.total != null -> sizeText(p.done, p.total, numbers)
    p.done != null -> bytesText(p.done, numbers)
    else -> ""
}

/**
 * The parts of the value line, in their order: the share, the size or the
 * episodes, the speed, the time left, the addon's text. Each that isn't
 * given is left out; a speed of 0, and a speed and a time left while
 * nothing moves - waiting, failed - are left out too.
 */
fun valueParts(p: Progress, numbers: NumberForm): List<String> {
    val parts = mutableListOf<String>()
    p.share?.let { parts += shareText(it, numbers) }
    amountText(p, numbers).takeIf { it.isNotEmpty() }?.let { parts += it }
    if (moves(p)) p.speed?.let { parts += speedText(it, numbers) }
    if (moves(p)) p.left?.let { parts += leftText(it, numbers) }
    if (p.text.isNotEmpty()) parts += p.text
    return parts
}

/** The value line: "62% · 1.4 of 2.2 GB · 12 MB/s · about 4 minutes left". */
fun valueLine(p: Progress, numbers: NumberForm): String = valueParts(p, numbers).joinToString(VALUE_JOIN)

/** How the bar is drawn: a bar at the share in its state's colour, or none
 *  where the share isn't known - then the small loader while it is on its
 *  way, and the value line alone while it waits or failed. */
data class ProgressLook(val bar: Boolean, val state: ProgressState, val share: Double, val loader: Boolean)

fun progressLook(p: Progress): ProgressLook =
    if (p.share != null) {
        ProgressLook(bar = true, state = p.state, share = p.share, loader = false)
    } else {
        ProgressLook(bar = false, state = p.state, share = 0.0, loader = p.state == ProgressState.Active)
    }

/** Whether a progress draws anything: a bar, the loader or a value line. One
 *  that doesn't shows none of its facts either, and says none. */
fun drawsSomething(p: Progress, numbers: NumberForm): Boolean {
    val look = progressLook(p)
    return look.bar || look.loader || valueLine(p, numbers).isNotEmpty()
}

/**
 * What a screen reader hears of a progress: the share, the amount and the
 * addon's words, "62%, 1.4 of 2.2 GB" - not the speed and the time left,
 * which change at every read - then each fact as a name and a value, once:
 * "failed: 1, last report: 21m". A progress that draws nothing shows no fact,
 * so it says none.
 */
fun spokenValue(p: Progress, numbers: NumberForm, ago: Ago? = null): String {
    val parts = mutableListOf<String>()
    p.share?.let { parts += shareText(it, numbers) }
    amountText(p, numbers).takeIf { it.isNotEmpty() }?.let { parts += it }
    if (p.text.isNotEmpty()) parts += p.text
    if (drawsSomething(p, numbers)) progressFacts(p, numbers, ago).forEach { parts += factSaid(it) }
    return parts.joinToString(", ")
}
