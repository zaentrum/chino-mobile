package cloud.nalet.chino.mobile.data.addons

import cloud.nalet.chino.mobile.data.api.NO_ANSWER_SENTENCE
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/** 19.C15: an addon's pages on a phone (19.5.3 to 19.5.5) - where a card or
 *  a row leads, a page looked up in the list, and the pages the avatar's
 *  screen offers. */
class AddonPagesTest {
    private val list = contributionListOf(Json.parseToJsonElement(LIST))!!.contributions

    private fun page(addon: String, key: String, slot: Slot = Slot.Page) =
        Contribution(addon, "$addon addon", key, slot, if (slot == Slot.Detail) Template.Detail else Template.Rows, if (slot == Slot.Detail) "" else key, "puzzle")

    private val titleThree = ContentOpen.Page("title", mapOf("id" to "3", "kind" to "movie"))

    private fun card(title: String, open: ContentOpen?) = Card(title, "", "", null, open)

    @Test
    fun aCardLeadsToALibraryTitleOrToAPageForOneThingTheListNames() {
        assertEquals(Leads.Title("demo-sintel"), leadsTo(ContentOpen.Item("demo-sintel"), "sample", list))
        assertEquals(
            Leads.Page(AddonRoute("sample", "title", mapOf("id" to "3", "kind" to "movie"))),
            leadsTo(titleThree, "sample", list),
        )
        // A key the list doesn't name, one it names as a page of the
        // addon's own, and another addon's page for one thing lead nowhere.
        assertNull(leadsTo(ContentOpen.Page("gone", emptyMap()), "sample", list))
        assertNull(leadsTo(ContentOpen.Page("discover", emptyMap()), "sample", list))
        assertNull(leadsTo(titleThree, "other", list + page("else", "title", Slot.Detail)))
        assertEquals(
            Leads.Page(AddonRoute("else", "title", titleThree.with)),
            leadsTo(titleThree, "else", list + page("else", "title", Slot.Detail)),
        )
        // A library title leads to its page with no list at all.
        assertEquals(Leads.Title("m1"), leadsTo(ContentOpen.Item("m1"), "sample", emptyList()))
    }

    @Test
    fun anOpenThatLeadsNowhereIsTakenOffItsCardOrRow() {
        val nowhere = ContentOpen.Page("gone", emptyMap())
        val somewhere: (ContentOpen) -> Boolean = { leadsTo(it, "sample", list) != null }
        val cards = ContributionContent.Cards(listOf(card("a", titleThree), card("b", nowhere), card("c", null)))
        assertEquals(listOf(titleThree, null, null), (reachableOpens(cards, somewhere) as ContributionContent.Cards).items.map { it.open })

        val rows = ContributionContent.Rows(listOf(CardRow("new", listOf(card("a", nowhere), card("b", ContentOpen.Item("m1"))))), "nothing")
        val rowsKept = reachableOpens(rows, somewhere) as ContributionContent.Rows
        assertEquals(listOf(null, ContentOpen.Item("m1")), rowsKept.rows.single().items.map { it.open })
        assertEquals("new", rowsKept.rows.single().title)
        assertEquals("nothing", rowsKept.empty)

        val item = ListItem("a", "", "", "", null, "", nowhere, emptyList())
        val listed = ContributionContent.ListOf(listOf(item, item.copy(title = "b", open = titleThree)), "")
        assertEquals(listOf(null, titleThree), (reachableOpens(listed, somewhere) as ContributionContent.ListOf).items.map { it.open })

        val detail = Detail("x", "", emptyList(), "", null, emptyList(), listOf(CardRow("more", listOf(card("a", nowhere), card("b", titleThree)))))
        val one = reachableOpens(ContributionContent.OneThing(detail), somewhere) as ContributionContent.OneThing
        assertEquals(listOf(null, titleThree), one.detail.sections.single().items.map { it.open })

        val facts = ContributionContent.Facts(listOf(Fact("year", "2010", "")))
        assertSame(facts, reachableOpens(facts, somewhere))
    }

