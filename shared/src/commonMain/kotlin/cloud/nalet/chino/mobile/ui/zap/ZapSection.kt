package cloud.nalet.chino.mobile.ui.zap

import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.RectangleShape

import cloud.nalet.chino.mobile.ui.theme.ChinoBg
import cloud.nalet.chino.mobile.ui.theme.ChinoBg2
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder2
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoOnFill
import cloud.nalet.chino.mobile.ui.theme.ChinoDim
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoFg2
import cloud.nalet.chino.mobile.ui.theme.ChinoGreen
import cloud.nalet.chino.mobile.ui.theme.ChinoHeading
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import cloud.nalet.chino.mobile.ui.theme.ChinoRed
import cloud.nalet.chino.mobile.ui.theme.ChinoSurface
import cloud.nalet.chino.mobile.ui.theme.ChinoSurfaceHi

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.LaunchedEffect
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.data.play.SessionState
import cloud.nalet.chino.mobile.ui.components.CouldntLoad
import cloud.nalet.chino.mobile.ui.downloads.LocalDeviceKind
import cloud.nalet.chino.mobile.ui.player.PlayerScreen
import cloud.nalet.chino.mobile.ui.player.PlayingElsewhereDialog
import cloud.nalet.chino.mobile.ui.player.StreamStoppedScreen
import cloud.nalet.chino.mobile.ui.player.heading
import cloud.nalet.chino.mobile.ui.player.screenSentence
import coil3.compose.AsyncImage
import com.composables.icons.lucide.Bookmark
import com.composables.icons.lucide.BookmarkFilled
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Maximize
import com.composables.icons.lucide.Zap


/**
 * Mobile Zap discovery — a full-bleed vertical reels pager (web flavour, no
 * remote). One [ZapCard] per page; the active page plays a mid-scene preview
 * via [ZapPreviewPlayer] whole in the middle of the card, over
 * its own ambient light (ZapAmbient), with the title, year and rating and two
 * affordances small at the foot: Watch (as a tap anywhere does) = expand into
 * the full player at the live scene, and Save = the watchlist toggle. It plays
 * with sound: the phone's volume is the mute.
 *
 * Snap + swipe-up = next card is the VerticalPager's native behaviour.
 * Page-settle drives the ZapScreenModel funnel (dwell classification, prefs,
 * telemetry, queue refill, next-card prewarm). The next page is prewarmed and
 * rendered (distance<=1) so it's warm before the user swipes to it.
 *
 * The shell's fifth view, under its bar and over its tabs or beside its
 * rail (10.C1): back from it is as back from the other tabs.
 */
