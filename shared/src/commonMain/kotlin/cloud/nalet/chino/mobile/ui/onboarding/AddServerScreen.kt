package cloud.nalet.chino.mobile.ui.onboarding

import androidx.compose.ui.graphics.RectangleShape

import cloud.nalet.chino.mobile.ui.theme.ChinoBg
import cloud.nalet.chino.mobile.ui.theme.ChinoOnFill
import cloud.nalet.chino.mobile.ui.theme.ChinoBg2
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder2
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoDim
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoFg2
import cloud.nalet.chino.mobile.ui.theme.ChinoGreen
import cloud.nalet.chino.mobile.ui.theme.ChinoHeading
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import cloud.nalet.chino.mobile.ui.theme.ChinoRed
import cloud.nalet.chino.mobile.ui.theme.ChinoSurface
import cloud.nalet.chino.mobile.ui.theme.ChinoSurfaceHi

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cafe.adriel.voyager.core.screen.Screen
import cloud.nalet.chino.mobile.data.downloads.CHANGE_SERVER_TITLE
import cloud.nalet.chino.mobile.data.downloads.yourDownloadsGoSentence
import cloud.nalet.chino.mobile.ui.downloads.DownloadsGoQuestion
import cloud.nalet.chino.mobile.ui.downloads.LocalDeviceKind
import cafe.adriel.voyager.core.screen.ScreenKey
import cafe.adriel.voyager.core.screen.uniqueScreenKey
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.LocalAppRestart
import cloud.nalet.chino.mobile.ui.auth.AuthScreen
import cloud.nalet.chino.mobile.ui.auth.breakableHost
import cloud.nalet.chino.mobile.ui.components.DefaultButton
import cloud.nalet.chino.mobile.ui.components.InputField
import cloud.nalet.chino.mobile.ui.components.PrimaryButton
import cloud.nalet.chino.mobile.ui.components.QuietButton
import cloud.nalet.chino.mobile.ui.components.SystemBackHandler
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import cloud.nalet.chino.mobile.ui.shell.LogoMark

/**
 * First-run "connect to your server" screen for the neutral self-host client
 * — Voyager-flavoured port of chino-androidtv's ServerSetupScreen. The user
 * types their server address, or one-taps the build-flavor preset / a recent.
 * On submit the model probes the server and, on success, persists the config
 * and asks the host to rebuild the app graph so the just-saved server takes
 * effect (mirrors the TV's process-restart-on-connect). When the restart hook
 * is a no-op (e.g. iOS) we fall back to navigating to AuthScreen directly.
 *
 * [changeServer] = true is the Settings "Change server" entry — it prefills the
 * current server, clears existing accounts on connect, and lets the user back
 * out.
 */
class AddServerScreen(private val changeServer: Boolean = false) : Screen {
    override val key: ScreenKey = uniqueScreenKey

