package cloud.nalet.chino.mobile.data.addons

import cloud.nalet.chino.mobile.data.api.LoadFailure
import cloud.nalet.chino.mobile.data.api.NO_ANSWER_SENTENCE
import cloud.nalet.chino.mobile.data.api.sentence

/*
 * An addon's pages, and the way to them, on a phone (docs/chino, addons in
 * the apps, 19.5.3 to 19.5.5): a page of the addon's own - rows of cards, or
 * a list - and a page for one thing, in the frame with a back arrow and the
 * page's name in place of the bar, the tabs staying; what a card or a row of
 * an addon opens; and the pages on the screen the avatar opens.
 *
 * A page is named by its addon, its contribution and, for a page for one
 * thing, the values that opened it. It is looked up in the list of the
 * person's contributions, of the server the app is connected to (19.8): one
 * the list doesn't name, or names in a slot of no page, is gone once the
 * list is known - the app goes back one step - and a page waits while the
 * list is still asked for. Pure, as chino-web's lib/addonPages.ts.
 */

/** A page of an addon: the addon, the contribution, and what opened a page
 *  for one thing - its values, by their names. */
data class AddonRoute(val addon: String, val key: String, val values: Map<String, String> = emptyMap())

// ─── what a card or a row opens ──────────────────────────────────────────────

/** Where an open of an addon's content leads. */
sealed interface Leads {
    /** A library title: the app's own title page. */
    data class Title(val id: String) : Leads

    /** A page for one thing of the same addon, with the values the open gives. */
    data class Page(val route: AddonRoute) : Leads
}

/**
 * Where [open] of [addon]'s content leads: a library title to the app's own
 * title page; a page for one thing of the same addon to its page, with the
 * values the open gives - where the person's [list] names that page. null
 * where it leads nowhere: a page for one thing the list doesn't name, or
 * names in another slot, opens nothing.
 */
fun leadsTo(open: ContentOpen, addon: String, list: List<Contribution>): Leads? = when (open) {
    is ContentOpen.Item -> Leads.Title(open.item)
    is ContentOpen.Page -> {
        val page = list.firstOrNull { it.addon == addon && it.key == open.key }
        if (page == null || page.slot != Slot.Detail) null else Leads.Page(AddonRoute(addon, open.key, open.with))
    }
}

private fun reachableCard(card: Card, leads: (ContentOpen) -> Boolean): Card =
    if (card.open != null && !leads(card.open)) card.copy(open = null) else card

private fun reachableRows(rows: List<CardRow>, leads: (ContentOpen) -> Boolean): List<CardRow> =
    rows.map { row -> row.copy(items = row.items.map { reachableCard(it, leads) }) }

/**
 * [content] with each open that leads nowhere taken off ([leads] false), so
 * that its card or its row is drawn and opens nothing, as one without an
 * open: no button that does nothing.
 */
fun reachableOpens(content: ContributionContent, leads: (ContentOpen) -> Boolean): ContributionContent = when (content) {
    is ContributionContent.Cards -> content.copy(items = content.items.map { reachableCard(it, leads) })
    is ContributionContent.Rows -> content.copy(rows = reachableRows(content.rows, leads))
    is ContributionContent.ListOf -> content.copy(
        items = content.items.map { if (it.open != null && !leads(it.open)) it.copy(open = null) else it },
    )
    is ContributionContent.OneThing -> content.copy(detail = content.detail.copy(sections = reachableRows(content.detail.sections, leads)))
    is ContributionContent.Facts -> content
}

// ─── a page, looked up ───────────────────────────────────────────────────────

/** The slots whose contributions are pages: an addon's own, and a page for
 *  one thing. */
val PAGE_SLOTS: Set<Slot> = setOf(Slot.Page, Slot.Detail)

/** What the page of a route shows, by the list. */
sealed interface PageLookup {
    /** The list names it: the page, with what it is handed. */
    data class Page(val contribution: Contribution, val values: Map<String, String>) : PageLookup

    /** The list is still asked for: nothing for 0.4 seconds, then blocks. */
    data object Waiting : PageLookup

    /** The list couldn't be read, and the phone knows none: why, in chapter
     *  17's sentence, and "try again". */
    data class Failed(val reason: String) : PageLookup

    /** The list is known and doesn't name it: the app goes back one step. */
    data object Gone : PageLookup
}

/**
 * Why the list couldn't be read, in chapter 17's sentence: no answer, or the
 * server out of reach; a server's problem; a busy server; any other refusal.
 */
fun listFailedReason(known: ListKnown): String = when (known) {
    is ListKnown.Failed -> when {
        known.status == 429 || known.status == 503 -> LoadFailure.Busy
        known.status >= 500 -> LoadFailure.ServerProblem
        else -> LoadFailure.NotAccepted
    }.sentence() ?: NO_ANSWER_SENTENCE
    else -> NO_ANSWER_SENTENCE
}

/**
 * What the page of [route] shows, by the person's [list] and what the phone
 * [known]s of it. A page of the addon's own is handed nothing (19.3.2); a
 * page for one thing the values that opened it.
 */
fun pageLookup(list: List<Contribution>, route: AddonRoute, known: ListKnown): PageLookup {
    val c = list.firstOrNull { it.addon == route.addon && it.key == route.key }
    if (c != null && c.slot in PAGE_SLOTS) {
        return PageLookup.Page(c, if (c.slot == Slot.Detail) route.values else emptyMap())
    }
    if (c != null) return PageLookup.Gone
    return when (known) {
        ListKnown.Waiting -> PageLookup.Waiting
        ListKnown.Answered, ListKnown.Off -> PageLookup.Gone
        ListKnown.Unreachable, is ListKnown.Failed -> PageLookup.Failed(listFailedReason(known))
    }
}

// ─── the pages on the screen the avatar opens ────────────────────────────────

/** The pages the avatar's screen offers: the contributions to `page`, in the
 *  order of the list, four at the most (19.5.5). */
fun pagesInMenu(list: List<Contribution>): List<Contribution> = inSlot(list, Slot.Page).take(SLOT_LIMITS.getValue(Slot.Page))

/** A page's item, as a screen reader hears it: its title, then the addon's
 *  name - "discover · requests" (19.13). */
fun menuItemName(c: Contribution): String = "${c.title}$HEADING_DOT${c.addonTitle}"

/** What names a page in the bar a phone shows in place of its own: the
 *  addon's name and the page's title, "requests · discover"; a page for one
 *  thing the addon's name alone, "requests", its title "" (19.5.3, 19.5.4,
 *  19.13). Where the bar is too narrow the addon's name is cut first. */
data class BarName(val addon: String, val title: String)

fun barName(c: Contribution): BarName = BarName(c.addonTitle, if (c.slot == Slot.Detail) "" else c.title)
