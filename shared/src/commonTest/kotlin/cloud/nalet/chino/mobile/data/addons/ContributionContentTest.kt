package cloud.nalet.chino.mobile.data.addons

import cloud.nalet.chino.mobile.data.api.NO_ANSWER_SENTENCE
import cloud.nalet.chino.mobile.data.notices.parseInstant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 19.C15: what a contribution shows, read as chino-web reads it (19.6),
 *  and the states of its place (19.12) in the words of 19.13. */
class ContributionContentTest {
    private fun json(s: String): JsonElement = Json.parseToJsonElement(s)

    private val list = contributionListOf(json(LIST))!!.contributions
    private fun c(key: String) = list.first { it.key == key }

    private val find = c("find")
    private val about = c("about")
    private val discover = c("discover")
    private val kept = c("kept")
    private val title = c("title")

    private fun cards(vararg items: String) =
        contentOf(json("""{"addon": "sample", "key": "find", "template": "cards", "items": [${items.joinToString(",")}]}"""), find) as ContributionContent.Cards

    private fun listOf1(item: String) =
        (contentOf(json("""{"addon": "sample", "key": "kept", "template": "list", "items": [$item]}"""), kept) as ContributionContent.ListOf).items

    @Test
    fun eachTemplateOfTheSampleIsReadWhole() {
        val group = contentOf(json(FIND_EL), find) as ContributionContent.Cards
        assertEquals(listOf("Elephants Dream", "Sintel", "Tears of Steel"), group.items.map { it.title })
        assertEquals("2010", group.items[1].line)
        assertEquals(ContentOpen.Page("title", mapOf("id" to "3", "kind" to "movie")), group.items[1].open)
        assertEquals("/api/portal/contributions/chino/sample/pictures/s1.rGSDVUfQt2TM_M8NmNmZ", group.items[1].picture)

        val facts = contentOf(json(ABOUT_SINTEL), about) as ContributionContent.Facts
        assertEquals(listOf(Fact("year", "2010", ""), Fact("kind", "film", "")), facts.facts)

        val rows = contentOf(json(DISCOVER), discover) as ContributionContent.Rows
        // The row with nothing in it is left out, with its title.
        assertEquals(listOf("new open films"), rows.rows.map { it.title })
        assertEquals("Nothing to discover yet.", rows.empty)

        val items = (contentOf(json(KEPT), kept) as ContributionContent.ListOf).items
        assertEquals(listOf("Pioneer One", "Tears of Steel"), items.map { it.title })
        assertEquals(ContentOpen.Item("demo-pioneer-one"), items[0].open)
        assertEquals(Status("kept", StatusState.Success), items[0].status)
        assertEquals("2026-12-10T18:11:08Z", items[0].time)
        val letGo = items[0].actions.single()
        assertEquals("let-go", letGo.key)
        assertTrue(letGo.danger)
        assertEquals("Let go of Pioneer One? It leaves the titles you kept.", letGo.confirm)
        assertEquals(mapOf("id" to JsonPrimitive(8)), letGo.with)

        val detail = (contentOf(json(TITLE_SINTEL), title) as ContributionContent.OneThing).detail
        assertEquals("Sintel", detail.title)
        assertEquals(listOf("year", "kind"), detail.facts.map { it.label })
        assertEquals("keep", detail.actions.single().label)
        assertEquals(listOf("more open films"), detail.sections.map { it.title })
    }

    @Test
    fun aContentOfAnotherAddonKeyOrTemplateIsNone() {
        assertNull(contentOf(json(FIND_EL), about))
        assertNull(contentOf(json(FIND_EL.replace("\"addon\": \"sample\"", "\"addon\": \"other\"")), find))
        assertNull(contentOf(json(FIND_EL.replace("\"template\": \"cards\"", "\"template\": \"rows\"")), find))
        assertNull(contentOf(json("[]"), find))
        assertNull(contentOf(null, find))
    }