    @Composable
    override fun Content() {
        val container = LocalAppContainer.current
        val nav = LocalNavigator.currentOrThrow
        val restart = LocalAppRestart.current
        val model = remember { AddServerScreenModel(container, clearAccountsOnConnect = changeServer) }
        val state by model.state.collectAsState()
        val recents by model.recents.collectAsState()

        // Prefill: when changing servers, prefer the currently-connected
        // origin; otherwise the build-flavor preset (BLANK on the neutral store
        // build, so the field starts empty with a generic placeholder).
        val prefill = remember {
            if (changeServer) {
                container.serverConfig?.baseUrl
                    ?.removeSuffix("/")
                    ?.removeSuffix("/api")
                    ?.takeIf { it.isNotBlank() }
                    ?: model.presetUrl
            } else {
                model.presetUrl
            }
        }
        var url by remember { mutableStateOf(prefill) }

        LaunchedEffect(state) {
            if (state is AddServerState.Done) {
                // Rebuild the graph so the lazy OIDC/Ktor clients re-read the
                // saved server. If the host wired a real restart it remounts
                // App() at the boot gate (which now routes to Auth); if it's a
                // no-op, navigate to Auth ourselves so the flow still proceeds.
                restart()
                nav.replaceAll(AuthScreen())
            }
        }

        val probing = state is AddServerState.Probing
        // Changing server runs to its end once started - the TV's last
        // position written, the accounts removed, the new server saved -
        // and the restart above is this screen's to start: system Back waits
        // while it connects, as cancel below does, so the app is
        // never left on the old server with no account.
        SystemBackHandler(enabled = probing && changeServer) {}

        // Changing to another server deletes the downloads of this one:
        // asked once the new server answered.
        (state as? AddServerState.AskDropDownloads)?.let { ask ->
            // While the account casts: casting stops too, the question says.
            val device = LocalDeviceKind.current
            val accountId = remember { container.accountStore.snapshotBlocking().activeAccount?.id.orEmpty() }
            DownloadsGoQuestion(
                title = CHANGE_SERVER_TITLE,
                sentence = cloud.nalet.chino.mobile.ui.downloads.withCastingSentence(
                    if (ask.summary.isEmpty) "" else yourDownloadsGoSentence(ask.summary, device),
                    container,
                    accountId,
                ),
                onConfirm = { model.confirm() },
                onDismiss = { model.cancel() },
            )
        }

        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
                ) {
                    LogoMark(sizeDp = 56)
                    // A heading, in the heading face, with no sentence under
                    // it (figure 3.2). Its lines are centred like the column.
                    StartHeading(if (changeServer) CHANGE_SERVER else CONNECT_TO_A_SERVER)

                    // The field has the focus as the screen opens, so the
                    // keyboard comes up at once.
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                    InputField(
                        label = SERVER_ADDRESS,
                        value = url,
                        onValueChange = { url = it },
                        hint = SERVER_ADDRESS_HINT,
                        enabled = !probing,
                        placeholder = SERVER_ADDRESS_PLACEHOLDER,
                        focusRequester = focus,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Go,
                            autoCorrectEnabled = false,
                        ),
                        onDone = { if (!probing && url.isNotBlank()) model.connect(url) },
                    )

                    PrimaryButton(
                        label = CONNECT,
                        busy = probing,
                        enabled = url.isNotBlank(),
                        onClick = { model.connect(url) },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (model.presetUrl.isNotBlank() && url.trim() != model.presetUrl) {
                        DefaultButton(
                            label = "use ${model.presetUrl.substringAfter("://")}",
                            enabled = !probing,
                            onClick = {
                                url = model.presetUrl
                                model.connect(model.presetUrl)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }


                    (state as? AddServerState.Error)?.let {
                        Text(
                            text = it.message,
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center,
                        )
                    }

                    if (recents.isNotEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.Start,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = RECENT,
                                color = ChinoMuted,
                                fontSize = 13.sp,
                                modifier = Modifier.semantics { heading() },
                            )
                            recents.forEach { r ->
                                DefaultButton(
                                    label = breakableHost(r.substringAfter("://")),
                                    enabled = !probing,
                                    onClick = { url = r; model.connect(r) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }

                    if (changeServer) {
                        QuietButton(label = CANCEL, enabled = !probing, onClick = { nav.pop() })
                    }
                }
            }
        }
    }
}

/** The heading of the screens before sign-in, connect to a server and sign
 *  in: one style for both (figures 3.2 and 3.5), centred, in the heading
 *  face. */
@Composable
internal fun StartHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = Color.White,
        fontSize = START_HEADING_SIZE,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        style = ChinoHeading,
        modifier = modifier.semantics { heading() },
    )
}

/** The size of [StartHeading]: the design system's second heading, 22 sp,
 *  as figures 3.2 and 3.5 draw it on a 360 dp phone: small enough for a
 *  server's host to stand whole on its own line. */
internal val START_HEADING_SIZE = 22.sp

/** The words of connect to a server (3.3, figure 3.2). */
internal const val CONNECT_TO_A_SERVER = "connect to a server"
internal const val CHANGE_SERVER = "change server"
internal const val SERVER_ADDRESS = "Server address"
internal const val SERVER_ADDRESS_HINT = "The app adds https:// when you leave it out."
internal const val SERVER_ADDRESS_PLACEHOLDER = "media.example.com"
internal const val CONNECT = "connect"
internal const val RECENT = "recent"
internal const val CANCEL = "cancel"
