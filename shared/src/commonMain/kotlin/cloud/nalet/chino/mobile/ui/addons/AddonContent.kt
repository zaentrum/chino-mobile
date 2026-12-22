package cloud.nalet.chino.mobile.ui.addons

import cloud.nalet.chino.mobile.ui.components.CardPlace
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.addons.ContributionContent
import cloud.nalet.chino.mobile.data.addons.ContentPlace
import cloud.nalet.chino.mobile.data.addons.Contribution
import cloud.nalet.chino.mobile.data.addons.Place
import cloud.nalet.chino.mobile.data.addons.ScopeTimers
import cloud.nalet.chino.mobile.data.addons.Shown
import cloud.nalet.chino.mobile.data.addons.Template
import cloud.nalet.chino.mobile.data.addons.Timers
import cloud.nalet.chino.mobile.data.addons.contentPath
import cloud.nalet.chino.mobile.data.addons.phoneNumbers
import cloud.nalet.chino.mobile.data.addons.reachableOpens
import cloud.nalet.chino.mobile.data.addons.readContent
import cloud.nalet.chino.mobile.data.addons.serverOrigin

/*
 * A contribution in its place on a phone (docs/chino, addons in the apps,
 * 19.5 and 19.12): its content asked for when the place opens, drawn with
 * its template, in the state the read is in. A group in search and a section
 * on a title's page show nothing until they have something; a page shows
 * nothing for 0.4 seconds, then grey blocks, then its content, "nothing here
 * yet" or "couldn't load this page". Asked with the bearer of the account
 * signed in, for as long as the place shows and no longer.
 */

/** The server's origin, where a content's sealed pictures are. */
internal fun AppContainer.picturesOrigin(): String? = serverOrigin(config.apiBaseUrl)

/**
 * The read of [contribution] for its [place], with the [values] the place
 * hands over - `words`, `title`, or an open's values - asked when it enters
 * the composition and stopped when it leaves: for as long as the place
 * shows, and again for other values or another account. Held where the
 * place is, so a group in search keeps its answer while the grid scrolls it
 * out of sight and back. Its timers are [timers] where given - a test's
 * clock - else the place's own.
 */
@Composable
fun rememberContentPlace(
    contribution: Contribution,
    place: Place,
    values: Map<String, String> = emptyMap(),
    timers: Timers? = null,
): ContentPlace {
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val accountId by container.accountStore.activeAccountId.collectAsState(initial = null)
    val accountNow by rememberUpdatedState(accountId)
    // One read for one address: the template, the addon, the key and the
    // values, on the server connected, for the account signed in.
    val address = "${contribution.template.wire} ${contentPath(contribution, values)}"
    val reads = remember(container, address, accountId) {
        ContentPlace(
            scope = scope,
            timers = timers ?: ScopeTimers(scope),
            place = place,
            addonTitle = contribution.addonTitle,
            account = { accountNow },
            numbers = ::phoneNumbers,
            read = { account ->
                readContent(
                    bearer = { container.bearerWhileActive(account) },
                    fetch = { path, bearer -> container.contributionsHttp.content(path, bearer) },
                    c = contribution,
                    values = values,
                )
            },
        )
    }
    // Front or behind is all the platform says; the place decides what is
    // read again, and when (19.8).
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(reads) {
        // Opened in front: said before it asks. The lifecycle's own word
        // comes a turn later, and a first answer already in by then would
        // be read at once a second time, as on a return to the front.
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) reads.seen(true)
        reads.open()
        onDispose { reads.close() }
    }
    LaunchedEffect(reads, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            reads.seen(true)
            try {
                awaitCancellation()
            } finally {
                reads.seen(false)
            }
        }
    }
    return reads
}

/**
 * [contribution] in its [place], with the [values] the place hands over
 * ([rememberContentPlace]). [onGone] hears that the contribution is no
 * longer there for the person (a page goes back one step).
 */
@Composable
fun AddonContent(
    contribution: Contribution,
    place: Place,
    values: Map<String, String> = emptyMap(),
    cardWidth: Dp = 128.dp,
    cardGap: Dp = 16.dp,
    headingSize: Int = 24,
    opens: AddonOpens? = null,
    onAction: OnAction? = null,
    busy: Busy? = null,
    onGone: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val reads = rememberContentPlace(contribution, place, values)
    val shown by reads.shown.collectAsState()
    LaunchedEffect(shown is Shown.Gone) { if (shown is Shown.Gone) onGone?.invoke() }
    AddonShown(contribution, shown, onRetry = reads::retry, cardWidth, cardGap, headingSize, opens, onAction, busy, modifier = modifier)
}

/**
 * What [contribution]'s place shows ([shown]), drawn with its template, in
 * its state. On a phone a page's own name is in the bar above it, so a page
 * for one thing has no byline of its own. With [opens], a card or a row
 * opens where its open leads, and one whose open leads nowhere is drawn as
 * one without an open; without, nothing opens. [notice] stands under a
 * page for one thing's name: the banner of an action that failed.
 */
@Composable
fun AddonShown(
    contribution: Contribution,
    shown: Shown,
    onRetry: () -> Unit,
    cardWidth: Dp = 128.dp,
    cardGap: Dp = 16.dp,
    headingSize: Int = 24,
    opens: AddonOpens? = null,
    onAction: OnAction? = null,
    busy: Busy? = null,
    notice: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** Where its cards stand: their words are the library card's there. */
    place: CardPlace = CardPlace.Row,
) {
    val container = LocalAppContainer.current
    val origin = remember(container) { container.picturesOrigin() }
    val onOpen: OnOpen? = opens?.onOpen

    Column(modifier = modifier) {
        when (val s = shown) {
            Shown.Nothing, Shown.Gone -> Unit
            Shown.Blocks -> AddonBlocks(
                of = when (contribution.template) {
                    Template.List -> BlocksOf.List
                    Template.Detail -> BlocksOf.Detail
                    else -> BlocksOf.Rows
                },
                cardWidth = cardWidth,
            )
            is Shown.Empty -> AddonEmpty(s.sentence)
            is Shown.Failed -> AddonFailed(s.reason, onRetry = onRetry)
            is Shown.Drawn -> when (val content = opens?.let { o -> reachableOpens(s.content, o.leads) } ?: s.content) {
                is ContributionContent.Cards -> CardsTemplate(
                    addonTitle = contribution.addonTitle,
                    title = contribution.title,
                    items = content.items,
                    cardWidth = cardWidth,
                    origin = origin,
                    onOpen = onOpen,
                    headingSize = headingSize,
                    gap = cardGap,
                    place = place,
                )
                is ContributionContent.Facts -> FactsTemplate(contribution.addonTitle, contribution.title, content.facts, headingSize)
                is ContributionContent.Rows -> RowsTemplate(content.rows, cardWidth, origin, onOpen)
                is ContributionContent.ListOf -> ListTemplate(content.items, origin, onOpen, onAction, busy)
                is ContributionContent.OneThing -> DetailTemplate(
                    addonTitle = contribution.addonTitle,
                    detail = content.detail,
                    origin = origin,
                    cardWidth = cardWidth,
                    onOpen = onOpen,
                    onAction = onAction,
                    busy = busy,
                    byline = false,
                    notice = notice,
                )
            }
        }
    }
}