@Composable
fun ZapSection(
    /** Out of Zap, where its stream was stopped or nothing may start. */
    onLeave: () -> Unit,
) {
    val container = LocalAppContainer.current
    val nav = LocalNavigator.currentOrThrow
    val model = remember { ZapScreenModel(container) }
    val state by model.state.collectAsState()

    // This ScreenModel is created with remember{} (not rememberScreenModel),
    // so Voyager never calls onDispose — fire session-end + final dwell when
    // zap leaves composition (another tab, or the player over it).
    DisposableEffect(Unit) { onDispose { model.closeSession() } }
    // Back in the foreground - after a night, its cards' token may be
    // past its 6 h: re-signed (ZapScreenModel.onResume).
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { model.onResume() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { model.onPause() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { model.away(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.away(false) }

    // The visit's play session: at the limit of streams the screen asks, and
    // a stopped one is said in the cards' place.
    val session by model.playSession.collectAsState()
    val standing = session?.state?.collectAsState()?.value
    val refused by model.refused.collectAsState()

    // Reels feed = portrait on a phone, where the card turned sideways is
    // too short for its overlay; a large screen turns freely and the card
    // lays out for it. Locked while Zap is on screen, restored on exit.
    ZapPortraitLock()

    // Saved = in the watchlist, the one every screen shares: a Save shows
    // at once, here and on Detail, and a title saved elsewhere shows saved.
    val watchlist by model.watchlist.collectAsState()

    val device = LocalDeviceKind.current
    val notTaken = refused
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        val s = state
        when {
            standing is SessionState.Stopped -> StreamStoppedScreen(stopped = standing, onBack = onLeave)
            notTaken != null -> CouldntLoad(
                title = notTaken.heading,
                sentence = notTaken.screenSentence(device),
                action = "try again",
                onAction = model::tryAgain,
            )
            s is ZapUiState.Active -> ZapPager(
                cards = s.cards,
                // Nothing plays while the limit of streams is asked about.
                waiting = standing is SessionState.Busy,
                isSaved = { it in watchlist },
                onPageSettled = model::onPageSettled,
                onPositionUpdate = model::onPositionUpdate,
                onComplete = model::onComplete,
                onSaveToggle = model::onSaveToggle,
                onRefused = model::onRefused,
                onExpand = { index ->
                    model.onExpand(index)?.let { (itemId, resumeSec) ->
                        nav.push(expandedPlayer(itemId, resumeSec))
                    }
                },
            )
            // What is true, and nothing it can't keep: no step the
            // viewer may not have, no word of the server's own work.
            s == ZapUiState.Empty -> ZapMessage("Nothing to zap right now")
            else -> ZapMessage("Tuning in…", spinner = true)
        }
        val held = session
        if (standing is SessionState.Busy && held != null) {
            PlayingElsewhereDialog(busy = standing, stop = held::stopOther, onCancel = onLeave)
        }
    }
}

/** The player a preview of [itemId] expands into, at the preview's position
 *  [atSec]: no resume of the title, so it follows the settings, also where
 *  the preview hadn't moved from the head (change 11.C56). */
internal fun expandedPlayer(itemId: String, atSec: Int): PlayerScreen =
    PlayerScreen(itemId = itemId, fromStart = false, resumeSec = atSec).also { it.followsSettings = true }

@Composable
private fun ZapPager(
    cards: List<ZapCardState>,
    waiting: Boolean,
    isSaved: (String) -> Boolean,
    onPageSettled: (Int) -> Unit,
    onPositionUpdate: (Int, Int) -> Unit,
    onComplete: (Int) -> Unit,
    onSaveToggle: (Int) -> Unit,
    onRefused: (ZapCardState, Int?) -> Unit,
    onExpand: (Int) -> Unit,
) {
    val pagerState = rememberPagerState(pageCount = { cards.size })

    // Drive the funnel off the SETTLED page (web's IntersectionObserver
    // equivalent): only fire when the pager has come to rest on a page, so a
    // fling through several cards doesn't count each as an impression/dwell.
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { onPageSettled(it) }
    }

    VerticalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize(),
        beyondViewportPageCount = 1, // keep neighbours warm (distance<=1)
    ) { page ->
        val card = cards[page]
        // Only the settled page plays; neighbours are prepared but paused so
        // we don't run several decoders at once on a phone.
        val active = page == pagerState.settledPage && !waiting
        ZapCard(
            card = card,
            active = active,
            saved = isSaved(card.item.id),
            onPositionSec = { sec -> onPositionUpdate(page, sec) },
            onRefused = { status -> onRefused(card, status) },
            onComplete = { onComplete(page) },
            onTapExpand = { onExpand(page) },
            onToggleSave = { onSaveToggle(page) },
        )
    }
}

