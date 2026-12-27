package cloud.nalet.chino.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.nalet.chino.mobile.ui.theme.ChinoBg2
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder2
import cloud.nalet.chino.mobile.ui.theme.ChinoBorderControl
import cloud.nalet.chino.mobile.ui.theme.ChinoCloudBlue
import cloud.nalet.chino.mobile.ui.theme.ChinoDim
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoFg2
import cloud.nalet.chino.mobile.ui.theme.ChinoMono
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import cloud.nalet.chino.mobile.ui.theme.ChinoOnFill
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.Lucide

/*
 * The controls of settings, in the design system's look: an on or off setting
 * is its switch, one of several values its select, and a fact a name and its
 * value. Nothing explains them.
 */

/**
 * An on or off setting on its line (change 16.C35): the name at the left, the
 * switch at the right end. The whole line takes the press, a finger's or a
 * key's, and is one switch to a screen reader, named as the setting is.
 */
@Composable
fun SwitchLine(
    label: String,
    value: Boolean,
    onChange: (Boolean) -> Unit,
    /** False while its choice is read or saved: it shows the choice and a
     *  press does nothing. */
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = value,
                interactionSource = interaction,
                indication = androidx.compose.material3.ripple(),
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onChange,
            )
            .heightIn(min = 48.dp)
            .padding(start = 16.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text = label, color = ChinoFg2, fontSize = 14.sp, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
        // The ring of a keyboard's focus, round the switch.
        Box(modifier = Modifier.border(2.dp, if (focused) ChinoCloudBlue else Color.Transparent, RectangleShape).padding(4.dp)) {
            SwitchPill(value = value)
        }
    }
}

/** The design system's switch as it is drawn: 40 by 22 dp, on the blue track
 *  with the dark knob at the right; off, the dark track, its edge and the dim
 *  knob at the left. It takes no press of its own: its line does. */
@Composable
private fun SwitchPill(value: Boolean) {
    Box(
        modifier = Modifier
            .width(40.dp)
            .height(22.dp)
            .background(if (value) ChinoCloudBlue else ChinoBg2)
            .border(1.dp, if (value) ChinoCloudBlue else ChinoBorderControl, RectangleShape),
        contentAlignment = if (value) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        // Inside the track's 1dp edge and 2dp of room.
        Box(modifier = Modifier.padding(3.dp).size(16.dp).background(if (value) ChinoOnFill else ChinoDim))
    }
}

/** One value of a select: the [code] it stands for, the [name] the field
 *  shows, and its line [inList] where the list says more. */
data class SelectOption(val code: String, val name: String, val inList: String = name)

/**
 * The design system's select in a field with its label: the field shows the
 * value set, [picked], and a press opens the list of [options] over the page,
 * the chosen one in the accent blue behind a small filled square. Picking one
 * closes the list. A screen reader hears the field as a dropdown named
 * [label] with what is set, and each line as a radio button, picked or not.
 * A list that was open stays open as the phone turns. A [compact] field is
 * as wide as a short value needs.
 */
@Composable
fun SelectField(
    label: String,
    picked: SelectOption,
    options: List<SelectOption>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    var open by rememberSaveable(label) { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxWidth()) {
        Text(text = label, color = ChinoFg2, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        BoxWithConstraints {
            val widthOfField = if (compact) 120.dp else maxWidth
            // 48 dp to touch around a field 42 dp high.
            Box(
                modifier = Modifier
                    .widthIn(min = widthOfField)
                    .then(if (compact) Modifier else Modifier.fillMaxWidth())
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.DropdownList, onClick = { open = !open })
                    .semantics {
                        contentDescription = label
                        stateDescription = picked.name
                    },
                contentAlignment = Alignment.CenterStart,
            ) {
                Row(
                    modifier = Modifier
                        .then(if (compact) Modifier.width(widthOfField) else Modifier.fillMaxWidth())
                        .heightIn(min = 42.dp)
                        .background(ChinoBg2)
                        .border(1.dp, ChinoBorderControl, RectangleShape)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(text = picked.name, color = ChinoFg, fontSize = 14.sp, style = ChinoMono, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
                    Icon(imageVector = Lucide.ChevronDown, contentDescription = null, tint = ChinoCloudBlue, modifier = Modifier.size(16.dp))
                }
            }
            DropdownMenu(
                expanded = open,
                onDismissRequest = { open = false },
                shape = RectangleShape,
                containerColor = ChinoBg2,
                border = androidx.compose.foundation.BorderStroke(1.dp, ChinoBorder2),
                modifier = Modifier
                    // A window of its own: the app's root sees no tap on it.
                    .personPresses()
                    .width(if (compact) widthOfField else maxWidth)
                    .selectableGroup(),
            ) {
                options.forEach { option ->
                    val on = option.code == picked.code
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(selected = on, role = Role.RadioButton) {
                                open = false
                                onSelect(option.code)
                            }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // The picked line's square; every line keeps its column.
                        Box(modifier = Modifier.size(6.dp).background(if (on) ChinoCloudBlue else Color.Transparent))
                        Text(
                            text = option.inList,
                            color = if (on) ChinoCloudBlue else ChinoFg,
                            fontSize = 14.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}

/** A name and its value on one line, the value at the right end: one stop for
 *  a screen reader. Where both don't fit, the value goes under the name. */
@Composable
fun FactLine(name: String, value: String, modifier: Modifier = Modifier) {
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = name, color = ChinoFg2, fontSize = 14.sp, modifier = Modifier.padding(end = 12.dp))
        Text(text = value, color = ChinoMuted, fontSize = 13.sp, style = ChinoMono)
    }
}
