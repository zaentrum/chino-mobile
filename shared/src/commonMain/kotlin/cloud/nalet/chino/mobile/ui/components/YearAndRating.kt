package cloud.nalet.chino.mobile.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainWidth
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import kotlin.math.roundToInt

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
    BesideOrUnder(gap, modifier) {
        year?.let { Word(it.toString(), style, muted = true) }
        if (year != null && rating != null) Word("•", style, muted = true)
        rating?.let { Word(((it * 10).toInt() / 10.0).toString(), style, muted = false) }
    }
}

/**
 * An episode card's line under its title: the episode code, a dot, the
 * episode's title. The code stays in one piece. At a text size above the
 * normal one the title goes under the code, without the dot, where the two
 * do not fit side by side; up to the normal size it stays beside the code,
 * cut to the room that is left.
 */
@Composable
internal fun EpisodeCodeAndTitle(
    code: String,
    title: String?,
    style: TextStyle,
    gap: Dp,
) {
    BesideOrUnder(gap, cutLast = LocalDensity.current.fontScale <= 1f) {
        Word(code, style, muted = false)
        if (title != null) {
            Word("·", style, muted = true)
            Word(title, style, muted = true)
        }
    }
}

/**
 * One fact, or two with a mark between them: side by side where they fit,
 * else one under the other without the mark. [cutLast] keeps them side by
 * side always, the last one cut to the room left. A first fact wider than
 * the line is drawn smaller, so that it stays whole.
 */
@Composable
private fun BesideOrUnder(
    gap: Dp,
    modifier: Modifier = Modifier,
    cutLast: Boolean = false,
    content: @Composable () -> Unit,
) {
    Layout(modifier = modifier, content = content) { measurables, constraints ->
        val max = constraints.maxWidth
        val space = gap.roundToPx()
        val widths = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        val beside = cutLast || widths.sum() + space * (widths.size - 1) <= max
        // The mark stands between two facts on one line: not placed under.
        val shown = if (!beside && measurables.size == 3) listOf(measurables.first(), measurables.last()) else measurables
        var left = max
        val words = shown.mapIndexed { i, word ->
            val room = when {
                i == 0 -> Constraints.Infinity
                beside -> left.coerceAtLeast(0)
                else -> max
            }
            word.measure(Constraints(maxWidth = room)).also {
                if (left != Constraints.Infinity) left -= it.width + space
            }
        }
        val scale = if (words.first().width > max) max.toFloat() / words.first().width else 1f
        fun width(i: Int, word: Placeable) = if (i == 0) (word.width * scale).roundToInt() else word.width
        fun height(i: Int, word: Placeable) = if (i == 0) (word.height * scale).roundToInt() else word.height
        val widest = words.indices.maxOf { width(it, words[it]) }
        val row = words.indices.sumOf { width(it, words[it]) } + space * (words.size - 1)
        val tallest = words.indices.maxOf { height(it, words[it]) }
        val total = if (beside) tallest else words.indices.sumOf { height(it, words[it]) }
        layout(constraints.constrainWidth(if (beside) row else widest), total) {
            var x = 0
            var y = 0
            words.forEachIndexed { i, word ->
                val top = if (beside) (tallest - height(i, word)) / 2 else y
                if (i == 0 && scale < 1f) {
                    word.placeRelativeWithLayer(x, top) {
                        scaleX = scale
                        scaleY = scale
                        // The edge the line starts at stays where it is.
                        transformOrigin = TransformOrigin(if (layoutDirection == LayoutDirection.Rtl) 1f else 0f, 0f)
                    }
                } else {
                    word.placeRelative(x, top)
                }
                if (beside) x += width(i, word) + space else y += height(i, word)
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
