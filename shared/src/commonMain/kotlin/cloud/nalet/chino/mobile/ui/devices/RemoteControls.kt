package cloud.nalet.chino.mobile.ui.devices

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.cast.CastButton
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.api.Segment
import cloud.nalet.chino.mobile.data.devices.CAST_ROW
import cloud.nalet.chino.mobile.data.devices.Control
import cloud.nalet.chino.mobile.data.devices.ControlsOf
import cloud.nalet.chino.mobile.data.downloads.DeviceKind
import cloud.nalet.chino.mobile.preferredLanguageTags
import cloud.nalet.chino.mobile.sinceBootMillis
import cloud.nalet.chino.mobile.ui.auth.CLOSE
import cloud.nalet.chino.mobile.ui.components.ErrorBanner
import cloud.nalet.chino.mobile.ui.components.SystemBackHandler
import cloud.nalet.chino.mobile.ui.downloads.InformationBanner
import cloud.nalet.chino.mobile.ui.downloads.LocalDeviceKind
import cloud.nalet.chino.mobile.ui.downloads.unreachableBanner
import cloud.nalet.chino.mobile.ui.player.PlayChoice
import cloud.nalet.chino.mobile.ui.player.PlayerButtons
import cloud.nalet.chino.mobile.ui.player.formatTime
import cloud.nalet.chino.mobile.ui.player.seekSteps
import cloud.nalet.chino.mobile.ui.theme.ChinoBg
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder2
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoFg2
import cloud.nalet.chino.mobile.ui.theme.ChinoMono
import cloud.nalet.chino.mobile.ui.theme.ChinoOnFill
import cloud.nalet.chino.mobile.ui.theme.ChinoSurface
import cloud.nalet.chino.mobile.ui.theme.PosterImage
import cloud.nalet.chino.mobile.ui.zap.zapCodecCaps
import com.composables.icons.lucide.Captions
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronLeft
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.MonitorSmartphone
import com.composables.icons.lucide.PauseFilled
import com.composables.icons.lucide.PlayFilled
import com.composables.icons.lucide.RotateCcw
import com.composables.icons.lucide.RotateCw
import com.composables.icons.lucide.Square
import com.composables.icons.lucide.Volume2
import com.composables.icons.lucide.VolumeX
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.abs
import kotlin.math.roundToInt

/** The device whose full controls lie over the page now, by its key; null for
 *  none. Past sign-in, those of this phone's own cast whatever the server is,
 *  those of another device where the server has devices. */
@Composable
private fun controlsShown(): String? {
    val container = LocalAppContainer.current
    val signedIn by container.devicesSignedInScreen.collectAsState()
    val devices = devicesShown()
    val open = remember(container) { container.deviceBar.controls.map { it?.key }.distinctUntilChanged() }
    val key = open.collectAsState(container.deviceBar.controls.value?.key).value
    return key?.takeIf { devices || signedIn && it == CAST_ROW }
}

/** Whether the full controls lie over the page now. */
@Composable
internal fun deviceControlsOpen(): Boolean = controlsShown() != null

/** The full controls of one of the person's devices, or of this phone's cast,
 *  over the page that has the bar (figures 14.15 and 14.16); nothing while
 *  they are closed. Over this app's player, those of the cast alone, asked
 *  for from outside it. */
@Composable
internal fun RemoteControlsOverlay(onPlayer: Boolean = false) {
    val shown = controlsShown() ?: return
    if (onPlayer && shown != CAST_ROW) return
    val container = LocalAppContainer.current
    val of by container.deviceBar.controls.collectAsState()
    val open = of ?: return
    key(open.key) { RemoteControls(open) }
}

