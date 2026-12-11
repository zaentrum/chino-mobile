package cloud.nalet.chino.mobile.ui.addons

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.nalet.chino.mobile.data.addons.Contribution
import cloud.nalet.chino.mobile.data.addons.menuItemName
import cloud.nalet.chino.mobile.data.addons.pagesInMenu
import cloud.nalet.chino.mobile.ui.slots.slotIcon
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoMuted
import cloud.nalet.chino.mobile.ui.theme.ChinoSurface

/*
 * An addon's pages where the avatar leads on a phone (docs/chino, addons in
 * the apps, 19.5.5): the phone app's avatar opens the account page, which
 * holds what its menu would - so the pages are there, in a group of their
 * own under the account, and sign out stays last, set apart: each with its
 * icon, its title, and the addon's name, quieter, at its end. The group is
 * there while the server offers a page, four at the most, and goes with
 * them; nothing else moves.
 */

/** The server's pages in the list's order, four at the most; nothing at all
 *  where it offers none. [onOpen] opens one. */
@Composable
fun AddonPagesGroup(onOpen: (Contribution) -> Unit, modifier: Modifier = Modifier) {
    val pages = pagesInMenu(contributionsView().contributions)
    if (pages.isEmpty()) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(ChinoSurface)
            .border(1.dp, ChinoBorder),
    ) {
        pages.forEachIndexed { i, c ->
            if (i > 0) Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(ChinoBorder))
            AddonPageItem(c, onClick = { onOpen(c) })
        }
    }
}

/** A page's item: its icon, its title, and the addon's name, quieter, at its
 *  end - heard as "discover · Sample addon". Its words wrap as the text
 *  grows; the item grows with them. */
@Composable
internal fun AddonPageItem(c: Contribution, onClick: () -> Unit) {
    val name = menuItemName(c)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = name
                role = Role.Button
                onClick { onClick(); true }
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(imageVector = slotIcon(c.icon), contentDescription = null, tint = ChinoFg, modifier = Modifier.size(20.dp))
        Text(c.title, color = ChinoFg, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Text(c.addonTitle, color = ChinoMuted, fontSize = 13.sp, modifier = Modifier.weight(0.6f, fill = false))
    }
}
