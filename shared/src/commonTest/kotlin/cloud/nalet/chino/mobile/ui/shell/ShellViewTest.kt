package cloud.nalet.chino.mobile.ui.shell

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The tabs and the search (change 9.C11 of the specification, its section
 * 9.4.1): a tab closes the search and opens its view; while the results
 * show, no tab is the current one; × empties the field and keeps it open,
 * with the keyboard.
 */
class ShellViewTest {
    private val searching = ShellView(Section.Home, query = "lantern")

    @Test
    fun change9_C11_aTabClosesTheSearchAndOpensItsView() {
        val step = shellStep(searching, ShellInput.Tab(Section.Movies))

        assertEquals(ShellView(Section.Movies, query = ""), step.view)
        assertFalse(step.view.showsResults)
        assertEquals(Section.Movies, step.view.currentTab)
        assertEquals(Keyboard.Closes, step.keyboard)
    }

    @Test
    fun change9_C11_theTabThatWasOpenClosesTheSearchToo() {
        val step = shellStep(searching, ShellInput.Tab(Section.Home))

        assertEquals(ShellView(Section.Home, query = ""), step.view)
        assertEquals(Section.Home, step.view.currentTab)
        assertEquals(Keyboard.Closes, step.keyboard)
    }

    @Test
    fun change9_C11_everyTabClosesTheSearch() {
        for (tab in Section.entries) {
            val view = shellStep(searching, ShellInput.Tab(tab)).view
            assertEquals(ShellView(tab, query = ""), view)
            assertEquals(tab, view.currentTab)
        }
    }

    @Test
    fun change9_C11_whileTheResultsShowNoTabIsTheCurrentOne() {
        assertTrue(searching.showsResults)
        assertNull(searching.currentTab)

        // From the first letter, on whichever tab.
        for (tab in Section.entries) {
            val typed = shellStep(ShellView(tab, query = ""), ShellInput.Typed("l")).view
            assertTrue(typed.showsResults)
            assertNull(typed.currentTab)
        }
    }

    @Test
    fun change9_C11_withoutWordsTheOpenTabIsTheCurrentOne() {
        assertEquals(Section.Series, ShellView(Section.Series, query = "").currentTab)
        // Spaces alone are no words: the page stays, and so does its tab.
        val spaces = ShellView(Section.Series, query = "  ")
        assertFalse(spaces.showsResults)
        assertEquals(Section.Series, spaces.currentTab)
    }

    @Test
    fun change9_C11_theCrossEmptiesTheFieldAndKeepsItOpenWithTheKeyboard() {
        val step = shellStep(ShellView(Section.Watchlist, query = "lantern"), ShellInput.Clear)

        // The page comes back, on the tab as it was.
        assertEquals(ShellView(Section.Watchlist, query = ""), step.view)
        assertEquals(Section.Watchlist, step.view.currentTab)
        assertEquals(Keyboard.Opens, step.keyboard)
    }

    @Test
    fun change9_C11_typingChangesTheWordsAlone() {
        val step = shellStep(ShellView(Section.Movies, query = "lan"), ShellInput.Typed("lant"))

        assertEquals(ShellView(Section.Movies, query = "lant"), step.view)
        assertEquals(Keyboard.AsItIs, step.keyboard)
    }

    @Test
    fun change9_C11_theLastLetterDeletedGivesTheTabBack() {
        val step = shellStep(ShellView(Section.Movies, query = "l"), ShellInput.Typed(""))

        assertEquals(Section.Movies, step.view.currentTab)
        assertEquals(Keyboard.AsItIs, step.keyboard)
    }
}