@Composable
private fun RemoteControls(of: ControlsOf) {
    val container = LocalAppContainer.current
    val bar = container.deviceBar
    val state by bar.state.collectAsState()
    val device = of.device
    val playing = device?.told?.playing
    val can = device?.told?.can?.toSet().orEmpty()

    // What is read of the title it plays. A cast's tracks are its TV's, and
    // its neighbours the cast's own: of those only the name and the marks are
    // read.
    var held by remember { mutableStateOf<HeldTitle?>(null) }
    val id = playing?.readId
    val cast = of.cast
    val asks = if (cast == null) can else emptySet()
    LaunchedEffect(id, asks) {
        if (id != null) {
            val parts = readTitle(container.chinoApi, id, asks, remoteCaps(zapCodecCaps())) { menuLanguages(container) }
            held = readInto(held, of.key, id, asks, parts)
        }
    }
    // The order of a cast's subtitle menu, the phone's own settings until the
    // server's are read, or for as long as it can't be.
    var languages by remember { mutableStateOf(MenuLanguages(null, null, emptyList(), preferredLanguageTags().firstOrNull())) }
    if (cast != null) {
        LaunchedEffect(Unit) {
            languages = try {
                menuLanguages(container)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                languages
            }
        }
    }
    val read = heldTitle(held, of.key, playing, asks)
    val title = if (cast == null) read else read.ofCast(cast, languages)

    // The place counts on between two words while it plays; an asked place is
    // let go when its answer is no longer waited for.
    val ticking = playing?.state == "playing" || of.pending?.seekSec != null
    val now by produceState(sinceBootMillis(), of, ticking) {
        value = sinceBootMillis()
        while (ticking) {
            delay(TICK_MS)
            value = sinceBootMillis()
        }
    }
    val view = controlsView(of, title, now)

    var panel by remember { mutableStateOf(false) }
    // With its rows gone - another title - the panel is closed, and stays so.
    LaunchedEffect(view.tracksRead) { if (!view.tracksRead) panel = false }
    val close = bar::closeControls
    SystemBackHandler(enabled = true, onBack = close)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ChinoBg)
            .swipeBack(rtl, close)
            // Every touch here is its own: none reaches the page under it.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .testTag(CONTROLS_TAG),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            // Held sideways, the controls stand beside the artwork.
            val wide = maxWidth > maxHeight
            Column(modifier = Modifier.fillMaxSize()) {
                // A server without devices has no list of them.
                Header(devices = devicesShown(), devicesOff = view.devicesOff, onClose = close, onDevices = bar::openList)
                if (of.unreachableAtMs != null) {
                    unreachableBanner(container, offline = true)?.let {
                        InformationBanner(it, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    }
                }
                BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    Page(view, title, wide, maxWidth, maxHeight, onPanel = { panel = true })
                }
                // Under the page, over none of its buttons.
                of.notice?.let { notice ->
                    ErrorBanner(
                        text = noticeSentence(notice),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        onDismiss = bar::dismissNotice,
                    )
                }
            }
        }
        if (panel && view.tracksRead) TracksPanel(view, title, onClose = { panel = false })
        if (state.listOpen) DevicesList(padNavigationBar = true, overControls = true)
    }
}

/** The settings the subtitle menu is ordered by, as this phone's player reads
 *  them. */
private suspend fun menuLanguages(container: AppContainer): MenuLanguages {
    val server = container.subtitleLanguages.get()
    val settings = container.playSettings(PlayChoice())
    return MenuLanguages(
        subtitle = settings.preferredSubLang,
        audio = settings.preferredAudioLang,
        server = server,
        phone = preferredLanguageTags().firstOrNull(),
    )
}

@Composable
private fun Header(devices: Boolean, devicesOff: Boolean, onClose: () -> Unit, onDevices: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = HEADER_HEIGHT).padding(start = 8.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Press(name = CLOSE, onClick = onClose) {
            Icon(Lucide.ChevronDown, contentDescription = null, tint = ChinoFg, modifier = Modifier.size(28.dp))
        }
        Spacer(modifier = Modifier.weight(1f))
        if (devices) {
            Press(name = DEVICES, onClick = onDevices, enabled = !devicesOff) {
                Icon(Lucide.MonitorSmartphone, contentDescription = null, tint = ChinoCloudBlue, modifier = Modifier.size(24.dp))
            }
            Spacer(modifier = Modifier.width(4.dp))
        }
        // Google's own, where the system offers Google Cast (14.7.9).
        CastButton(modifier = Modifier.size(TOUCH))
    }
}

