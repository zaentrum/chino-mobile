package cloud.nalet.chino.mobile.ui.auth

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import cafe.adriel.voyager.navigator.CurrentScreen
import cafe.adriel.voyager.navigator.Navigator
import cloud.nalet.chino.mobile.App
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.addons.CONTRIBUTIONS_PATH
import cloud.nalet.chino.mobile.data.auth.LocalSignInLauncher
import cloud.nalet.chino.mobile.data.downloads.Reach
import cloud.nalet.chino.mobile.drawnActivityRule
import cloud.nalet.chino.mobile.ui.player.AutoCloseGuard
import cloud.nalet.chino.mobile.ui.player.LocalAutoCloseGuard
import cloud.nalet.chino.mobile.ui.player.PlayerScreen
import cloud.nalet.chino.mobile.ui.player.PlayingIsNotAway
import cloud.nalet.chino.mobile.ui.theme.ChinoTheme
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.auth.SignInLauncher
import cloud.nalet.chino.mobile.data.auth.SignInResult
import cloud.nalet.chino.mobile.data.auth.Tokens
import cloud.nalet.chino.mobile.ui.downloads.signOutOfThisPhone
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Change 3.C16 at the app's start and return (the specification, chino,
 * section 3.5.5), the app drawn whole, as the phone draws it: where an
 * account on the phone has a code, the app opens on who's watching at
 * every start - after it was ended while the code was asked too, which
 * opened nothing - and when it comes back to the front after 15 minutes or
 * more away, a title playing meanwhile not counting as away; add account
 * asks for the password. An account opened without the server's word on
 * its code goes to who's watching as the server answers again. The clock
 * of the 15 minutes is the test's; the accounts are invented: Alex has no
 * code, Mia has one - and where both have one, Alex too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class LockStartAndReturnDrawnTest {
    @get:Rule
    val compose = drawnActivityRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication() as Application
    private val server = WhosWatchingServer().apply { codes = mapOf("mia" to true) }

    /** Every process the test started: each closed after it, so that
     *  nothing of its app runs on into the next test. */
    private val processes = mutableListOf<AppContainer>()

    /** The app sets the image loader of its process as it starts; another
     *  test of this one may have made one already. */
    @OptIn(coil3.annotation.DelicateCoilApi::class)
    @Before
    fun newImageLoader() = coil3.SingletonImageLoader.reset()

    @After
    fun tearDown() {
        // The app and the player's screens taken out of the window, so that
        // nothing of them is drawn on into the next test.
        process = null
        screensOverThePlayer = false
        beside = null
        compose.waitForIdle()
        processes.forEach { it.close() }
        server.shutdown()
    }

    /** A sign-in that says each time whether it asked for the password, and
     *  comes back as [comesBack]. */
    private class CountingSignIn : SignInLauncher {
        val asked = CopyOnWriteArrayList<Boolean>()

        @Volatile var comesBack: SignInResult = SignInResult.Cancelled
        override suspend fun signIn(): SignInResult = signIn(askPassword = false)
        override suspend fun signIn(askPassword: Boolean): SignInResult {
            asked += askPassword
            return comesBack
        }
    }

    private val signIn = CountingSignIn()

    /** The app as each process draws it: a new one draws it anew. */
    private var process by mutableStateOf<AppContainer?>(null)

    /** Whether the screens of [thePlayerOpenWithoutTheServer] are drawn. */
    private var screensOverThePlayer by mutableStateOf(true)

    /** Drawn beside the app: the player's part of it, say. */
    private var beside by mutableStateOf<(@androidx.compose.runtime.Composable () -> Unit)?>(null)

    private var now = 1_000_000L

    /** A player of the platform's kind, playing a title until it is told
     *  otherwise ([playing]). */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private class TitlePlayer : androidx.media3.common.SimpleBasePlayer(android.os.Looper.getMainLooper()) {
        var playing = true
            set(value) {
                field = value
                invalidateState()
            }

        /** The title played to its end. */
        var ended = false
            set(value) {
                field = value
                invalidateState()
            }

        override fun getState(): State = State.Builder()
            .setAvailableCommands(androidx.media3.common.Player.Commands.Builder().add(androidx.media3.common.Player.COMMAND_PLAY_PAUSE).build())
            .setPlaylist(listOf(MediaItemData.Builder("title").build()))
            .setPlaybackState(if (ended) androidx.media3.common.Player.STATE_ENDED else androidx.media3.common.Player.STATE_READY)
            .setPlayWhenReady(playing, androidx.media3.common.Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .build()
    }

    private fun start(c: AppContainer) {
        processes += c
        c.lockClock = { now }
        if (process == null) {
            process = c
            compose.setContent {
                process?.let { key(it) { App(container = it, signInLauncher = signIn) } }
                beside?.invoke()
            }
        } else {
            process = c
        }
        compose.waitForIdle()
    }

    private val inDialog = hasAnyAncestor(isDialog())

    private fun shown(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun onWhosWatching() = shown("Who's watching?")

    /** Waits for [done], moving the test's clock on a quarter of a second at
     *  each look: the app's start waits on that clock. The 15 minutes away
     *  are on the test's own clock ([now]), which this doesn't move. */
    private fun waitMovingTheClock(done: () -> Boolean) = compose.waitUntil(30_000) {
        compose.mainClock.advanceTimeBy(250)
        done()
    }

    /** As [waitMovingTheClock], the main thread's own clock moved on too,
     *  3 seconds at each look: the shell looks at the server every 15
     *  seconds on it. Every frame of those seconds is drawn, so it waits
     *  longer. */
    private fun waitForTheShellsLooks(done: () -> Boolean) = compose.waitUntil(90_000) {
        compose.mainClock.advanceTimeBy(250)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(3, java.util.concurrent.TimeUnit.SECONDS)
        done()
    }

    private fun AppContainer.open() = accountStore.snapshotBlocking().activeAccount?.id

    /** The phone with Alex open and Mia, whose code it has been told of. */
    private fun phone(): AppContainer = server.phone(app, "alex", "mia").also {
        runBlocking { it.accountStore.keepLockAndCap("mia", lockSet = true, capped = false) }
    }

    /** Alex chosen on who's watching: no code, the shell. */
    private fun openAlex() {
        waitMovingTheClock { onWhosWatching() }
        compose.onNode(hasText("Alex") and hasClickAction()).performClick()
        waitMovingTheClock { !onWhosWatching() }
    }

    /** The phone with Alex open and Mia, both with a code the phone has
     *  been told of. [downloads]: it keeps downloads, as Android does. */
    private fun bothWithACode(downloads: Boolean = false, disk: DiskStore? = null): AppContainer {
        server.codes = mapOf("alex" to true, "mia" to true)
        if (downloads) connected()
        return server.phone(app, "alex", "mia", downloads = downloads, disk = disk).also {
            runBlocking {
                it.accountStore.keepLockAndCap("alex", lockSet = true, capped = false)
                it.accountStore.keepLockAndCap("mia", lockSet = true, capped = false)
            }
        }
    }

    /** The phone has a connection: the app asks the server, which may not
     *  answer ([WhosWatchingServer.down]). */
    private fun connected() {
        val cm = app.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
        org.robolectric.Shadows.shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        org.robolectric.Shadows.shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
    }

    /** Alex chosen on who's watching, the server cut off: Alex, the
     *  account open last, opens without its code. */
    private fun openAlexWithoutTheServer() {
        // Who's watching, its questions to the server answered and each
        // answer had by the app: none still on its way once it is cut off -
        // nor one the server was answering as it was cut off.
        val c = processes.last()
        waitMovingTheClock { onWhosWatching() && server.answersHad(c) }
        server.down = true
        waitMovingTheClock { server.answersHad(c) }
        compose.onNode(hasText("Alex") and hasClickAction()).performClick()
        waitMovingTheClock { !onWhosWatching() }
    }

    /** Waits until the app looked at the server [times] more while it
     *  can't be reached. */
    private fun looksWithoutAnAnswer(times: Int) {
        val from = server.askedWhileDown.get()
        waitForTheShellsLooks { server.askedWhileDown.get() >= from + times }
    }

    /** Waits until the server gave [times] more answers. */
    private fun AppContainer.answered(times: Int) {
        val from = serverReach.answers.value
        waitForTheShellsLooks { serverReach.answers.value >= from + times }
    }

    /** Choosing Alex on who's watching asks Alex's code. */
    private fun choosingAlexAsksTheCode() {
        compose.onNode(hasText("Alex") and hasClickAction()).performClick()
        waitMovingTheClock { shown(ENTER_CODE_TITLE) }
    }

    private fun away(ms: Long, whilePlaying: (() -> Unit)? = null) {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        now += ms / 2
        whilePlaying?.invoke()
        now += ms - ms / 2
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
    }

    @Test
    fun change3_C16_theAppEndedWhileTheCodeIsAskedOpensNothingAndStartsOnWhosWatching() {
        start(phone())
        waitMovingTheClock { onWhosWatching() }
        compose.onNode(hasText("Mia") and hasClickAction()).performClick()
        compose.waitUntil(30_000) { shown(ENTER_CODE_TITLE) }
        compose.onNode(hasSetTextAction() and inDialog).performTextInput("48")

        // The app ends with the question open, and starts again: a new
        // process over the same storage, as the ended one left it.
        start(server.again(app))

        waitMovingTheClock { onWhosWatching() }
        assertFalse(shown(ENTER_CODE_TITLE))
        assertEquals("alex", process!!.open())
        assertTrue(server.lockRequests.isEmpty())
    }

    @Test
    fun change3_C16_backAfterFifteenMinutesWhosWatchingOpensUnderThemNot() {
        val c = phone()
        start(c)
        openAlex()

        away(AWAY_MS - 1_000)
        assertFalse(onWhosWatching())

        away(AWAY_MS)
        waitMovingTheClock { onWhosWatching() }
        // The account that was open stays the active one until another is
        // chosen.
        assertEquals("alex", c.open())
    }

    @Test
    fun change3_C16_aTitlePlayingMeanwhileIsNotAway() {
        val c = phone()
        start(c)
        openAlex()

        // The player's part that keeps the app here while a title plays.
        val player = TitlePlayer()
        beside = { CompositionLocalProvider(LocalAppContainer provides c) { PlayingIsNotAway(player) } }
        compose.waitForIdle()

        // Twenty minutes away, a title playing in picture in picture until
        // ten minutes before the return.
        away(20 * 60_000L) {
            compose.mainClock.advanceTimeBy(2_000)
            player.playing = false
            compose.mainClock.advanceTimeBy(2_000)
        }
        assertEquals(PLAYING_IS_NOT_AWAY, !onWhosWatching())
    }

    @Test
    fun change3_C16_aProcessTheSystemBringsBackOpensOnWhosWatchingAWindowMadeAnewNot() {
        val restoration = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        var current = phone().also { processes += it }
        restoration.setContent { App(container = current, signInLauncher = signIn) }
        openAlex()
        val shell = hasContentDescription(", user menu", substring = true)
        waitMovingTheClock { compose.onAllNodes(shell).fetchSemanticsNodes().isNotEmpty() }

        // The window made anew in the same process - the phone turned, say:
        // the account's screens stay.
        restoration.emulateSavedInstanceStateRestore()
        waitMovingTheClock { compose.onAllNodes(shell).fetchSemanticsNodes().isNotEmpty() }
        assertFalse(onWhosWatching())

        // The process ended by the system and brought back with what it
        // saved: a new process, which opens on who's watching.
        current = server.again(app).also { processes += it }
        restoration.emulateSavedInstanceStateRestore()
        waitMovingTheClock { onWhosWatching() }
        assertTrue(compose.onAllNodes(shell).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun change3_C16_withoutACodeOnThePhoneTheAppStaysWhereItWas() {
        val c = server.phone(app, "alex", "mia")
        server.codes = emptyMap()
        start(c)
        // The server said of both that they have no code.
        waitMovingTheClock { c.accountStore.snapshotBlocking().accounts.all { it.lockSet == false } }
        openAlex()

        away(AWAY_MS * 4)
        assertFalse(onWhosWatching())
    }

    @Test
    fun change3_C16_addAccountAsksForThePassword() {
        start(phone())
        waitMovingTheClock { onWhosWatching() }
        // The sign-in is offered once the server was asked for it, or the
        // sign-in's own wait for it is over: add account is tapped until it
        // signs in, the clock moving on meanwhile.
        compose.waitUntil(30_000) {
            compose.onNode(hasText("Add account") and hasClickAction()).performClick()
            compose.mainClock.advanceTimeBy(250)
            signIn.asked.isNotEmpty()
        }
        assertEquals(true, signIn.asked.first())
    }

    @Test
    fun change3_C16_anAccountOpenedWithoutTheServerGoesToWhosWatchingAsItAnswersAgain() {
        val c = bothWithACode()
        start(c)
        openAlexWithoutTheServer()
        assertEquals("alex", c.open())
        assertTrue(server.lockRequests.isEmpty())

        // As long as the server can't be reached, Alex stays open.
        looksWithoutAnAnswer(1)
        assertFalse(onWhosWatching())

        // The server answers again: who's watching, though nobody did a
        // thing; Alex is still the active account, and asks its code.
        server.down = false
        waitForTheShellsLooks { onWhosWatching() }
        assertEquals("alex", c.open())
        choosingAlexAsksTheCode()
    }

    @Test
    fun change3_C16_startedWithoutTheServerOnTheDownloadsWhosWatchingOnceItAnswers() {
        val c = bothWithACode(downloads = true)
        server.down = true
        start(c)
        looksWithoutAnAnswer(2)
        assertFalse(onWhosWatching())
        assertEquals("alex", c.open())

        server.down = false
        waitForTheShellsLooks { onWhosWatching() }
        assertEquals("alex", c.open())
        choosingAlexAsksTheCode()
    }

    @Test
    fun change3_C16_startedAgainOnceTheServerIsBackAnAccountOpenedWithoutItIsNotOpen() {
        start(bothWithACode())
        openAlexWithoutTheServer()

        // The app ends, and starts again with the server back.
        server.down = false
        start(server.again(app))
        waitMovingTheClock { onWhosWatching() }
        choosingAlexAsksTheCode()
    }

    @Test
    fun change3_C16_backAfterFifteenMinutesWithoutTheServerWhosWatchingOnceItAnswers() {
        val c = bothWithACode()
        start(c)
        waitMovingTheClock { onWhosWatching() }
        choosingAlexAsksTheCode()
        compose.onNode(hasSetTextAction() and inDialog).performTextInput("4821")
        compose.onNode(hasText(UNLOCK) and hasClickAction() and inDialog).performClick()
        waitMovingTheClock { !onWhosWatching() }

        server.down = true
        away(AWAY_MS)
        openAlexWithoutTheServer()
        looksWithoutAnAnswer(1)
        assertFalse(onWhosWatching())

        server.down = false
        waitForTheShellsLooks { onWhosWatching() }
        assertEquals("alex", c.open())
    }

    @Test
    fun change3_C16_anAccountWithoutACodeOpenedWithoutTheServerStaysOpenAsItAnswers() {
        val c = phone()
        runBlocking { c.accountStore.keepLockAndCap("alex", lockSet = false, capped = false) }
        start(c)
        openAlexWithoutTheServer()

        server.down = false
        c.answered(1)
        compose.mainClock.advanceTimeBy(250)
        compose.waitForIdle()
        assertFalse(onWhosWatching())
        assertEquals("alex", c.open())
    }

    @Test
    fun change3_C16_backAfterFifteenMinutesInChangeServerWhosWatchingOpens() {
        val c = phone()
        start(c)
        openAlex()
        // Settings, from the avatar's menu, and change server in it: the
        // server's address asked over the account's screens.
        compose.onNode(hasContentDescription(", user menu", substring = true) and hasClickAction()).performClick()
        val menuItem = hasAnyAncestor(isPopup()) and hasText("settings") and hasClickAction()
        compose.waitUntil(5_000) { compose.onAllNodes(menuItem).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(menuItem).performClick()
        waitMovingTheClock { shown(CHANGE_SERVER) }
        compose.onNode(hasText(CHANGE_SERVER) and hasClickAction()).performScrollTo().performClick()
        waitMovingTheClock { shown(SERVER_ADDRESS_ASKED) }

        away(AWAY_MS)
        waitMovingTheClock { onWhosWatching() }
        assertFalse(shown(SERVER_ADDRESS_ASKED))
        assertEquals("alex", c.open())
    }

    /** Who's watching and the screens over it, with the player's part
     *  [playing] beside them: Alex opened without the server, and a title's
     *  player opened over the shell. */
    private fun thePlayerOpenWithoutTheServer(c: AppContainer, playing: (@androidx.compose.runtime.Composable () -> Unit)? = null): Navigator {
        processes += c
        lateinit var nav: Navigator
        compose.setContent {
            CompositionLocalProvider(
                LocalAppContainer provides c,
                LocalSignInLauncher provides signIn,
                LocalAutoCloseGuard provides AutoCloseGuard(),
            ) {
                ChinoTheme {
                    if (screensOverThePlayer) {
                        Navigator(AccountPickerScreen()) {
                            nav = it
                            WhosWatchingOnceTheServerAnswers(it)
                            CurrentScreen()
                        }
                        playing?.invoke()
                    }
                }
            }
        }
        openAlexWithoutTheServer()
        compose.runOnUiThread { nav.push(PlayerScreen(itemId = "film")) }
        compose.waitForIdle()
        return nav
    }

    /** The server answers again while the player is open: it stays open. */
    private fun theServerAnswersWhileItPlays(c: AppContainer, nav: Navigator) {
        server.down = false
        assertEquals(Reach.Reachable, runBlocking { c.serverReach.check() })
        compose.waitForIdle()
        assertEquals(PLAYING_IS_NOT_AWAY, nav.lastItem is PlayerScreen)
    }

    @Test
    fun change3_C16_theServerAnsweringWhileThePlayerIsOpenWhosWatchingAsItCloses() {
        val c = bothWithACode()
        val nav = thePlayerOpenWithoutTheServer(c)
        theServerAnswersWhileItPlays(c, nav)

        // Closed with Back: who's watching.
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitMovingTheClock { onWhosWatching() }
        assertEquals("alex", c.open())
    }

    @Test
    fun change3_C16_theServerAnsweringWhileATitlePlaysWhosWatchingAsItPlaysToItsEnd() {
        val c = bothWithACode()
        val player = TitlePlayer()
        val nav = thePlayerOpenWithoutTheServer(c) { PlayingIsNotAway(player) }
        theServerAnswersWhileItPlays(c, nav)

        // Paused and played on: the same title, still open.
        player.playing = false
        compose.mainClock.advanceTimeBy(2_000)
        player.playing = true
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertEquals(PLAYING_IS_NOT_AWAY, nav.lastItem is PlayerScreen)

        // The title plays to its end: who's watching, the player not closed
        // by anyone.
        player.ended = true
        waitMovingTheClock { onWhosWatching() }
        assertEquals("alex", c.open())
    }

    @Test
    fun change3_C16_theServerAnsweringWhileATitlePlaysWhosWatchingAsTheNextOneStarts() {
        val c = bothWithACode()
        val nav = thePlayerOpenWithoutTheServer(c)
        theServerAnswersWhileItPlays(c, nav)

        // The next episode starts in the player: by hand or by itself, the
        // player gives its place to one of that title, as it does.
        compose.runOnUiThread { nav.replace(PlayerScreen(itemId = "film-2", fromStart = true)) }
        waitMovingTheClock { onWhosWatching() }
        assertEquals("alex", c.open())
    }

    @Test
    fun change3_C16_anAddonsAnswerIsTheServersAnswerToo() {
        val c = bothWithACode()
        start(c)
        openAlexWithoutTheServer()

        // The server answers again, its addons' routes alone: the content an
        // addon's page shows, asked as the page asks it.
        server.addonsOnly = true
        server.down = false
        val answer = runBlocking { c.contributionsHttp.content("$CONTRIBUTIONS_PATH/sample/kept", "tok-alex") }
        assertEquals(200, answer.status)
        waitMovingTheClock { onWhosWatching() }
        assertEquals("alex", c.open())
    }

    /** Mia's account, which has a code, the one left: Alex, open until now,
     *  signed out. */
    private fun miaLeft(): AppContainer = phone().also { runBlocking { signOutOfThisPhone(it, "alex") } }

    /** Add account on who's watching, tapped until it signs in: it is offered
     *  once the server was asked for its sign-in. */
    private fun addAccount() {
        compose.waitUntil(30_000) {
            if (signIn.asked.isEmpty()) compose.onNode(hasText("Add account") and hasClickAction()).performClick()
            compose.mainClock.advanceTimeBy(250)
            signIn.asked.isNotEmpty()
        }
    }

    @Test
    fun change3_C16_signingInAgainOpensTheOneAccountLeft() {
        val c = miaLeft()
        signIn.comesBack = SignInResult.Success(Tokens("tok-mia", null, Long.MAX_VALUE))
        start(c)
        waitMovingTheClock { onWhosWatching() }

        addAccount()

        waitMovingTheClock { !onWhosWatching() }
        assertEquals("mia", c.open())
        // The password was asked, which stands in for the code.
        assertEquals(listOf(true), signIn.asked.toList())
        assertFalse(shown(ENTER_CODE_TITLE))
        assertTrue(server.lockRequests.isEmpty())
    }

    @Test
    fun change3_C16_theOneAccountLeftWithoutTheServerNeedsTheServer() {
        val c = miaLeft()
        server.down = true
        start(c)

        // Said as who's watching opens, as with several accounts.
        waitMovingTheClock { shown(NEEDS_THE_SERVER) }
        compose.onNode(hasText("Mia") and hasClickAction()).performClick()
        waitMovingTheClock { server.answersHad(c) }
        assertFalse(shown(ENTER_CODE_TITLE))
        assertTrue(onWhosWatching())
        assertNull(c.open())
    }

    @Test
    fun change3_C16_aCodeHalfTypedForTheOneAccountLeftIsGoneAfterFifteenMinutesAway() {
        start(miaLeft())
        waitMovingTheClock { onWhosWatching() }
        compose.onNode(hasText("Mia") and hasClickAction()).performClick()
        waitMovingTheClock { shown(ENTER_CODE_TITLE) }
        compose.onNode(hasSetTextAction() and inDialog).performTextInput("48")

        away(AWAY_MS)

        // Who's watching anew: the question and its digits are gone.
        waitMovingTheClock { !shown(ENTER_CODE_TITLE) }
        assertTrue(onWhosWatching())
    }

    /** [name] removed on who's watching, its question answered. */
    private fun removeOnWhosWatching(name: String) {
        compose.onNode(hasContentDescription("remove account") and hasAnyAncestor(hasText(name))).performClick()
        compose.onNode(hasText("remove account") and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        val c = processes.last()
        waitMovingTheClock {
            c.accountStore.snapshotBlocking().accounts.size == 1 &&
                compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun change3_C16_theOtherAccountRemovedOnWhosWatchingAtTheStartTheOneLeftAsksItsCode() {
        // Alex, open until now, has a code, and who's watching asks at the
        // start; Mia's account goes there.
        start(bothWithACode())
        waitMovingTheClock { onWhosWatching() }
        removeOnWhosWatching("Mia")

        choosingAlexAsksTheCode()
    }

    @Test
    fun change3_C16_theOtherAccountRemovedOnWhosWatchingTheNextStartAsksToo() {
        start(bothWithACode())
        waitMovingTheClock { onWhosWatching() }
        removeOnWhosWatching("Mia")

        start(server.again(app))

        waitMovingTheClock { onWhosWatching() }
        choosingAlexAsksTheCode()
    }

    @Test
    fun change3_C16_theOneAccountLeftWithoutACodeStartsOnHome() {
        val c = server.phone(app, "alex", "mia")
        server.codes = emptyMap()
        start(c)
        waitMovingTheClock { onWhosWatching() && c.accountStore.snapshotBlocking().accounts.all { it.lockSet == false } }
        removeOnWhosWatching("Mia")

        val next = server.again(app)
        start(next)

        waitMovingTheClock { compose.onAllNodes(hasContentDescription(", user menu", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        assertFalse(onWhosWatching())
    }

    private fun drawn(matcher: androidx.compose.ui.test.SemanticsMatcher) =
        compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private val avatar = hasContentDescription(", user menu", substring = true)

    private val switchAccount = hasText("Switch account") and hasClickAction()

    /** The avatar, then settings. */
    private fun openSettings() {
        waitMovingTheClock { drawn(avatar) }
        compose.onNode(avatar).performClick()
        waitMovingTheClock { drawn(hasText("settings") and hasClickAction()) }
        compose.onNode(hasText("settings") and hasClickAction()).performClick()
        waitMovingTheClock { drawn(switchAccount) }
    }

    /** The one account left, Alex, removed Mia, open without the server's
     *  word on its code. */
    private fun alexLeftOpenWithoutItsCode() {
        start(bothWithACode())
        waitMovingTheClock { onWhosWatching() }
        removeOnWhosWatching("Mia")
        openAlexWithoutTheServer()
    }

    @Test
    fun change3_C16_switchAccountToTheOneOpenedWithoutItsCodeDoesNotOpenItForGood() {
        alexLeftOpenWithoutItsCode()

        // Settings, Switch account, Alex again, the server still cut off.
        openSettings()
        compose.onNode(switchAccount).performScrollTo().performClick()
        waitMovingTheClock { onWhosWatching() }
        compose.onNode(hasText("Alex") and hasClickAction()).performClick()
        waitMovingTheClock { !onWhosWatching() }

        server.down = false
        waitForTheShellsLooks { onWhosWatching() }
        assertTrue(server.lockRequests.isEmpty())
    }

    @Test
    fun change3_C16_theOneLeftOpenedWithoutItsCodeGoesToWhosWatchingAsTheServerAnswers() {
        alexLeftOpenWithoutItsCode()

        server.down = false
        waitForTheShellsLooks { onWhosWatching() }
    }

    @Test
    fun change3_C16_theOneLeftOpenedWithoutItsCodeStartedOnlineIsOnWhosWatching() {
        alexLeftOpenWithoutItsCode()

        server.down = false
        start(server.again(app))

        waitForTheShellsLooks { onWhosWatching() }
    }

    @Test
    fun change3_C16_theOneLeftOpenedWithoutItsCodeStartedOfflineIsOnWhosWatching() {
        alexLeftOpenWithoutItsCode()

        // As with several accounts, where the phone keeps no downloads.
        start(server.again(app))

        waitMovingTheClock { onWhosWatching() || drawn(avatar) }
        assertTrue(onWhosWatching())
    }

    @Test
    fun change3_C16_backAfterFifteenMinutesTheOneLeftOpenedWithoutItsCodeIsOnWhosWatching() {
        alexLeftOpenWithoutItsCode()

        away(AWAY_MS)

        waitMovingTheClock { onWhosWatching() }
    }

    @Test
    fun change3_C16_aCodeSetLaterTheOpenOnlyAccountStartsOnHome() {
        val c = server.phone(app, "alex", "mia")
        server.codes = emptyMap()
        start(c)
        waitMovingTheClock { onWhosWatching() && c.accountStore.snapshotBlocking().accounts.all { it.lockSet == false } }
        removeOnWhosWatching("Mia")
        val next = server.again(app)
        start(next)
        waitMovingTheClock { drawn(avatar) }

        // Alex, open on home, sets a code on the account page.
        server.codes = mapOf("alex" to true)
        runBlocking { next.accountStore.keepLockAndCap("alex", lockSet = true, capped = false) }
        start(server.again(app))

        waitMovingTheClock { onWhosWatching() || drawn(avatar) }
        assertFalse(onWhosWatching())
    }

    @Test
    fun change3_C16_anAccountOpenedWithoutTheServerThenKnownToHaveNoCodeStartsOnHome() {
        connected()
        server.codes = emptyMap()
        val c = server.phone(app, "alex", downloads = true)
        // Opened without the server before it ever said whether there is a
        // code; it said none, and the app ended before a tap.
        runBlocking {
            c.accountStore.setActive("alex", withoutItsCode = true)
            c.accountStore.keepLockAndCap("alex", lockSet = false, capped = false)
        }
        val next = server.again(app, downloads = true)
        start(next)

        waitForTheShellsLooks { onWhosWatching() || next.serverReach.answers.value > 0 && drawn(avatar) }
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()

        assertFalse(onWhosWatching())
        assertFalse(next.accountStore.snapshotBlocking().openWithoutItsCode)
    }

    @Test
    fun change3_C16_aWindowMadeAnewAfterTheCodeKeepsTheScreens() {
        val restoration = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        val c = miaLeft().also { processes += it }
        restoration.setContent { App(container = c, signInLauncher = signIn) }
        waitMovingTheClock { onWhosWatching() }
        compose.onNode(hasText("Mia") and hasClickAction()).performClick()
        waitMovingTheClock { shown(ENTER_CODE_TITLE) }
        compose.onNode(hasSetTextAction() and inDialog).performTextInput("4821")
        compose.onNode(hasText(UNLOCK) and hasClickAction() and inDialog).performClick()
        waitMovingTheClock { !onWhosWatching() }
        openSettings()

        // The window made anew in the same process - the font size changed,
        // say: the screens stay, as a playing title's would.
        restoration.emulateSavedInstanceStateRestore()

        waitMovingTheClock { drawn(switchAccount) || drawn(avatar) || onWhosWatching() }
        assertTrue(drawn(switchAccount))
    }

    /** [name] chosen on who's watching, and the tile busy no more. */
    private fun chooseAndWaitUntilDone(name: String) {
        compose.onNode(hasText(name) and hasClickAction()).performClick()
        waitMovingTheClock { !drawn(androidx.compose.ui.test.hasStateDescription("busy")) }
    }

    /** Who's watching on a phone whose disk has no room, its questions to
     *  the server answered. */
    private fun whosWatchingOnAFullDisk(disk: DiskStore, c: AppContainer) {
        disk.writesLeft = 0
        start(c)
        waitMovingTheClock { onWhosWatching() && server.meAsked.size >= 2 && server.answersHad(c) }
    }

    @Test
    fun change3_C16_onAFullDiskWhosWatchingStaysAndNothingIsRemoved() {
        val disk = DiskStore()
        val c = server.phone(app, "alex", "mia", disk = disk)
        server.codes = emptyMap()
        whosWatchingOnAFullDisk(disk, c)

        compose.onNode(hasContentDescription("remove account") and hasAnyAncestor(hasText("Mia"))).performClick()
        compose.onNode(hasText("remove account") and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        waitMovingTheClock { !drawn(isDialog()) }
        chooseAndWaitUntilDone("Alex")

        assertTrue(onWhosWatching())
        assertEquals(2, c.accountStore.snapshotBlocking().accounts.size)
    }

    @Test
    fun change3_C16_onAFullDiskOnceItHasRoomTheAccountLeftStillAsksAtTheNextStart() {
        val disk = DiskStore()
        val c = bothWithACode(disk = disk)
        whosWatchingOnAFullDisk(disk, c)
        disk.writesLeft = Int.MAX_VALUE

        removeOnWhosWatching("Mia")
        start(server.again(app, disk = disk))

        waitMovingTheClock { onWhosWatching() || drawn(avatar) }
        assertTrue(onWhosWatching())
    }

    @Test
    fun change3_C16_onAFullDiskAStartWithoutTheServerIsWhosWatchingNotTheDownloads() {
        val disk = DiskStore()
        val c = bothWithACode(downloads = true, disk = disk)
        server.down = true
        disk.writesLeft = 0
        start(c)

        waitMovingTheClock { onWhosWatching() || drawn(avatar) }
        assertTrue(onWhosWatching())
        chooseAndWaitUntilDone("Alex")
        assertTrue(onWhosWatching())
        assertFalse(c.accountStore.snapshotBlocking().openWithoutItsCode)
    }

    @Test
    fun change3_C16_aSignInThatCannotBeKeptAsOpenOpensNoOtherAccount() {
        val disk = DiskStore()
        val c = bothWithACode(disk = disk)
        signIn.comesBack = SignInResult.Success(Tokens("tok-mia", null, Long.MAX_VALUE))
        start(c)
        waitMovingTheClock { onWhosWatching() && server.meAsked.size >= 2 && server.answersHad(c) }
        // Room for the signed-in account, none to keep it as the open one.
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        disk.writesLeft = 1

        addAccount()
        // Looked at the screen each time, so that the app's own thread runs.
        waitMovingTheClock {
            onWhosWatching()
            disk.writesLeft == 0
        }
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()

        assertTrue(onWhosWatching())
    }

    private companion object {
        const val CHANGE_SERVER = "Change server"
        const val SERVER_ADDRESS_ASKED = "Server address"
    }
}
