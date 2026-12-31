package cloud.nalet.chino.mobile.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import cafe.adriel.voyager.navigator.Navigator
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.api.TrackInfo
import cloud.nalet.chino.mobile.data.devices.AskedControls
import cloud.nalet.chino.mobile.data.devices.StartOrder
import cloud.nalet.chino.mobile.data.devices.StartPages
import cloud.nalet.chino.mobile.data.devices.StartWish
import cloud.nalet.chino.mobile.data.devices.StartedPlayer
import cloud.nalet.chino.mobile.data.devices.Stands
import cloud.nalet.chino.mobile.data.devices.carryOut
import cloud.nalet.chino.mobile.data.play.PlaySession
import cloud.nalet.chino.mobile.data.play.SessionState
import cloud.nalet.chino.mobile.ui.auth.AccountPickerScreen
import cloud.nalet.chino.mobile.ui.auth.AuthScreen
import cloud.nalet.chino.mobile.ui.onboarding.AddServerScreen
import kotlinx.coroutines.flow.first

/** How a player's screen was opened, where that was not by a button for its
 *  title: never saved with the screen. */
class PlayerOpening internal constructor(
    /** What it is to carry out. */
    internal val order: StartOrder? = null,
    /** The player it is again, as that one stood when a start took its
     *  place. */
    internal val again: Stands? = null,
    /** It plays on this phone though a cast is connected: the title was asked
     *  for here. Its next episodes do too. */
    internal val playsHere: Boolean = false,
) {
    /** Until the order lets the title play, nothing here does. */
    internal val held: Boolean get() = order != null && order.over == null && !order.going

    /** What the title is opened to take over: once, by the order. */
    internal val from: String? get() = order?.takeIf { it.over == null }?.wish?.session

    /** The order came to nothing, or has gone with an earlier process. */
    internal val dead: Boolean get() = order?.over?.done == false
}

/** The player [opening] is for, opened where its title begins. */
private fun playerAt(itemId: String, extraId: String?, positionSec: Int?, opening: PlayerOpening): PlayerScreen =
    PlayerScreen(
        itemId = itemId,
        fromStart = positionSec != null && positionSec <= 1,
        resumeSec = positionSec?.takeIf { it > 1 } ?: -1,
        extraId = extraId,
    ).also {
        it.opening = opening
        it.ordered = opening.order != null
    }

/** The app's navigator as a start works it: the ordered player takes the place
 *  of the one that is there, and where nothing comes of it that one is there
 *  again. No screen but the ordered player is ever taken away. */
internal class NavigatorStartPages(private val navigator: Navigator) : StartPages {
    override fun open(order: StartOrder, stands: Stands?, ended: Boolean): (() -> Unit)? {
        val top = navigator.lastItem
        if (top is AuthScreen || top is AccountPickerScreen || top is AddServerScreen) return null
        val left = top as? PlayerScreen
        val wish: StartWish = order.wish
        val player = playerAt(wish.itemId, wish.extraId, wish.positionSec, PlayerOpening(order, playsHere = true))
        if (left != null) navigator.replace(player) else navigator.push(player)
        return {
            if (navigator.lastItem === player) {
                if (left == null || ended || order.stopped) {
                    navigator.pop()
                } else {
                    val here = left.opening?.playsHere == true
                    // One that was still loading had no place yet: it is
                    // opened as it was.
                    val former = stands?.let { playerAt(it.itemId, it.extraId, (it.positionMs / 1000).toInt(), PlayerOpening(again = it, playsHere = here)) }
                        ?: left.anew().also { it.opening = PlayerOpening(again = left.opening?.again, playsHere = here) }
                    navigator.replace(former)
                }
            }
        }
    }
}

/** Starts of other devices are opened in [navigator] while this is there. */
@Composable
internal fun StartsHere(navigator: Navigator) {
    val players = LocalAppContainer.current.askedPlayers
    DisposableEffect(players, navigator) {
        val pages = NavigatorStartPages(navigator)
        players.pages = pages
        onDispose { if (players.pages === pages) players.pages = null }
    }
}

/** A platform's player, as the order works it. [stuck]: why it plays nothing,
 *  beyond what its session says. */
internal class OrderedPlayer(
    private val session: () -> PlaySession?,
    private val stuck: () -> String?,
    private val up: () -> AskedControls?,
    private val ready: () -> Boolean,
    private val tracks: () -> List<TrackInfo>,
    private val moreTracks: suspend () -> List<TrackInfo>,
    private val keep: suspend (positionMs: Long) -> Unit,
) : StartedPlayer {
    override fun failure(): String? {
        val held = session()
        return when (held?.state?.value) {
            is SessionState.Busy -> "too_many_streams"
            SessionState.Missing -> "title_not_found"
            is SessionState.Stopped, SessionState.Moved -> "not_now"
            else -> if (held?.cannotTake == true) "not_now" else stuck()
        }
    }

    override fun controls() = up()
    override fun loaded() = ready()
    override fun audioTracks() = tracks()
    override suspend fun moreAudioTracks() = moreTracks()
    override suspend fun save(positionMs: Long) = keep(positionMs)
}

/** Whether [order] is still under way: until it is done nothing of the player
 *  is shown, and where it comes to nothing its page goes. */
@Composable
internal fun orderPending(order: StartOrder?, player: StartedPlayer, session: () -> PlaySession?): Boolean {
    if (order == null) return false
    var pending by remember(order) { mutableStateOf(order.over?.done != true) }
    DisposableEffect(order) { onDispose { order.left() } }
    LaunchedEffect(order) {
        carryOut(order, player, session)
        if (order.result().done) pending = false
    }
    return pending
}

/** Over a player that is being started: a press of the person here ends the
 *  start, and does nothing else. A screen reader says "loading", and its
 *  double tap is that press. */
@Composable
internal fun StartingHere(order: StartOrder) {
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black).semantics(mergeDescendants = true) {
            contentDescription = "loading"
            liveRegion = LiveRegionMode.Polite
            onClick {
                order.press()
                true
            }
        }.pointerInput(order) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type == PointerEventType.Press) order.press()
                    event.changes.forEach { it.consume() }
                }
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(color = Color(0xFF58A6FF))
    }
}

/** Another device took the title over, as a beat, a place's save or a request
 *  for the stream was told: [leave] is called once. */
@Composable
internal fun LeaveWhenMoved(session: PlaySession?, leave: () -> Unit) {
    LaunchedEffect(session) {
        session?.state?.first { it == SessionState.Moved } ?: return@LaunchedEffect
        leave()
    }
}