    @Test
    fun aPictureComesFromTheAddonsSealedAddressAlone() {
        val sealed = "/api/portal/contributions/chino/sample/pictures/s1.abc_DEF-123"
        assertEquals(sealed, pictureOf(JsonPrimitive(sealed), "sample"))
        listOf(
            "https://elsewhere.example.org/poster.jpg",
            "//elsewhere.example.org$sealed",
            "data:image/png;base64,AAAA",
            "javascript:alert(1)",
            "/api/portal/contributions/chino/other/pictures/s1.abc",
            "/api/portal/contributions/chino/sample/pictures/../../../v1/me",
            "/api/portal/contributions/chino/sample/pictures/s1.",
            "/api/portal/contributions/chino/sample/pictures/s0.abc",
            "/api/portal/contributions/chino/sample/pictures/s1.abc/def",
            "/api/portal/contributions/chino/sample/pictures/s1.abc?x=1",
            "/api/portal/contributions/chino/sample/pictures/s1.a%2Fb",
        ).forEach { assertEquals("", pictureOf(JsonPrimitive(it), "sample"), it) }
        assertEquals("", pictureOf(JsonPrimitive(3), "sample"))
        // A card without one draws the stand-in.
        assertEquals("", cards("""{"title": "Sintel", "picture": "https://elsewhere.example.org/p.jpg"}""").items.single().picture)
    }

    @Test
    fun aCardOrARowOpensATitleOrAPageForOneThingOrNothing() {
        val read = cards(
            """{"title": "a", "open": {"item": "demo-sintel"}}""",
            """{"title": "b", "open": {"key": "title", "with": {"id": "3"}}}""",
            """{"title": "c"}""",
            """{"title": "d", "open": null}""",
            // Of no shape the chapter allows: left out.
            """{"title": "e", "open": {"item": "../v1/me"}}""",
            """{"title": "f", "open": {"item": 3}}""",
            """{"title": "g", "open": {"key": "Title", "with": {}}}""",
            """{"title": "h", "open": {"key": "title"}}""",
            """{"title": "i", "open": {"key": "title", "with": {"id": 3}}}""",
            """{"title": "j", "open": {"key": "title", "with": {"Id": "3"}}}""",
            """{"title": "k", "open": {"key": "title", "with": {"id": "a\nb"}}}""",
            """{"title": "l", "open": {"key": "title", "with": {"id": "${"x".repeat(201)}"}}}""",
            """{"title": "m", "open": {"key": "title", "with": {"a": "1", "b": "1", "c": "1", "d": "1", "e": "1", "f": "1", "g": "1", "h": "1", "i": "1"}}}""",
            """{"title": "n", "open": "demo-sintel"}""",
        ).items
        assertEquals(listOf("a", "b", "c", "d"), read.map { it.title })
        assertEquals(ContentOpen.Item("demo-sintel"), read[0].open)
        assertEquals(ContentOpen.Page("title", mapOf("id" to "3")), read[1].open)
        assertNull(read[2].open)
        assertNull(read[3].open)
        // 200 characters is the most; eight values.
        assertEquals(1, cards("""{"title": "z", "open": {"key": "title", "with": {"id": "${"x".repeat(200)}"}}}""").items.size)
        val eight = """{"a": "1", "b": "1", "c": "1", "d": "1", "e": "1", "f": "1", "g": "1", "h": "1"}"""
        assertEquals(8, (cards("""{"title": "z", "open": {"key": "title", "with": $eight}}""").items.single().open as ContentOpen.Page).with.size)
    }

    @Test
    fun anActionsNumberIsAWholeOneJavaScriptHoldsAndATextIsNeverOne() {
        val actions = listOf1(
            """{"title": "Sintel", "actions": [
              {"key": "most", "label": "most", "with": {"id": 9007199254740991, "low": -9007199254740991}},
              {"key": "over", "label": "over", "with": {"id": 9007199254740993}},
              {"key": "far", "label": "far", "with": {"id": 1e20}},
              {"key": "padded", "label": "padded", "with": {"id": "${"0".repeat(199)}12"}},
              {"key": "tabbed", "label": "tabbed", "with": {"id": "\t12"}},
              {"key": "yes", "label": "yes", "with": {"id": true}}
            ]}""",
        ).single().actions
        assertEquals(listOf("most"), actions.map { it.key })
    }

