package cloud.nalet.chino.mobile.ui.auth

import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.AccountStore
import cloud.nalet.chino.mobile.data.auth.Learned
import cloud.nalet.chino.mobile.data.auth.LockAndCap
import cloud.nalet.chino.mobile.data.downloads.Reach
import cloud.nalet.chino.mobile.data.downloads.StartScreen
import cloud.nalet.chino.mobile.data.downloads.startScreen
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Change 3.C16's rules that need no screen (the specification, chino,
 * section 3.5.5, its words in 3.9): the sentences of a wrong code and of the
 * stopped tries, what each answer makes of the dialog, when the app was
 * away, which accounts are dimmed without the server, and where the app
 * opens without it.
 */
class EnterCodeWordsTest {
    @Test
    fun change3_C16_aWrongCodeSaysTheTriesLeft() {
        assertEquals("That isn't the code. 4 tries left.", wrongCodeSentence(4))
        assertEquals("That isn't the code. 2 tries left.", wrongCodeSentence(2))
        assertEquals("That isn't the code. 1 try left.", wrongCodeSentence(1))
    }

    @Test
    fun change3_C16_theStoppedTriesInMinutesRoundedUp() {
        assertEquals("Too many wrong codes. Try again in 15 minutes.", lockedSentence(900))
        assertEquals("Too many wrong codes. Try again in 15 minutes.", lockedSentence(841))
        assertEquals("Too many wrong codes. Try again in 14 minutes.", lockedSentence(840))
        assertEquals("Too many wrong codes. Try again in 2 minutes.", lockedSentence(61))
        assertEquals("Too many wrong codes. Try again in 1 minute.", lockedSentence(60))
        assertEquals("Too many wrong codes. Try again in less than a minute.", lockedSentence(59))
        assertEquals("Too many wrong codes. Try again in less than a minute.", lockedSentence(1))
    }

    @Test
    fun change3_C16_everyAnswerButNoAnswerEmptiesTheField() {
        assertEquals(CodeAsking.Typing(wrong = 3) to true, afterAnswer(Unlock.Wrong(3)))
        assertEquals(CodeAsking.Locked(900) to true, afterAnswer(Unlock.Locked(900)))
        assertEquals(CodeAsking.Typing(form = true) to true, afterAnswer(Unlock.CodeForm))
        // Try again sends the code still in the field.
        assertEquals(CodeAsking.Unreachable to false, afterAnswer(Unlock.NoAnswer))
        // The dialog closes.
        assertNull(afterAnswer(Unlock.Opened))
        assertNull(afterAnswer(Unlock.SignInRefused))
    }

    @Test
    fun change3_C16_awayIsCountedFromLeavingOrFromTheLastMomentATitlePlayed() {
        var now = 0L
        val clock = AwayClock { now }
        // Never left: not away.
        assertNull(clock.cameBack())
        clock.left()
        now = AWAY_MS
        assertEquals(AWAY_MS, clock.cameBack())
        // Once only.
        assertNull(clock.cameBack())

        // A title plays on in picture in picture for 20 minutes after the app
        // left, then stops: away from then on.
        now = 0
        clock.left()
        now = 20 * 60_000L
        clock.playing()
        now += 5 * 60_000L
        assertEquals(if (PLAYING_IS_NOT_AWAY) 5 * 60_000L else 25 * 60_000L, clock.cameBack())
    }

    @Test
    fun change3_C16_theLockHoldsForACodeOrOneNeverAskedAbout() {
        fun a(id: String, lock: Boolean?) = Account(id, id, "", "t", null, 0, 0, lockSet = lock)
        assertFalse(lockHolds(listOf(a("alex", true))))
        assertFalse(lockHolds(listOf(a("alex", false), a("mia", false))))
        assertTrue(lockHolds(listOf(a("alex", true), a("mia", false))))
        // Never asked about is not "no code": the account may have one.
        assertTrue(lockHolds(listOf(a("alex", false), a("mia", null))))
        // One account is asked for while nobody is open.
        assertTrue(lockHolds(listOf(a("alex", true)), nobodyIsOpen = true))
        assertFalse(lockHolds(listOf(a("alex", false)), nobodyIsOpen = true))
    }

    @Test
    fun change3_C16_withoutTheServerAnAccountWithACodeOrNeverAskedIsDimmed() {
        fun a(id: String, lock: Boolean?) = Account(id, id, "", "t", null, 0, 0, lockSet = lock)
        val alex = a("alex", true)
        val mia = a("mia", false)
        val ben = a("ben", null)
        val phone = AccountStore.Snapshot(listOf(alex, mia, ben), activeAccount = mia)
        assertEquals(true, needsTheServer("alex", Learned.NoAnswer, phone))
        assertEquals(true, needsTheServer("ben", Learned.NoAnswer, phone))
        assertEquals(false, needsTheServer("mia", Learned.NoAnswer, phone))
        // An answer: not dimmed, whatever it says.
        assertEquals(false, needsTheServer("alex", Learned.Answer(LockAndCap(true, false)), phone))
        // The account open now, where it may stay without the server.
        val alexOpen = phone.copy(activeAccount = alex)
        assertEquals(!WITHOUT_THE_SERVER_THE_OPEN_ACCOUNT_STAYS, needsTheServer("alex", Learned.NoAnswer, alexOpen))
    }

    @Test
    fun change3_C16_withoutTheServerAStartOpensTheAccountOpenLastByTheOwnersRule() {
        fun start(accounts: Int, active: Boolean, rule: Boolean) =
            startScreen(serverConfigured = true, accounts = accounts, hasActiveAccount = active, reach = Reach.Unreachable, downloadsSupported = true, offlineOpensTheOpenAccount = rule)
        assertEquals(StartScreen.Downloads, start(accounts = 3, active = true, rule = true))
        assertEquals(StartScreen.AccountPickerThenDownloads, start(accounts = 3, active = true, rule = false))
        // Nobody open: who's watching, either way.
        assertEquals(StartScreen.AccountPickerThenDownloads, start(accounts = 3, active = false, rule = true))
        // With the server: who's watching for several accounts, either way.
        assertEquals(
            StartScreen.AccountPicker,
            startScreen(serverConfigured = true, accounts = 3, hasActiveAccount = true, reach = Reach.Reachable, downloadsSupported = true, offlineOpensTheOpenAccount = true),
        )
    }
}
