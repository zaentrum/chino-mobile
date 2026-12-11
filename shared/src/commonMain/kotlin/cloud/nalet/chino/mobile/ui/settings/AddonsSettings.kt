package cloud.nalet.chino.mobile.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.nalet.chino.mobile.data.addons.ADDONS
import cloud.nalet.chino.mobile.data.addons.ADDONS_SENTENCE
import cloud.nalet.chino.mobile.data.addons.AddonAdds
import cloud.nalet.chino.mobile.data.addons.addonsGroup
import cloud.nalet.chino.mobile.data.addons.addsText
import cloud.nalet.chino.mobile.ui.addons.contributionsView
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import cloud.nalet.chino.mobile.ui.theme.ChinoSurface

/**
 * What the server's addons add to the app (docs/chino, addons in the apps,
 * 19.10, figure 19.21): the group **addons**, with 19.13's sentence, last in
 * settings, where **about** follows once the phone has one (chapter 16);
 * there while the person's list names a contribution. The list is the one
 * the phone shows for the account signed in, as the rest of the app reads
 * it (data/addons/ServerAdds.kt).
 */
@Composable
internal fun AddonsGroup() {
    val rows = addonsGroup(contributionsView().contributions) ?: return
    AddonsRows(rows)
}

/**
 * The group's heading, its sentence and [rows]: each addon by its name, what
 * it adds under it ("search · a title's page · pages"), in the order the
 * list first names them, both wrapped as the text grows; nothing to press.
 * A row is one stop for a screen reader, its name then what it adds.
 */
@Composable
internal fun AddonsRows(rows: List<AddonAdds>) {
    Box(modifier = Modifier.padding(top = 12.dp))
    SectionHeading(ADDONS)
    Text(text = ADDONS_SENTENCE, color = ChinoMuted, fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp))
    rows.forEach { row ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(ChinoSurface)
                .semantics(mergeDescendants = true) {}
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            // The addon's name is its plain text, shown as text.
            Text(text = row.name, color = Color.White, fontSize = 14.sp)
            Text(text = addsText(row.adds), color = ChinoMuted, fontSize = 12.sp)
        }
    }
}
