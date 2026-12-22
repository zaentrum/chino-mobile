package cloud.nalet.chino.mobile.ui.addons

import cloud.nalet.chino.mobile.ui.components.CardPlace
import cloud.nalet.chino.mobile.ui.components.personPresses
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.nalet.chino.mobile.currentTimeMillis
import cloud.nalet.chino.mobile.data.addons.actionId
import cloud.nalet.chino.mobile.data.addons.Ago
import cloud.nalet.chino.mobile.data.addons.RowKeys
import cloud.nalet.chino.mobile.data.addons.Card
import cloud.nalet.chino.mobile.data.addons.CardPlaces
import cloud.nalet.chino.mobile.data.addons.CardRow
import cloud.nalet.chino.mobile.data.addons.cardPlaces
import cloud.nalet.chino.mobile.data.addons.ContentAction
import cloud.nalet.chino.mobile.data.addons.Detail
import cloud.nalet.chino.mobile.data.addons.Fact
import cloud.nalet.chino.mobile.data.addons.ListItem
import cloud.nalet.chino.mobile.data.addons.agoText
import cloud.nalet.chino.mobile.data.addons.factSaid
import cloud.nalet.chino.mobile.data.addons.moreFact
import cloud.nalet.chino.mobile.data.addons.NumberForm
import cloud.nalet.chino.mobile.data.addons.phoneNumbers
import cloud.nalet.chino.mobile.data.addons.spokenValue
import cloud.nalet.chino.mobile.data.notices.dayText
import cloud.nalet.chino.mobile.ui.theme.ChinoBg
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder2
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoDim
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoFg2
import cloud.nalet.chino.mobile.ui.theme.ChinoHeading
import cloud.nalet.chino.mobile.ui.theme.ChinoMono
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import cloud.nalet.chino.mobile.ui.theme.ChinoSurface
import cloud.nalet.chino.mobile.ui.theme.ChinoWarning
import cloud.nalet.chino.mobile.utcOffsetMillis

/*
 * The five templates the phone draws an addon's content with (docs/chino,
 * addons in the apps, 19.6), at a phone's size, held upright and sideways:
 * cards, facts, rows, list and detail, as chino-web draws them. Each draws
 * what its content holds and nothing it wasn't given a field for. Where a
 * card or a row leads, and what an action does, are the slot's: the
 * templates hand them on.
 */

/** An action pressed, for the slot to run (19.7); [offered] says, for as long
 *  as its question shows, whether what it was pressed on still has it, [there]
 *  whether that still is at all. */
typealias OnAction = (action: ContentAction, offered: () -> Boolean, there: () -> Boolean) -> Unit

/** Whether an action is sent now: its button, or its row's menu, rests. */
typealias Busy = (ContentAction) -> Boolean

/** A fact's value: its text, or its time as a day ("28 Oct"). */
fun factValue(fact: Fact, now: Long, offset: (Long) -> Long = ::utcOffsetMillis): String =
    fact.text.ifEmpty { dayText(fact.time, now, offset) }

/** `cards`: one line of up to 20 cards, scrolling sideways, under the
 *  heading that names the addon - a group in search, a section on a title's
 *  page - its cards in the words of the library's card of that [place]. */
@Composable
fun CardsTemplate(
    addonTitle: String,
    title: String,
    items: List<Card>,
    cardWidth: Dp,
    origin: String?,
    onOpen: OnOpen?,
    headingSize: Int = 24,
    gap: Dp = 16.dp,
    place: CardPlace = CardPlace.Row,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        AddonHeading(addonTitle, title, headingSize)
        AddonCardLine(items, cardWidth, origin, onOpen, gap = gap, place = place)
    }
}

/** `facts`: lines of a label and a value under it, one under the other on a
 *  phone. Facts take no focus; a screen reader hears each as "label: value". */
@Composable
fun FactsTemplate(addonTitle: String, title: String, facts: List<Fact>, headingSize: Int = 24, now: Long = currentTimeMillis()) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        AddonHeading(addonTitle, title, headingSize)
        facts.forEach { fact ->
            val value = factValue(fact, now)
            Column(
                modifier = Modifier.clearAndSetSemantics { contentDescription = "${fact.label}: $value" },
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(fact.label, color = ChinoMuted, fontSize = 13.sp)
                Text(value, color = ChinoFg, fontSize = 14.sp)
            }
        }
    }
}

