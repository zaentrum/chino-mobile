package cloud.nalet.chino.mobile.ui.profile

import cloud.nalet.chino.mobile.ui.theme.ChinoBg
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder
import cloud.nalet.chino.mobile.ui.theme.ChinoHeading
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import cloud.nalet.chino.mobile.ui.theme.ChinoSurface
import cloud.nalet.chino.mobile.ui.theme.ChinoSurfaceHi

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.ui.auth.AccountPickerScreen
import cloud.nalet.chino.mobile.ui.auth.AuthScreen
import cloud.nalet.chino.mobile.ui.components.DangerButton
import cloud.nalet.chino.mobile.ui.components.DefaultButton
import cloud.nalet.chino.mobile.ui.settings.DeleteAccountDialog
import com.composables.icons.lucide.Trash2
import com.composables.icons.lucide.Users
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.core.screen.ScreenKey
import cafe.adriel.voyager.core.screen.uniqueScreenKey
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.ui.auth.SignOutQuestion
import cloud.nalet.chino.mobile.ui.auth.rememberSignOut
import cloud.nalet.chino.mobile.ui.components.Avatar
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.LogOut
import com.composables.icons.lucide.Lucide

/**
 * Profile screen reached from "account" in the avatar's menu and from
 * settings. Mirrors chino-web's ProfilePage (/me): the active account's
 * identity (avatar + name + email from the OIDC userinfo claims persisted on
 * the Account), the account lock and a Sign out action. The watch history is
 * not here: it has a page of its own ([WatchHistoryScreen], 16.C29).
 *
 * Sign out removes the active account from the [AccountStore]. The
 * AppContainer's activeAccountId watcher invalidates the stream token on the
 * resulting active-account change. Where we land after removal depends on how
 * many accounts remain: ≥1 → the "Who's watching?" picker; 0 → Auth. This
 * matches the boot-gate heuristic in App.kt.
 */
class ProfileScreen : Screen {
    override val key: ScreenKey = uniqueScreenKey

    @Composable
    override fun Content() {
        val nav = LocalNavigator.currentOrThrow
        val container = LocalAppContainer.current
        val activeAccount by container.accountStore.activeAccount.collectAsState(initial = null)

        val signOut = rememberSignOut()
        // Delete account: the one active when the question opened, held here so
        // it keeps naming it while it is signed out underneath.
        var deleteTarget by remember { mutableStateOf<Account?>(null) }
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            val isWide = maxWidth >= 600.dp
            val outerPad = if (isWide) 24.dp else 16.dp

            LazyColumn(
                contentPadding = PaddingValues(
                    start = outerPad,
                    end = outerPad,
                    top = 0.dp,
                    bottom = outerPad,
                ),
                modifier = Modifier.fillMaxSize().statusBarsPadding(),
            ) {
                item {
                    Column {
                        ProfileHeader(onBack = { nav.pop() })
                        IdentityCard(
                            displayName = activeAccount?.displayName.orEmpty(),
                            email = activeAccount?.email.orEmpty(),
                        )
                        // Under who is signed in (16.C21).
                        activeAccount?.let { AccountLockGroup(it, Modifier.padding(top = 16.dp)) }
                        // What ends a sign-in (16.C12): across the width on a
                        // phone held upright.
                        Column(
                            modifier = Modifier
                                .padding(top = 16.dp)
                                .then(if (isWide) Modifier.widthIn(max = 360.dp) else Modifier)
                                .fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            DefaultButton(
                                label = SWITCH_ACCOUNT,
                                icon = Lucide.Users,
                                onClick = { nav.push(AccountPickerScreen()) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            DefaultButton(
                                label = SIGN_OUT,
                                icon = Lucide.LogOut,
                                enabled = !signOut.running,
                                onClick = signOut::press,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            // Asked first; signed out only once the server
                            // deleted it.
                            DangerButton(
                                label = DELETE_ACCOUNT,
                                icon = Lucide.Trash2,
                                onClick = { deleteTarget = activeAccount },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        SignOutQuestion(signOut)
                    }
                }
            }
        }
        deleteTarget?.let { account ->
            DeleteAccountDialog(
                account = account,
                serverHost = container.serverConfig?.baseUrl
                    ?.substringAfter("://")
                    ?.substringBefore("/")
                    ?.takeIf { it.isNotBlank() },
                onDismiss = { deleteTarget = null },
                // Deleted and signed out: back to the start, as sign out goes -
                // the picker when others remain, Auth when this was the last.
                onSignedOut = { othersRemain ->
                    deleteTarget = null
                    if (othersRemain) nav.replaceAll(AccountPickerScreen()) else nav.replaceAll(AuthScreen())
                },
            )
        }
    }
}

/* The account page's words (section 16.9). */
internal const val ACCOUNT_TITLE = "account"
internal const val SWITCH_ACCOUNT = "switch account"
internal const val SIGN_OUT = "sign out"
internal const val DELETE_ACCOUNT = "delete account"

@Composable
internal fun ProfileHeader(onBack: () -> Unit, title: String = ACCOUNT_TITLE) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RectangleShape)
                .background(ChinoSurfaceHi)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Lucide.ArrowLeft,
                contentDescription = "Back",
                tint = Color.White,
                modifier = Modifier.size(20.dp),
            )
        }
        // The web's h1, in the heading face.
        Text(
            text = title,
            color = Color.White,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            style = ChinoHeading,
        )
    }
}

@Composable
private fun IdentityCard(displayName: String, email: String) {
    // Who is signed in (figure 16.14): the avatar, the name and the email
    // address, both cut to one line.
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Avatar(displayName = displayName, email = email, size = 64.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = displayName,
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (email.isNotBlank() && email != displayName) {
                Text(
                    text = email,
                    color = ChinoMuted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
