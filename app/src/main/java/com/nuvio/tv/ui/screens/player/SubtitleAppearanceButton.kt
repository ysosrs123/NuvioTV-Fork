@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
package com.nuvio.tv.ui.screens.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import com.nuvio.tv.ui.v2.appearance.PureBlackLook
import com.nuvio.tv.ui.v2.components.ArcLook
import com.nuvio.tv.ui.v2.components.arcLook
import com.nuvio.tv.ui.v2.components.arcControlFocusFill
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.tv.ui.light.Card
import com.nuvio.tv.ui.light.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

@Composable
internal fun SubtitleAppearanceButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    if (arcLook() != ArcLook.PURE_BLACK) {
        Card(onClick = onClick, modifier = modifier.fillMaxWidth(), scale = CardDefaults.scale(focusedScale = 1f)) {
            Text(text, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        return
    }
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
        scale = CardDefaults.scale(focusedScale = 1f),
        colors = CardDefaults.colors(containerColor = Color.Black, focusedContainerColor = arcControlFocusFill(Color.Black)),
        shape = CardDefaults.shape(shape),
        border = CardDefaults.border(border = innerControlLine(shape))
    ) {
        Text(text, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            color = if (focused) PureBlackLook.PillText else Color.White,
            style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