@Composable
private fun Page(
    view: ControlsView,
    title: RemoteTitle,
    wide: Boolean,
    width: Dp,
    height: Dp,
    onPanel: () -> Unit,
) {
    val tablet = LocalDeviceKind.current == DeviceKind.Tablet
    val fontScale = LocalDensity.current.fontScale
    val scroll = rememberScrollState()
    if (wide) {
        // The artwork beside the controls, no larger than they need.
        val art = minOf(if (tablet) ART_WIDE_TABLET else ART_WIDE, height - 24.dp).coerceAtLeast(0.dp)
        Box(modifier = Modifier.fillMaxSize().verticalScroll(scroll), contentAlignment = Alignment.TopCenter) {
            Row(
                modifier = Modifier.fillMaxWidth().widthIn(max = WIDE_MAX).heightIn(min = height).padding(horizontal = 40.dp),
                horizontalArrangement = Arrangement.spacedBy(40.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!view.blank && art >= ART_LEAST) Artwork(view, art)
                Column(modifier = Modifier.weight(1f).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    // A low screen: the bar's touch area is all the room
                    // around the seek bar.
                    Controls(view, title, gap = 8.dp, seekGap = 0.dp, onPanel = onPanel)
                }
            }
        }
    } else {
        // The artwork gives way first: it takes what the rest leaves.
        val rest = ART_REST + ART_TEXT * fontScale
        val most = if (tablet) ART_UPRIGHT_TABLET else ART_UPRIGHT
        val art = minOf(most, height - rest, (width - 48.dp) * 1.5f).coerceAtLeast(ART_LEAST)
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(modifier = Modifier.height(12.dp))
            if (!view.blank) Artwork(view, art)
            Spacer(modifier = Modifier.height(20.dp))
            Column(modifier = Modifier.widthIn(max = COLUMN_MAX).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Controls(view, title, gap = 20.dp, seekGap = 20.dp, onPanel = onPanel)
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun Artwork(view: ControlsView, height: Dp) {
    val container = LocalAppContainer.current
    val base = container.config.apiBaseUrl.trimEnd('/')
    PosterImage(
        model = view.itemId?.let { "$base/v1/items/$it/poster?stream=now" },
        title = view.heading.orEmpty(),
        contentDescription = null,
        modifier = Modifier.size(width = height * 2 / 3, height = height).testTag(ARTWORK_TAG).clearAndSetSemantics {},
    )
}

@Composable
private fun Controls(view: ControlsView, title: RemoteTitle, gap: Dp, seekGap: Dp, onPanel: () -> Unit) {
    val bar = LocalAppContainer.current.deviceBar
    view.heading?.let {
        Text(
            text = it,
            color = ChinoFg,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
    }
    view.episode?.let {
        Text(text = it, color = ChinoFg2, fontSize = 14.sp, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
    }
    if (!view.blank) {
        Text(text = view.where, color = ChinoCloudBlue, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
    }
    view.skip?.let { part ->
        Spacer(modifier = Modifier.height(gap / 2))
        // A press of this part alone.
        key(part) { Skip(view, onPress = { view.skipAsk()?.let(bar::ask) }) }
    }
    // The title's time and its steps run from left to right in every
    // language, as a player's do.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        if (view.durationSec != null) {
            Spacer(modifier = Modifier.height(seekGap))
            SeekRow(view, title.segments)
        }
        Spacer(modifier = Modifier.height(seekGap))
        SteerRow(view)
    }
    Spacer(modifier = Modifier.height(gap))
    BottomRow(view, onPanel)
}

@Composable
private fun Skip(view: ControlsView, onPress: () -> Unit) {
    val word = if (view.skip == "recap") SKIP_RECAP else SKIP_INTRO
    val busy = Control.Skip in view.busy
    Box(
        modifier = Modifier
            .heightIn(min = TOUCH)
            .alpha(if (view.off) OFF_ALPHA else 1f)
            .background(ChinoSurface)
            .border(1.dp, ChinoBorder2, RectangleShape)
            .clickable(enabled = !view.off, role = Role.Button, onClick = onPress)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = word, color = ChinoFg, fontSize = 14.sp, modifier = Modifier.alpha(if (busy) 0f else 1f))
        if (busy) Loader()
    }
}

@Composable
private fun SeekRow(view: ControlsView, segments: List<Segment>) {
    val bar = LocalAppContainer.current.deviceBar
    val length = view.durationSec ?: return
    // Where a drag has the handle, and where it began.
    var drag by remember(view.titleKey) { mutableStateOf<Int?>(null) }
    val at = drag ?: view.positionSec?.toInt()
    val enabled = view.seeks && !view.off
    val current = rememberUpdatedState(view)
    val semantics = Modifier.clearAndSetSemantics {
        val seek = PlayerButtons.seek((at ?: 0) * 1000L, length * 1000L)
        contentDescription = seek.name
        seek.state?.let { stateDescription = it }
        progressBarRangeInfo = ProgressBarRangeInfo((at ?: 0).toFloat(), 0f..length.toFloat(), seekSteps(length * 1000L))
        if (enabled && at != null) {
            setProgress { target ->
                val to = at + if (target > at) STEP_SECONDS else -STEP_SECONDS
                current.value.seek(to, fromSec = at)?.let(bar::ask)
                true
            }
        } else {
            disabled()
        }
    }
    val place = @Composable { modifier: Modifier ->
        Slide(
            fraction = at?.let { it.toFloat() / length },
            enabled = enabled,
            thumb = THUMB,
            track = SEEK_TRACK,
            marks = segments.map {
                Mark(it.startMs / 1000f / length, it.endMs / 1000f / length, segmentColor(it.kind))
            },
            onDrag = { drag = (it * length).roundToInt() },
            onEnd = { from, to ->
                drag = null
                if (to != null) {
                    current.value.seek((to * length).roundToInt(), from?.let { (it * length).roundToInt() })?.let(bar::ask)
                }
            },
            modifier = modifier.testTag(SEEK_TAG).then(semantics),
            // A drag is of the title it began on.
            gesture = view.titleKey,
        )
    }
    val times = @Composable { text: String ->
        Text(text = text, color = ChinoFg2, fontSize = 13.sp, fontWeight = FontWeight.Bold, style = ChinoMono, maxLines = 1)
    }
    val elapsed = at?.let { formatTime(it.toLong()) } ?: "–:––"
    val total = formatTime(length.toLong())
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        // Where the two times would leave the bar no room, they stand under it.
        val letter = with(LocalDensity.current) { 13.sp.toDp() } * 0.62f
        val beside = maxWidth - letter * (total.length * 2) - 24.dp >= SEEK_LEAST
        if (beside) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                times(elapsed)
                place(Modifier.weight(1f))
                times(total)
            }
        } else {
            Column(modifier = Modifier.fillMaxWidth()) {
                place(Modifier.fillMaxWidth())
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    times(elapsed)
                    times(total)
                }
            }
        }
    }
}

