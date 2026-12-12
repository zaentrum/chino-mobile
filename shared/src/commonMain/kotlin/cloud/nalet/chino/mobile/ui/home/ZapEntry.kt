package cloud.nalet.chino.mobile.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder2
import cloud.nalet.chino.mobile.ui.theme.ChinoDim
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoMono
import cloud.nalet.chino.mobile.ui.theme.ChinoSurface
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Zap

/** The entry's word, and its name for a screen reader (4.9). */
internal const val ZAP_ENTRY = "zap"

/**
 * Zap's entry under home's hero, where the phone has its tabs and so no zap
 * among them (the specification, chino, figure 4.6, part 4; change 4.C16):
 * the lightning bolt, "zap" and a chevron, across the page between its 16 dp
 * gutters. A finger high, and higher where the text grows.
 */
@Composable
internal fun ZapEntry(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(ChinoSurface)
            .border(1.dp, ChinoBorder2, RectangleShape)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(imageVector = Lucide.Zap, contentDescription = null, tint = ChinoFg, modifier = Modifier.size(20.dp))
        Text(ZAP_ENTRY, color = ChinoFg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, style = ChinoMono, modifier = Modifier.weight(1f))
        Icon(imageVector = Lucide.ChevronRight, contentDescription = null, tint = ChinoDim, modifier = Modifier.size(20.dp))
    }
}
