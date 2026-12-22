package cloud.nalet.chino.mobile.ui.addons

import cloud.nalet.chino.mobile.data.addons.ACTION_TIMEOUT_MS
import cloud.nalet.chino.mobile.data.addons.ActionOutcome
import cloud.nalet.chino.mobile.data.addons.ContentAction
import cloud.nalet.chino.mobile.data.addons.ContentPlace
import cloud.nalet.chino.mobile.data.addons.ContentRead
import cloud.nalet.chino.mobile.data.addons.Contribution
import cloud.nalet.chino.mobile.data.addons.HandClock
import cloud.nalet.chino.mobile.data.addons.NOT_ANSWERED
import cloud.nalet.chino.mobile.data.addons.Place
import cloud.nalet.chino.mobile.data.addons.Renewal
import cloud.nalet.chino.mobile.data.addons.Slot
import cloud.nalet.chino.mobile.data.addons.TOAST_MS
import cloud.nalet.chino.mobile.data.addons.Template
import cloud.nalet.chino.mobile.data.addons.outcomeOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 19.C15: an addon's actions on a page of a phone (19.7), as chino-web's
 * useContributionActions has them, on a clock moved by hand: the question
 * first, the button resting while it is sent, the toast and the content read
 * again, the banner, a sign-in that ran out renewed and the action sent once
 * more with another token, and nothing settled for another account or after
 * the page went.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PageActionsTest {
    private val c = Contribution("sample", "Sample addon", "kept", Slot.Page, Template.List, "kept", "list-video")

    private fun action(id: Int = 8, confirm: String = "") =
        ContentAction("let-go", "let go", mapOf("id" to JsonPrimitive(id)), danger = true, confirm = confirm)

    /** A page of the test: what it sent, with which bearer, and what it was told. */
    private inner class Page(scope: CoroutineScope) {
        val clock = HandClock()
        var account: String? = "anna"
        val tokens = mutableMapOf("anna" to "tok-anna", "ben" to "tok-ben")
        var bearer: suspend (account: String) -> String? = { a -> tokens[a] }
        val sent = mutableListOf<Triple<String, String, String>>()
        /** What portal-api answers the next sends, in turn; the last one stays. */
        val answers = ArrayDeque<suspend (bearer: String) -> ActionOutcome>()
        var renewal: suspend (account: String, refused: String) -> Renewal = { a, _ -> Renewal.Token("$a-renewed") }
        val renewals = mutableListOf<Pair<String, String>>()
        var listReads = 0
        var contentReads = 0
        val reads = ContentPlace(scope, clock, Place.Page, c.addonTitle, account = { account }) {
            contentReads++
            ContentRead.Failed(500)
        }
        val actions = PageActions(
            c = c,
            reads = reads,
            timers = clock,
            scope = scope,
            account = { account },
            bearer = { a -> bearer(a) },
            send = { path, body, bearer ->
                sent += Triple(path, body, bearer)
                val answer = if (answers.size > 1) answers.removeFirst() else answers.first()
                answer(bearer)
            },
            renewal = { a, refused ->
                renewals += a to refused
                renewal(a, refused)
            },
            readListAgain = { listReads++ },
        )

        fun answer(vararg outcomes: ActionOutcome) {
            answers.clear()
            outcomes.forEach { o -> answers += { _ -> o } }
        }
    }

    private fun TestScope.page() = Page(backgroundScope)

    @Test
    fun anActionWithoutAQuestionIsSentAtOnceAndItsToastShows() = runTest {
        val p = page()
        p.answer(outcomeOf(200, Json.parseToJsonElement("""{"done":{"toast":"Let go of Pioneer One"}}""")))
        p.actions.onAction(action())
        runCurrent()
        assertEquals(listOf(Triple("/api/portal/contributions/chino/sample/kept/actions/let-go", """{"id":8}""", "tok-anna")), p.sent)
        assertNull(p.actions.asking)
        assertEquals(listOf("Let go of Pioneer One"), p.actions.shownToasts.map { it.text })
        assertNull(p.actions.failure)
        // The content is read again.
        assertEquals(1, p.contentReads)
        assertEquals(0, p.listReads)
        // The toast leaves after five seconds.
        p.clock.advance(TOAST_MS)
        assertEquals(emptyList(), p.actions.shownToasts)
    }

    @Test
    fun aQuestionAsksFirstAndCancelSendsNothing() = runTest {
        val p = page()
        p.answer(ActionOutcome.Done(""))
        val asked = action(confirm = "Let go of Pioneer One? It leaves the titles you kept.")
        p.actions.onAction(asked)
        runCurrent()
        assertEquals(asked, p.actions.asking)
        assertEquals(emptyList(), p.sent)
        p.actions.cancel()
        assertNull(p.actions.asking)
        runCurrent()
        assertEquals(emptyList(), p.sent)
        // Confirming without a question showing sends nothing.
        p.actions.confirm()
        runCurrent()
        assertEquals(emptyList(), p.sent)
        p.actions.onAction(asked)
        p.actions.confirm()
        assertNull(p.actions.asking)
        runCurrent()
        assertEquals(1, p.sent.size)
        // Taken without a toast: none shows, and the content is read again.
        assertEquals(emptyList(), p.actions.shownToasts)
        assertEquals(1, p.contentReads)
    }

    @Test
    fun nothingIsSentForWhatHasGoneAndItsQuestionGoesWithIt() = runTest {
        val p = page()
        p.answer(ActionOutcome.Done(""))
        var there = true
        val asked = action(confirm = "Sure?")
        // Gone between the read and the answer to the question.
        p.actions.onAction(asked) { there }
        there = false
        p.actions.confirm()
        runCurrent()
        assertNull(p.actions.asking)
        // Once the read is drawn the question goes by itself.
        there = true
        p.actions.onAction(asked) { there }
        p.actions.closeGoneQuestion()
        assertEquals(asked, p.actions.asking)
        there = false
        p.actions.closeGoneQuestion()
        assertNull(p.actions.asking)
        // A press on what has gone asks and sends nothing.
        p.actions.onAction(action()) { there }
        p.actions.onAction(asked) { there }
        runCurrent()
        assertNull(p.actions.asking)
        assertEquals(emptyList(), p.sent)
    }

    @Test
    fun confirmingAnActionNoLongerOfferedSendsNothingThoughItsRowIsStillThere() = runTest {
        val p = page()
        p.answer(ActionOutcome.Done(""))
        var offered = true
        val asked = action(confirm = "Sure?")
        p.actions.onAction(asked, offered = { offered }) { true }
        offered = false
        // Confirmed before the read was drawn.
        p.actions.confirm()
        runCurrent()
        assertNull(p.actions.asking)
        assertEquals(emptyList(), p.sent)
        // A press on what an open menu still shows is sent without a question.
        p.actions.onAction(action(), offered = { offered }) { true }
        runCurrent()
        assertEquals(1, p.sent.size)
    }

    @Test
    fun aButtonRestsWhileItIsSentSoASecondPressSendsNothing() = runTest {
        val p = page()
        val answer = CompletableDeferred<ActionOutcome>()
        p.answers += { _ -> answer.await() }
        p.actions.onAction(action())
        runCurrent()
        assertTrue(p.actions.busy(action()))
        assertFalse(p.actions.busy(action(id = 4)))
        p.actions.onAction(action())
        // A question isn't asked again while it rests either.
        p.actions.onAction(action(confirm = "Sure?"))
        runCurrent()
        assertEquals(1, p.sent.size)
        assertNull(p.actions.asking)
        answer.complete(ActionOutcome.Done("Let go"))
        runCurrent()
        assertFalse(p.actions.busy(action()))
    }

    @Test
    fun anActionIsWaitedForFifteenSecondsAtTheMost() = runTest {
        val p = page()
        p.answers += { _ -> awaitCancellation() }
        p.actions.onAction(action())
        runCurrent()
        p.clock.advance(ACTION_TIMEOUT_MS - 1)
        runCurrent()
        assertTrue(p.actions.busy(action()))
        assertNull(p.actions.failure)
        p.clock.advance(1)
        runCurrent()
        assertFalse(p.actions.busy(action()))
        assertEquals("That didn't work: Sample addon didn't answer.", p.actions.failure?.sentence)
        assertEquals(emptyList(), p.actions.shownToasts)
        assertEquals(0, p.contentReads)
    }

    @Test
    fun aFailureShowsTheBannerUntilAnActionWorks() = runTest {
        val p = page()
        p.answer(ActionOutcome.Failed(refused = true, status = 409))
        p.actions.onAction(action())
        runCurrent()
        val first = p.actions.failure
        assertEquals("That didn't work: Sample addon refused it.", first?.sentence)
        // No toast, and nothing on the page changes.
        assertEquals(emptyList(), p.actions.shownToasts)
        assertEquals(0, p.contentReads)
        assertEquals(0, p.listReads)
        // A second failure is one of its own, so it is heard again.
        p.answer(NOT_ANSWERED)
        p.actions.onAction(action())
        runCurrent()
        val second = p.actions.failure
        assertEquals("That didn't work: Sample addon didn't answer.", second?.sentence)
        assertTrue(second!!.at > first!!.at)
        p.answer(ActionOutcome.Failed(refused = false, status = 503))
        p.actions.onAction(action())
        runCurrent()
        assertEquals(second.sentence, p.actions.failure?.sentence)
        assertTrue(p.actions.failure!!.at > second.at)
        p.answer(ActionOutcome.Done("Let go"))
        p.actions.onAction(action())
        runCurrent()
        assertNull(p.actions.failure)
    }

    @Test
    fun aContributionGoneHasTheListReadAgain() = runTest {
        val p = page()
        p.answer(ActionOutcome.Failed(refused = true, status = 404))
        p.actions.onAction(action())
        runCurrent()
        assertEquals("That didn't work: Sample addon refused it.", p.actions.failure?.sentence)
        assertEquals(1, p.listReads)
        assertEquals(0, p.contentReads)
    }

    @Test
    fun aSignInThatRanOutIsRenewedAndTheActionSentOnceMoreWithAnotherToken() = runTest {
        val p = page()
        p.answer(outcomeOf(401, null), ActionOutcome.Done("Let go of Pioneer One"))
        p.actions.onAction(action())
        runCurrent()
        assertEquals(listOf("tok-anna", "anna-renewed"), p.sent.map { it.third })
        assertEquals(listOf("anna" to "tok-anna"), p.renewals)
        assertEquals(p.sent[0].copy(third = "anna-renewed"), p.sent[1])
        assertEquals(listOf("Let go of Pioneer One"), p.actions.shownToasts.map { it.text })
        assertNull(p.actions.failure)
    }

    @Test
    fun aSecond401IsRefusedAndNotRenewedAgain() = runTest {
        val p = page()
        p.answer(outcomeOf(401, null))
        p.actions.onAction(action())
        runCurrent()
        assertEquals(2, p.sent.size)
        assertEquals(1, p.renewals.size)
        assertEquals("That didn't work: Sample addon refused it.", p.actions.failure?.sentence)
    }

    @Test
    fun aRenewalThatGaveTheRefusedTokenBackSendsNothingMore() = runTest {
        val p = page()
        p.answer(outcomeOf(401, null))
        p.renewal = { _, refused -> Renewal.Token(refused) }
        p.actions.onAction(action())
        runCurrent()
        assertEquals(1, p.sent.size)
        assertEquals("That didn't work: Sample addon didn't answer.", p.actions.failure?.sentence)
        assertFalse(p.actions.busy(action()))
    }

    @Test
    fun aRefusedRenewalIsRefusedAndOneNotAnsweredWasntAnswered() = runTest {
        val p = page()
        p.answer(outcomeOf(401, null))
        p.renewal = { _, _ -> Renewal.Refused }
        p.actions.onAction(action())
        runCurrent()
        assertEquals(1, p.sent.size)
        assertEquals("That didn't work: Sample addon refused it.", p.actions.failure?.sentence)
        p.renewal = { _, _ -> Renewal.NotAnswered }
        p.actions.onAction(action())
        runCurrent()
        assertEquals("That didn't work: Sample addon didn't answer.", p.actions.failure?.sentence)
    }

    @Test
    fun aRenewalIsWaitedForFifteenSecondsAtTheMostWhileNoOtherActionGoes() = runTest {
        val p = page()
        p.answer(outcomeOf(401, null))
        p.renewal = { _, _ -> awaitCancellation() }
        p.actions.onAction(action())
        runCurrent()
        assertEquals(1, p.sent.size)
        assertTrue(p.actions.busy(action()))
        // Another row's action, while the sign-in renews: nothing goes with
        // the token refused, and no question is asked.
        p.actions.onAction(action(id = 4))
        p.actions.onAction(action(id = 4, confirm = "Sure?"))
        runCurrent()
        assertEquals(1, p.sent.size)
        assertNull(p.actions.asking)
        assertFalse(p.actions.busy(action(id = 4)))
        p.clock.advance(ACTION_TIMEOUT_MS - 1)
        runCurrent()
        assertNull(p.actions.failure)
        p.clock.advance(1)
        runCurrent()
        assertEquals("That didn't work: Sample addon didn't answer.", p.actions.failure?.sentence)
        assertFalse(p.actions.busy(action()))
        // Then the page's actions go again.
        p.answer(ActionOutcome.Done("Let go"))
        p.actions.onAction(action(id = 4))
        runCurrent()
        assertEquals(2, p.sent.size)
    }

    @Test
    fun aQuestionConfirmedWhileASignInRenewsSendsNothing() = runTest {
        val p = page()
        val answer = CompletableDeferred<ActionOutcome>()
        p.answers += { _ -> answer.await() }
        p.renewal = { _, _ -> awaitCancellation() }
        p.actions.onAction(action())
        runCurrent()
        // Another row's question, asked while the first action is sent.
        val asked = action(id = 4, confirm = "Sure?")
        p.actions.onAction(asked)
        assertEquals(asked, p.actions.asking)
        // The first one's sign-in ran out: it renews, and meanwhile the
        // question is confirmed. Nothing goes with the token refused.
        answer.complete(outcomeOf(401, null))
        runCurrent()
        assertEquals(listOf("anna" to "tok-anna"), p.renewals)
        p.actions.confirm()
        assertNull(p.actions.asking)
        runCurrent()
        assertEquals(1, p.sent.size)
        assertFalse(p.actions.busy(asked))
    }

    @Test
    fun anotherAccountSignedInDuringTheRenewalHasNothingSentNorSaid() = runTest {
        val p = page()
        p.answer(outcomeOf(401, null))
        p.renewal = { _, _ -> Renewal.OtherAccount }
        p.actions.onAction(action())
        runCurrent()
        assertEquals(1, p.sent.size)
        assertNull(p.actions.failure)
        assertEquals(emptyList(), p.actions.shownToasts)
        assertFalse(p.actions.busy(action()))
    }

    @Test
    fun whatAnActionCameToOnceAnotherAccountIsSignedInShowsNowhere() = runTest {
        val p = page()
        val answer = CompletableDeferred<ActionOutcome>()
        p.answers += { _ -> answer.await() }
        p.actions.onAction(action())
        runCurrent()
        p.account = "ben"
        answer.complete(ActionOutcome.Done("Let go of Pioneer One"))
        runCurrent()
        assertEquals(emptyList(), p.actions.shownToasts)
        assertEquals(0, p.contentReads)
        // Nor a failure.
        val failing = CompletableDeferred<ActionOutcome>()
        p.account = "anna"
        p.answers.clear()
        p.answers += { _ -> failing.await() }
        p.actions.onAction(action())
        runCurrent()
        p.account = "ben"
        failing.complete(ActionOutcome.Failed(refused = true, status = 404))
        runCurrent()
        assertNull(p.actions.failure)
        assertEquals(0, p.listReads)
    }

    @Test
    fun anAccountWithoutATokenSendsNothing() = runTest {
        val p = page()
        p.answer(ActionOutcome.Done("Let go"))
        // No sign-in left: nothing is sent, and nothing said.
        p.tokens.remove("anna")
        p.actions.onAction(action())
        runCurrent()
        assertEquals(emptyList(), p.sent)
        assertNull(p.actions.failure)
        assertFalse(p.actions.busy(action()))
        // The sign-in service didn't answer its renewal: nor did the addon.
        p.bearer = { _ -> throw IllegalStateException("the sign-in service didn't answer") }
        p.actions.onAction(action())
        runCurrent()
        assertEquals(emptyList(), p.sent)
        assertEquals("That didn't work: Sample addon didn't answer.", p.actions.failure?.sentence)
        // Signed out: nothing is sent, nothing said.
        val q = page()
        q.account = null
        q.answer(ActionOutcome.Done("Let go"))
        q.actions.onAction(action())
        runCurrent()
        assertEquals(emptyList(), q.sent)
        assertNull(q.actions.failure)
        assertFalse(q.actions.busy(action()))
    }

    @Test
    fun onceThePageWentNothingSettlesAndItsToastsGo() = runTest {
        val p = page()
        p.answer(ActionOutcome.Done("Kept"))
        p.actions.onAction(action(id = 4))
        runCurrent()
        assertEquals(1, p.actions.shownToasts.size)
        val answer = CompletableDeferred<ActionOutcome>()
        p.answers.clear()
        p.answers += { _ -> answer.await() }
        p.actions.onAction(action())
        runCurrent()
        p.actions.stop()
        assertEquals(emptyList(), p.actions.shownToasts)
        // Only the request's own bound is left: the request isn't stopped.
        assertEquals(1, p.clock.armed)
        answer.complete(ActionOutcome.Failed(refused = true, status = 404))
        runCurrent()
        assertNull(p.actions.failure)
        assertEquals(0, p.listReads)
        assertEquals(1, p.contentReads)
        // And nothing more is sent.
        p.actions.onAction(action(id = 5))
        runCurrent()
        assertEquals(2, p.sent.size)
    }
}
