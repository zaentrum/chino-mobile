package cloud.nalet.chino.mobile.data.addons

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 19.C15: an addon's sections on a title's page (19.5.2) - how many, and
 *  the title they are asked for. */
class TitleSectionsTest {
    private val list = contributionListOf(Json.parseToJsonElement(LIST))!!.contributions

    private fun section(key: String) = Contribution("sample", "Sample addon", key, Slot.TitleSection, Template.Facts, key, "puzzle")

    @Test
    fun aTitlesPageShowsThreeSectionsInTheOrderOfTheList() {
        assertEquals(listOf("about", "more"), titleSectionsOf(list).map { it.key })
        val four = listOf(section("a"), list.first { it.key == "find" }, section("b"), section("c"), section("d"))
        assertEquals(listOf("a", "b", "c"), titleSectionsOf(four).map { it.key })
    }

    @Test
    fun aSectionIsAskedForAFilmOrASeriesAndForAnEpisodesShow() {
        assertEquals("demo-sintel", sectionTitleId("movie", null, "demo-sintel"))
        assertEquals("s1", sectionTitleId("series", null, "s1"))
        assertEquals("s1", sectionTitleId("episode", "s1", "e1"))
        assertNull(sectionTitleId("episode", null, "e1"))
        assertNull(sectionTitleId("episode", "", "e1"))
        assertNull(sectionTitleId("season", "s1", "x1"))
        assertNull(sectionTitleId(null, null, "x1"))
        assertNull(sectionTitleId("movie", null, ""))
    }

    @Test
    fun aSectionIsHandedTheTitleAlone() {
        val about = list.first { it.key == "about" }
        assertEquals(mapOf("title" to "demo-sintel"), sectionValues("demo-sintel"))
        assertEquals(
            "/api/portal/contributions/chino/sample/about?title=demo-sintel",
            contentPath(about, sectionValues("demo-sintel")),
        )
        assertEquals(
            "/api/portal/contributions/chino/sample/about?title=a%3Ab%2Fc",
            contentPath(about, sectionValues("a:b/c")),
        )
    }
}
