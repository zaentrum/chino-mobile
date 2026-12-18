package cloud.nalet.chino.mobile.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.nalet.chino.mobile.data.model.CatalogDate
import cloud.nalet.chino.mobile.data.model.parseCatalogDate
import cloud.nalet.chino.mobile.formatDeviceDate
import cloud.nalet.chino.mobile.ui.components.QuestionDialog
import cloud.nalet.chino.mobile.ui.components.QuestionText
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoFg2
import cloud.nalet.chino.mobile.ui.theme.ChinoWarning
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronUp
import com.composables.icons.lucide.Lucide

/*
 * Marking as watched asks for a day (change 16.C30, specification chino,
 * sections 16.7 to 16.9): "When did you watch it?", "Today" first and picked,
 * or "choose a day" with a control for the day, the month and the year that
 * stops at today - a later day can't be picked. "Today" sends the mark as it
 * has always gone, with no day; a chosen day goes with it. Only marking
 * asks: taking a mark off stays one action.
 */

/** A calendar day of the viewer: what the day control holds. */
internal data class MarkDay(val year: Int, val month: Int, val day: Int) {
    /** YYYY-MM-DD, the day chino-api's `watched_on` takes. */
    fun iso(): String = "${year.toString().padStart(4, '0')}-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"

    private fun inMonth(year: Int, month: Int) = MarkDay(year, month, day.coerceAtMost(daysIn(year, month)))

    /** One day on ([delta] 1) or back (-1), across months and years. */
    fun stepDay(delta: Int): MarkDay = when {
        delta > 0 && day == daysIn(year, month) -> if (month == 12) MarkDay(year + 1, 1, 1) else MarkDay(year, month + 1, 1)
        delta < 0 && day == 1 -> {
            val (y, m) = if (month == 1) (year - 1) to 12 else year to (month - 1)
            MarkDay(y, m, daysIn(y, m))
        }
        else -> MarkDay(year, month, day + delta)
    }

    /** One month on or back, the day kept where the month has it. */
    fun stepMonth(delta: Int): MarkDay {
        val index = year * 12 + (month - 1) + delta
        return inMonth(index.floorDiv(12), index.mod(12) + 1)
    }

    /** One year on or back, 29 February becoming the 28th. */
    fun stepYear(delta: Int): MarkDay = inMonth(year + delta, month)

    /** This day at the latest [limit] (today). */
    fun atMost(limit: MarkDay): MarkDay = if (this > limit) limit else this

    operator fun compareTo(other: MarkDay): Int =
        compareValuesBy(this, other, { it.year }, { it.month }, { it.day })

    companion object {
        /** [iso] (YYYY-MM-DD) as a day; null for anything else. */
        fun parse(iso: String): MarkDay? =
            parseCatalogDate(iso)?.takeIf { it.month != null && it.day != null }?.let { MarkDay(it.year, it.month!!, it.day!!) }
    }
}

private fun daysIn(year: Int, month: Int): Int = when (month) {
    2 -> if ((year % 4 == 0 && year % 100 != 0) || year % 400 == 0) 29 else 28
    4, 6, 9, 11 -> 30
    else -> 31
}

/** The oldest year the control goes back to. */
private const val FIRST_YEAR = 1900

/**
 * The question before a mark as watched ([title] "When did you watch it?"):
 * "Today" - picked first - or "choose a day", then "mark as watched" with
 * the choice - null for today, else the chosen day (YYYY-MM-DD) - or
 * "cancel". [today] is the viewer's day (YYYY-MM-DD). [refused]: chino-api
 * answered that the day is later than today, and the question says so and
 * stays. [busy]: the mark is on its way.
 */
@Composable
internal fun MarkWatchedQuestion(
    today: String,
    refused: Boolean,
    busy: Boolean,
    onMark: (watchedOn: String?) -> Unit,
    onDismiss: () -> Unit,
    /** The button's words: "mark as watched", or "change day" where the
     *  question moves a viewing of the watch history (16.C31). */
    action: String = "mark as watched",
) {
    val limit = remember(today) { MarkDay.parse(today) ?: MarkDay(1970, 1, 1) }
    var chosen by remember { mutableStateOf(false) }
    var day by remember(limit) { mutableStateOf(limit) }
    QuestionDialog(
        title = "When did you watch it?",
        action = action,
        onAction = { onMark(if (chosen) day.atMost(limit).iso() else null) },
        onDismiss = onDismiss,
        busy = busy,
        danger = false,
    ) {
        Column(modifier = Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            MarkChoice(label = "Today", on = !chosen) { chosen = false }
            MarkChoice(label = "choose a day", on = chosen) { chosen = true }
        }
        if (chosen) DayControl(day = day, limit = limit, onChange = { day = it.atMost(limit) })
        if (refused) QuestionText("A day can't be later than today.", color = ChinoWarning)
    }
}

/** One of the two choices: a square before it, filled for the picked one. */
@Composable
private fun MarkChoice(label: String, on: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = on, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(modifier = Modifier.size(6.dp).background(if (on) ChinoCloudBlue else Color.Transparent))
        Text(
            text = label,
            color = if (on) ChinoCloudBlue else ChinoFg,
            fontSize = 14.sp,
            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

/** The day, the month and the year, each with a step up and a step down; the
 *  steps that would pass [limit] are dimmed and do nothing. The day chosen is
 *  written under them in the device's own way. */
@Composable
private fun DayControl(day: MarkDay, limit: MarkDay, onChange: (MarkDay) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Stepper("day", day.day.toString(), later = { day.stepDay(1) }, earlier = { day.stepDay(-1) }, limit = limit, onChange = onChange, modifier = Modifier.weight(1f))
            Stepper("month", MONTH_NAMES[day.month - 1], later = { day.stepMonth(1) }, earlier = { day.stepMonth(-1) }, limit = limit, onChange = onChange, modifier = Modifier.weight(1.4f))
            Stepper("year", day.year.toString(), later = { day.stepYear(1) }, earlier = { day.stepYear(-1) }, limit = limit, onChange = onChange, modifier = Modifier.weight(1.2f))
        }
        Text(
            text = formatDeviceDate(CatalogDate(day.year, day.month, day.day)),
            color = ChinoFg2,
            fontSize = 13.sp,
            modifier = Modifier.semantics { contentDescription = "Chosen day: ${day.iso()}" },
        )
    }
}

@Composable
private fun Stepper(
    what: String,
    value: String,
    later: () -> MarkDay,
    earlier: () -> MarkDay,
    limit: MarkDay,
    onChange: (MarkDay) -> Unit,
    modifier: Modifier = Modifier,
) {
    val next = later()
    val canLater = next <= limit
    val canEarlier = earlier().year >= FIRST_YEAR
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        StepButton(up = true, description = "Later $what", enabled = canLater) { onChange(next) }
        Text(
            text = value,
            color = ChinoFg,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(vertical = 2.dp).semantics { contentDescription = "$what: $value" },
        )
        StepButton(up = false, description = "Earlier $what", enabled = canEarlier) { onChange(earlier()) }
    }
}

@Composable
private fun StepButton(up: Boolean, description: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .widthIn(min = 48.dp)
            .heightIn(min = 48.dp)
            .alpha(if (enabled) 1f else 0.35f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = if (up) Lucide.ChevronUp else Lucide.ChevronDown, contentDescription = null, tint = ChinoFg, modifier = Modifier.size(20.dp))
    }
}

private val MONTH_NAMES = listOf(
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December",
)
