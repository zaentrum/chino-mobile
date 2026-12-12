package cloud.nalet.chino.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cloud.nalet.chino.mobile.ui.theme.ChinoMono
import cloud.nalet.chino.mobile.ui.theme.ChinoOnFill
import cloud.nalet.chino.mobile.ui.theme.avatarColor

/**
 * An account's avatar (the specification, chino, section 3.5.4): a square
 * with the account's initials in the mono face, dark on the account's own
 * colour. It shows no picture and asks nobody for one (3.C13).
 *
 * The initials and the colour are the same in every app ([avatarInitials],
 * [avatarSeed], [avatarColor]), so an account looks the same on the phone,
 * the TV and the web.
 */
@Composable
fun Avatar(
    displayName: String,
    email: String,
    size: Dp = 36.dp,
    onClick: (() -> Unit)? = null,
) {
    // The web's share of the square, 15 in the top bar's 36, and its line
    // height. The letters follow the square, which a larger font size leaves
    // as it is.
    val letters = with(LocalDensity.current) { (size * 0.42f).toSp() }
    Box(
        modifier = Modifier
            .size(size)
            .background(avatarColor(avatarSeed(displayName, email)))
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            // A screen reader hears whose avatar it is, never its letters.
            .clearAndSetSemantics { contentDescription = "Avatar for $displayName" },
        contentAlignment = Alignment.Center,
    ) {
        // The initials on their colour are dark, as every label on a filled
        // colour is (5.68:1 at the least; white had 1.74 to 3.37).
        Text(
            text = avatarInitials(displayName),
            color = ChinoOnFill,
            fontSize = letters,
            lineHeight = letters * 1.5f,
            fontWeight = FontWeight.SemiBold,
            style = ChinoMono,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** Between two words of a name: blanks, dots, underscores, hyphens. The
 *  Unicode spaces are named, as not every platform's \s knows them. */
private val BetweenWords = Regex("[\\s\\p{Z}._-]+")

/** An account's initials: the first letters of the first two words of its
 *  name, lowercase whatever the phone's language - "Alex Urban" is "au",
 *  "Anna" is "a"; "?" without a name. */
internal fun avatarInitials(displayName: String): String =
    displayName.split(BetweenWords)
        .filter { it.isNotEmpty() }
        .take(2)
        .joinToString("") { firstCharacter(it).lowercase() }
        .ifEmpty { "?" }

/** A word's first character: both its units where it takes two. */
private fun firstCharacter(word: String): String =
    word.take(if (word.length > 1 && word[0].isHighSurrogate() && word[1].isLowSurrogate()) 2 else 1)

/** What an account's colour is picked by: its email address, however a
 *  sign-in writes it, or its name when it has none. */
internal fun avatarSeed(displayName: String, email: String): String =
    email.trim().lowercase().ifEmpty { displayName.trim() }