    @Test
    fun aPageTheListNamesShowsWithWhatItIsHanded() {
        val discover = AddonRoute("sample", "discover", mapOf("id" to "3"))
        assertEquals(PageLookup.Page(list.first { it.key == "discover" }, emptyMap()), pageLookup(list, discover, ListKnown.Answered))
        val title = AddonRoute("sample", "title", mapOf("id" to "3", "kind" to "movie"))
        assertEquals(PageLookup.Page(list.first { it.key == "title" }, title.values), pageLookup(list, title, ListKnown.Answered))
        // Named, it shows whatever else the phone knows: a kept copy.
        assertEquals(PageLookup.Page(list.first { it.key == "title" }, title.values), pageLookup(list, title, ListKnown.Unreachable))
    }

    @Test
    fun aPageTheListDoesntNameWaitsFailsOrIsGone() {
        val gone = AddonRoute("sample", "gone")
        assertEquals(PageLookup.Waiting, pageLookup(list, gone, ListKnown.Waiting))
        assertEquals(PageLookup.Gone, pageLookup(list, gone, ListKnown.Answered))
        assertEquals(PageLookup.Gone, pageLookup(list, gone, ListKnown.Off))
        assertEquals(PageLookup.Failed(NO_ANSWER_SENTENCE), pageLookup(list, gone, ListKnown.Unreachable))
        assertEquals(PageLookup.Failed("The server is busy."), pageLookup(list, gone, ListKnown.Failed(503)))
        assertEquals(PageLookup.Failed("The server is busy."), pageLookup(list, gone, ListKnown.Failed(429)))
        assertEquals(PageLookup.Failed("The server ran into a problem."), pageLookup(list, gone, ListKnown.Failed(500)))
        val refused = PageLookup.Failed("The server didn't accept the request. Check for an app update.")
        assertEquals(refused, pageLookup(list, gone, ListKnown.Failed(403)))
        assertEquals(refused, pageLookup(list, gone, ListKnown.Failed(0)))
        // Named in a slot of no page: gone, whatever is known.
        assertEquals(PageLookup.Gone, pageLookup(list, AddonRoute("sample", "find"), ListKnown.Waiting))
        assertEquals(PageLookup.Gone, pageLookup(list, AddonRoute("sample", "about"), ListKnown.Answered))
        // Another addon's page of the same key isn't this one.
        assertEquals(PageLookup.Gone, pageLookup(list, AddonRoute("other", "discover"), ListKnown.Answered))
    }

    @Test
    fun anotherAccountsListDecidesThePageAnew() {
        val discover = AddonRoute("sample", "discover")
        // Anna's list names it; Ben's, once answered, doesn't: gone.
        assertEquals(PageLookup.Page(list.first { it.key == "discover" }, emptyMap()), pageLookup(list, discover, ListKnown.Answered))
        val bens = listOf(page("bens", "board"))
        assertEquals(PageLookup.Waiting, pageLookup(emptyList(), discover, ListKnown.Waiting))
        assertEquals(PageLookup.Gone, pageLookup(bens, discover, ListKnown.Answered))
        // And a card of Anna's addon leads nowhere in Ben's list.
        assertNull(leadsTo(titleThree, "sample", bens))
    }

    @Test
    fun theAvatarsScreenOffersFourPagesInTheOrderOfTheList() {
        assertEquals(listOf("discover", "kept"), pagesInMenu(list).map { it.key })
        val six = listOf(page("a", "one"), page("a", "two"), page("a", "title", Slot.Detail), page("b", "three"), page("b", "four"), page("c", "five"))
        assertEquals(listOf("one", "two", "three", "four"), pagesInMenu(six).map { it.key })
        assertEquals(emptyList(), pagesInMenu(list.filter { it.slot != Slot.Page }))
    }

    @Test
    fun aPageIsNamedByItsTitleAndItsAddon() {
        val discover = list.first { it.key == "discover" }
        assertEquals("discover · Sample addon", menuItemName(discover))
        assertEquals(BarName("Sample addon", "discover"), barName(discover))
        assertEquals(BarName("Sample addon", ""), barName(list.first { it.key == "title" }))
        // A page for one thing is named by what it shows, whatever title it
        // came with.
        assertEquals(
            BarName("Sample addon", ""),
            barName(Contribution("sample", "Sample addon", "title", Slot.Detail, Template.Detail, "a title", "puzzle")),
        )
    }
}
