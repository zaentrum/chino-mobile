package cloud.nalet.chino.mobile.ui.devices

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.cast.CastBar
import cloud.nalet.chino.mobile.cast.CastButton
import cloud.nalet.chino.mobile.data.devices.BY_NAME
import cloud.nalet.chino.mobile.data.devices.DeviceBarState
import cloud.nalet.chino.mobile.data.devices.DeviceRow
import cloud.nalet.chino.mobile.data.devices.PlayState
import cloud.nalet.chino.mobile.data.devices.RowMeans
import cloud.nalet.chino.mobile.data.devices.rowMeans
import cloud.nalet.chino.mobile.sinceBootMillis
import cloud.nalet.chino.mobile.ui.auth.CLOSE
import cloud.nalet.chino.mobile.ui.components.ErrorBanner
import cloud.nalet.chino.mobile.ui.components.SystemBackHandler
import cloud.nalet.chino.mobile.data.downloads.DeviceKind
import cloud.nalet.chino.mobile.ui.downloads.LocalDeviceKind
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder2
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoFg2
import cloud.nalet.chino.mobile.ui.theme.ChinoMono
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import cloud.nalet.chino.mobile.ui.theme.ChinoSurface
import cloud.nalet.chino.mobile.ui.theme.PosterImage
import com.composables.icons.lucide.Laptop
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.MonitorSmartphone
import com.composables.icons.lucide.PauseFilled
import com.composables.icons.lucide.PlayFilled
import com.composables.icons.lucide.Smartphone
import com.composables.icons.lucide.Tablet
import com.composables.icons.lucide.Tv
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Keeps the app's connection to the account's other devices as the app
 *  stands: in front or not, [signedInScreen] past sign-in and who's watching.
 *  Composed beside the navigator. */
@Composable
internal fun DevicesConnection(signedInScreen: Boolean) {
    val container = LocalAppContainer.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(container) { container.followOwnDevices() }
    LaunchedEffect(container, signedInScreen) { container.devicesSignedInScreen.value = signedInScreen }
    DisposableEffect(container, lifecycle) {
        // Added, it hears how far the screen has come already.
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) container.devicesInFront.value = true
            if (event == Lifecycle.Event.ON_STOP) {
                container.devicesInFront.value = false
                container.askedPlayers.putAway()
                container.deviceBar.stopWaiting()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            container.devicesInFront.value = false
        }
    }
}

/** Whether the pages show the devices' bar and list in place of Google's bar:
 *  on a server that has devices, past sign-in and who's watching. */
@Composable
internal fun devicesShown(): Boolean {
    val container = LocalAppContainer.current
    val features by container.serverReach.features.collectAsState()
    val signedIn by container.devicesSignedInScreen.collectAsState()
    return features?.devices == true && signedIn
}

/** Whether the list of devices lies over the page now. */
@Composable
internal fun deviceListOpen(): Boolean {
    if (!devicesShown()) return false
    val container = LocalAppContainer.current
    val open = remember(container) { container.deviceBar.state.map { it.listOpen }.distinctUntilChanged() }
    return open.collectAsState(container.deviceBar.state.value.listOpen).value
}

/** Whether the devices' bar, or what it says of a press, is at the foot of the
 *  page now. */
@Composable
internal fun devicesBarThere(): Boolean {
    if (!devicesShown()) return false
    val container = LocalAppContainer.current
    val there = remember(container) { container.deviceBar.state.map(::footThere).distinctUntilChanged() }
    return there.collectAsState(footThere(container.deviceBar.state.value)).value
}

private fun footThere(state: DeviceBarState) = state.bar != null || state.notice != null

/** What closes the list, as another page or tab is opened beside it. */
@Composable
internal fun closeDeviceList(): () -> Unit {
    if (!devicesShown()) return {}
    val container = LocalAppContainer.current
    return container.deviceBar::closeList
}

/** The full controls are not open while this app plays something itself - its
 *  player or zap shows ([playsHere]): they close as it opens, and those asked
 *  for from outside the app's pages close at once. */
