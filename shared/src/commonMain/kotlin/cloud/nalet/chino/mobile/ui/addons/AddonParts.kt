package cloud.nalet.chino.mobile.ui.addons

import cloud.nalet.chino.mobile.ui.components.CardPlace
import cloud.nalet.chino.mobile.ui.components.cardWords
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.nalet.chino.mobile.data.auth.RenewalPauses
import cloud.nalet.chino.mobile.data.addons.Ago
import cloud.nalet.chino.mobile.data.addons.Badge
import cloud.nalet.chino.mobile.data.addons.BadgePlace
import cloud.nalet.chino.mobile.data.addons.CardPlaces
import cloud.nalet.chino.mobile.data.addons.OWN_PLACES
import cloud.nalet.chino.mobile.data.addons.cardFace
import cloud.nalet.chino.mobile.data.addons.cardPlaces
import cloud.nalet.chino.mobile.data.addons.COULDNT_LOAD_PAGE
import cloud.nalet.chino.mobile.data.addons.Card
import cloud.nalet.chino.mobile.data.addons.HEADING_DOT
import cloud.nalet.chino.mobile.data.addons.ContentOpen
import cloud.nalet.chino.mobile.data.addons.NOTHING_HERE_YET
import cloud.nalet.chino.mobile.data.addons.NumberForm
import cloud.nalet.chino.mobile.data.addons.phoneNumbers
import cloud.nalet.chino.mobile.data.addons.Progress
import cloud.nalet.chino.mobile.data.addons.ProgressFact
import cloud.nalet.chino.mobile.data.addons.ProgressState
import cloud.nalet.chino.mobile.data.addons.StatusState
import cloud.nalet.chino.mobile.data.addons.Status
import cloud.nalet.chino.mobile.data.addons.Tone
import cloud.nalet.chino.mobile.data.addons.drawsSomething
import cloud.nalet.chino.mobile.data.addons.progressFacts
import cloud.nalet.chino.mobile.data.addons.progressLook
import cloud.nalet.chino.mobile.data.addons.valueLine
import cloud.nalet.chino.mobile.ui.theme.ArtworkPlaceholder
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder2
import cloud.nalet.chino.mobile.ui.theme.ChinoBorderControl
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoDim
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoFg2
import cloud.nalet.chino.mobile.ui.theme.ChinoGreen
import cloud.nalet.chino.mobile.ui.theme.ChinoHeading
import cloud.nalet.chino.mobile.ui.theme.ChinoMono
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import cloud.nalet.chino.mobile.ui.theme.ChinoRed
import cloud.nalet.chino.mobile.ui.theme.ChinoSurface
import cloud.nalet.chino.mobile.ui.theme.ChinoSurfaceHi
import cloud.nalet.chino.mobile.ui.theme.ChinoWarning
import coil3.compose.LocalPlatformContext
import coil3.compose.SubcomposeAsyncImage

/*
 * The parts an addon's templates are drawn with on a phone (docs/chino,
 * addons in the apps, 19.5 and 19.6): the heading that names the addon,
 * chino's own card and row, the design system's badge, status and empty
 * states, as chino-web draws them. Every text an addon wrote is shown as it
 * wrote it, as text; every size of a text in sp, so it follows the phone's
 * text size; every touch target at least 48 dp.
 */

/** Where a card or a row leads, for the slot to say. */
typealias OnOpen = (ContentOpen) -> Unit

/** The text "Loading", as a screen reader hears a page that loads. */
const val LOADING_NAME = "Loading"

/** The heading's words: "requests · not in the library". */
fun headingText(addonTitle: String, title: String): String = "$addonTitle$HEADING_DOT$title"

/**
 * The heading an addon's content stands under: the addon's name, quieter,
 * a dot, then the contribution's title - in the heading face, at [size]: a
 * row's (24 sp) on a title's page, cast and crew's (18 sp) in search.
 */
@Composable
fun AddonHeading(addonTitle: String, title: String, size: Int = 24, modifier: Modifier = Modifier) {
    Text(
        text = buildAnnotatedString {
            withStyle(SpanStyle(color = ChinoMuted, fontWeight = FontWeight.Medium)) {
                append(addonTitle)
                append(HEADING_DOT)
            }
            append(title)
        },
        color = Color.White,
        fontSize = size.sp,
        fontWeight = FontWeight.SemiBold,
        style = ChinoHeading,
        modifier = modifier.semantics { heading() },
    )
}

