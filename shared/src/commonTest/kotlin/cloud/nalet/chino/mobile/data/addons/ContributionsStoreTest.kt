package cloud.nalet.chino.mobile.data.addons

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 19.C15: the list kept for the server and the account and dropped when
 * either changes; no contributions while the server can't be reached; an
 * answer for another server or another account dropped (19.8).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ContributionsStoreTest {
    private val server = "https://media.example.org/api"
    private val otherServer = "https://other.example.org/api"

    private class MemoryKept(var copy: KeptList? = null) : KeptLists {
        override fun read(): KeptList? = copy

        override suspend fun keep(copy: KeptList) {
            this.copy = copy
        }

        override suspend fun drop(subject: ListSubject) {
            if (copy?.subject == subject) copy = null
        }

        override suspend fun dropAllBut(subject: ListSubject?) {
            if (copy != null && copy?.subject != subject) copy = null
        }
    }

    /** The phone as the store sees it: what the server offers and whether
     *  it answers, who is signed in, and the list's reads, each answered by
     *  the test. */
    private class Phone(var server: String, override val kept: MemoryKept = MemoryKept()) : ContributionsParts {
        var offeredNow: Boolean? = true
        var learned = 0
        var learnsOffered: Boolean? = null
        var account: String? = "account-a"
        var outOfReach = false
        val asked = mutableListOf<Pair<String, String?>>()
        val answers = ArrayDeque<CompletableDeferred<ListAnswer>>()

        override fun offered() = offeredNow

        override suspend fun learnOffered() {
            learned++
            learnsOffered?.let { offeredNow = it }
        }

        override fun subject() = account?.let { ListSubject(server, it) }

        override fun serverUnreachable() = outOfReach

        override suspend fun bearer(account: String) = if (account == this.account) "bearer-of-$account" else null

        override suspend fun fetch(bearer: String, tag: String?): ListAnswer {
            asked += bearer to tag
            val gate = CompletableDeferred<ListAnswer>()
            answers.addLast(gate)
            return gate.await()
        }

        /** Answers the read asked first of those still waiting. */
        fun answer(a: ListAnswer) = answers.removeFirst().complete(a)

        fun noAnswer() = answers.removeFirst().completeExceptionally(IOException("no route to host"))
    }

    private fun ok(body: String, tag: String = LIST_ETAG) = ListAnswer(200, tag, Json.parseToJsonElement(body))

    private fun keptList(server: String, account: String = "account-a", body: String = LIST, tag: String = LIST_ETAG) =
        KeptList(server, account, tag, body)

    private fun TestScope.reads(): CoroutineScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))

    private fun ContributionsStore.keys() = view.value.contributions.map { it.key }

    @Test
    fun theKeptCopyIsDrawnAtOnceAndAskedAgainWithItsTag() = runTest {
        val phone = Phone(server, MemoryKept(keptList(server)))
        val store = ContributionsStore(phone)
        store.accountChanged()
        assertEquals(listOf("find", "about", "more", "discover", "kept", "title"), store.keys())
        assertEquals(ListKnown.Waiting, store.view.value.known)

        reads().launch { store.read() }
        assertEquals(listOf<Pair<String, String?>>("bearer-of-account-a" to LIST_ETAG), phone.asked)
        phone.answer(ListAnswer(304))
        assertEquals(6, store.keys().size)
        assertEquals(ListKnown.Answered, store.view.value.known)
        assertEquals(LIST_ETAG, phone.kept.copy?.tag)
    }

    @Test
    fun anAnswerReplacesTheCopyAndIsKeptForTheServerAndTheAccount() = runTest {
        val phone = Phone(server, MemoryKept(keptList(server)))
        val store = ContributionsStore(phone)
        store.accountChanged()
        reads().launch { store.read() }
        phone.answer(ok(LIST_NONE, tag = "\"none\""))
        assertEquals(emptyList(), store.keys())
        assertEquals("2026-12-10T23:12:37Z", store.view.value.readAt)
        assertEquals(ListSubject(server, "account-a"), phone.kept.copy?.subject)
        assertEquals("\"none\"", phone.kept.copy?.tag)

        // Asked with no copy: no tag.
        val fresh = Phone(server)
        val first = ContributionsStore(fresh)
        first.accountChanged()
        reads().launch { first.read() }
        assertEquals(listOf<Pair<String, String?>>("bearer-of-account-a" to null), fresh.asked)
        fresh.answer(ok(LIST))
        assertEquals(6, first.keys().size)
        assertEquals(LIST_ETAG, fresh.kept.copy?.tag)
    }

    @Test
    fun aServerThatServesNoListHasItsCopyDropped() = runTest {
        val phone = Phone(server, MemoryKept(keptList(server)))
        val store = ContributionsStore(phone)
        store.accountChanged()
        reads().launch { store.read() }
        phone.answer(ListAnswer(404))
        assertEquals(emptyList(), store.keys())
        assertNull(phone.kept.copy)
        assertEquals(ListKnown.Answered, store.view.value.known)
    }

    @Test
    fun anErrorBeforeAnyAnswerIsAFailureAndAfterOneKeepsWhatShows() = runTest {
        val phone = Phone(server)
        val store = ContributionsStore(phone)
        store.accountChanged()
        reads().launch { store.read() }
        phone.answer(ListAnswer(502))
        assertEquals(ListKnown.Failed(502), store.view.value.known)

        reads().launch { store.read() }
        phone.answer(ListAnswer(0)) // an answer that couldn't be read
        assertEquals(ListKnown.Failed(0), store.view.value.known)

        reads().launch { store.read() }
        phone.answer(ok(LIST))
        assertEquals(6, store.keys().size)

        reads().launch { store.read() }
        phone.answer(ListAnswer(503))
        assertEquals(6, store.keys().size)
        assertEquals(ListKnown.Answered, store.view.value.known)
        assertEquals(LIST_ETAG, phone.kept.copy?.tag)
    }

    @Test
    fun anOkThatIsntAListIsTheServersFailureNotAnOk() = runTest {
        val phone = Phone(server)
        val store = ContributionsStore(phone)
        store.accountChanged()
        reads().launch { store.read() }
        // A schema this app doesn't read.
        phone.answer(ListAnswer(200, "\"odd\"", Json.parseToJsonElement("""{"schema": "9", "contributions": []}""")))
        assertEquals(ListKnown.Failed(0), store.view.value.known)
        reads().launch { store.read() }
        phone.answer(ListAnswer(200, "\"odd\"", null))
        assertEquals(ListKnown.Failed(0), store.view.value.known)
        assertNull(phone.kept.copy)
    }

    @Test
    fun aFailureOfTheAccountBeforeIsForgottenWhenItComesBack() = runTest {
        val phone = Phone(server)
        val store = ContributionsStore(phone)
        store.accountChanged()
        reads().launch { store.read() }
        phone.answer(ListAnswer(502))
        assertEquals(ListKnown.Failed(502), store.view.value.known)

        phone.account = "account-b"
        store.accountChanged()
        phone.account = "account-a"
        store.accountChanged()
        assertEquals(ListKnown.Waiting, store.view.value.known)
    }

    @Test
    fun theUnchangedCopyIsWhatShowsEvenWhereThePhonesFileWentMeanwhile() = runTest {
        val phone = Phone(server, MemoryKept(keptList(server)))
        val store = ContributionsStore(phone)
        store.accountChanged()
        reads().launch { store.read() }
        // The file couldn't be read back while the read was out.
        phone.kept.copy = null
        phone.answer(ListAnswer(304))
        assertEquals(6, store.keys().size)
        assertEquals(ListKnown.Answered, store.view.value.known)
    }

    @Test
    fun aListHeldForOneAccountIsNeverAnothers() = runTest {
        val phone = Phone(server)
        val store = ContributionsStore(phone)
        store.accountChanged()
        reads().launch { store.read() }
        phone.answer(ok(LIST))
        assertEquals(6, store.keys().size)

        // Another account is signed in before the store is told: what shows
        // and what is asked is never the first one's.
        phone.account = "account-b"
        assertEquals(emptyList(), store.viewNow().contributions)
        reads().launch { store.read() }
        assertEquals("bearer-of-account-b" to null, phone.asked.last())
    }

    @Test
    fun anAccountThatSignsInAgainSeesNothingOfItsListUntilItIsAnswered() = runTest {
        val phone = Phone(server)
        val store = ContributionsStore(phone)
        store.accountChanged()
        reads().launch { store.read() }
        phone.answer(ok(LIST))
        assertEquals(6, store.keys().size)

        // Signed in again in its own place: its list went, and shows again
        // only once a read after it answers.
        store.forget("account-a")
        assertEquals(emptyList(), store.keys())
        assertNull(phone.kept.copy)
        reads().launch { store.read() }
        assertEquals("bearer-of-account-a" to null, phone.asked.last())
        phone.answer(ListAnswer(304))
        assertEquals(emptyList(), store.keys())
        reads().launch { store.read() }
        phone.answer(ok(LIST))
        assertEquals(6, store.keys().size)
    }

    @Test
    fun whileTheServerCantBeReachedNothingShowsAndTheCopyStays() = runTest {
        val phone = Phone(server, MemoryKept(keptList(server)))
        val store = ContributionsStore(phone)
        store.accountChanged()
        reads().launch { store.read() }
        phone.noAnswer()
        assertEquals(emptyList(), store.keys())
        assertEquals(ListKnown.Unreachable, store.view.value.known)
        assertEquals(LIST_ETAG, phone.kept.copy?.tag)

        // The next answer shows the list again.
        reads().launch { store.read() }
        phone.answer(ListAnswer(304))
        assertEquals(6, store.keys().size)
        assertEquals(ListKnown.Answered, store.view.value.known)
    }

    @Test
    fun theAppsOwnLookFindingTheServerOutOfReachShowsNothing() = runTest {
        val phone = Phone(server, MemoryKept(keptList(server)))
        val store = ContributionsStore(phone)
        store.accountChanged()
        assertEquals(6, store.keys().size)

        phone.outOfReach = true
        store.reachChanged()
        assertEquals(emptyList(), store.keys())
        assertEquals(ListKnown.Unreachable, store.view.value.known)

        phone.outOfReach = false
        store.reachChanged()
        assertEquals(6, store.keys().size)
    }

    @Test
    fun aServerThatDoesntOfferTheListIsAskedNothingAndItsCopyGoes() = runTest {
        val phone = Phone(server, MemoryKept(keptList(server)))
        phone.offeredNow = false
        val store = ContributionsStore(phone)
        store.accountChanged()
        assertEquals(emptyList(), store.keys())
        assertEquals(ListKnown.Off, store.view.value.known)

        // It said so: it isn't asked again what it offers, nor the list.
        store.read()
        assertTrue(phone.asked.isEmpty())
        assertNull(phone.kept.copy)
        assertEquals(0, phone.learned)
    }

    @Test
    fun whatTheServerOffersIsAskedFirstWhereItHasntSaid() = runTest {
        val phone = Phone(server)
        phone.offeredNow = null
        phone.learnsOffered = true
        val store = ContributionsStore(phone)
        store.accountChanged()
        reads().launch { store.read() }
        assertEquals(1, phone.learned)
        assertEquals(1, phone.asked.size)
    }

    @Test
    fun aColdStartWithoutTheServerKeepsTheCopyAndShowsNothingUntilItAnswers() = runTest {
        // The app starts again; /api/config hasn't answered in this process.
        val phone = Phone(server, MemoryKept(keptList(server)))
        phone.offeredNow = null
        val store = ContributionsStore(phone)
        store.accountChanged()
        // Drawn at once from the copy, as 19.8 has it.
        assertEquals(6, store.keys().size)
        assertEquals(ListKnown.Waiting, store.view.value.known)

        // The question gets no answer: nothing asked, nothing shows, and
        // the copy stays for when the server answers.
        store.read()
        assertEquals(1, phone.learned)
        assertTrue(phone.asked.isEmpty())
        assertEquals(ListKnown.Unreachable, store.view.value.known)
        assertEquals(emptyList(), store.keys())
        assertEquals(LIST_ETAG, phone.kept.copy?.tag)

        // The server answers: the list is asked with the copy's tag.
        phone.learnsOffered = true
        reads().launch { store.read() }
        assertEquals(listOf<Pair<String, String?>>("bearer-of-account-a" to LIST_ETAG), phone.asked)
        phone.answer(ListAnswer(304))
        assertEquals(ListKnown.Answered, store.view.value.known)
        assertEquals(6, store.keys().size)
    }

    @Test
    fun aReadOfTheAccountBeforeThatGotNoAnswerLeavesTheNewAccountsListAlone() = runTest {
        val phone = Phone(server)
        val store = ContributionsStore(phone)
        store.accountChanged()
        reads().launch { store.read() }

        // Another account signs in while the first one's read waits.
        phone.account = "account-b"
        store.accountChanged()
        reads().launch { store.read() }
        phone.answers.removeAt(1).complete(ok(LIST))
        assertEquals(6, store.keys().size)

        // The first account's read gets no answer: the second's list stays.
        phone.noAnswer()
        assertEquals(ListKnown.Answered, store.view.value.known)
        assertEquals(6, store.keys().size)
    }

    @Test
    fun anotherAccountSignedInDropsTheList() = runTest {
        val phone = Phone(server, MemoryKept(keptList(server)))
        val store = ContributionsStore(phone)
        store.accountChanged()
        reads().launch { store.read() }
        phone.answer(ListAnswer(304))
        assertEquals(6, store.keys().size)

        phone.account = "account-b"
        store.accountChanged()
        assertEquals(emptyList(), store.keys())
        assertNull(phone.kept.copy)

        // Back on the first account: its list is asked again, not drawn from
        // a copy the switch dropped.
        phone.account = "account-a"
        store.accountChanged()
        assertEquals(emptyList(), store.keys())
        assertEquals(ListKnown.Waiting, store.view.value.known)
    }

    @Test
    fun anAnswerForAnotherAccountIsDropped() = runTest {
        val phone = Phone(server)
        val store = ContributionsStore(phone)
        store.accountChanged()
        reads().launch { store.read() }
        // Another account signs in while the first one's read is out.
        phone.account = "account-b"
        store.accountChanged()
        phone.answer(ok(LIST))
        assertEquals(emptyList(), store.keys())
        assertNull(phone.kept.copy)
        assertEquals(ListKnown.Waiting, store.view.value.known)
    }

    @Test
    fun anotherServerDropsTheList() = runTest {
        // The app builds its graph again for another server: a store of its
        // own, whose first look drops the other server's copy.
        val kept = MemoryKept(keptList(otherServer))
        val phone = Phone(server, kept)
        val store = ContributionsStore(phone)
        assertEquals(emptyList(), store.viewNow().contributions)
        store.accountChanged()
        assertNull(kept.copy)
        assertEquals(emptyList(), store.keys())
    }

    @Test
    fun anAnswerForAnotherServerIsDropped() = runTest {
        val phone = Phone(server)
        val store = ContributionsStore(phone)
        store.accountChanged()
        reads().launch { store.read() }
        phone.server = otherServer
        phone.answer(ok(LIST))
        assertNull(phone.kept.copy)
        assertEquals(emptyList(), store.keys())
    }

    @Test
    fun theReadAskedLastKeepsWhatItIsAnswered() = runTest {
        val phone = Phone(server)
        val store = ContributionsStore(phone)
        store.accountChanged()
        reads().launch { store.read() }
        reads().launch { store.read() }
        // The later read answers first; the earlier one's answer after it
        // keeps nothing, and its failure says nothing.
        phone.answers.removeLast().complete(ok(LIST_NONE, tag = "\"none\""))
        phone.answer(ok(LIST))
        assertEquals(emptyList(), store.keys())
        assertEquals("\"none\"", phone.kept.copy?.tag)

        reads().launch { store.read() }
        reads().launch { store.read() }
        phone.answers.removeLast().complete(ListAnswer(304))
        phone.noAnswer()
        assertEquals(ListKnown.Answered, store.view.value.known)
    }

    @Test
    fun anAccountThatLeftDuringAReadKeepsNothing() = runTest {
        val phone = Phone(server, MemoryKept(keptList(server)))
        val store = ContributionsStore(phone)
        store.accountChanged()
        reads().launch { store.read() }
        // Deleted, say: it leaves while it is still the one signed in.
        store.forget("account-a")
        assertNull(phone.kept.copy)
        phone.answer(ok(LIST))
        assertNull(phone.kept.copy)
        assertEquals(emptyList(), store.keys())
    }

    @Test
    fun anAccountThatLeftDuringAReadThatGotNoAnswerMarksNothing() = runTest {
        val phone = Phone(server)
        val store = ContributionsStore(phone)
        store.accountChanged()
        reads().launch { store.read() }
        store.forget("account-a")
        phone.noAnswer()
        assertEquals(ListKnown.Waiting, store.view.value.known)
    }

    @Test
    fun aCopyKeptFromAnEarlierStartGoesWithItsAccount() = runTest {
        // Nothing read since the app started: the copy alone names her.
        val phone = Phone(server, MemoryKept(keptList(server)))
        phone.account = null
        val store = ContributionsStore(phone)
        store.forget("account-a")
        assertNull(phone.kept.copy)

        // Another's stays.
        val other = Phone(server, MemoryKept(keptList(server, account = "account-b")))
        other.account = null
        ContributionsStore(other).forget("account-a")
        assertEquals(ListSubject(server, "account-b"), other.kept.copy?.subject)
    }

    @Test
    fun signingOutDropsTheList() = runTest {
        val phone = Phone(server, MemoryKept(keptList(server)))
        val store = ContributionsStore(phone)
        store.accountChanged()
        reads().launch { store.read() }
        phone.answer(ListAnswer(304))
        phone.account = null
        store.forget("account-a")
        assertNull(phone.kept.copy)
        assertEquals(emptyList(), store.keys())

        // Another account's copy is not the one that left.
        val other = Phone(server, MemoryKept(keptList(server, account = "account-b")))
        other.account = "account-b"
        val second = ContributionsStore(other)
        second.accountChanged()
        second.forget("account-a")
        assertEquals(ListSubject(server, "account-b"), other.kept.copy?.subject)
        assertEquals(6, second.keys().size)
    }

    @Test
    fun withoutAnAccountNothingIsAsked() = runTest {
        val phone = Phone(server)
        phone.account = null
        val store = ContributionsStore(phone)
        store.read()
        assertTrue(phone.asked.isEmpty())
        assertEquals(ListKnown.Waiting, store.view.value.known)
    }

    @Test
    fun theListIsAskedAtOnceAndEveryFiveMinutes() = runTest {
        var reads = 0
        val job = launch { keepReading({ reads++ }) }
        runCurrent()
        assertEquals(1, reads)
        advanceTimeBy(CONTRIBUTIONS_POLL_MS - 1)
        assertEquals(1, reads)
        advanceTimeBy(2)
        assertEquals(2, reads)
        advanceTimeBy(CONTRIBUTIONS_POLL_MS)
        assertEquals(3, reads)
        // The app in the background: no read until it is in front again,
        // which reads at once.
        job.cancel()
        advanceTimeBy(3 * CONTRIBUTIONS_POLL_MS)
        assertEquals(3, reads)
        assertEquals(5 * 60_000L, CONTRIBUTIONS_POLL_MS)
    }
}
