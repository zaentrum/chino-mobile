package cloud.nalet.chino.mobile.ui.profile

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import cafe.adriel.voyager.navigator.CurrentScreen
import cafe.adriel.voyager.navigator.Navigator
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.auth.LocalSignInLauncher
import cloud.nalet.chino.mobile.data.auth.SignInLauncher
import cloud.nalet.chino.mobile.data.auth.SignInResult
import cloud.nalet.chino.mobile.data.auth.Tokens
import cloud.nalet.chino.mobile.drawnActivityRule
import cloud.nalet.chino.mobile.waitUntilOrSay
import cloud.nalet.chino.mobile.ui.auth.ACCOUNT_LOCK_TITLE
import cloud.nalet.chino.mobile.ui.auth.A_CODE_SENTENCE
import cloud.nalet.chino.mobile.ui.auth.CHANGE_CODE
import cloud.nalet.chino.mobile.ui.auth.CLOSE
import cloud.nalet.chino.mobile.ui.auth.CODES_DIFFER
import cloud.nalet.chino.mobile.ui.auth.CODE_FORM_ERROR
import cloud.nalet.chino.mobile.ui.auth.CODE_HINT
import cloud.nalet.chino.mobile.ui.auth.CODE_REMOVED_TOAST
import cloud.nalet.chino.mobile.ui.auth.COULDNT_REMOVE
import cloud.nalet.chino.mobile.ui.auth.CURRENT_CODE
import cloud.nalet.chino.mobile.ui.auth.FORGOT_CODE
import cloud.nalet.chino.mobile.ui.auth.NEW_CODE
import cloud.nalet.chino.mobile.ui.auth.NEW_CODE_AGAIN
import cloud.nalet.chino.mobile.ui.auth.NO_CODE_SENTENCE
import cloud.nalet.chino.mobile.ui.auth.REMOVE_CODE
import cloud.nalet.chino.mobile.ui.auth.SET_A_CODE
import cloud.nalet.chino.mobile.ui.auth.SET_CODE
import cloud.nalet.chino.mobile.ui.auth.SIGN_IN
import cloud.nalet.chino.mobile.ui.auth.SIGN_IN_AGAIN_TO_SET
import cloud.nalet.chino.mobile.ui.auth.WhosWatchingServer
import cloud.nalet.chino.mobile.ui.auth.anotherAccountsSignIn
import cloud.nalet.chino.mobile.ui.components.ToastHost
import cloud.nalet.chino.mobile.ui.theme.ChinoTheme
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Change 16.C21 on the account page, tapped and typed as a person does (the
 * specification, chino, section 16.5.7): the group account lock under who
 * is signed in, its three dialogs, each answer of the server as its state,
 * and forgot code?. The server is chino-api's lock as a MockWebServer
 * answers it; the accounts are invented: Alex is open, Mia beside.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class AccountLockDrawnTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication() as Application
    private val server = WhosWatchingServer()

    /** Whether the page is drawn: taken away after each test, so that no
     *  dialog of it stays in the window into the next one. */
    private var drawn by mutableStateOf(true)

    @After
    fun tearDown() {
        drawn = false
        compose.waitForIdle()
        server.shutdown()
    }

    /** A sign-in that comes back with [tokens], or is cancelled; each
     *  sign-in's askPassword kept. */
    private class SignIns(var tokens: Tokens? = null) : SignInLauncher {
        val asked = CopyOnWriteArrayList<Boolean>()
        override suspend fun signIn(): SignInResult = signIn(askPassword = false)
        override suspend fun signIn(askPassword: Boolean): SignInResult {
            asked += askPassword
            return tokens?.let { SignInResult.Success(it) } ?: SignInResult.Cancelled
        }
    }

    private fun page(c: AppContainer, launcher: SignInLauncher = SignIns()) {
        // The limits on the account lock's questions in real time: the
        // screen's clock is the test's, which a wait runs far ahead of the
        // server's answer. A test about a limit counts on the test's clock.
        c.limitsOn = Dispatchers.Default
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides c, LocalSignInLauncher provides launcher) {
                ChinoTheme {
                    if (drawn) {
                        Box(Modifier.fillMaxSize()) {
                            Navigator(ProfileScreen()) { CurrentScreen() }
                            ToastHost(c.toasts)
                        }
                    }
                }
            }
        }
    }

    private val inDialog = hasAnyAncestor(isDialog())

    private fun shown(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(text: String) = compose.waitUntilOrSay(30_000) { shown(text) }

    private fun tap(label: String, dialog: Boolean = false) =
        compose.onNode(hasText(label) and hasClickAction() and if (dialog) inDialog else !inDialog).performClick()

    /** The dialog's [label] tapped with the limit on the change counted on
     *  the test's clock, for the test to run past it. What the app asks
     *  after it has its limit in real time again. */
    private fun sendPastTheLimit(c: AppContainer, label: String) {
        c.limitsOn = EmptyCoroutineContext
        tap(label, dialog = true)
        compose.waitUntilOrSay(30_000) { server.lockRequests.isNotEmpty() }
        c.limitsOn = Dispatchers.Default
    }

    /** Types [code] into the dialog's field labelled [label]. */
    private fun type(label: String, code: String) {
        val fields = compose.onAllNodes(hasSetTextAction() and inDialog).fetchSemanticsNodes()
        val labels = fieldLabels()
        val at = labels.indexOf(label)
        check(at >= 0 && at < fields.size) { "no field $label in $labels" }
        compose.onAllNodes(hasSetTextAction() and inDialog)[at].performTextInput(code)
    }

    /** The dialog's fields' labels, in their order. */
    private fun fieldLabels(): List<String> =
        listOf(CURRENT_CODE, NEW_CODE, NEW_CODE_AGAIN).filter { compose.onAllNodes(hasText(it) and inDialog).fetchSemanticsNodes().isNotEmpty() }

    private fun fieldTexts(): List<String> =
        compose.onAllNodes(hasSetTextAction() and inDialog).fetchSemanticsNodes().map { it.config[SemanticsProperties.EditableText].text }

    /** A code of [digits] as the field shows it, and a screen reader reads it. */
    private fun dots(digits: Int) = "\u2022".repeat(digits)

    private fun AppContainer.kept(id: String) = accountStore.snapshotBlocking().accounts.first { it.id == id }

    private fun device(c: AppContainer) = runBlocking { c.accountStore.installationId() }

    @Test
    fun change16_C21_withoutACodeTheGroupSaysSoAndSetACodeSetsOne() {
        val c = server.phone(app, "alex", "mia")
        page(c)
        waitFor(NO_CODE_SENTENCE)
        assertTrue(shown(ACCOUNT_LOCK_TITLE))
        assertFalse(shown(CHANGE_CODE) || shown(REMOVE_CODE))

        tap(SET_A_CODE)
        waitFor(NEW_CODE_AGAIN)
        // set a code: New code, with its hint, and New code again; no
        // Current code and no forgot code?.
        assertEquals(listOf(NEW_CODE, NEW_CODE_AGAIN), fieldLabels())
        assertTrue(shown(CODE_HINT))
        assertFalse(shown(FORGOT_CODE))
        type(NEW_CODE, "482913")
        type(NEW_CODE_AGAIN, "482913")
        tap(SET_CODE, dialog = true)

        // Done: the dialog closes, the toast says so, the group says a code
        // is asked; kept with the account.
        waitFor("Code set")
        waitFor(A_CODE_SENTENCE)
        assertTrue(compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty())
        assertEquals(true, c.kept("alex").lockSet)
        val (who, path, body) = server.lockRequests.single()
        assertEquals("alex", who)
        assertEquals("/api/v1/me/lock", path)
        assertEquals("""{"code":"482913","device":"${device(c)}"}""", body)
    }

    @Test
    fun change16_C21_aCodeOfAnotherLengthOrTwoThatDifferAreTheFieldsErrorsAndNothingIsSent() {
        val c = server.phone(app, "alex", "mia")
        page(c)
        waitFor(NO_CODE_SENTENCE)
        tap(SET_A_CODE)
        waitFor(NEW_CODE_AGAIN)

        type(NEW_CODE, "482")
        type(NEW_CODE_AGAIN, "482")
        tap(SET_CODE, dialog = true)
        waitFor(CODE_FORM_ERROR)

        type(NEW_CODE, "9")
        type(NEW_CODE_AGAIN, "0")
        tap(SET_CODE, dialog = true)
        waitFor(CODES_DIFFER)
        assertTrue(server.lockRequests.isEmpty())
        assertEquals(false, c.kept("alex").lockSet)
    }

    @Test
    fun change16_C21_aWrongCurrentCodeIsThatFieldsErrorWithTheTriesLeft() {
        server.codes = mapOf("alex" to true)
        server.change = { _, _ -> WhosWatchingServer.json("""{"error":"wrong_code","values":{"triesLeft":3},"detail":"x"}""", 403) }
        val c = server.phone(app, "alex", "mia")
        page(c)
        waitFor(A_CODE_SENTENCE)
        tap(CHANGE_CODE)
        waitFor(NEW_CODE_AGAIN)
        assertEquals(listOf(CURRENT_CODE, NEW_CODE, NEW_CODE_AGAIN), fieldLabels())
        assertTrue(shown(FORGOT_CODE))
        type(CURRENT_CODE, "1111")
        type(NEW_CODE, "482913")
        type(NEW_CODE_AGAIN, "482913")
        tap(CHANGE_CODE, dialog = true)

        waitFor("That isn't the code. 3 tries left.")
        // The current code goes from its field; the new ones stay, each digit
        // a dot.
        assertEquals(listOf("", dots(6), dots(6)), fieldTexts())
        assertTrue(""""current":"1111"""" in server.lockRequests.single().third)
        assertEquals(true, c.kept("alex").lockSet)
    }

    @Test
    fun change16_C21_afterTooManyWrongCodesTheDialogSaysTheMinutesAndCancelReadsClose() {
        server.codes = mapOf("alex" to true)
        server.change = { _, _ ->
            MockResponse().setResponseCode(429).setHeader("Retry-After", "900").setHeader("Content-Type", "application/json")
                .setBody("""{"error":"locked","values":{"retryAfterSeconds":900},"detail":"x"}""")
        }
        val c = server.phone(app, "alex", "mia")
        page(c)
        waitFor(A_CODE_SENTENCE)
        tap(REMOVE_CODE)
        waitFor(CURRENT_CODE)
        assertEquals(listOf(CURRENT_CODE), fieldLabels())
        type(CURRENT_CODE, "1111")
        tap(REMOVE_CODE, dialog = true)

        waitFor("Too many wrong codes. Try again in 15 minutes.")
        assertTrue(fieldTexts().isEmpty())
        assertTrue(shown(CLOSE))
        tap(CLOSE, dialog = true)
        compose.waitUntilOrSay(30_000) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
        assertTrue(shown(A_CODE_SENTENCE))
    }

    @Test
    fun change16_C21_removeCodeSendsTheCurrentOneAndTheGroupSaysNoCode() {
        server.codes = mapOf("alex" to true)
        val c = server.phone(app, "alex", "mia")
        page(c)
        waitFor(A_CODE_SENTENCE)
        tap(REMOVE_CODE)
        waitFor(CURRENT_CODE)
        type(CURRENT_CODE, "482913")
        tap(REMOVE_CODE, dialog = true)

        waitFor("Code removed")
        waitFor(NO_CODE_SENTENCE)
        assertEquals(false, c.kept("alex").lockSet)
        assertEquals("""{"code":null,"current":"482913","device":"${device(c)}"}""", server.lockRequests.single().third)
    }

    @Test
    fun change16_C21_aRemoveTheServerTakesItsTimeOverIsStillHeard() {
        server.codes = mapOf("alex" to true)
        val held = CountDownLatch(1)
        server.change = { _, _ ->
            held.await(20, TimeUnit.SECONDS)
            MockResponse().setResponseCode(204)
        }
        val c = server.phone(app, "alex", "mia")
        page(c)
        waitFor(A_CODE_SENTENCE)
        tap(REMOVE_CODE)
        waitFor(CURRENT_CODE)
        type(CURRENT_CODE, "482913")
        tap(REMOVE_CODE, dialog = true)
        compose.waitUntilOrSay(30_000) { server.lockRequests.isNotEmpty() }

        // More than the limit on the screen's clock, hardly any of the
        // server's: the answer is still waited for.
        compose.mainClock.advanceTimeBy(11_000)
        held.countDown()
        waitFor("Code removed")
        assertEquals(false, c.kept("alex").lockSet)
    }

    @Test
    fun change16_C21_withoutAnAnswerTheBannerSaysWhyAndNothingChanges() {
        server.codes = mapOf("alex" to true)
        server.change = { _, _ -> MockResponse().setResponseCode(502) }
        val c = server.phone(app, "alex", "mia")
        page(c)
        waitFor(A_CODE_SENTENCE)
        tap(CHANGE_CODE)
        waitFor(NEW_CODE_AGAIN)
        type(CURRENT_CODE, "482913")
        type(NEW_CODE, "1234")
        type(NEW_CODE_AGAIN, "1234")
        tap(CHANGE_CODE, dialog = true)

        waitFor("Couldn't change the code. Can't reach the server.")
        // The codes stay for another press.
        assertEquals(listOf(dots(6), dots(4), dots(4)), fieldTexts())
        assertEquals(true, c.kept("alex").lockSet)
    }

    @Test
    fun change16_C21_aServerThatDoesntAnswerInTimeIsAsWithoutIt() {
        // The server answers a byte at a time: never within the limit.
        server.change = { _, _ ->
            WhosWatchingServer.json("""{"detail":"${" ".repeat(200)}"}""", 403).throttleBody(1, 5, java.util.concurrent.TimeUnit.SECONDS)
        }
        val c = server.phone(app, "alex", "mia")
        page(c)
        waitFor(NO_CODE_SENTENCE)
        tap(SET_A_CODE)
        waitFor(NEW_CODE_AGAIN)
        type(NEW_CODE, "4826")
        type(NEW_CODE_AGAIN, "4826")
        sendPastTheLimit(c, SET_CODE)

        // Past the limit, the clock moved on: no answer, the banner says so.
        compose.waitUntilOrSay(30_000) {
            compose.mainClock.advanceTimeBy(250)
            shown("Couldn't set the code. Can't reach the server.")
        }
        assertEquals(false, c.kept("alex").lockSet)
    }

    @Test
    fun change16_C21_aCodeTheServerSetWithoutAnAnswerInTimeIsSetOnThePhone() {
        // The server sets the code, and its answer comes a byte at a time.
        server.change = { _, _ ->
            server.codes = mapOf("alex" to true)
            WhosWatchingServer.json("""{"detail":"${" ".repeat(200)}"}""", 403).throttleBody(1, 5, java.util.concurrent.TimeUnit.SECONDS)
        }
        val c = server.phone(app, "alex", "mia")
        page(c)
        waitFor(NO_CODE_SENTENCE)
        tap(SET_A_CODE)
        waitFor(NEW_CODE_AGAIN)
        type(NEW_CODE, "4826")
        type(NEW_CODE_AGAIN, "4826")
        sendPastTheLimit(c, SET_CODE)

        // Past the limit the server is asked again what it keeps: a code.
        compose.waitUntilOrSay(30_000) {
            compose.mainClock.advanceTimeBy(250)
            shown(A_CODE_SENTENCE)
        }
        assertFalse(shown("Couldn't set the code. Can't reach the server."))
        assertEquals(true, c.kept("alex").lockSet)
    }

    @Test
    fun change16_C21_aCodeTheServerRemovedWithoutAnAnswerInTimeIsRemovedOnThePhone() {
        // The server removes the code, and its answer comes a byte at a time.
        server.codes = mapOf("alex" to true)
        server.change = { _, _ ->
            server.codes = emptyMap()
            WhosWatchingServer.json("""{"detail":"${" ".repeat(200)}"}""", 403).throttleBody(1, 5, java.util.concurrent.TimeUnit.SECONDS)
        }
        val c = server.phone(app, "alex", "mia")
        page(c)
        waitFor(A_CODE_SENTENCE)
        tap(REMOVE_CODE)
        waitFor(CURRENT_CODE)
        type(CURRENT_CODE, "482913")
        sendPastTheLimit(c, REMOVE_CODE)

        // Past the limit the server is asked again what it keeps: no code,
        // and the dialog says it is removed.
        val couldntRemove = "$COULDNT_REMOVE Can't reach the server."
        compose.waitUntilOrSay(30_000) {
            compose.mainClock.advanceTimeBy(250)
            shown(CODE_REMOVED_TOAST) || shown(couldntRemove)
        }
        assertTrue(shown(CODE_REMOVED_TOAST))
        assertFalse(shown(couldntRemove))
        assertEquals(false, c.kept("alex").lockSet)
    }

    @Test
    fun change16_C21_noAnswerToSettingACodeNorAfterItLeavesTheAccountAsOneWithACode() {
        // The answer comes a byte at a time, and then the server can't be
        // reached at all.
        server.change = { _, _ ->
            server.me = { MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST) }
            WhosWatchingServer.json("""{"detail":"${" ".repeat(200)}"}""", 403).throttleBody(1, 5, java.util.concurrent.TimeUnit.SECONDS)
        }
        val c = server.phone(app, "alex", "mia")
        page(c)
        waitFor(NO_CODE_SENTENCE)
        tap(SET_A_CODE)
        waitFor(NEW_CODE_AGAIN)
        type(NEW_CODE, "4826")
        type(NEW_CODE_AGAIN, "4826")
        sendPastTheLimit(c, SET_CODE)

        compose.waitUntilOrSay(30_000) {
            compose.mainClock.advanceTimeBy(250)
            shown("Couldn't set the code. Can't reach the server.")
        }
        // Not "no code": the code may be set, and the account needs the
        // server's word - without it, it can't be chosen on who's watching.
        assertEquals(true, c.kept("alex").lockSet)
    }

    @Test
    fun change16_C21_whereTheServerKeepsNoCodesTheGroupIsNotShown() {
        // A chino-api older than the lock: /me says nothing of a code.
        server.me = { id -> WhosWatchingServer.json("""{"sub":"$id","name":"$id"}""") }
        val c = server.phone(app, "alex", "mia")
        page(c)
        compose.waitUntilOrSay(30_000) { server.meAsked.contains("alex") }
        // The group shows while the server is asked, and goes with its answer.
        compose.waitUntilOrSay(30_000) { !shown(ACCOUNT_LOCK_TITLE) }
        assertTrue(compose.onAllNodes(hasText("Sign out")).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun change16_C21_aServerWithoutItsDatabaseTakesTheGroupAway() {
        server.change = { _, _ -> MockResponse().setResponseCode(503).setHeader("Content-Type", "text/plain; charset=utf-8").setBody("no database: this server keeps no account codes\n") }
        val c = server.phone(app, "alex", "mia")
        page(c)
        waitFor(NO_CODE_SENTENCE)
        tap(SET_A_CODE)
        waitFor(NEW_CODE_AGAIN)
        type(NEW_CODE, "4826")
        type(NEW_CODE_AGAIN, "4826")
        tap(SET_CODE, dialog = true)
        compose.waitUntilOrSay(30_000) { !shown(ACCOUNT_LOCK_TITLE) }
        assertTrue(compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun change16_C21_forgotCodeSignsInAgainWithThePasswordThenAsksForANewCodeAlone() {
        server.codes = mapOf("alex" to true)
        val c = server.phone(app, "alex", "mia")
        val signIns = SignIns(Tokens(accessToken = "tok-alex", refreshToken = "fresh", expiresAtEpochMillis = Long.MAX_VALUE))
        page(c, signIns)
        waitFor(A_CODE_SENTENCE)
        tap(CHANGE_CODE)
        waitFor(FORGOT_CODE)
        tap(FORGOT_CODE, dialog = true)
        waitFor(SIGN_IN_AGAIN_TO_SET)
        tap(SIGN_IN, dialog = true)

        // Signed in again with the password asked; then set a code, New code
        // fields alone, sent without a current code.
        waitFor(SET_A_CODE)
        compose.waitUntilOrSay(30_000) { fieldLabels() == listOf(NEW_CODE, NEW_CODE_AGAIN) }
        assertEquals(listOf(true), signIns.asked)
        assertEquals("fresh", c.kept("alex").refreshToken)
        type(NEW_CODE, "2468")
        type(NEW_CODE_AGAIN, "2468")
        tap(SET_CODE, dialog = true)
        waitFor("Code set")
        assertEquals("""{"code":"2468","device":"${device(c)}"}""", server.lockRequests.single().third)
    }

    @Test
    fun change16_C21_aForgotCodeSignInAsAnotherAccountIsNotKept() {
        server.codes = mapOf("alex" to true)
        val c = server.phone(app, "alex", "mia")
        // The browser is still signed in as Mia.
        val signIns = SignIns(Tokens(accessToken = "tok-mia", refreshToken = "mias", expiresAtEpochMillis = Long.MAX_VALUE))
        page(c, signIns)
        waitFor(A_CODE_SENTENCE)
        tap(REMOVE_CODE)
        waitFor(FORGOT_CODE)
        tap(FORGOT_CODE, dialog = true)
        waitFor(SIGN_IN_AGAIN_TO_SET)
        tap(SIGN_IN, dialog = true)

        waitFor(anotherAccountsSignIn("Alex"))
        // Nothing kept: Alex's tokens as they were, Mia's untouched, Alex open;
        // sign in offered again, and nothing sent.
        assertEquals("tok-alex", c.kept("alex").accessToken)
        assertEquals(null, c.kept("mia").refreshToken)
        assertEquals("alex", c.accountStore.snapshotBlocking().activeAccount?.id)
        assertTrue(compose.onAllNodes(hasText(SIGN_IN) and hasClickAction() and inDialog).fetchSemanticsNodes().isNotEmpty())
        assertTrue(server.lockRequests.isEmpty())
    }

    @Test
    fun change16_C21_aNewCodeSentTooLateAfterTheSignInAsksToSignInAgain() {
        server.change = { _, _ -> WhosWatchingServer.json("""{"error":"current_needed","detail":"x"}""", 403) }
        val c = server.phone(app, "alex", "mia")
        page(c)
        waitFor(NO_CODE_SENTENCE)
        tap(SET_A_CODE)
        waitFor(NEW_CODE_AGAIN)
        type(NEW_CODE, "4826")
        type(NEW_CODE_AGAIN, "4826")
        tap(SET_CODE, dialog = true)
        waitFor(SIGN_IN_AGAIN_TO_SET)
        assertTrue(compose.onAllNodes(hasText(SIGN_IN) and hasClickAction() and inDialog).fetchSemanticsNodes().isNotEmpty())
    }
}
