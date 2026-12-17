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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.semantics.Role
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
                            displayName = activeAccount?.displayName ?: "Account",
                            email = activeAccount?.email.orEmpty(),
                        )
                        // Under who is signed in (16.C21).
                        activeAccount?.let { AccountLockGroup(it, Modifier.padding(top = 16.dp)) }
                        SignOutItem(enabled = !signOut.running, onClick = signOut::press, modifier = Modifier.padding(top = 16.dp))
                        SignOutQuestion(signOut)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ProfileHeader(onBack: () -> Unit, title: String = "Account") {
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
    // Mirrors web's identity card: #161B22 fill, #30363D hairline, avatar +
    // name/email. On a phone the row stays single-line; the name and the
    // email truncate. Sign out is an item of its own, last ([SignOutItem]).
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RectangleShape)
            .background(ChinoSurface)
            .border(width = 1.dp, color = ChinoBorder, shape = RectangleShape)
            .padding(16.dp),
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

/**
 * Sign out: last of the account's items, in a box of its own, its icon and
 * its word. It takes no press while a sign-out runs.
 */
@Composable
private fun SignOutItem(enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(ChinoSurface)
            .border(width = 1.dp, color = ChinoBorder, shape = RectangleShape)
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = Lucide.LogOut,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(20.dp),
        )
        Text(text = "Sign out", color = Color.White, fontSize = 15.sp)
    }
}
