package cloud.nalet.chino.mobile.ui.components

import androidx.compose.ui.graphics.Color
import cloud.nalet.chino.mobile.ui.theme.AvatarPalette
import cloud.nalet.chino.mobile.ui.theme.avatarColor
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * An account's initials and colour (change 3.C12 of the specification, its
 * section 3.5.4): the same in chino's four apps.
 */
class AvatarTest {
    private class Shared(val name: String, val email: String, val initials: String, val colour: String)

    private fun row(name: String, email: String, initials: String, colour: String) = Shared(name, email, initials, colour)

    // The same table, line for line, is in the tests of chino's four apps,
    // worked out apart from their code: a name, an email address, the
    // initials, the colour. All twelve colours are in it.
    private val shared = listOf(
        row("Demo User", "", "du", "58A6FF"), // a name alone, as it is written
        row("Demo", "viewer@example.com", "d", "EAB308"), // the email before the name
        row("Someone", "someone@example.org", "s", "4ADE80"),
        row("", "", "?", "58A6FF"), // neither
        row("Alex Urban", "alex.urban@example.com", "au", "9E86FF"),
        row("Alex Urban", "  Alex.Urban@Example.COM ", "au", "9E86FF"), // the same account, its email in another case
        row("Anna", "", "a", "FF6B6B"), // one word
        row("  Anna ", "   ", "a", "FF6B6B"), // the same: blanks around the name, a blank email
        row("Anna", "anna@example.com", "a", "14B8A6"),
        row("Ada Maria Lind", "ada@example.org", "am", "E879F9"), // three words
        row("demo.user", "demo.user@example.com", "du", "FB923C"), // a user name with a dot
        row("first_last-name", "", "fl", "EAB308"), // an underscore, a hyphen
        row("Mia\u00A0Lou", "", "ml", "9E86FF"), // a no-break space is a space
        row("Iris Ivy", "iris@example.com", "ii", "38BDF8"), // i, in a Turkish locale too
        row("\u00C9lodie \u00C5ngstr\u00F6m", "elodie@example.com", "\u00E9\u00E5", "F472B6"), // letters with an accent
        row("\uD83E\uDD8A Fox", "fox@example.org", "\uD83E\uDD8Af", "FB923C"), // a first character of two UTF-16 units
        row("\uD801\uDC14\uD801\uDC2F\uD801\uDC45", "", "\uD801\uDC3C", "FFB454"), // a capital of two UTF-16 units
        row("Long Address", "a.long.address.for.one.account@example.com", "la", "2EA043"), // far past 32 bits
    )

    @Test
    fun change3_C12_theInitialsAndTheColourAreTheOnesEveryAppGivesAnAccount() {
        shared.forEach {
            assertEquals(it.initials, avatarInitials(it.name), "the initials of '${it.name}'")
            assertEquals(
                Color(("FF" + it.colour).toLong(16)),
                avatarColor(avatarSeed(it.name, it.email)),
                "the colour of '${it.name}' '${it.email}'",
            )
        }
        assertEquals(AvatarPalette.size, shared.map { it.colour }.distinct().size)
    }
}