/** A titled row of cards: a page's row, a section of a page for one thing;
 *  its cards keep the [places] of the whole page (19.C20). */
@Composable
fun TitledRow(row: CardRow, cardWidth: Dp, origin: String?, onOpen: OnOpen?, places: CardPlaces) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (row.title.isNotEmpty()) {
            Text(
                row.title,
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold,
                style = ChinoHeading,
                modifier = Modifier.semantics { heading() },
            )
        }
        AddonCardLine(row.items, cardWidth, origin, onOpen, places = places)
    }
}

/** `rows`: several rows of cards, each with its title, up to six of up to
 *  20 cards each, each row scrolling sideways by itself. The page is one
 *  content: a badge in one row keeps its place in every row's cards. */
@Composable
fun RowsTemplate(rows: List<CardRow>, cardWidth: Dp, origin: String?, onOpen: OnOpen?) {
    val places = cardPlaces(rows.map { it.items })
    Column(verticalArrangement = Arrangement.spacedBy(32.dp)) {
        rows.forEach { TitledRow(it, cardWidth, origin, onOpen, places) }
    }
}

/** What a screen reader hears of a list's row: its title, then the rest -
 *  its line, its note, how many more asked, its status and how long ago, and
 *  its progress with its facts, each once as a name and a value ("more: 3").
 *  [since] says the time since the progress's last report. */
fun rowSaid(item: ListItem, ago: String, numbers: NumberForm, since: Ago = { "" }): String =
    listOf(
        item.title,
        item.line,
        item.note,
        moreFact(item.more, numbers)?.let { factSaid(it) }.orEmpty(),
        item.status?.let { statusSaid(it) }.orEmpty(),
        ago,
        item.progress?.let { spokenValue(it, numbers, since) }.orEmpty(),
    )
        .filter { it.isNotEmpty() }
        .joinToString(", ")

/** The name of a row's menu: "actions for Wing It!". */
fun actionsFor(title: String): String = "actions for $title"

/**
 * A row's menu, the design system's action menu: "actions for" and the
 * row's title, with a touch area of 48 dp; each action one item, one the
 * addon marks as a danger in the design system's danger colour. While one of
 * the row's actions is sent ([busy]) it rests: no menu opens. Opened, it
 * shows the actions there were then, whatever a read brings, and a press
 * sends the one shown - unless the row has gone ([there]). An open menu
 * closes when [closes] changes (RowKeys).
 */