/** A part of the title marked on the bar, from one share of it to another. */
internal data class Mark(val from: Float, val to: Float, val color: Color)

/** A bar with a square handle, filled to [fraction]. A finger on it tells
 *  where it is ([onDrag]) and, as it lifts, where it was let go and where it
 *  began ([onEnd]; `to` null where the gesture was taken over). One that goes
 *  down the page before it goes along the bar is the page's. A gesture ends
 *  with its [gesture]: another one takes over. It runs from left to right in
 *  every language, drawn and touched: a title's time and a volume alike. */
@Composable
internal fun Slide(
    fraction: Float?,
    enabled: Boolean,
    thumb: Dp,
    track: Dp,
    marks: List<Mark>,
    onDrag: (Float) -> Unit,
    onEnd: (from: Float?, to: Float?) -> Unit,
    modifier: Modifier = Modifier,
    gesture: Any? = null,
) {
    val drag by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onEnd)
    val at by rememberUpdatedState(fraction)
    Box(
        modifier = modifier
            .height(TOUCH)
            .pointerInput(enabled, gesture) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val half = thumb.toPx() / 2
                    fun place(x: Float) = ((x - half) / (size.width - 2 * half).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    val down = awaitFirstDown()
                    val from = at
                    var to = place(down.position.x)
                    // The finger is the bar's once it goes along it, or lifts
                    // where it came down: until then the page may scroll.
                    var held = false
                    var lifted = false
                    try {
                        while (!lifted) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!held) {
                                if (change.isConsumed) break
                                val along = abs(change.position.x - down.position.x)
                                val across = abs(change.position.y - down.position.y)
                                if (change.pressed && across > viewConfiguration.touchSlop && across > along) break
                                held = !change.pressed || along > viewConfiguration.touchSlop
                                if (!held) continue
                            }
                            to = place(change.position.x)
                            lifted = !change.pressed
                            change.consume()
                            if (!lifted) drag(to)
                        }
                    } finally {
                        if (held) end(from, to.takeIf { lifted })
                    }
                }
            }
            .alpha(if (enabled) 1f else OFF_ALPHA)
            .drawBehind {
                val half = thumb.toPx() / 2
                val line = track.toPx()
                val top = (size.height - line) / 2
                val span = size.width - 2 * half
                // A part from [from] to [to] of the line, from its left end.
                fun part(from: Float, to: Float, color: Color) {
                    val width = (to - from).coerceAtLeast(0f) * span
                    drawRect(color, topLeft = Offset(half + from * span, top), size = Size(width, line))
                }
                part(0f, 1f, ChinoBorder2)
                fraction?.let { part(0f, it.coerceIn(0f, 1f), ChinoCloudBlue) }
                marks.forEach { part(it.from.coerceIn(0f, 1f), it.to.coerceIn(0f, 1f), it.color.copy(alpha = 0.85f)) }
                if (thumb > 0.dp && fraction != null) {
                    val left = fraction.coerceIn(0f, 1f) * span
                    drawRect(ChinoFg, topLeft = Offset(left, (size.height - thumb.toPx()) / 2), size = Size(thumb.toPx(), thumb.toPx()))
                }
            },
    )
}

