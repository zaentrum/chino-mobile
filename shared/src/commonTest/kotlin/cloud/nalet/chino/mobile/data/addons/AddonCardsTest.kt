package cloud.nalet.chino.mobile.data.addons

import kotlin.test.Test
import kotlin.test.assertEquals

/** The cards of one content are one size (19.6; change 19.C20): the cases of
 *  chino-web's lib/addonCards.test.ts. */
class AddonCardsTest {
    private val asked = Badge("asked for", Tone.Blue)
    private fun card(line: String, badge: Badge?) = Card(title = "Sintel", line = line, picture = "", badge = badge, open = null)
    private val plain = card("2010", null)
    private val badged = card("2013", asked)
    private val bare = card("", null)

    @Test
    fun change19_C20_whereOneCardOfAContentHasABadgeEveryCardOfItKeepsAPlaceForOne() {
        // A group's or a section's one line.
        assertEquals(CardPlaces(badge = true), cardPlaces(listOf(listOf(plain, badged, bare))))
        // A page: the badge is in another row than the card asked about.
        assertEquals(CardPlaces(badge = true), cardPlaces(listOf(listOf(plain, bare), emptyList(), listOf(plain, badged))))
    }

    @Test
    fun change19_C20_whereNoCardHasABadgeNoneKeepsAPlaceTheCardsAreAsHighAsTheLibrarys() {
        assertEquals(CardPlaces(badge = false), cardPlaces(listOf(listOf(plain, bare), listOf(plain))))
        assertEquals(CardPlaces(badge = false), cardPlaces(emptyList()))
        assertEquals(CardPlaces(badge = false), cardPlaces(listOf(emptyList())))
        assertEquals(CardPlaces(badge = false), OWN_PLACES)
    }

    @Test
    fun change19_C20_aCardShowsItsBadgeKeepsThePlaceEmptyBesideOneThatHasOneAndHasNoPlaceOtherwise() {
        val kept = cardPlaces(listOf(listOf(plain, badged)))
        assertEquals(BadgePlace.Shown, cardFace(badged, kept).badge)
        assertEquals(BadgePlace.Kept, cardFace(plain, kept).badge)
        assertEquals(BadgePlace.Kept, cardFace(bare, kept).badge)
        assertEquals(BadgePlace.None, cardFace(plain, OWN_PLACES).badge)
        // Its own badge shows whatever the others have.
        assertEquals(BadgePlace.Shown, cardFace(badged, OWN_PLACES).badge)
    }

    @Test
    fun change19_C20_aCardWithoutALineKeepsTheLinesPlaceEmpty() {
        assertEquals("", cardFace(bare, OWN_PLACES).line)
        assertEquals("2010", cardFace(plain, OWN_PLACES).line)
    }
}