@Composable
fun AddonActionMenu(
    title: String,
    actions: List<ContentAction>,
    onAction: OnAction?,
    busy: Boolean,
    closes: Int = 0,
    there: () -> Boolean = { true },
    offered: (ContentAction) -> Boolean = { true },
) {
    // Open while [closes] is what it was when the menu was opened.
    var openedAt by remember { mutableStateOf<Int?>(null) }
    var shown by remember { mutableStateOf(actions) }
    Box {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clickable(enabled = !busy, role = Role.Button) {
                    shown = actions
                    openedAt = closes
                }
                .semantics {
                    contentDescription = actionsFor(title)
                    if (busy) disabled()
                },
            contentAlignment = Alignment.Center,
        ) {
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = ChinoMuted)
            } else {
                EllipsisGlyph(ChinoMuted)
            }
        }
        DropdownMenu(
            expanded = openedAt == closes && !busy,
            onDismissRequest = { openedAt = null },
            // A window of its own: the app's root sees no tap on it.
            modifier = Modifier.personPresses().background(ChinoSurface).border(1.dp, ChinoBorder2, RectangleShape),
        ) {
            shown.forEach { a ->
                DropdownMenuItem(
                    text = {
                        Text(a.label, color = if (a.danger) ChinoWarning else ChinoFg2, fontSize = 13.sp, style = ChinoMono)
                    },
                    onClick = {
                        openedAt = null
                        onAction?.invoke(a, { offered(a) }, there)
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
    }
}

/**
 * A list's row: its picture, its title, its line and a note under them; its
 * status and how long ago under them on a phone, and its menu. At least
 * 64 dp high. The row opens what it leads to, named by its title and
 * described by the rest.
 */
@Composable
fun ListRow(
    item: ListItem,
    origin: String?,
    onOpen: OnOpen?,
    onAction: OnAction?,
    busy: Busy?,
    now: Long,
    closes: Int = 0,
    there: () -> Boolean = { true },
    offered: (ContentAction) -> Boolean = { true },
) {
    val ago = if (item.time.isNotEmpty()) agoText(item.time, now, ::utcOffsetMillis) else ""
    val since: Ago = { agoText(it, now, ::utcOffsetMillis) }
    val numbers = phoneNumbers()
    val more = moreFact(item.more, numbers)
    val open = item.open
    val opens = open != null && onOpen != null
    Column {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 64.dp)
                    .let { m -> if (opens) m.clickable(role = Role.Button) { onOpen?.invoke(open!!) } else m }
                    .clearAndSetSemantics {
                        contentDescription = rowSaid(item, ago, numbers, since)
                        if (opens) role = Role.Button
                    }
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.Top,
            ) {
                AddonPicture(item.picture, item.title, origin, Modifier.width(40.dp).height(60.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        item.title,
                        color = ChinoFg,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.line.isNotEmpty()) {
                        Text(
                            item.line,
                            color = ChinoDim,
                            fontSize = 12.sp,
                            style = ChinoMono,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    if (item.note.isNotEmpty() || more != null) {
                        // The names, and how many more asked as a fact of its
                        // own beside them: a long note shortens, the fact never.
                        Row(
                            modifier = Modifier.padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            if (item.note.isNotEmpty()) {
                                Text(
                                    item.note,
                                    color = ChinoMuted,
                                    fontSize = 13.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                            }
                            more?.let { AddonFact(it) }
                        }
                    }
                    if (item.status != null || ago.isNotEmpty()) {
                        Row(
                            modifier = Modifier.padding(top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // The time is measured first and keeps its room:
                            // a long status shortens, it never pushes the
                            // time out of the row.
                            item.status?.let { AddonStatus(it, Modifier.weight(1f, fill = false)) }
                            if (ago.isNotEmpty()) Text(ago, color = ChinoDim, fontSize = 12.sp, style = ChinoMono, maxLines = 1)
                        }
                    }
                    item.progress?.let { AddonProgress(it, since, Modifier.padding(top = 12.dp), numbers) }
                }
            }
            if (item.actions.isNotEmpty()) {
                Box(modifier = Modifier.padding(top = 8.dp)) {
                    AddonActionMenu(item.title, item.actions, onAction, busy = busy != null && item.actions.any(busy), closes, there, offered)
                }
            } else {
                Box(modifier = Modifier.width(48.dp))
            }
        }
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(ChinoBorder))
    }
}

/** `list`: rows of one thing each, up to 50. Each row is drawn under a key
 *  of its own ([RowKeys]), so that across a read its open menu and a screen
 *  reader's place stay with it while rows before it come and go (19.8). A
 *  press for a row that has gone sends nothing. */
@Composable
fun ListTemplate(items: List<ListItem>, origin: String?, onOpen: OnOpen?, onAction: OnAction?, busy: Busy?, now: Long = currentTimeMillis()) {
    val rows = remember { RowKeys() }
    val keys = remember(items) { rows.of(items) }
    DisposableEffect(rows) { onDispose { rows.clear() } }
    Column {
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(ChinoBorder))
        items.forEachIndexed { i, item ->
            val row = keys[i]
            key(row) {
                ListRow(item, origin, onOpen, onAction, busy, now, rows.closes(row), there = { rows.has(row) }, offered = { rows.offers(row, it) })
            }
        }
    }
}

/** An action's look: the design system's danger button for one the addon
 *  marks so, its emphasized one for the first, its default one else. */
enum class ButtonLook { Danger, Primary, Default }

fun buttonLook(action: ContentAction, first: Boolean): ButtonLook = when {
    action.danger -> ButtonLook.Danger
    first -> ButtonLook.Primary
    else -> ButtonLook.Default
}

/**
 * An action as a button on a page for one thing, across the page's width
 * on a phone, at least 48 dp high, in the mono face; a label too long for
 * one line takes more. While it is sent it rests, as the design system's
 * busy button: the spinner before the label, and a press sends nothing
 * (19.7).
 */
@Composable
fun AddonActionButton(
    action: ContentAction,
    look: ButtonLook,
    onAction: OnAction?,
    busy: Boolean,
    modifier: Modifier = Modifier,
    offered: () -> Boolean = { true },
) {
    val (border, fill, text) = when (look) {
        ButtonLook.Danger -> Triple(ChinoWarning, Color.Transparent, ChinoWarning)
        ButtonLook.Primary -> Triple(Color.Transparent, ChinoCloudBlue, ChinoBg)
        ButtonLook.Default -> Triple(ChinoBorder2, ChinoSurface, ChinoFg)
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .border(1.dp, border, RectangleShape)
            .background(fill)
            .clickable(enabled = !busy, role = Role.Button) { onAction?.invoke(action, offered) { true } }
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        // The spinner has a place of its own before the label, and the label
        // wraps: at a large font size it takes more lines, not less of it.
        Row(
            modifier = Modifier.padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = text,
                )
            }
            Text(
                action.label,
                color = if (busy) text.copy(alpha = 0.45f) else text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                style = ChinoMono,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** What a screen reader hears of a page for one thing's facts: each as
 *  "label: value", one after the other. */
fun factsSaid(facts: List<Fact>, now: Long, offset: (Long) -> Long = ::utcOffsetMillis): String =
    facts.joinToString(", ") { "${it.label}: ${factValue(it, now, offset)}" }

/**
 * `detail`: a page for one thing - the addon's name over it where no bar
 * names it ([byline]), a picture at a poster's size, the title, the facts in
 * one line with dots between them, the text, the status and up to three
 * actions; then up to four sections of cards. What the addon doesn't give
 * is left out. [notice] stands under the addon's name: the banner of an
 * action that failed.
 */
@Composable
fun DetailTemplate(
    addonTitle: String,
    detail: Detail,
    origin: String?,
    cardWidth: Dp,
    onOpen: OnOpen?,
    onAction: OnAction?,
    busy: Busy?,
    byline: Boolean,
    notice: (@Composable () -> Unit)? = null,
    now: Long = currentTimeMillis(),
) {
    // The actions the page has now, for a question asked on one; none once
    // the page isn't drawn any more.
    val offered = remember { mutableSetOf<String>() }
    SideEffect {
        offered.clear()
        detail.actions.forEach { offered += actionId(it) }
    }
    DisposableEffect(offered) { onDispose { offered.clear() } }
    Column {
        if (byline) {
            Text(addonTitle, color = ChinoMuted, fontSize = 13.sp, style = ChinoMono, modifier = Modifier.padding(bottom = 12.dp))
        }
        notice?.invoke()
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Bottom) {
            AddonPicture(detail.picture, detail.title, origin, Modifier.width(96.dp).aspectRatio(2f / 3f))
            Column(modifier = Modifier.weight(1f)) {
                if (detail.title.isNotEmpty()) {
                    Text(
                        detail.title,
                        color = ChinoFg,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = ChinoHeading,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                if (detail.facts.isNotEmpty()) {
                    Text(
                        detail.facts.joinToString(" · ") { factValue(it, now) },
                        color = ChinoFg2,
                        fontSize = 14.sp,
                        style = ChinoMono,
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .clearAndSetSemantics { contentDescription = factsSaid(detail.facts, now) },
                    )
                }
            }
        }
        if (detail.text.isNotEmpty()) {
            Text(detail.text, color = ChinoFg2, fontSize = 15.sp, lineHeight = 24.sp, modifier = Modifier.padding(top = 16.dp))
        }
        detail.status?.let { AddonStatus(it, Modifier.padding(top = 16.dp)) }
        detail.progress?.let { p ->
            val since: Ago = { agoText(it, now, ::utcOffsetMillis) }
            val numbers = phoneNumbers()
            // Said once as one text, by the page: the share, the amount, then
            // each fact as a name and a value.
            AddonProgress(
                p,
                since,
                Modifier.padding(top = 16.dp).clearAndSetSemantics { contentDescription = spokenValue(p, numbers, since) },
                numbers,
            )
        }
        if (detail.actions.isNotEmpty()) {
            Column(modifier = Modifier.padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                detail.actions.forEachIndexed { i, a ->
                    // Its own across a read, as a list's row is.
                    key(actionId(a)) {
                        AddonActionButton(a, buttonLook(a, i == 0), onAction, busy = busy?.invoke(a) == true, offered = { actionId(a) in offered })
                    }
                }
            }
        }
        if (detail.sections.isNotEmpty()) {
            Column(modifier = Modifier.padding(top = 40.dp), verticalArrangement = Arrangement.spacedBy(32.dp)) {
                // The sections are one content, as a page's rows are.
                val places = cardPlaces(detail.sections.map { it.items })
                detail.sections.forEach { TitledRow(it, cardWidth, origin, onOpen, places) }
            }
        }
    }
}
