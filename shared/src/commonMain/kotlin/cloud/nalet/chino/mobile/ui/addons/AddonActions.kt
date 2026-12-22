package cloud.nalet.chino.mobile.ui.addons

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.addons.ACTION_TIMEOUT_MS
import cloud.nalet.chino.mobile.data.addons.ActionOutcome
import cloud.nalet.chino.mobile.data.addons.ActionRuns
import cloud.nalet.chino.mobile.data.addons.ContentAction
import cloud.nalet.chino.mobile.data.addons.ContentPlace
import cloud.nalet.chino.mobile.data.addons.Contribution
import cloud.nalet.chino.mobile.data.addons.NOT_ANSWERED
import cloud.nalet.chino.mobile.data.addons.Renewal
import cloud.nalet.chino.mobile.data.addons.ResendEnd
import cloud.nalet.chino.mobile.data.addons.ScopeTimers
import cloud.nalet.chino.mobile.data.addons.Timers
import cloud.nalet.chino.mobile.data.addons.Toast
import cloud.nalet.chino.mobile.data.addons.Told
import cloud.nalet.chino.mobile.data.addons.Toasts
import cloud.nalet.chino.mobile.data.addons.actionBody
import cloud.nalet.chino.mobile.data.addons.actionFailed
import cloud.nalet.chino.mobile.data.addons.actionPath
import cloud.nalet.chino.mobile.data.addons.inTime
import cloud.nalet.chino.mobile.data.addons.outcomeOf
import cloud.nalet.chino.mobile.data.addons.questionOf
import cloud.nalet.chino.mobile.data.addons.resendEnd
import cloud.nalet.chino.mobile.data.addons.signedOut
import cloud.nalet.chino.mobile.data.addons.withinTime
import cloud.nalet.chino.mobile.ui.components.QuestionDialog
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder2
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoGreen
import cloud.nalet.chino.mobile.ui.theme.ChinoSurfaceHi
import cloud.nalet.chino.mobile.ui.theme.ChinoWarning
import cloud.nalet.chino.mobile.ui.theme.ChinoWarningBg
import cloud.nalet.chino.mobile.ui.theme.ChinoWarningBorder
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.TriangleAlert
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * An addon's actions on a page of a phone (docs/chino, addons in the apps,
 * 19.7, figures 19.19 and 19.20; data/addons/ContributionActions.kt): an
 * action asks first where the addon declares a question, and is sent to
 * portal-api with the bearer of the account signed in while its button
 * rests, for 15 seconds at the most. Once the addon took it, its toast shows
 * and the content is read again; where it failed, the warning banner stands
 * until an action works or the page goes. A sign-in that ran out (401) is
 * renewed, and the action sent once more with the account's first token that
 * isn't the refused one; its button rests meanwhile, and no other action
 * goes out until then. What an action comes to after the page went, or once
 * another account is signed in, settles nothing.
 */

/** Where an action failed: the banner's sentence, and the how-many-th
 *  failure it is, so that a second one is heard again. */
data class ActionFailure(val sentence: String, val at: Int)

/**
 * The actions of the page of [c], whose content is read by [reads]: what its
 * buttons and menus do ([onAction], [busy]), the question that shows
 * ([asking]), the banner ([failure]) and the toasts ([toasts]). [account]
 * is the account signed in now; [bearer] gives an account's bearer while it
 * is the one signed in - null where it has none, and it throws where the
 * sign-in service didn't answer; [send] posts an action with a bearer;
 * [renewal] renews a sign-in that ran out; [readListAgain] asks for the list
 * of contributions again. Its sends run in [scope], which outlives the page:
 * a request under way is not stopped, it may have reached the addon already.
 */
