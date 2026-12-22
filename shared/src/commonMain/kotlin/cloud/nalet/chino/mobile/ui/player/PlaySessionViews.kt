package cloud.nalet.chino.mobile.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.nalet.chino.mobile.data.play.OtherPlaySession
import cloud.nalet.chino.mobile.data.play.SessionState
import cloud.nalet.chino.mobile.ui.components.CouldntLoad
import cloud.nalet.chino.mobile.ui.components.DefaultButton
import cloud.nalet.chino.mobile.ui.components.ErrorBanner
import cloud.nalet.chino.mobile.ui.components.QuestionDialog
import cloud.nalet.chino.mobile.ui.components.QuestionText
import cloud.nalet.chino.mobile.ui.downloads.LocalDeviceKind
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoMono
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import cloud.nalet.chino.mobile.utcOffsetMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * The design system's dialog at the limit of streams: where the account
 * plays, a row a stream with **stop**, and **cancel**. [stop] ends one and
 * opens again; one that couldn't be stopped is said in the error banner.
 */
@Composable
internal fun PlayingElsewhereDialog(
    busy: SessionState.Busy,
    stop: suspend (id: String) -> Unit,
    onCancel: () -> Unit,
) {
    val device = LocalDeviceKind.current
    val scope = rememberCoroutineScope()
    var stopping by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    // The focus starts on cancel, and comes back to it once a stream was
    // stopped: the row that was pressed is gone.
    val cancelFocus = remember { FocusRequester() }
    QuestionDialog(
        title = PLAYING_ELSEWHERE,
        action = null,
        onAction = {},
        onDismiss = onCancel,
        busy = stopping != null,
        dismissLabel = CANCEL_STREAM,
        dismissModifier = Modifier.focusRequester(cancelFocus).focusProperties { canFocus = true },
    ) {
        // Asked here, in the dialog's own composition: cancel is there then.
        LaunchedEffect(busy.sessions.map { it.id }, stopping == null) {
            if (stopping == null) runCatching { cancelFocus.requestFocus() }
        }
        failed?.let { ErrorBanner(it) }
        QuestionText(elsewhereSentence(busy.maxStreams))
        for (stream in busy.sessions) {
            StreamRow(
                stream = stream,
                busy = stopping == stream.id,
                enabled = stopping == null,
                onStop = {
                    stopping = stream.id
                    failed = null
                    scope.launch {
                        try {
                            stop(stream.id)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            failed = "$COULDNT_STOP_STREAM ${e.playbackFailure().sentence(device)}"
                        } finally {
                            stopping = null
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun StreamRow(stream: OtherPlaySession, busy: Boolean, enabled: Boolean, onStop: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = stream.device.name, color = ChinoFg, fontSize = 14.sp, style = ChinoMono)
            stream.title?.let { Text(text = it, color = ChinoFg, fontSize = 14.sp) }
            sinceWords(stream.startedAt, stream.state, ::utcOffsetMillis)?.let {
                Text(text = it, color = ChinoMuted, fontSize = 12.sp)
            }
        }
        val name = stopStreamName(stream.device.name, stream.title)
        DefaultButton(
            label = STOP_STREAM,
            onClick = onStop,
            modifier = Modifier.focusProperties { canFocus = true }.semantics { contentDescription = name },
            enabled = enabled,
            busy = busy,
        )
    }
}

/** In the player's place once its stream was stopped: nothing restarts it. */
@Composable
internal fun StreamStoppedScreen(stopped: SessionState.Stopped, onBack: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        CouldntLoad(
            title = STREAM_STOPPED,
            sentence = stoppedSentence(stopped.by, stopped.name),
            action = STREAM_STOPPED_BACK,
            onAction = onBack,
        )
    }
}

/** In the player's place for a title the account may not see. */
@Composable
internal fun TitleGoneScreen(onBack: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        CouldntLoad(title = TITLE_GONE, sentence = null, action = STREAM_STOPPED_BACK, onAction = onBack)
    }
}
