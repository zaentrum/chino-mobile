package cloud.nalet.chino.mobile.ui.addons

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
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.addons.ContributionContent
import cloud.nalet.chino.mobile.data.addons.ContentPlace
import cloud.nalet.chino.mobile.data.addons.Contribution
import cloud.nalet.chino.mobile.data.addons.Place
import cloud.nalet.chino.mobile.data.addons.ScopeTimers
import cloud.nalet.chino.mobile.data.addons.Shown
import cloud.nalet.chino.mobile.data.addons.Template
import cloud.nalet.chino.mobile.data.addons.cardsShown
import cloud.nalet.chino.mobile.data.addons.contentPath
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
 * [contribution] in its [place], with the [values] the place hands over:
 * `words`, `title`, or an open's values. [onCount] hears how many cards the
 * place shows, 0 while it shows none - a group's count, which search says
 * to a screen reader; [onGone] that the contribution is no longer there for
 * the person (a page goes back one step). On a phone a page's own name is in
 * the bar above it, so a page for one thing has no byline of its own.
 */
@Composable
fun AddonContent(
    contribution: Contribution,
    place: Place,
    values: Map<String, String> = emptyMap(),
    cardWidth: Dp = 128.dp,
    cardGap: Dp = 16.dp,
    headingSize: Int = 24,
    onOpen: OnOpen? = null,
    onAction: OnAction? = null,
    busy: Busy? = null,
    onCount: ((Int) -> Unit)? = null,
    onGone: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val accountId by container.accountStore.activeAccountId.collectAsState(initial = null)
    val accountNow by rememberUpdatedState(accountId)
    // One read for one address: the template, the addon, the key and the
    // values, for the account signed in.
    val address = "${contribution.template.wire} ${contentPath(contribution, values)}"
    val reads = remember(address, accountId) {
        ContentPlace(
            scope = scope,
            timers = ScopeTimers(scope),
            place = place,
            addonTitle = contribution.addonTitle,
            account = { accountNow },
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
    DisposableEffect(reads) {
        reads.open()
        onDispose { reads.close() }
    }
    val shown by reads.shown.collectAsState()
    val count = cardsShown(shown)
    LaunchedEffect(count) { onCount?.invoke(count) }
    LaunchedEffect(shown is Shown.Gone) { if (shown is Shown.Gone) onGone?.invoke() }
    val origin = remember(container) { container.picturesOrigin() }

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
            is Shown.Failed -> AddonFailed(s.reason, onRetry = { reads.retry() })
            is Shown.Drawn -> when (val content = s.content) {
                is ContributionContent.Cards -> CardsTemplate(
                    addonTitle = contribution.addonTitle,
                    title = contribution.title,
                    items = content.items,
                    cardWidth = cardWidth,
                    origin = origin,
                    onOpen = onOpen,
                    headingSize = headingSize,
                    gap = cardGap,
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
                )
            }
        }
    }
}