/** A badge's colours, of the design system's tones: border, fill, text. */
private fun toneColors(tone: Tone): Triple<Color, Color, Color> = when (tone) {
    Tone.Neutral -> Triple(ChinoBorder2, ChinoSurfaceHi, ChinoMuted)
    Tone.Blue -> Triple(Color(0xFF3F6697), Color(0xFF162333), ChinoCloudBlue)
    Tone.Green -> Triple(Color(0xFF2C6342), Color(0xFF11221C), ChinoGreen)
    Tone.Amber -> Triple(Color(0xFF846B3B), Color(0xFF28241A), ChinoWarning)
}

/** A badge, in the design system's tones: square, in the mono face. */
@Composable
fun AddonBadge(badge: Badge, modifier: Modifier = Modifier) {
    val (border, fill, text) = toneColors(badge.tone)
    Box(
        modifier = modifier
            .heightIn(min = 20.dp)
            .border(1.dp, border, RectangleShape)
            .background(fill)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(badge.text, color = text, fontSize = 11.sp, style = ChinoMono, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A status's colours, of the design system's states: border, fill, text. */
private fun stateColors(state: StatusState): Triple<Color, Color, Color> = when (state) {
    StatusState.Neutral -> Triple(Color(0xFF2A3142), Color(0xFF161B26), Color(0xFFAEB8C2))
    StatusState.Information -> Triple(Color(0xFF3F6697), Color(0xFF15202E), Color(0xFF58A6FF))
    StatusState.Success -> Triple(Color(0xFF2C6342), Color(0xFF101F1B), Color(0xFF2EA043))
    StatusState.Warning -> Triple(Color(0xFF846B3B), Color(0xFF24211A), Color(0xFFF2B233))
    StatusState.Error -> Triple(Color(0xFF873F45), Color(0xFF25171C), Color(0xFFF85149))
}

/** What a screen reader hears of a status: its text, and the state first
 *  for a warning or an error - "warning: waiting". */
fun statusSaid(status: Status): String = when (status.state) {
    StatusState.Warning -> "warning: ${status.text}"
    StatusState.Error -> "error: ${status.text}"
    else -> status.text
}

/** A status's glyph, as the design system draws it in 12 units. */
private fun DrawScope.stateGlyph(state: StatusState, color: Color) {
    val u = size.width / 12f
    val stroke = Stroke(width = 1.5f * u, cap = StrokeCap.Square)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float, width: Float = 1.5f) =
        drawLine(color, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), strokeWidth = width * u, cap = StrokeCap.Square)
    when (state) {
        StatusState.Success -> drawPath(
            Path().apply {
                moveTo(2f * u, 6.5f * u)
                lineTo(4.75f * u, 9.25f * u)
                lineTo(10f * u, 3f * u)
            },
            color,
            style = stroke,
        )
        StatusState.Information -> {
            line(6f, 5.5f, 6f, 10f)
            line(6f, 2.25f, 6f, 2.75f, 1.75f)
        }
        StatusState.Warning -> {
            drawPath(
                Path().apply {
                    moveTo(6f * u, 1.5f * u)
                    lineTo(11f * u, 10.5f * u)
                    lineTo(1f * u, 10.5f * u)
                    close()
                },
                color,
                style = Stroke(width = 1.25f * u),
            )
            line(6f, 5f, 6f, 7f, 1.25f)
            line(6f, 8.75f, 6f, 9f, 1.25f)
        }
        StatusState.Error -> {
            line(2.75f, 2.75f, 9.25f, 9.25f)
            line(9.25f, 2.75f, 2.75f, 9.25f)
        }
        StatusState.Neutral -> line(3f, 6f, 9f, 6f)
    }
}

/** A status, the design system's chip: its state's colours and glyph, and
 *  for a warning or an error the state said to a screen reader. */
@Composable
fun AddonStatus(status: Status, modifier: Modifier = Modifier) {
    val (border, fill, text) = stateColors(status.state)
    Row(
        modifier = modifier
            .heightIn(min = 20.dp)
            .border(1.dp, border, RectangleShape)
            .background(fill)
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .clearAndSetSemantics { contentDescription = statusSaid(status) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(modifier = Modifier.size(12.dp)) { stateGlyph(status.state, text) }
        Text(status.text, color = text, fontSize = 11.sp, style = ChinoMono, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The bar's colour by its state, the design system's: on its way
 *  state-information, waiting state-neutral, failed state-error. */
private fun barColor(state: ProgressState): Color = when (state) {
    ProgressState.Active -> ChinoCloudBlue
    ProgressState.Waiting -> ChinoMuted
    ProgressState.Failed -> ChinoRed
}

/**
 * A progress (19.C21): the design system's progress bar - a track 4 dp high
 * and square, the part done at the share in its state's colour - and under
 * it, 8 dp apart, the value line the app writes, in the mono face at 12 sp.
 * Where the share isn't known there is no bar: the small loader before the
 * value line while it is on its way, the value line alone while it waits or
 * failed. Then its facts, each a label and a value of its own. A progress
 * that draws nothing leaves out its facts too. It takes no focus and says
 * nothing of its own: its row or its page says it, once ([spokenValue]).
 */
@Composable
fun AddonProgress(progress: Progress, ago: Ago, modifier: Modifier = Modifier, numbers: NumberForm = phoneNumbers()) {
    if (!drawsSomething(progress, numbers)) return
    val look = progressLook(progress)
    val line = valueLine(progress, numbers)
    val facts = progressFacts(progress, numbers, ago)
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (look.bar) {
            Box(modifier = Modifier.fillMaxWidth().height(4.dp).background(ChinoBorder2)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth((look.share / 100.0).toFloat().coerceIn(0f, 1f))
                        .height(4.dp)
                        .background(barColor(look.state)),
                )
            }
        }
        if (line.isNotEmpty() || look.loader) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                if (look.loader) {
                    CircularProgressIndicator(modifier = Modifier.padding(top = 1.dp).size(12.dp), strokeWidth = 1.5.dp, color = ChinoCloudBlue)
                }
                // English words with numbers in the person's language: read
                // from left to right whatever the numbers are, or an Arabic
                // percent sign's mark turns the line round.
                if (line.isNotEmpty()) {
                    Text(line, color = ChinoFg, fontSize = 12.sp, lineHeight = 17.sp, style = ChinoMono.copy(textDirection = TextDirection.Ltr))
                }
            }
        }
        if (facts.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                facts.forEach { AddonFact(it) }
            }
        }
    }
}