@Composable
private fun ZapCard(
    card: ZapCardState,
    active: Boolean,
    saved: Boolean,
    onPositionSec: (Int) -> Unit,
    onRefused: (Int?) -> Unit,
    onComplete: () -> Unit,
    onTapExpand: () -> Unit,
    onToggleSave: () -> Unit,
) {
    // Cold-start backdrop gate — true until the preview surface reports its
    // first rendered video frame (web's hasFirstFrame). Reset whenever the
    // channel changes so a re-bound card shows its own backdrop again. The
    // backdrop layer fades out (alpha 1→0) once the frame arrives.
    var hasFirstFrame by remember(card.masterUrl) { mutableStateOf(false) }
    val backdropAlpha by animateFloatAsState(
        targetValue = if (hasFirstFrame) 0f else 1f,
        animationSpec = tween(durationMillis = 350),
        label = "zapBackdropFade",
    )
    // The ambient light, the title's: links signed again keep it as it is.
    val ambient = rememberZapAmbientLight(card.item.id)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            // Tap anywhere on the card = expand into the full player at the
            // current scene (web's tap-to-expand). The buttons below have
            // their own clickable so they don't bubble up to this.
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTapExpand,
            ),
    ) {
        // A card too short for the title on two lines: a short window on a
        // large screen (a split, a desktop window), which the portrait lock
        // does not shape there (ZapPortraitLock).
        val compact = maxHeight < 400.dp
        // The clip whole: full width where the card is taller than 16:9 (a
        // phone, a tablet upright), full height where it is wider.
        val clipSize = if (maxWidth * 9f / 16f <= maxHeight) {
            Modifier.fillMaxWidth().aspectRatio(16f / 9f)
        } else {
            Modifier.fillMaxHeight().aspectRatio(16f / 9f, matchHeightConstraintsFirst = true)
        }

        ZapAmbient(light = ambient, backdropUrl = card.backdropUrl, modifier = Modifier.fillMaxSize())

        // The clip, in the middle. Over it until the first frame renders: the
        // backdrop (poster fallback), covering the surface's black pre-frame
        // state during the 1-3s cold start, then fading out. Hidden entirely
        // once faded to keep it from intercepting anything.
        Box(modifier = Modifier.align(Alignment.Center).then(clipSize)) {
            ZapPreviewPlayer(
                masterUrl = card.masterUrl,
                seekSec = card.seekSec,
                muted = false,
                active = active,
                modifier = Modifier.fillMaxSize(),
                onPositionSec = onPositionSec,
                onEnded = onComplete,
                // A dead channel just shows the card; the next swipe moves on
                // (the ScreenModel doesn't auto-advance on mobile — the user
                // controls the pager). Bounded auto-skip is a TV-remote concern.
                // A 401 is the screen's: the links are signed anew.
                onError = onRefused,
                onFirstFrame = { hasFirstFrame = true },
                onAmbientFrame = ambient::offer,
            )
            if (backdropAlpha > 0f) {
                ZapColdStartBackdrop(
                    backdropUrl = card.backdropUrl,
                    posterUrl = card.posterUrl,
                    contentDescription = card.item.title,
                    modifier = Modifier.fillMaxSize().alpha(backdropAlpha),
                )
            }
        }

        // At the foot, over a scrim that keeps it legible on the ambient
        // light: what the title is on the left, Save and Watch on the right,
        // both on the bottom line.
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color(0xD9000000)))
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 20.dp, end = 16.dp, top = 48.dp, bottom = 20.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ZapInfo(item = card.item, compact = compact, modifier = Modifier.weight(1f))
            ZapRail(saved = saved, onWatch = onTapExpand, onToggleSave = onToggleSave)
        }
    }
}

/**
 * The card's ambient light: the playing clip's colours, blown up to fill the
 * card, blurred and dimmed behind the clip, so the card reads full screen
 * while the clip plays whole in the middle. It follows the clip slowly
 * ([ZapAmbientLight]): a coarse grid of its colours, eased to over 1.8 s.
 * Before the clip's light is in (and where the platform gives none), the
 * title's backdrop is the light.
 *
 * The layers are opaque - the backdrop or [ZapAmbientLight.under], with
 * [ZapAmbientLight.over] fading in over it - and the dimming is one veil over
 * both: a fade never lets the black behind them through. (Each frame faded
 * in over the last in a Crossfade made the light dip to near black at every
 * frame: interrupted every 400 ms, the frames fading out went in a fast
 * spring while the next one was still coming in.)
 */
@Composable
private fun ZapAmbient(light: ZapAmbientLight, backdropUrl: String, modifier: Modifier = Modifier) {
    Box(modifier = modifier.background(Color.Black)) {
        val under = light.under
        if (under == null) {
            AsyncImage(
                model = backdropUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blur(AMBIENT_BLUR),
            )
        } else {
            AmbientImage(under, Modifier.fillMaxSize().blur(AMBIENT_BLUR))
        }
        light.over?.let { over ->
            AmbientImage(
                over,
                // The ease's alpha read in the draw phase: a frame of it
                // recomposes nothing.
                Modifier.fillMaxSize().graphicsLayer { alpha = light.overAlpha }.blur(AMBIENT_BLUR),
            )
        }
        // A veil, so the clip stays the brightest thing on the card.
        Box(modifier = Modifier.fillMaxSize().background(Color(0x66000000)))
    }
}

