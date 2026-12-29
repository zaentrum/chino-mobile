package cloud.nalet.chino.mobile.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.TextUnit
import cloud.nalet.chino.mobile.data.model.allAccountsWords
import cloud.nalet.chino.mobile.data.model.viewingDay
import cloud.nalet.chino.mobile.data.model.watchedWords
import cloud.nalet.chino.mobile.ui.theme.ChinoFg2
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted

/** "watched 3 times" and under it the day of every viewing, newest first as
 *  chino-api lists them (6.C27); [runThroughs]: a show's "watched through".
 *  Nothing with no viewing. */
@Composable
internal fun ViewedLines(
    count: Int,
    days: List<String>,
    size: TextUnit,
    runThroughs: Boolean = false,
    allAccounts: Double? = null,
) {
    val words = watchedWords(count, runThroughs)
    // A show's run-throughs are counted for a show alone, so is its decimal.
    val total = allAccountsWords(allAccounts, show = runThroughs)
    if (words == null && total == null) return
    Column(verticalArrangement = Arrangement.Top) {
        words?.let { Text(text = it, color = ChinoFg2, fontSize = size) }
        total?.let { Text(text = it, color = ChinoFg2, fontSize = size) }
        days.forEach { iso ->
            viewingDay(iso)?.let { Text(text = it, color = ChinoMuted, fontSize = size) }
        }
    }
}
