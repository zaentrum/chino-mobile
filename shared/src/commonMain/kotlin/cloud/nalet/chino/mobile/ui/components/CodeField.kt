package cloud.nalet.chino.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.nalet.chino.mobile.ui.theme.ChinoBg2
import cloud.nalet.chino.mobile.ui.theme.ChinoBorderControl
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoDim
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoFg2
import cloud.nalet.chino.mobile.ui.theme.ChinoMono
import cloud.nalet.chino.mobile.ui.theme.ChinoRed

/**
 * The design system's field around its text input, for a code of the
 * account lock: [label] over the box in the body face; the box 42 dp high,
 * square, on the recessed fill with the control's border - the accent's,
 * doubled, while it has the focus, red where [error]; under it [hint], or
 * [error] in its place. Digits only, at most [CODE_MAX] of them, each shown
 * as a dot; the phone's number keyboard. [enabled] false: the field waits,
 * dimmed as the design system dims a field that can't be changed. The code
 * lives in the caller's state alone, never in what is saved for a screen.
 */
@Composable
fun CodeField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    hint: String? = null,
    error: String? = null,
    enabled: Boolean = true,
    focusRequester: FocusRequester = remember { FocusRequester() },
    imeAction: ImeAction = ImeAction.Done,
    onDone: () -> Unit = {},
) {
    InputField(
        label = label,
        value = value,
        onValueChange = { typed -> onValueChange(typed.filter { it in '0'..'9' }.take(CODE_MAX)) },
        modifier = modifier,
        hint = hint,
        error = error,
        enabled = enabled,
        focusRequester = focusRequester,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = imeAction, autoCorrectEnabled = false),
        onDone = onDone,
        fontSize = 18.sp,
        letterSpacing = 4.sp,
        visualTransformation = PasswordVisualTransformation('•'),
    )
}

/**
 * The design system's field around its text input: [label] over the box in
 * the body face; the box 42 dp high, square, on the recessed fill with the
 * control's border - the accent's, doubled, while it has the focus, red
 * where [error]; the text in the monospace face; under it [hint], or [error]
 * in its place. [placeholder] stands in the box while it is empty. [enabled]
 * false: the field waits, dimmed as the design system dims a field that
 * can't be changed. The keyboard's action key calls [onDone].
 */
@Composable
fun InputField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    hint: String? = null,
    error: String? = null,
    enabled: Boolean = true,
    placeholder: String? = null,
    focusRequester: FocusRequester = remember { FocusRequester() },
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    onDone: () -> Unit = {},
    fontSize: TextUnit = 16.sp,
    letterSpacing: TextUnit = 0.sp,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    var focused by remember { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = label, color = ChinoFg2, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 42.dp)
                .alpha(if (enabled) 1f else 0.5f)
                .background(ChinoBg2)
                .border(
                    width = if (focused) 2.dp else 1.dp,
                    color = when {
                        error != null -> ChinoRed
                        focused -> ChinoCloudBlue
                        else -> ChinoBorderControl
                    },
                    shape = RectangleShape,
                )
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty() && placeholder != null) {
                // One line; where it is wider than the box, it ends in "…".
                Text(text = placeholder, color = ChinoDim, fontSize = 16.sp, style = ChinoMono, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = true,
                textStyle = LocalTextStyle.current.merge(ChinoMono).copy(
                    color = ChinoFg,
                    fontSize = fontSize,
                    letterSpacing = letterSpacing,
                ),
                cursorBrush = SolidColor(ChinoCloudBlue),
                visualTransformation = visualTransformation,
                keyboardOptions = keyboardOptions,
                keyboardActions = KeyboardActions(onDone = { asPress(onDone) }, onGo = { asPress(onDone) }, onNext = { asPress(onDone) }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .onFocusChanged { focused = it.isFocused }
                    .semantics {
                        contentDescription = label
                        if (error != null) error(error)
                    },
            )
        }
        val message = error ?: hint
        if (message != null) {
            Text(text = message, color = if (error != null) ChinoRed else ChinoDim, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}

/** A code's most digits. */
const val CODE_MAX = 8

/** A code's fewest digits. */
const val CODE_MIN = 4