/** A fact of a row or a progress: its label, quieter, then its value. It
 *  takes no focus; where it is read, the row or the page says it as a name
 *  and a value ([factSaid]). */
@Composable
fun AddonFact(fact: ProgressFact, modifier: Modifier = Modifier) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
        Text(fact.label, color = ChinoDim, fontSize = 12.sp, style = ChinoMono, maxLines = 1)
        Text(fact.value, color = ChinoFg, fontSize = 12.sp, style = ChinoMono, maxLines = 1)
    }
}

/**
 * A picture, two wide and three high: the sealed address on the server's
 * [origin], else the stand-in for a title without artwork, as for one that
 * doesn't load. It says nothing to a screen reader: the title beside it
 * names the thing.
 */
@Composable
fun AddonPicture(picture: String, title: String, origin: String?, modifier: Modifier = Modifier) {
    if (picture.isEmpty() || origin == null) {
        ArtworkPlaceholder(title = title, modifier = modifier)
        return
    }
    // Through a loader of its own that keeps nothing on disk (AddonPictures).
    val context = LocalPlatformContext.current
    val loader = remember(context) { AddonPictures.loader(context) }
    val request = remember(context, origin, picture) { AddonPictures.request(context, origin + picture) }
    SubcomposeAsyncImage(
        model = request,
        imageLoader = loader,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier,
        error = { ArtworkPlaceholder(title = title, modifier = Modifier.fillMaxSize()) },
    )
}

/** What a screen reader hears of a card: its title, then its line and its
 *  badge - named by its title and described by the rest. */
fun cardSaid(card: Card): String = listOf(card.title, card.line, card.badge?.text.orEmpty()).filter { it.isNotEmpty() }.joinToString(", ")

/**
 * A card: chino's own, at the size of the library's posters - the picture,
 * the title on one line and the line under it, in the faces a library card
 * has - with the badge on a line of its own. No status marks and no menu.
 * One that opens something is a button; one that opens nothing isn't.
 *
 * The cards of one content are one size (19.C20): a card keeps its line's
 * place where it has none, and a badge's where [places] says another card of
 * its content has one.
 */
