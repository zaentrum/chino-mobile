package cloud.nalet.chino.mobile.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.api.LockAnswer
import cloud.nalet.chino.mobile.data.api.NO_ANSWER_SENTENCE
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.LOCK_ANSWER_MS
import cloud.nalet.chino.mobile.data.auth.Learned
import cloud.nalet.chino.mobile.data.auth.learnLockAndCap
import cloud.nalet.chino.mobile.data.auth.withinTheLimit
import cloud.nalet.chino.mobile.ui.auth.ACCOUNT_LOCK_GROUP_HAS_ITS_STATES
import cloud.nalet.chino.mobile.ui.auth.ACCOUNT_LOCK_TITLE
import cloud.nalet.chino.mobile.ui.auth.A_CODE_SENTENCE
import cloud.nalet.chino.mobile.ui.auth.CHANGE_CODE
import cloud.nalet.chino.mobile.ui.auth.COULDNT_LOAD_LOCK
import cloud.nalet.chino.mobile.ui.auth.NO_CODE_SENTENCE
import cloud.nalet.chino.mobile.ui.auth.REMOVE_CODE
import cloud.nalet.chino.mobile.ui.auth.SET_A_CODE
import cloud.nalet.chino.mobile.ui.auth.TRY_AGAIN
import cloud.nalet.chino.mobile.ui.components.DefaultButton
import cloud.nalet.chino.mobile.ui.components.QuietButton
import cloud.nalet.chino.mobile.ui.components.asPress
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoFg2
import cloud.nalet.chino.mobile.ui.theme.ChinoMono
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import cloud.nalet.chino.mobile.ui.theme.ChinoSurface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** What the group account lock shows. */
sealed interface LockGroup {
    /** The server is asked. */
    data object Loading : LockGroup

    /** The account has a code, or none. */
    data class Known(val set: Boolean) : LockGroup

    /** The server didn't answer. */
    data object CouldntLoad : LockGroup

    /** The server keeps no codes: no group. */
    data object Hidden : LockGroup
}

/** The group after what the server [learned] of the account, where it
 *  [kept] what it said last ([ACCOUNT_LOCK_GROUP_HAS_ITS_STATES] off). */
internal fun lockGroupAfter(learned: Learned, kept: Boolean?): LockGroup = when (learned) {
    is Learned.Answer -> if (learned.lockAndCap.keepsCodes) LockGroup.Known(learned.lockAndCap.lockSet) else LockGroup.Hidden
    else -> when {
        ACCOUNT_LOCK_GROUP_HAS_ITS_STATES -> LockGroup.CouldntLoad
        kept != null -> LockGroup.Known(kept)
        else -> LockGroup.Hidden
    }
}

/**
 * The account page's group **account lock** (change 16.C21 of the
 * specification, chino, section 16.5.7): the design system's card with that
 * title, under who is signed in. Without a code its sentence and **set a
 * code**; with one its sentence, **change code** and **remove code**. Each
 * opens its dialog ([LockCodeDialog]); the server keeps the code and checks
 * the current one. It isn't shown where the server keeps no codes.
 */
@Composable
fun AccountLockGroup(account: Account, modifier: Modifier = Modifier) {
    val container = LocalAppContainer.current
    var group by remember(account.id) { mutableStateOf<LockGroup>(LockGroup.Loading) }
    var asking by remember(account.id) { mutableIntStateOf(0) }
    var dialog by remember(account.id) { mutableStateOf<LockDialogKind?>(null) }

    LaunchedEffect(account.id, asking) {
        group = LockGroup.Loading
        group = lockGroupAfter(container.learnLockAndCap(account.id), container.accountStore.snapshotBlocking().accounts.firstOrNull { it.id == account.id }?.lockSet)
    }

    if (group == LockGroup.Hidden) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(ChinoSurface)
            .border(1.dp, ChinoBorder, RectangleShape),
    ) {
        Text(
            text = ACCOUNT_LOCK_TITLE,
            color = ChinoFg,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            style = ChinoMono,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).semantics { heading() },
        )
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(ChinoBorder))
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (val shown = group) {
                LockGroup.Loading -> Box(modifier = Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.CenterStart) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = ChinoCloudBlue, strokeWidth = 2.dp)
                }
                LockGroup.CouldntLoad -> {
                    Text(text = COULDNT_LOAD_LOCK, color = ChinoFg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, style = ChinoMono)
                    Text(text = NO_ANSWER_SENTENCE, color = ChinoMuted, fontSize = 13.sp)
                    QuietButton(label = TRY_AGAIN, onClick = { asPress { asking++ } })
                }
                is LockGroup.Known -> {
                    Text(text = if (shown.set) A_CODE_SENTENCE else NO_CODE_SENTENCE, color = ChinoFg2, fontSize = 14.sp, lineHeight = 21.sp)
                    if (shown.set) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DefaultButton(label = CHANGE_CODE, onClick = { dialog = LockDialogKind.Change })
                            DefaultButton(label = REMOVE_CODE, onClick = { dialog = LockDialogKind.Remove })
                        }
                    } else {
                        DefaultButton(label = SET_A_CODE, onClick = { dialog = LockDialogKind.Set })
                    }
                }
                LockGroup.Hidden -> Unit
            }
        }
    }

    dialog?.let { kind ->
        LockCodeDialog(
            account = account,
            kind = kind,
            onDone = { set ->
                dialog = null
                group = LockGroup.Known(set)
            },
            onKeepsNoCodes = {
                dialog = null
                group = LockGroup.Hidden
            },
            onDismiss = { dialog = null },
        )
    }
}

/**
 * [code] set as [accountId]'s code - null removes it - with [current], or
 * none after a fresh sign-in: `PUT /api/v1/me/lock` with the account's own
 * token, from this phone's installation id. A busy server has it sent once
 * more after a second, then it is no answer; so is a try that got no
 * answer within [LOCK_ANSWER_MS].
 */
internal suspend fun changeLockOf(container: AppContainer, accountId: String, code: String?, current: String?): LockAnswer {
    val device = container.accountStore.installationId()
    suspend fun send(): LockAnswer {
        val bearer = try {
            container.tokenManager.validAccessTokenOf(accountId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return LockAnswer.NoAnswer
        } ?: return LockAnswer.SignInRefused
        return container.chinoApi.changeLock(bearer, code, current, device)
    }
    // Each try counts as no answer where none came within the limit.
    suspend fun sendWithinTheLimit(): LockAnswer = container.withinTheLimit(LOCK_ANSWER_MS) { send() } ?: LockAnswer.NoAnswer
    val first = sendWithinTheLimit()
    if (first != LockAnswer.Busy) return first
    delay(1_000)
    return sendWithinTheLimit().takeUnless { it == LockAnswer.Busy } ?: LockAnswer.NoAnswer
}