@Stable
class PageActions(
    private val c: Contribution,
    private val reads: ContentPlace,
    private val timers: Timers,
    scope: CoroutineScope,
    private val account: () -> String?,
    private val bearer: suspend (account: String) -> String?,
    private val send: suspend (path: String, body: String, bearer: String) -> ActionOutcome,
    private val renewal: suspend (account: String, refused: String) -> Renewal,
    private val readListAgain: () -> Unit,
) {
    private var resting by mutableStateOf(0)
    private val runs = ActionRuns(scope) { resting++ }

    /** The action whose question shows; null for none. */
    var asking: ContentAction? by mutableStateOf(null)
        private set

    /** Whether what that action was pressed on still offers it. */
    private var stillOffered: () -> Boolean = { true }

    /** The banner, where an action failed; null for none. */
    var failure: ActionFailure? by mutableStateOf(null)
        private set

    /** The toasts that show, the newest last. */
    var shownToasts: List<Toast> by mutableStateOf(emptyList())
        private set

    private val toasts = Toasts(timers) { shownToasts = it }

    private var failures = 0

    /** Actions whose sign-in is renewed now: until it is, a press sends
     *  nothing, so that no other goes with the token refused. */
    private var renewing = 0

    /** Whether the button of [action] rests: it is sent now. */
    fun busy(action: ContentAction): Boolean {
        resting
        return runs.busy(action)
    }

    /** A button or a menu's item pressed: asks first, or sends. Nothing where
     *  what it was pressed on has gone ([there]). A question asked holds only
     *  while the row or page still has the action ([offered]). */
    fun onAction(action: ContentAction, offered: (() -> Boolean)? = null, there: () -> Boolean = { true }) {
        if (busy(action) || renewing > 0 || !there()) return
        if (questionOf(action) != null) {
            stillOffered = offered ?: there
            asking = action
        } else {
            sendNow(action)
        }
    }

    /** The question's confirming button: nothing is sent where the action is
     *  no longer offered. */
    fun confirm() {
        val a = asking ?: return
        asking = null
        if (stillOffered()) sendNow(a)
    }

    /** What the page shows was read again: the question of an action no
     *  longer offered goes with it, and nothing is sent. */
    fun closeGoneQuestion() {
        if (asking != null && !stillOffered()) asking = null
    }

    /** The question's cancel, its close or Back. */
    fun cancel() {
        asking = null
    }

    /** The page went: nothing settles any more, and the toasts go. */
    fun stop() {
        runs.stop()
        toasts.clear()
    }

    private fun sendNow(action: ContentAction) {
        if (renewing > 0) return
        val sentFor = account() ?: return
        runs.run(action, send = { sendAs(sentFor, action) }) { outcome -> settle(sentFor, outcome) }
    }

    /** The action sent for [sentFor]: with its bearer, and once more after a
     *  renewal where its sign-in ran out. */
    private suspend fun sendAs(sentFor: String, action: ContentAction): ActionOutcome {
        val path = actionPath(c, action.key)
        val body = actionBody(action)
        val first = try {
            bearer(sentFor)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return NOT_ANSWERED
        } ?: return ActionOutcome.Dropped
        val outcome = withinTime(timers, ACTION_TIMEOUT_MS) { send(path, body, first) }
        if (!signedOut(outcome)) return outcome
        renewing++
        val renewed = try {
            inTime(timers, ACTION_TIMEOUT_MS, Renewal.NotAnswered) { renewal(sentFor, first) }
        } finally {
            renewing--
        }
        return when (val end = resendEnd(first, renewed)) {
            is ResendEnd.Send -> withinTime(timers, ACTION_TIMEOUT_MS) { send(path, body, end.bearer) }
            is ResendEnd.Fail -> ActionOutcome.Failed(refused = end.refused, status = null)
            ResendEnd.Drop -> ActionOutcome.Dropped
        }
    }

    private fun settle(sentFor: String, outcome: ActionOutcome) {
        // Another account signed in meanwhile: nothing of this one shows.
        if (account() != sentFor) return
        when (outcome) {
            is ActionOutcome.Done -> {
                failure = null
                toasts.show(outcome.toast)
                reads.readAgain()
            }
            is ActionOutcome.Failed -> {
                failure = ActionFailure(actionFailed(outcome.refused, c.addonTitle), ++failures)
                // The contribution may be gone: the list says so at its next read.
                if (outcome.status == 404) readListAgain()
            }
            ActionOutcome.Dropped -> Unit
        }
    }
}

/** The actions of the page of [c], read by [reads], for as long as the page
 *  shows: sent with the app's own calls, on [timers] where given - a test's
 *  clock - else on timers of their own, which outlive the page with the
 *  request under way. */
@Composable
fun rememberPageActions(c: Contribution, reads: ContentPlace, timers: Timers? = null): PageActions {
    val container = LocalAppContainer.current
    val actions = remember(c, reads, timers, container) { pageActionsOf(container, c, reads, timers) }
    DisposableEffect(actions) { onDispose { actions.stop() } }
    return actions
}

private fun pageActionsOf(container: AppContainer, c: Contribution, reads: ContentPlace, timers: Timers?): PageActions {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    return pageActionsOf(container, c, reads, timers ?: ScopeTimers(scope), scope)
}

private fun pageActionsOf(container: AppContainer, c: Contribution, reads: ContentPlace, timers: Timers, scope: CoroutineScope) = PageActions(
    c = c,
    reads = reads,
    timers = timers,
    scope = scope,
    account = container::accountNow,
    bearer = container::bearerWhileActive,
    send = { path, body, bearer ->
        val answer = container.contributionsHttp.action(path, body, bearer)
        outcomeOf(answer.status, answer.body)
    },
    renewal = container::renewalAfter,
    readListAgain = { container.appScope.launch { runCatching { container.contributions.read() } } },
)

/**
 * The question before an action (figure 19.19): the design system's dialog,
 * titled with the action's label, the addon's sentence, then **cancel** and
 * the action again as the confirming button - the danger button where the
 * addon marks the action so, else the emphasized one.
 */
