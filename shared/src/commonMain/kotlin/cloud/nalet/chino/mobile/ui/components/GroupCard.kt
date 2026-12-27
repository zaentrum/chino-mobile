package cloud.nalet.chino.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.nalet.chino.mobile.ui.theme.ChinoBorder
import cloud.nalet.chino.mobile.ui.theme.ChinoFg
import cloud.nalet.chino.mobile.ui.theme.ChinoMono
import cloud.nalet.chino.mobile.ui.theme.ChinoSurface

/**
 * The design system's card: the surface in a thin border, [title] in
 * monospace over a rule, then [content]. [content] pads itself: a line that
 * takes a press reaches both edges of the card.
 */
@Composable
fun GroupCard(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(ChinoSurface)
            .border(1.dp, ChinoBorder, RectangleShape),
    ) {
        Text(
            text = title,
            color = ChinoFg,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            style = ChinoMono,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).semantics { heading() },
        )
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(ChinoBorder))
        content()
    }
}
