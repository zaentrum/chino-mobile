package cloud.nalet.chino.mobile.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainWidth
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted

/**
 * A card's line under its title: the year, a bullet, the rating, each whole
 * on one line. Where the card is too narrow for the three side by side, as
 * a small card is at a large font size, the rating goes under the year and
 * the bullet is left out.
 */
@Composable
internal fun YearAndRating(
    year: Int?,
    rating: Double?,
    style: TextStyle,
    gap: Dp,
    modifier: Modifier = Modifier,
) {
    if (year == null && rating == null) return
    Layout(
        modifier = modifier,
        content = {
            year?.let { Word(it.toString(), style, muted = true) }
            if (year != null && rating != null) Word("•", style, muted = true)
            rating?.let { Word(((it * 10).toInt() / 10.0).toString(), style, muted = false) }
        },
    ) { measurables, constraints ->
        val words = measurables.map { it.measure(Constraints(maxWidth = constraints.maxWidth)) }
        val space = gap.roundToPx()
        val beside = words.sumOf { it.width } + space * (words.size - 1)
        if (beside <= constraints.maxWidth) {
            val height = words.maxOf { it.height }
            layout(constraints.constrainWidth(beside), height) {
                var x = 0
                for (word in words) {
                    word.placeRelative(x, (height - word.height) / 2)
                    x += word.width + space
                }
            }
        } else {
            // The bullet stands between two facts on one line: not placed here.
            val facts = if (words.size == 3) listOf(words.first(), words.last()) else words
            layout(constraints.constrainWidth(facts.maxOf { it.width }), facts.sumOf { it.height }) {
                var y = 0
                for (fact in facts) {
                    fact.placeRelative(0, y)
                    y += fact.height
                }
            }
        }
    }
}

@Composable
private fun Word(text: String, style: TextStyle, muted: Boolean) {
    Text(
        text = text,
        color = if (muted) ChinoMuted else ChinoCloudBlue,
        style = style,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
    )
}