/** The colours of the player's marks. */
private fun segmentColor(kind: String): Color = when (kind.lowercase()) {
    "intro" -> Color(0xFFE3B341)
    "credits" -> Color(0xFFF59E0B)
    "recap" -> Color(0xFF8B5CF6)
    else -> Color.White
}

/** Previous episode, back, play or pause, forward, next episode. A button a
 *  title or a device has not keeps its room, so the others stay put. */
@Composable
private fun SteerRow(view: ControlsView) {
    val bar = LocalAppContainer.current.deviceBar
    Row(
        modifier = Modifier.widthIn(max = STEER_MAX).fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(TOUCH)) {
            if (view.previous) {
                Press(name = PREVIOUS_EPISODE, onClick = { bar.ask(view.previousEpisode()) }, enabled = !view.off) {
                    if (Control.Previous in view.busy) Loader() else Glyph(Lucide.ChevronLeft)
                }
            }
        }
        Box(modifier = Modifier.size(TOUCH)) {
            if (view.back) {
                Press(name = BACK_10, onClick = { bar.ask(view.back()) }, enabled = !view.off) {
                    Step(Lucide.RotateCcw, busy = Control.Back in view.busy, count = view.backCount)
                }
            }
        }
        // A button of what it says: a press asks that and nothing else.
        key(view.paused) {
            val word = if (view.paused) PLAY else PAUSE
            val on = !view.off && view.canToggle
            Box(
                modifier = Modifier
                    .size(PLAY_SIZE)
                    .alpha(if (on) 1f else OFF_ALPHA)
                    .background(ChinoCloudBlue)
                    .clickable(enabled = on, role = Role.Button) { bar.ask(view.toggle()) }
                    .semantics { contentDescription = word },
                contentAlignment = Alignment.Center,
            ) {
                if (Control.Toggle in view.busy) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), color = ChinoOnFill, strokeWidth = 3.dp)
                } else {
                    Icon(if (view.paused) Lucide.PlayFilled else Lucide.PauseFilled, contentDescription = null, tint = ChinoOnFill, modifier = Modifier.size(28.dp))
                }
            }
        }
        Box(modifier = Modifier.size(TOUCH)) {
            if (view.forward) {
                Press(name = FORWARD_10, onClick = { bar.ask(view.forward()) }, enabled = !view.off) {
                    Step(Lucide.RotateCw, busy = Control.Forward in view.busy, count = view.forwardCount)
                }
            }
        }
        Box(modifier = Modifier.size(TOUCH)) {
            if (view.next) {
                Press(name = NEXT_EPISODE, onClick = { bar.ask(view.nextEpisode()) }, enabled = !view.off) {
                    if (Control.Next in view.busy) Loader() else Glyph(Lucide.ChevronRight)
                }
            }
        }
    }
}