    @Test
    fun aNoticesOpenIsReadAsACardsIs() {
        assertEquals(ContentOpen.Page("title", mapOf("id" to "3")), pageOpenOf(json("""{"key": "title", "with": {"id": "3"}}""")))
        assertNull(pageOpenOf(json("""{"item": "demo-sintel"}""")))
        assertNull(pageOpenOf(json("""{"key": "title", "with": {"id": 3}}""")))
        assertNull(pageOpenOf(null))
    }

    @Test
    fun whatNothingCouldNameIsLeftOut() {
        assertEquals(listOf("a"), cards("""{"title": "a"}""", """{"line": "2010"}""", """{"title": " "}""", "3").items.map { it.title })
        val facts = (
            contentOf(
                json(
                    """{"addon": "sample", "key": "about", "template": "facts", "facts": [
                    {"label": "year", "text": "2010"}, {"label": "", "text": "x"}, {"label": "y"},
                    {"label": "asked", "time": "2026-10-28T09:00:00Z"}, {"label": "bad", "time": "28 Oct"},
                    {"label": "both", "text": "t", "time": "2026-10-28T09:00:00Z"},
                    {"label": "spaced", "time": " 2026-10-28T09:00:00Z"}]}""",
                ),
                about,
            ) as ContributionContent.Facts
            ).facts
        assertEquals(
            listOf(Fact("year", "2010", ""), Fact("asked", "", "2026-10-28T09:00:00Z"), Fact("both", "t", "")),
            facts,
        )
    }

    @Test
    fun theActionsAreOfTheShapesTheChapterAllows() {
        val actions = listOf1(
            """{"title": "Sintel", "actions": [
              {"key": "keep", "label": "keep", "with": {"id": 3}},
              {"key": "keep", "label": "keep again"},
              {"key": "no-label"},
              {"key": "Bad", "label": "bad key"},
              {"key": "text", "label": "text value", "with": {"id": "demo-sintel"}, "danger": "true"},
              {"key": "half", "label": "half", "with": {"id": 3.5}},
              {"key": "nested", "label": "nested", "with": {"id": {"x": 1}}},
              {"key": "fourth", "label": "fourth"}
            ]}""",
        ).single().actions
        assertEquals(listOf("keep", "text", "fourth"), actions.map { it.key })
        // "true" as a string is no danger.
        assertEquals(false, actions[1].danger)
        assertEquals("", actions[0].confirm)
    }

    @Test
    fun theLimitsAreSchemaOnes() {
        assertEquals(20, cards(*(1..25).map { """{"title": "t$it"}""" }.toTypedArray()).items.size)
        val longTitle = cards("""{"title": "${"t".repeat(100)}", "line": "${"l".repeat(50)}", "badge": {"text": "${"b".repeat(20)}", "tone": "pink"}}""").items.single()
        assertEquals(80, codePointCount(longTitle.title))
        assertEquals(40, codePointCount(longTitle.line))
        assertEquals(Badge("b".repeat(11) + CUT, Tone.Neutral), longTitle.badge)
        assertEquals(
            listOf(Tone.Blue, Tone.Green, Tone.Amber, Tone.Neutral),
            listOf("blue", "green", "amber", "neutral").map { cards("""{"title": "t", "badge": {"text": "new", "tone": "$it"}}""").items.single().badge?.tone },
        )
        assertEquals(50, listOf1((1..60).joinToString(",") { """{"title": "t$it"}""" }).size)
        assertEquals(
            listOf(20, 50, 6, 6, 4, 3, 40, 80, 40, 12, 80, 40, 80, 24, 24, 80, 120, 40, 600, 24, 200, 120, 120, 8, 200),
            with(ContentLimits) {
                listOf(
                    CARDS, LIST_ROWS, PAGE_ROWS, FACTS, SECTIONS, ACTIONS, ROW_TITLE, CARD_TITLE, CARD_LINE, BADGE,
                    ITEM_TITLE, ITEM_LINE, ITEM_NOTE, STATUS, FACT_LABEL, FACT_TEXT, DETAIL_TITLE, DETAIL_FACT,
                    DETAIL_TEXT, ACTION_LABEL, ACTION_ASK, ACTION_TOAST, EMPTY, VALUES, VALUE,
                )
            },
        )
    }

