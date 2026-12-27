package cloud.nalet.chino.mobile.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cloud.nalet.chino.mobile.data.addons.ADDONS
import cloud.nalet.chino.mobile.data.addons.AddonAdds
import cloud.nalet.chino.mobile.data.addons.addonsGroup
import cloud.nalet.chino.mobile.data.addons.addsText
import cloud.nalet.chino.mobile.ui.addons.contributionsView
import cloud.nalet.chino.mobile.ui.components.FactLine
import cloud.nalet.chino.mobile.ui.components.GroupCard

/**
 * What the server's addons add to the app (docs/chino, addons in the apps,
 * 19.10, figure 19.21): the group **addons**, before about in settings; there
 * while the person's list names a contribution. The list is the one the phone
 * shows for the account signed in, as the rest of the app reads it
 * (data/addons/ServerAdds.kt).
 */
@Composable
internal fun AddonsGroup() {
    val rows = addonsGroup(contributionsView().contributions) ?: return
    AddonsRows(rows)
}

/**
 * The group with [rows]: each addon by its name and, as its value, what it
 * adds ("search, a title's page, pages"), in the order the list first names
 * them, both wrapped as the text grows; nothing to press. A row is one stop
 * for a screen reader, its name then what it adds.
 */
@Composable
internal fun AddonsRows(rows: List<AddonAdds>) {
    GroupCard(ADDONS) {
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            // The addon's name is its plain text, shown as text.
            rows.forEach { row -> FactLine(row.name, addsText(row.adds)) }
        }
    }
}