/** An arrow around the seconds it steps; while a step is out the loader, and
 *  the seconds of all that are asked. */
@Composable
private fun Step(arrow: ImageVector, busy: Boolean, count: Int) {
    Box(contentAlignment = Alignment.Center) {
        if (busy) {
            CircularProgressIndicator(modifier = Modifier.size(30.dp), color = ChinoCloudBlue, strokeWidth = 2.dp)
        } else {
            Icon(arrow, contentDescription = null, tint = ChinoFg, modifier = Modifier.size(32.dp))
        }
        // Drawn, so as large as the arrow leaves, whatever the text size.
        val size = with(LocalDensity.current) { 9.dp.toSp() }
        Text(
            text = "${STEP_SECONDS * maxOf(count, 1)}",
            color = ChinoFg,
            fontSize = size,
            fontWeight = FontWeight.Bold,
            style = ChinoMono,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** Audio and subtitles, the volume, stop. */
@Composable
private fun BottomRow(view: ControlsView, onPanel: () -> Unit) {
    val bar = LocalAppContainer.current.deviceBar
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(TOUCH)) {
            if (view.tracks) {
                val busy = Control.Audio in view.busy || Control.Subtitles in view.busy
                Boxed(name = AUDIO_AND_SUBTITLES, onClick = onPanel, enabled = !view.off && view.tracksRead) {
                    if (busy) Loader() else Glyph(Lucide.Captions)
                }
            }
        }
        Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            if (view.volume) Volume(view)
        }
        Box(modifier = Modifier.size(TOUCH)) {
            if (view.stop) {
                Boxed(name = view.stopWord, onClick = { bar.ask(view.stopAsk()) }, enabled = !view.off) {
                    if (Control.Stop in view.busy) Loader() else Glyph(Lucide.Square)
                }
            }
        }
    }
}

/** Mute, and the level beside it: the device's player's, not the TV's own. */
@Composable
private fun Volume(view: ControlsView) {
    val bar = LocalAppContainer.current.deviceBar
    var drag by remember { mutableStateOf<Int?>(null) }
    val level = drag ?: view.level
    val silent = view.muted && drag == null
    val current = rememberUpdatedState(view)
    Boxed(
        name = VOLUME,
        state = PlayerButtons.volume(view.muted, view.level / 100f).state,
        onClick = { bar.ask(view.mute()) },
        enabled = !view.off,
    ) {
        if (Control.Mute in view.busy) Loader() else Glyph(if (view.muted) Lucide.VolumeX else Lucide.Volume2)
    }
    Spacer(modifier = Modifier.width(8.dp))
    fun ask(to: Int) {
        current.value.levelTo(to)?.let(bar::ask)
    }
    Slide(
        fraction = level / 100f,
        enabled = !view.off,
        thumb = 0.dp,
        track = LEVEL_TRACK,
        marks = emptyList(),
        onDrag = {
            val to = (it * 100).roundToInt()
            drag = to
            ask(to)
        },
        onEnd = { _, to ->
            // A tap, and a finger that moved on as it lifted.
            to?.let { share -> (share * 100).roundToInt() }?.takeIf { it != drag }?.let(::ask)
            drag = null
        },
        modifier = Modifier
            .widthIn(max = LEVEL_WIDTH)
            .fillMaxWidth()
            .alpha(if (silent) OFF_ALPHA else 1f)
            .testTag(LEVEL_TAG)
            .clearAndSetSemantics {
                contentDescription = VOLUME
                progressBarRangeInfo = ProgressBarRangeInfo(level.toFloat(), 0f..100f, 9)
                if (!current.value.off) {
                    setProgress { target ->
                        ask(level + if (target > level) LEVEL_STEP else -LEVEL_STEP)
                        true
                    }
                } else {
                    disabled()
                }
            },
    )
}

