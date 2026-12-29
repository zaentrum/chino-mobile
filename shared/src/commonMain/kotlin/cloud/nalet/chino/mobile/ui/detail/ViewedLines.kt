package cloud.nalet.chino.mobile.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import cloud.nalet.chino.mobile.data.model.allAccountsWords
import cloud.nalet.chino.mobile.data.model.viewingDay
import cloud.nalet.chino.mobile.data.model.watchedWords
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoFg2
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import cloud.nalet.chino.mobile.ui.theme.ChinoSurface

/** "watched 3 times" and under it the days of the viewings, newest first as
 *  chino-api lists them (6.C27); [runThroughs]: a show's "watched through".
 *  The newest 3 stand side by side, then "and 12 more" for the rest (6.C30):
 *  with [opens], a title's page, it opens all of them in a box of limited
 *  height; an episode row's is text alone. Nothing with no viewing. */
@Composable
internal fun ViewedLines(
    count: Int,
    days: List<String>,
    size: TextUnit,
    runThroughs: Boolean = false,
    allAccounts: Double? = null,
    opens: Boolean = false,
) {
    val words = watchedWords(count, runThroughs)
    // A show's run-throughs are counted for a show alone, so is its decimal.
    val total = allAccountsWords(allAccounts, show = runThroughs)
    if (words == null && total == null) return
    Column(verticalArrangement = Arrangement.Top) {
        words?.let { Text(text = it, color = ChinoFg2, fontSize = size) }
        total?.let { Text(text = it, color = ChinoFg2, fontSize = size) }
        ViewingDays(days.mapNotNull(::viewingDay), size, opens)
    }
}

/** How many of the days stand on the page before "and N more". */
private const val DAYS_SHOWN = 3

/** The box of all the days: eight of them and a part of the next at the
 *  page's size, so that it reads as going on. */
private val DAYS_BOX_HEIGHT = 160.dp

internal const val DAYS_BOX_TAG = "viewing-days"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ViewingDays(days: List<String>, size: TextUnit, opens: Boolean) {
    if (days.isEmpty()) return
    val rest = days.size - DAYS_SHOWN
    var open by rememberSaveable { mutableStateOf(false) }
    if (opens && open && rest > 0) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = DAYS_BOX_HEIGHT)
                .background(ChinoSurface)
                .border(1.dp, ChinoBorder, RectangleShape)
                .testTag(DAYS_BOX_TAG)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            days.forEach { Text(text = it, color = ChinoMuted, fontSize = size) }
        }
        DaysToggle("show less", size) { open = false }
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val inLine = Modifier.align(Alignment.CenterVertically)
        days.take(DAYS_SHOWN).forEach { Text(text = it, color = ChinoMuted, fontSize = size, modifier = inLine) }
        if (rest > 0) {
            val more = "and $rest more"
            if (opens) {
                DaysToggle(more, size, inLine) { open = true }
            } else {
                Text(text = more, color = ChinoMuted, fontSize = size, modifier = inLine)
            }
        }
    }
}

@Composable
private fun DaysToggle(words: String, size: TextUnit, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Text(
        text = words,
        color = ChinoCloudBlue,
        fontSize = size,
        modifier = modifier.clickable(role = Role.Button, onClick = onClick).padding(vertical = 4.dp),
    )
}