/** A light grid drawn over the card: blown up with smoothing, cropped as the
 *  backdrop is. */
@Composable
private fun AmbientImage(image: ImageBitmap, modifier: Modifier) {
    Image(
        bitmap = image,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        filterQuality = FilterQuality.Low,
        modifier = modifier,
    )
}

private val AMBIENT_BLUR = 48.dp

/**
 * Full-bleed cold-start image for a Zap card: the item's backdrop, cropped to
 * fill, with the poster as a fallback when the backdrop 404s / fails to load
 * (mirrors chino-web's ZapCard `backdrop_url || poster_url`). On a black
 * scrim so a still-loading image doesn't flash the player's surface.
 */
@Composable
private fun ZapColdStartBackdrop(
    backdropUrl: String,
    posterUrl: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    var useFallback by remember(backdropUrl, posterUrl) { mutableStateOf(false) }
    Box(modifier = modifier.background(Color.Black)) {
        AsyncImage(
            model = if (useFallback) posterUrl else backdropUrl,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
            onError = { if (!useFallback) useFallback = true },
        )
    }
}

/** Save and Watch, one over the other at the card's right edge: solid
 *  squares - nothing translucent over the picture - their icons alone, as the web's card has its buttons — no label
 *  under them. Each has its own clickable, so a tap on one doesn't reach the
 *  card's tap-to-watch (which Watch also is). */
@Composable
private fun ZapRail(saved: Boolean, onWatch: () -> Unit, onToggleSave: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // The Watchlist's bookmark, as add to list draws it everywhere: a
        // dark, filled one on blue while the title is in it.
        ZapRailButton(
            icon = if (saved) Lucide.BookmarkFilled else Lucide.Bookmark,
            label = if (saved) "in your Watchlist" else "add to Watchlist",
            tint = if (saved) ChinoOnFill else Color.White,
            fill = if (saved) ChinoCloudBlue else cloud.nalet.chino.mobile.ui.theme.ChinoSurfaceHi,
            onClick = onToggleSave,
        )
        ZapRailButton(icon = Lucide.Maximize, label = "Watch", onClick = onWatch)
    }
}

@Composable
private fun ZapRailButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    /** What the button is, for TalkBack and VoiceOver: its icon's
     *  description, not drawn. */
    label: String,
    tint: Color = Color.White,
    fill: Color = cloud.nalet.chino.mobile.ui.theme.ChinoSurfaceHi,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RectangleShape)
            .background(fill)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = icon, contentDescription = label, tint = tint, modifier = Modifier.size(24.dp))
    }
}

/** What the card says of its title, small: the title, the year and the
 *  rating, and three lines of the overview. [compact]: the card is short —
 *  the title on one line, no overview. */
@Composable
private fun ZapInfo(item: Item, compact: Boolean, modifier: Modifier = Modifier) {
    // A readable measure on a wide card (a tablet) instead of running across it.
    Column(
        modifier = modifier.widthIn(max = 560.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = item.title,
            color = Color.White,
            fontSize = 22.sp,
            lineHeight = 28.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = if (compact) 1 else 2,
            overflow = TextOverflow.Ellipsis,
            style = ChinoHeading,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item.year?.let { Text(it.toString(), color = ChinoFg2, fontSize = 13.sp) }
            item.rating?.let {
                Text("★ ${((it * 10).toInt() / 10.0)}", color = ChinoCloudBlue, fontSize = 13.sp)
            }
        }
        if (!compact) {
            item.overview?.takeIf { it.isNotBlank() }?.let {
                Text(
                    text = it,
                    color = ChinoFg2,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ZapMessage(text: String, subtitle: String? = null, spinner: Boolean = false) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(horizontal = 32.dp),
        ) {
            if (spinner) {
                CircularProgressIndicator(color = ChinoCloudBlue)
            } else {
                Icon(
                    imageVector = Lucide.Zap,
                    contentDescription = null,
                    tint = ChinoCloudBlue,
                    modifier = Modifier.size(48.dp),
                )
            }
            // The web's EmptyState h2.
            Text(text = text, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, style = ChinoHeading)
            subtitle?.let {
                Text(
                    text = it,
                    color = ChinoMuted,
                    fontSize = 14.sp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
