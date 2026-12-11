package cloud.nalet.chino.mobile.ui.addons

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import cloud.nalet.chino.mobile.LocalAppContainer
import cloud.nalet.chino.mobile.data.addons.Place
import cloud.nalet.chino.mobile.data.addons.Shown
import cloud.nalet.chino.mobile.data.addons.sectionValues
import cloud.nalet.chino.mobile.data.addons.titleSectionsOf

/*
 * An addon's sections on a title's page on a phone (docs/chino, addons in
 * the apps, 19.5.2): after "More like this", or last on the page, a section
 * for each contribution to `title.section`, three at the most - lines of
 * facts, or a row of cards as "More like this" draws its row. A section
 * shows when it is answered and holds something; one that waits, holds
 * nothing or failed is left out with its heading, and takes no room in the
 * page's column. Nothing of an addon joins the row of actions.
 */

/** The width of a section's cards, and the room between them: "More like
 *  this"'s, the row above it. */
private val SECTION_CARD_WIDTH = 168.dp
private val SECTION_CARD_GAP = 12.dp

/**
 * The sections of the server's addons for the title of catalog id [titleId]
 * ([cloud.nalet.chino.mobile.data.addons.sectionTitleId]), each in the
 * column the page puts them in. Asked once they enter the page - once its
 * own parts show - and again only for another title, another account, or a
 * list that names another contribution.
 */
@Composable
fun TitleSections(titleId: String) {
    val container = LocalAppContainer.current
    val view by container.contributions.view.collectAsState()
    val sections = remember(view.contributions) { titleSectionsOf(view.contributions) }
    val values = remember(titleId) { sectionValues(titleId) }
    sections.forEach { c ->
        key("${c.addon}/${c.key} $titleId") {
            val reads = rememberContentPlace(c, Place.Section, values)
            val shown by reads.shown.collectAsState()
            // Drawn, or nothing at all: no room kept in the column.
            if (shown is Shown.Drawn) {
                AddonShown(
                    contribution = c,
                    shown = shown,
                    onRetry = reads::retry,
                    cardWidth = SECTION_CARD_WIDTH,
                    cardGap = SECTION_CARD_GAP,
                    headingSize = 24,
                    opens = rememberAddonOpens(c.addon),
                )
            }
        }
    }
}