@Composable
internal fun CloseControlsWhere(playsHere: Boolean) {
    val bar = LocalAppContainer.current.deviceBar
    LaunchedEffect(bar, playsHere) {
        if (playsHere) bar.controls.collect { if (it != null) bar.closeControls() }
    }
}

/**
 * The bar's place at the foot of a page, part of its layout, so that no row
 * lies under it: where the server has devices, what one of them plays - this
 * phone's cast as any of them -, what is on its way to one, or the chosen one
 * that plays nothing; else Google's bar while this phone casts. A press that
 * came to nothing is said over it, also where it is not there. [onZap]: Zap has
 * no bar; what came to nothing is said all the same.
 */
@Composable
internal fun FootBar(padNavigationBar: Boolean, onZap: Boolean = false) {
    if (!devicesShown()) {
        CastBar(padNavigationBar = padNavigationBar)
        return
    }
    val container = LocalAppContainer.current
    val state by container.deviceBar.state.collectAsState()
    val row = state.bar?.takeUnless { onZap }
    Column(modifier = Modifier.fillMaxWidth()) {
        CastBar(padNavigationBar = padNavigationBar && row == null && state.notice == null, controller = false)
        state.notice?.let { notice ->
            val inset = if (padNavigationBar && row == null) Modifier.windowInsetsPadding(WindowInsets.navigationBars) else Modifier
            Column(modifier = Modifier.fillMaxWidth().background(ChinoSurface).then(inset)) {
                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(ChinoBorder))
                ErrorBanner(
                    text = noticeSentence(notice, tablet = LocalDeviceKind.current == DeviceKind.Tablet),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    onDismiss = container.deviceBar::dismissNotice,
                )
            }
        }
        if (row != null) {
            DevicesBar(
                row = row,
                acts = state.acts,
                loads = state.starting != null,
                pressing = state.pressing,
                onDevices = container.deviceBar::openList,
                onPress = container.deviceBar::press,
                // The full controls of what plays.
                onOpen = { container.deviceBar.openControls(it.key) },
                padNavigationBar = padNavigationBar,
            )
        }
    }
}

/** The bar (figures 14.9 and 14.10): how far the title is along its upper
 *  edge, the poster, the title over what the device does, then devices and
 *  play or pause. [acts]: the device that plays, which the button and the full
 *  controls are about; without one there is neither. [loads]: [row] is the
 *  title on its way to another device; the button waits for it. */