    @Test
    fun theContentsAddressIsPortalApisRouteWithTheValuesEncoded() {
        assertEquals("/api/portal/contributions/chino/sample/discover", contentPath(discover))
        assertEquals("/api/portal/contributions/chino/sample/find?words=el", contentPath(find, mapOf("words" to "el")))
        assertEquals(
            "/api/portal/contributions/chino/sample/title?id=3&kind=movie",
            contentPath(title, mapOf("kind" to "movie", "id" to "3")),
        )
        assertEquals(
            "/api/portal/contributions/chino/sample/find?words=tears+of+st%C3%A9el%26x%3D1%2F..%3F%23",
            contentPath(find, mapOf("words" to "tears of stéel&x=1/..?#")),
        )
    }

    @Test
    fun aReadComesToItsContentOrWhyNot() = runTest {
        val asked = mutableListOf<Pair<String, String>>()
        val anna: suspend () -> String? = { "tok-anna" }
        suspend fun readWith(answer: ContentAnswer) =
            readContent(anna, { path, bearer -> asked += path to bearer; answer }, find, mapOf("words" to "el"))
        assertIs<ContentRead.Answered>(readWith(ContentAnswer(200, json(FIND_EL))))
        assertEquals("/api/portal/contributions/chino/sample/find?words=el" to "tok-anna", asked.single())
        assertEquals(ContentRead.Failed(502), readWith(ContentAnswer(502, null)))
        assertEquals(ContentRead.Failed(404), readWith(ContentAnswer(404, null)))
        assertEquals(ContentRead.Failed(302), readWith(ContentAnswer(302, null)))
        assertEquals(ContentRead.Failed(0), readWith(ContentAnswer(200, null)))
        assertEquals(ContentRead.Failed(0), readWith(ContentAnswer(200, json(ABOUT_SINTEL))))
        assertEquals(ContentRead.Failed(null), readContent(anna, { _, _ -> throw IOException("no route") }, find, emptyMap()))
        // A read stopped is stopped, never failed.
        assertFailsWith<CancellationException> { readContent(anna, { _, _ -> throw CancellationException("stopped") }, find, emptyMap()) }
    }

    @Test
    fun aBearerThatCantBeHadFailsTheReadAndNeverThrows() = runTest {
        val asked = mutableListOf<String>()
        val fetch: suspend (String, String) -> ContentAnswer = { path, _ -> asked += path; ContentAnswer(200, json(FIND_EL)) }
        // The sign-in service didn't answer the renewal: failed as no
        // answer, and nothing asked of portal-api.
        assertEquals(
            ContentRead.Failed(null),
            readContent({ throw IllegalStateException("the sign-in service didn't answer") }, fetch, find, emptyMap()),
        )
        // The account isn't the one signed in any more: nothing asked, and
        // nothing to settle.
        assertNull(readContent({ null }, fetch, find, emptyMap()))
        assertEquals(emptyList(), asked)
        // Stopped while the bearer was renewed: stopped, never failed.
        assertFailsWith<CancellationException> { readContent({ throw CancellationException("stopped") }, fetch, find, emptyMap()) }
    }