@Composable
fun AddonCard(
    card: Card,
    width: Dp,
    origin: String?,
    onOpen: OnOpen?,
    modifier: Modifier = Modifier,
    places: CardPlaces = OWN_PLACES,
    place: CardPlace = CardPlace.Row,
) {
    val face = cardFace(card, places)
    // The words of the library's card of its place (19.C20).
    val words = cardWords(place)
    val open = card.open
    val opens = open != null && onOpen != null
    Column(
        modifier = modifier
            .width(width)
            .clip(RectangleShape)
            .background(ChinoSurface)
            .let { m -> if (opens) m.clickable(role = Role.Button) { onOpen?.invoke(open!!) } else m }
            .clearAndSetSemantics { contentDescription = cardSaid(card) },
    ) {
        AddonPicture(card.picture, card.title, origin, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
        Column(
            modifier = Modifier.heightIn(min = words.minHeight).padding(words.padding),
            verticalArrangement = Arrangement.spacedBy(words.gap),
        ) {
            Text(
                text = card.title,
                color = ChinoFg2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = words.title,
            )
            // Its line, or the line's place, empty.
            Text(face.line, color = ChinoMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, style = words.line)
            when (face.badge) {
                BadgePlace.Shown -> AddonBadge(card.badge!!, Modifier.padding(top = 4.dp))
                // A badge's place, as high as one, and nothing in it.
                BadgePlace.Kept -> AddonBadge(Badge("", Tone.Neutral), Modifier.padding(top = 4.dp).alpha(0f))
                BadgePlace.None -> Unit
            }
        }
    }
}

/**
 * One line of cards, scrolling sideways, as chino's own rows hold them: up
 * to 20, at [cardWidth], [gap] apart, starting at [start] from the screen's
 * edge as the rows around it do. Every card keeps the [places] of its
 * content: the line's own cards' where they are left out; its words are the
 * library card's of its [place].
 */
@Composable
fun AddonCardLine(
    items: List<Card>,
    cardWidth: Dp,
    origin: String?,
    onOpen: OnOpen?,
    gap: Dp = 16.dp,
    padding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
    places: CardPlaces? = null,
    place: CardPlace = CardPlace.Row,
) {
    val kept = places ?: cardPlaces(listOf(items))
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = padding,
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        itemsIndexed(items) { _, card -> AddonCard(card, cardWidth, origin, onOpen, places = kept, place = place) }
    }
}

// ─── the states of a page (19.12) ────────────────────────────────────────────

/** The design system's empty-state illustration, of the nothing-yet kind or
 *  of the error kind, drawn in its 160 by 120 units. */
@Composable
private fun Illustration(error: Boolean) {
    Canvas(modifier = Modifier.width(160.dp).height(120.dp)) {
        val u = size.width / 160f
        val frame = ChinoBorderControl
        val soft = ChinoBorder2
        val accent = if (error) ChinoRed else ChinoCloudBlue
        val w = 1.5f * u
        fun rect(x: Float, y: Float, rw: Float, rh: Float, c: Color) =
            drawRect(c, Offset(x * u, y * u), Size(rw * u, rh * u), style = Stroke(width = w))
        fun line(x1: Float, y1: Float, x2: Float, y2: Float, c: Color) =
            drawLine(c, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), strokeWidth = w, cap = StrokeCap.Square)
        rect(24.75f, 18.75f, 110.5f, 82.5f, frame)
        line(24.75f, 30.75f, 135.25f, 30.75f, frame)
        line(31f, 24.75f, 35f, 24.75f, soft)
        line(39f, 24.75f, 43f, 24.75f, soft)
        line(47f, 24.75f, 51f, 24.75f, soft)
        if (error) {
            line(36f, 66f, 64f, 66f, frame)
            line(96f, 66f, 124f, 66f, frame)
            rect(64.75f, 60.75f, 10.5f, 10.5f, accent)
            rect(84.75f, 60.75f, 10.5f, 10.5f, accent)
            line(77f, 50f, 80f, 56f, soft)
            line(83f, 50f, 80f, 56f, soft)
        } else {
            line(42f, 52f, 52f, 60f, accent)
            line(52f, 60f, 42f, 68f, accent)
            line(58f, 68.25f, 72f, 68.25f, soft)
        }
    }
}

@Composable
private fun StateBlock(error: Boolean, title: String, content: @Composable () -> Unit = {}) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Illustration(error)
        Spacer(Modifier.height(16.dp))
        Text(
            text = title,
            color = ChinoFg,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            style = ChinoHeading,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        content()
    }
}

/** The design system's empty state of the nothing-yet kind: its
 *  illustration and [title], nothing under it. */
@Composable
fun NothingYet(title: String) {
    StateBlock(error = false, title = title)
}