@Composable
private fun DevicesBar(
    row: DeviceRow,
    acts: DeviceRow?,
    loads: Boolean,
    pressing: Boolean,
    onDevices: () -> Unit,
    onPress: (DeviceRow) -> Unit,
    onOpen: (DeviceRow) -> Unit,
    padNavigationBar: Boolean,
) {
    val playing = row.playing
    val container = LocalAppContainer.current
    val now by produceState(sinceBootMillis(), playing) {
        value = sinceBootMillis()
        while (playing?.state == PlayState.Playing) {
            delay(PROGRESS_TICK_MS)
            value = sinceBootMillis()
        }
    }
    val inset = if (padNavigationBar) Modifier.windowInsetsPadding(WindowInsets.navigationBars) else Modifier
    Column(modifier = Modifier.fillMaxWidth().background(ChinoSurface).then(inset)) {
        Box(modifier = Modifier.fillMaxWidth().height(LINE).background(ChinoBorder2)) {
            playing?.progress(now)?.let {
                Box(modifier = Modifier.fillMaxWidth(it).fillMaxHeight().background(ChinoCloudBlue).testTag(DEVICES_LINE_TAG))
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (acts != null) Modifier.clickable { onOpen(acts) } else Modifier)
                .heightIn(min = BAR_HEIGHT),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            playing?.itemId?.let { item ->
                val base = container.config.apiBaseUrl.trimEnd('/')
                PosterImage(
                    model = "$base/v1/items/$item/poster?stream=$SIGNED_AS_FETCHED",
                    title = playing.show.orEmpty(),
                    contentDescription = null,
                    // The initials in place of a poster are decoration.
                    modifier = Modifier.size(width = POSTER_WIDTH, height = BAR_HEIGHT).clearAndSetSemantics {},
                    fitInitials = true,
                )
            }
            // Read as one, with the bar: the button that opens the controls.
            Column(modifier = Modifier.weight(1f).padding(horizontal = if (playing == null) 16.dp else 12.dp, vertical = 6.dp)) {
                playing?.title?.let {
                    Text(text = it, color = ChinoFg, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(text = barLine(row), color = ChinoMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            BarButton(name = DEVICES, onClick = onDevices) {
                Icon(Lucide.MonitorSmartphone, contentDescription = null, tint = ChinoCloudBlue, modifier = Modifier.size(22.dp))
            }
            // A button of this device for this press alone: a tap begun on
            // it asks nothing of another the bar turned to meanwhile.
            if (acts != null) key(acts.key, acts.press) {
                val press = if (acts.press == "play") PLAY else PAUSE
                BarButton(name = press, onClick = { onPress(acts) }, enabled = acts.pressable && !pressing && !loads) {
                    if (pressing) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), color = ChinoCloudBlue, strokeWidth = 2.dp)
                    } else {
                        Icon(
                            if (press == PLAY) Lucide.PlayFilled else Lucide.PauseFilled,
                            contentDescription = null,
                            tint = ChinoFg,
                            modifier = Modifier.size(22.dp).alpha(if (acts.pressable && !loads) 1f else OFF_ALPHA),
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(4.dp))
        }
    }
}

@Composable
private fun BarButton(name: String, onClick: () -> Unit, enabled: Boolean = true, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .size(TOUCH)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/**
 * The list of devices (figures 14.12 and 14.13), a sheet at the foot of what
 * it lies over: this device first, then the bar's, then the others by name. A
 * row is a button where choosing it does something ([rowMeans]). [inPlayer]:
 * over this phone's player, whose title a row takes away; no row is marked.
 * Nothing while it is closed.
 */
@Composable
internal fun DevicesList(
    padNavigationBar: Boolean,
    overControls: Boolean = false,
    inPlayer: Boolean = false,
    onPick: (RowMeans) -> Unit = LocalAppContainer.current.deviceBar::pick,
) {
    if (!devicesShown()) return
    val container = LocalAppContainer.current
    val state by container.deviceBar.state.collectAsState()
    // Over the open controls the list is theirs, not the page's.
    if (!state.listOpen || !overControls && !inPlayer && deviceControlsOpen()) return
    val close = container.deviceBar::closeList
    SystemBackHandler(enabled = true, onBack = close)
    val inset = if (padNavigationBar) Modifier.windowInsetsPadding(WindowInsets.navigationBars) else Modifier
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // Held sideways, the heading and the rows are lower.
        val low = maxHeight < LOW
        val rowHeight = if (low) LOW_ROW_HEIGHT else ROW_HEIGHT
        // What a device does wraps before it takes the device's name's room.
        val stateWidth = maxWidth / 2
        // Where the text is large for the screen it stands under the name.
        val stacked = maxWidth / LocalDensity.current.fontScale < STACKED_BELOW
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(SCRIM)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = close)
                .semantics { contentDescription = CLOSE },
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .heightIn(max = maxHeight - TOUCH)
                .background(ChinoSurface)
                // Every touch on the sheet is its own: none closes it.
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
                .then(inset),
        ) {
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(ChinoBorder2))
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = if (low) TOUCH else HEADING_HEIGHT).padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = DEVICES,
                    color = ChinoFg,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    style = ChinoMono,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                // Google's own, where the system offers Google Cast: the TVs
                // it finds stand in its dialog alone (14.7.9).
                CastButton(modifier = Modifier.size(TOUCH))
            }
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(ChinoBorder))
            Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                val tablet = LocalDeviceKind.current == DeviceKind.Tablet
                val list = state.list(inPlayer)
                val here = rowMeans(null, list, state.moves)
                key(here) {
                    DeviceLine(
                        icon = if (tablet) Lucide.Tablet else Lucide.Smartphone,
                        name = if (tablet) THIS_TABLET else THIS_PHONE,
                        height = rowHeight,
                        stateWidth = stateWidth,
                        onClick = here?.let { { onPick(it) } },
                    )
                }
                val rows = if (inPlayer) state.rows.sortedWith(BY_NAME) else state.rows
                rows.forEach { row ->
                    val inBar = !inPlayer && row.key == state.marked
                    val means = rowMeans(row, list, state.moves)
                    // The bar's row moves up as the bar turns, and what a row
                    // does changes with what plays: a tap begun on a row does
                    // what it meant then, or nothing.
                    key(row.key, means) {
                        DeviceLine(
                            icon = iconOf(row.kind),
                            name = deviceName(row.name),
                            height = rowHeight,
                            stateWidth = stateWidth,
                            title = row.playing?.title,
                            state = stateWord(row),
                            inBar = inBar,
                            stacked = stacked,
                            onClick = means?.let { { onPick(it) } },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceLine(
    icon: ImageVector,
    name: String,
    height: Dp,
    stateWidth: Dp,
    title: String? = null,
    state: String? = null,
    inBar: Boolean = false,
    stacked: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val word: @Composable (Modifier, TextAlign) -> Unit = { modifier, align ->
        state?.let {
            Text(text = it, color = if (inBar) ChinoCloudBlue else ChinoMuted, fontSize = 13.sp, style = ChinoMono, textAlign = align, modifier = modifier)
        }
    }
    val mark = if (inBar) ChinoCloudBlue else Color.Unspecified
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // At the line's start: on the right where the language runs so.
            .drawBehind {
                if (inBar) {
                    val start = if (layoutDirection == LayoutDirection.Rtl) size.width - MARK.toPx() else 0f
                    drawRect(mark, topLeft = Offset(start, 0f), size = Size(MARK.toPx(), size.height))
                }
            }
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .semantics(mergeDescendants = true) { if (inBar) selected = true }
            .heightIn(min = height)
            .padding(horizontal = 16.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = if (inBar) ChinoCloudBlue else ChinoFg2, modifier = Modifier.size(24.dp))
        Column(modifier = Modifier.weight(1f).padding(start = 14.dp, end = 8.dp)) {
            // A name goes on in the next line: the bar alone cuts one.
            Text(text = name, color = if (inBar) ChinoCloudBlue else ChinoFg, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            // At the largest text its end, the episode, has the next line.
            title?.let { Text(text = it, color = ChinoMuted, fontSize = 13.sp, maxLines = if (stacked) 2 else 1, overflow = TextOverflow.Ellipsis) }
            if (stacked) word(Modifier, TextAlign.Start)
        }
        if (!stacked) word(Modifier.widthIn(max = stateWidth), TextAlign.End)
    }
}

internal fun iconOf(kind: String): ImageVector = when (kind) {
    "tv" -> Lucide.Tv
    "phone" -> Lucide.Smartphone
    "tablet" -> Lucide.Tablet
    "computer" -> Lucide.Laptop
    else -> Lucide.MonitorSmartphone
}

/** A link's token: the app's images are signed anew as they are fetched
 *  (ui/theme/SignedImages.kt). */
private const val SIGNED_AS_FETCHED = "now"

/** The filled part of the bar's line, for tests. */
internal const val DEVICES_LINE_TAG = "devices-line"

private const val PROGRESS_TICK_MS = 1_000L
private const val OFF_ALPHA = 0.45f

private val LINE = 3.dp
private val BAR_HEIGHT = 64.dp
private val POSTER_WIDTH = 43.dp
private val TOUCH = 48.dp
private val HEADING_HEIGHT = 56.dp
private val ROW_HEIGHT = 60.dp
private val LOW_ROW_HEIGHT = 50.dp
private val MARK = 3.dp
private val STACKED_BELOW = 280.dp
private val LOW = 400.dp
private val SCRIM = Color(0x99000000)
