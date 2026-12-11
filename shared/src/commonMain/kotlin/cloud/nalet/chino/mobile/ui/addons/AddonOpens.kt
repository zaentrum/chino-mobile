package cloud.nalet.chino.mobile.ui.addons

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import cafe.adriel.voyager.navigator.Navigator
import cloud.nalet.chino.mobile.data.addons.ContentOpen
import cloud.nalet.chino.mobile.data.addons.Leads
import cloud.nalet.chino.mobile.data.addons.leadsTo
import cloud.nalet.chino.mobile.ui.detail.DetailScreen

/*
 * What a card or a row of an addon opens on a phone (docs/chino, addons in
 * the apps, 19.5.3 and 19.5.4): a card of a library title opens the app's
 * own title page; one that names a page for one thing of the same addon opens
 * that page, where the person's list names it; any other opens nothing, and
 * is drawn as a card without an open. In search's groups, in a title's
 * sections and on the pages alike.
 */

/** Goes where an open leads: the app's navigator, or a test's record. */
fun interface AddonGo {
    fun go(leads: Leads)
}

/** The app's way to where an open leads, provided beside the navigator;
 *  null where nothing navigates, so nothing opens. */
val LocalAddonGo = staticCompositionLocalOf<AddonGo?> { null }

/** Goes by the app's [navigator]: a title page, or an addon's page, over
 *  the screen that shows the card. */
class NavigatorGo(private val navigator: Navigator) : AddonGo {
    override fun go(leads: Leads) {
        when (leads) {
            is Leads.Title -> navigator.push(DetailScreen(leads.id))
            is Leads.Page -> navigator.push(AddonPageScreen(leads.route.addon, leads.route.key, leads.route.values))
        }
    }
}

/** What an addon's content opens: [onOpen] goes where an open leads, and
 *  [leads] says whether it leads anywhere. */
class AddonOpens(val onOpen: OnOpen, val leads: (ContentOpen) -> Boolean)

/**
 * The opens of [addon]'s content, by the list of the person's contributions
 * as it stands when a card is pressed; null where nothing navigates.
 */
@Composable
fun rememberAddonOpens(addon: String): AddonOpens? {
    val go = LocalAddonGo.current ?: return null
    val list by rememberUpdatedState(contributionsView().contributions)
    return remember(addon, go) {
        AddonOpens(
            onOpen = { open -> leadsTo(open, addon, list)?.let(go::go) },
            leads = { open -> leadsTo(open, addon, list) != null },
        )
    }
}