/** A list with nothing in it, or a page all of whose rows are left out:
 *  "nothing here yet", and the addon's sentence where it declares one. */
@Composable
fun AddonEmpty(sentence: String) {
    StateBlock(error = false, title = NOTHING_HERE_YET) {
        if (sentence.isNotEmpty()) {
            Text(
                sentence,
                color = ChinoMuted,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 420.dp).padding(top = 8.dp),
            )
        }
    }
}

/** "try again", as every couldn't-load of the app says it. */
const val TRY_AGAIN = "try again"

/** A page that couldn't load: "couldn't load this page", why, and "try
 *  again", which asks the server again. */
@Composable
fun AddonFailed(reason: String, onRetry: () -> Unit) {
    StateBlock(error = true, title = COULDNT_LOAD_PAGE) {
        Text(
            reason,
            color = ChinoMuted,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 420.dp).padding(top = 8.dp),
        )
        Box(
            modifier = Modifier
                .padding(top = 20.dp)
                .heightIn(min = 48.dp)
                .border(1.dp, ChinoBorder2, RectangleShape)
                .background(ChinoSurface)
                .clickable(role = Role.Button) {
                    RenewalPauses.personPressed()
                    onRetry()
                }
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(TRY_AGAIN, color = ChinoFg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, style = ChinoMono)
        }
    }
}

/** A grey block of what loads. */
@Composable
private fun Block(modifier: Modifier) {
    Box(modifier = modifier.background(ChinoSurfaceHi))
}

@Composable
private fun BlockCards(cardWidth: Dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(vertical = 12.dp)) {
        repeat(8) {
            Column(modifier = Modifier.width(cardWidth)) {
                Block(Modifier.fillMaxWidth().aspectRatio(2f / 3f))
                Block(Modifier.padding(top = 12.dp).height(16.dp).fillMaxWidth(0.75f))
                Block(Modifier.padding(top = 8.dp).height(12.dp).fillMaxWidth(0.33f))
            }
        }
    }
}

/** What loads, for the blocks' shape. */
enum class BlocksOf { Rows, List, Detail }

/**
 * A page loading, after its first 0.4 seconds: grey blocks in the shape of
 * what loads - rows of cards, a list's rows, or a page for one thing - as the
 * design system's loading and progress has it. A screen reader hears
 * "Loading".
 */
@Composable
fun AddonBlocks(of: BlocksOf, cardWidth: Dp = 128.dp) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clearAndSetSemantics {
                contentDescription = LOADING_NAME
                liveRegion = LiveRegionMode.Polite
            },
    ) {
        when (of) {
            BlocksOf.Rows -> repeat(2) {
                Column(modifier = Modifier.padding(bottom = 32.dp)) {
                    Block(Modifier.height(24.dp).width(224.dp))
                    Spacer(Modifier.height(16.dp))
                    BlockCards(cardWidth)
                }
            }
            BlocksOf.List -> {
                Box(Modifier.fillMaxWidth().height(1.dp).background(ChinoBorder))
                repeat(4) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Block(Modifier.width(40.dp).height(60.dp))
                        Column(modifier = Modifier.padding(top = 4.dp)) {
                            Block(Modifier.height(16.dp).width(192.dp))
                            Block(Modifier.padding(top = 8.dp).height(12.dp).width(64.dp))
                            Block(Modifier.padding(top = 8.dp).height(12.dp).width(240.dp))
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(ChinoBorder))
                }
            }
            BlocksOf.Detail -> {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Bottom) {
                    Block(Modifier.width(96.dp).aspectRatio(2f / 3f))
                    Column(modifier = Modifier.weight(1f)) {
                        Block(Modifier.height(32.dp).fillMaxWidth(0.66f))
                        Block(Modifier.padding(top = 12.dp).height(16.dp).fillMaxWidth(0.5f))
                    }
                }
                Spacer(Modifier.height(40.dp))
                Block(Modifier.height(24.dp).width(224.dp))
                Spacer(Modifier.height(16.dp))
                BlockCards(cardWidth)
            }
        }
    }
}

/** The design system's action menu's trigger: three squares. */
@Composable
internal fun EllipsisGlyph(color: Color) {
    Canvas(modifier = Modifier.size(16.dp)) {
        val u = size.width / 16f
        listOf(2f, 6.75f, 11.5f).forEach { x ->
            drawRect(color, Offset(x * u, 7f * u), Size(2.5f * u, 2.5f * u))
        }
    }
}

/** The dim colour of a list row's line and time. */
internal val LineColor = ChinoDim
