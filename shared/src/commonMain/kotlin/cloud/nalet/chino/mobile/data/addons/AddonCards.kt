package cloud.nalet.chino.mobile.data.addons

/*
 * The cards an addon adds are one size (docs/chino, addons in the apps,
 * 19.6; change 19.C20): a card keeps its line's place when it has no line,
 * and where one card of a group, a section or a page has a badge, every card
 * of it keeps a badge's place. So a line of cards ends on one edge, as the
 * library's cards do, and without badges the cards are as high as those.
 * Pure, as chino-web's lib/addonCards.ts.
 */

/** What every card of one content keeps a place for, beside its title and
 *  its line, which each always has. */
data class CardPlaces(val badge: Boolean)

/** A card by itself keeps no badge's place. */
val OWN_PLACES = CardPlaces(badge = false)

/** The places the cards of one content keep: [lines] are all its lines of
 *  cards - a group's or a section's one, every row of a page, every section
 *  of a page for one thing. */
fun cardPlaces(lines: List<List<Card>>): CardPlaces = CardPlaces(badge = lines.any { cards -> cards.any { it.badge != null } })

/** A card's badge: shown, its place kept empty, or no place at all. */
enum class BadgePlace { Shown, Kept, None }

/** What stands under a card's title: its [line], "" where it has none and
 *  keeps the place empty; and its [badge]'s place. */
data class CardFace(val line: String, val badge: BadgePlace)

fun cardFace(card: Card, places: CardPlaces): CardFace = CardFace(
    line = card.line,
    badge = when {
        card.badge != null -> BadgePlace.Shown
        places.badge -> BadgePlace.Kept
        else -> BadgePlace.None
    },
)
