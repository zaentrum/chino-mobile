package cloud.nalet.chino.mobile.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import cloud.nalet.chino.mobile.data.auth.RenewalPauses

/**
 * Says each tap inside to [RenewalPauses]: what a person presses is asked for
 * at once, whatever pause runs between sign-in renewals. The tap is watched on
 * its way down the tree, so before the control it is for, and never taken from
 * it; a drag or a scroll is no press. A dialog, a popup and a drop-down menu
 * have windows of their own and need this themselves. A screen reader's activation and the keyboard's action key
 * are no tap: "try again" and the fields say their press themselves ([asPress]).
 */
fun Modifier.personPresses(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (waitForUpOrCancellation(PointerEventPass.Initial) != null) RenewalPauses.personPressed()
    }
}

/** Does [action] as a person's press, for a control that says it itself:
 *  `onClick = { asPress { ... } }`. */
fun asPress(action: () -> Unit) {
    RenewalPauses.personPressed()
    action()
}