@Composable
fun AddonQuestion(action: ContentAction, onCancel: () -> Unit, onConfirm: () -> Unit) {
    val q = questionOf(action) ?: return
    QuestionDialog(
        title = q.title,
        body = q.sentence,
        action = q.confirm,
        onAction = onConfirm,
        onDismiss = onCancel,
        dismissLabel = q.cancel,
        danger = q.danger,
    )
}

/** How long a region that says the same words again is empty first: longer
 *  than Compose on Android takes between its checks of what changed for a
 *  screen reader (100 ms), so that the words are heard again. */
internal const val SAID_AGAIN_AFTER_MS = 250L

/**
 * What a screen reader hears of [said], politely: once, as it comes, and
 * once more for a new [at] with the same words - the region is empty for a
 * moment first ([SAID_AGAIN_AFTER_MS]). "" for nothing. Posted to VoiceOver
 * as well ([announcePolitely]).
 */
@Composable
internal fun rememberHeard(said: String, at: Any?): String {
    var heard by remember { mutableStateOf("") }
    LaunchedEffect(said, at) {
        if (said.isEmpty()) {
            heard = ""
            return@LaunchedEffect
        }
        if (heard.isNotEmpty()) {
            heard = ""
            delay(SAID_AGAIN_AFTER_MS)
        }
        heard = said
        announcePolitely(said)
    }
    return heard
}

/**
 * Where an action failed (19.7, 19.12): the design system's warning banner,
 * with the app's own sentence, "That didn't work: requests didn't answer.".
 * It stands until the person leaves the page or an action works. Its region
 * is there before the banner, so a screen reader hears it politely, with
 * "warning:" before it, once for each failure.
 */
@Composable
fun AddonWarning(failure: ActionFailure?, modifier: Modifier = Modifier) {
    val heard = rememberHeard(failure?.let { "warning: ${it.sentence}" }.orEmpty(), failure?.at)
    Box(
        modifier = modifier.clearAndSetSemantics {
            liveRegion = LiveRegionMode.Polite
            if (heard.isNotEmpty()) contentDescription = heard
        },
    ) {
        val f = failure ?: return@Box
        Row(
            modifier = Modifier
                .padding(bottom = 24.dp)
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .background(ChinoWarningBg)
                .border(1.dp, ChinoWarningBorder, RectangleShape),
        ) {
            Box(modifier = Modifier.width(3.dp).fillMaxHeight().background(ChinoWarning))
            Icon(
                imageVector = Lucide.TriangleAlert,
                contentDescription = null,
                tint = ChinoWarning,
                modifier = Modifier.padding(start = 13.dp, top = 15.dp).size(14.dp),
            )
            Text(
                f.sentence,
                color = ChinoFg,
                fontSize = 13.sp,
                lineHeight = 20.sp,
                modifier = Modifier.weight(1f).padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 12.dp),
            )
        }
    }
}

/**
 * What a read again changed on a page (19.8): a row's or the page's new step,
 * or the end of a progress ([told]), said politely, once each time. It draws
 * nothing and takes no focus; its region is there before anything is told,
 * one dp square, as a region of no size is none to a screen reader.
 */
@Composable
fun AddonTold(told: Told?, modifier: Modifier = Modifier) {
    val heard = rememberHeard(told?.said.orEmpty(), told?.at)
    Box(
        modifier = modifier.size(1.dp).clearAndSetSemantics {
            liveRegion = LiveRegionMode.Polite
            if (heard.isNotEmpty()) contentDescription = heard
        },
    )
}

/**
 * Where an action's toast appears (figure 19.20): the design system's
 * toaster, at the foot of the page in the middle, above the tabs, three at
 * the most, the newest last; each leaves by itself after five seconds.
 * Nothing in it takes the focus. Its region is there before the first
 * toast, so a screen reader hears each politely, once, as it comes, and
 * finds the newest there.
 */
@Composable
fun AddonToaster(toasts: List<Toast>, modifier: Modifier = Modifier) {
    val newest = toasts.lastOrNull()
    val heard = rememberHeard(newest?.text.orEmpty(), newest?.id)
    Column(
        modifier = modifier.clearAndSetSemantics {
            liveRegion = LiveRegionMode.Polite
            if (heard.isNotEmpty()) contentDescription = heard
        },
    ) {
        if (toasts.isEmpty()) return@Column
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            toasts.forEach { t ->
                key(t.id) {
                    Row(
                        modifier = Modifier
                            .height(IntrinsicSize.Min)
                            .background(ChinoSurfaceHi)
                            .border(1.dp, ChinoBorder2, RectangleShape),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(modifier = Modifier.width(3.dp).fillMaxHeight().background(ChinoGreen))
                        Icon(
                            imageVector = Lucide.Check,
                            contentDescription = null,
                            tint = ChinoGreen,
                            modifier = Modifier.padding(start = 12.dp).size(12.dp),
                        )
                        Text(
                            t.text,
                            color = ChinoFg,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            modifier = Modifier.padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                        )
                    }
                }
            }
        }
    }
}