    @Test
    fun aGroupAndASectionShowTheirContentAndNothingElse() {
        val answered = ContentRead.Answered(contentOf(json(FIND_EL), find)!!)
        val empty = ContentRead.Answered(ContributionContent.Cards(emptyList()))
        for (place in listOf(Place.Group, Place.Section)) {
            assertEquals(Shown.Nothing, shownFor(place, ContentRead.Loading, "Sample addon", waited = true))
            assertEquals(Shown.Nothing, shownFor(place, ContentRead.Failed(502), "Sample addon", waited = true))
            assertEquals(Shown.Nothing, shownFor(place, ContentRead.Failed(404), "Sample addon", waited = true))
            assertEquals(Shown.Nothing, shownFor(place, ContentRead.Failed(null), "Sample addon", waited = true))
            assertEquals(Shown.Nothing, shownFor(place, empty, "Sample addon", waited = true))
            assertIs<Shown.Drawn>(shownFor(place, answered, "Sample addon", waited = false))
        }
        assertEquals(3, cardsShown(shownFor(Place.Group, answered, "Sample addon", false)))
        assertEquals(0, cardsShown(shownFor(Place.Group, empty, "Sample addon", false)))
    }

    @Test
    fun aPageShowsEveryStateInTheWordsOf1913() {
        assertEquals(Shown.Nothing, shownFor(Place.Page, ContentRead.Loading, "requests", waited = false))
        assertEquals(Shown.Blocks, shownFor(Place.Page, ContentRead.Loading, "requests", waited = true))
        assertEquals(Shown.Failed("requests didn't answer."), shownFor(Place.Page, ContentRead.Failed(502), "requests", true))
        assertEquals(Shown.Failed("requests didn't answer."), shownFor(Place.Page, ContentRead.Failed(0), "requests", true))
        assertEquals(Shown.Failed(NO_ANSWER_SENTENCE), shownFor(Place.Page, ContentRead.Failed(null), "requests", true))
        assertEquals(Shown.Gone, shownFor(Place.Page, ContentRead.Failed(404), "requests", true))
        assertEquals(
            Shown.Empty("Keep a title on its page, and it is listed here."),
            shownFor(Place.Page, ContentRead.Answered(contentOf(json(KEPT_EMPTY), kept)!!), "requests", true),
        )
        assertEquals(Shown.Empty(""), shownFor(Place.Page, ContentRead.Answered(ContributionContent.Rows(emptyList(), "")), "requests", true))
        // A page for one thing is never empty.
        val bare = ContentRead.Answered(ContributionContent.OneThing(Detail("", "", emptyList(), "", null, emptyList(), emptyList())))
        assertIs<Shown.Drawn>(shownFor(Place.Page, bare, "requests", true))
        assertEquals("nothing here yet", NOTHING_HERE_YET)
        assertEquals("couldn't load this page", COULDNT_LOAD_PAGE)
        assertEquals("Can't reach the server.", NO_ANSWER_SENTENCE)
    }

    @Test
    fun aTimeIsSaidAsTheBellSaysIt() {
        val now = parseInstant("2026-12-11T12:00:00Z")!!
        assertEquals("now", agoText("2026-12-11T11:59:30Z", now))
        assertEquals("5m", agoText("2026-12-11T11:55:00Z", now))
        assertEquals("3h", agoText("2026-12-11T09:00:00Z", now))
        assertEquals("6d", agoText("2026-12-05T12:00:00Z", now))
        assertEquals("5d", agoText("2026-12-05T12:00:01Z", now))
        assertEquals("4 Dec", agoText("2026-12-04T12:00:00Z", now))
        assertEquals("28 Oct 2025", agoText("2025-10-28T09:00:00Z", now))
        assertEquals("", agoText("yesterday", now))
        // In the phone's zone: late on the 31st in UTC is the 1st an hour east.
        assertEquals("1 Jan", agoText("2025-12-31T23:30:00Z", parseInstant("2026-02-01T00:00:00Z")!!) { 3_600_000L })
    }
}