/** A button of the header and the row: its touch area, its name. */
@Composable
private fun Press(name: String, onClick: () -> Unit, enabled: Boolean = true, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .size(TOUCH)
            .alpha(if (enabled) 1f else OFF_ALPHA)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/** A button with its square drawn (figure 14.15). */
@Composable
private fun Boxed(
    name: String,
    onClick: () -> Unit,
    enabled: Boolean,
    state: String? = null,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(TOUCH)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = name
                state?.let { stateDescription = it }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(BOX)
                .alpha(if (enabled) 1f else OFF_ALPHA)
                .background(ChinoSurface)
                .border(1.dp, ChinoBorder2, RectangleShape),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

@Composable
private fun Glyph(icon: ImageVector) {
    Icon(icon, contentDescription = null, tint = ChinoFg, modifier = Modifier.size(22.dp))
}

@Composable
private fun Loader() {
    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = ChinoCloudBlue, strokeWidth = 2.dp)
}

/** The iPhone's way back, which it has no button for: a swipe from the
 *  screen's starting edge. */
private fun Modifier.swipeBack(rtl: Boolean, onBack: () -> Unit): Modifier = pointerInput(rtl, onBack) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val edge = SWIPE_EDGE.toPx()
        val from = if (rtl) size.width - down.position.x else down.position.x
        if (from > edge) return@awaitEachGesture
        while (true) {
            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
            if (change.pressed) continue
            val across = (change.position.x - down.position.x) * if (rtl) -1 else 1
            if (across > SWIPE.toPx() && abs(change.position.y - down.position.y) < across) onBack()
            break
        }
    }
}

/** The full controls, their artwork, seek bar and level, for tests. */
internal const val CONTROLS_TAG = "device-controls"
internal const val ARTWORK_TAG = "device-artwork"
internal const val SEEK_TAG = "device-seek"
internal const val LEVEL_TAG = "device-level"

private const val TICK_MS = 500L
private const val OFF_ALPHA = 0.45f
private const val LEVEL_STEP = 10

private val TOUCH = 48.dp
private val HEADER_HEIGHT = 56.dp
private val PLAY_SIZE = 64.dp
private val BOX = 42.dp
private val THUMB = 14.dp
private val SEEK_TRACK = 6.dp
private val SEEK_LEAST = 120.dp
private val LEVEL_TRACK = 4.dp
private val LEVEL_WIDTH = 110.dp
private val STEER_MAX = 312.dp
private val COLUMN_MAX = 440.dp
private val WIDE_MAX = 960.dp
private val SWIPE_EDGE = 24.dp
private val SWIPE = 72.dp

/* The artwork (figures 14.15 and 14.16): upright it takes what the rest of
 * the page leaves, sideways it is as tall as the controls beside it need. */
private val ART_UPRIGHT = 300.dp
private val ART_UPRIGHT_TABLET = 420.dp
private val ART_WIDE = 252.dp
private val ART_WIDE_TABLET = 360.dp
private val ART_LEAST = 120.dp
private val ART_REST = 270.dp
private val ART_TEXT = 70.dp
