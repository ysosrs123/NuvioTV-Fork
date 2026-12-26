package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import com.nuvio.tv.ui.light.Card
import com.nuvio.tv.ui.light.CardDefaults
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.components.EdgeKind
import com.nuvio.tv.ui.v2.components.ObsidianGlass

/** Cached artwork and code-drawn chrome illustrate the choices without network work. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun <T> V2VisualOptions(title: String, selectedValue: T, options: List<Pair<T, String>>, onSelect: (T) -> Unit) {
    val accent = NuvioTheme.colors.Secondary
    val values = options.map { it.first }
    val requesters = remember(values) { values.associateWith { FocusRequester() } }
    val entry = requesters.getValue(selectedValue)
    val stacked = options.size > 3
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = NuvioTheme.colors.TextPrimary)
        Row(Modifier.fillMaxWidth().settingsOptionRow(entry), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            options.forEach { (value, label) ->
                var focused by remember { mutableStateOf(false) }
                val chosen = selectedValue == value
                val shape = RoundedCornerShape(12.dp)
                Card(onClick = { onSelect(value) },
                    modifier = Modifier.weight(1f)
                        .then(if (chosen) Modifier.settingsJumpAnchor(title, shape) else Modifier)
                        .focusRequester(requesters.getValue(value)).onFocusChanged { focused = it.isFocused }
                        .settingsItemFocus(focused)
                        .semantics { selected = chosen },
                    shape = CardDefaults.shape(shape),
                    scale = CardDefaults.scale(focusedScale = 1f),
                    colors = CardDefaults.colors(
                        containerColor = if (settingsPillOn()) Color.Black else settingsItemColor(NuvioTheme.colors.BackgroundCard.copy(alpha = .7f)),
                        focusedContainerColor = when {
                            settingsPillOn() -> Color.Black
                            else -> settingsFocusFillForTile(settingsItemColor(NuvioTheme.colors.BackgroundCard.copy(alpha = .7f)))
                        }),
                    border = CardDefaults.border(
                        border = Border(BorderStroke(if (chosen) 1.5.dp else 1.dp,
                            if (chosen) accent.copy(alpha = .8f) else com.nuvio.tv.ui.v2.components.arcControlLine(Color.White.copy(alpha = .14f))), shape = shape),
                        focusedBorder = Border.None)) {
                    val labelRow: @Composable (Modifier) -> Unit = { rowModifier ->
                        Row(rowModifier, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(label, style = MaterialTheme.typography.labelLarge, color = Color.White,
                                minLines = if (stacked) 2 else 1, maxLines = 2,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f))
                            Canvas(Modifier.padding(start = 10.dp).size(16.dp)) {
                                drawCircle(if (chosen) accent else Color.White.copy(alpha = .55f), style = Stroke(1.5.dp.toPx()))
                                if (chosen) drawCircle(Color.White, radius = size.minDimension * .2f)
                            }
                        }
                    }
                    // Four or more choices leave too little room beside the picture: the name goes underneath, so no word is split.
                    if (stacked) Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        V2OptionPreview(value, accent, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                        labelRow(Modifier.fillMaxWidth())
                    } else Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        V2OptionPreview(value, accent, Modifier.width(112.dp).height(63.dp))
                        labelRow(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun <T> V2OptionPreview(value: T, accent: Color, modifier: Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val backdrop = remember { com.nuvio.tv.ui.screens.home.HeroBackdropState.lastDisplayedUrl }
    val image = remember(context, backdrop) {
        backdrop?.let { coil3.request.ImageRequest.Builder(context).data(it).size(256, 144)
            .diskCachePolicy(coil3.request.CachePolicy.READ_ONLY)
            .networkCachePolicy(coil3.request.CachePolicy.DISABLED).build() }
    }
    Box(modifier.clip(RoundedCornerShape(8.dp))) {
    coil3.compose.AsyncImage(image, contentDescription = null,
        contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.matchParentSize())
    if (value == VisualStyle.LIQUID_GLASS) LiquidPreviewPane(image)
    Canvas(Modifier.matchParentSize()) {
        val w=size.width; val h=size.height
        val liquid=value == VisualStyle.LIQUID_GLASS
        val sidebar=value == NavigationStyle.FLOATING_SIDEBAR
        val player=value is PlayerChromeStyle
        val focus=value is FocusStyle
        val obsidian=value == VisualStyle.OBSIDIAN
        val black=value == VisualStyle.PURE_BLACK || obsidian
        drawRoundRect(Brush.linearGradient(if (black) listOf(Color.Black,Color(0xFF1C1C1C),Color.Black)
            else if (liquid) listOf(Color(0x3308121D),Color(0x14594738),Color(0x10BA8652))
            else listOf(Color(0xDD08121D),Color(0x66594738),Color(0x44BA8652))), cornerRadius=CornerRadius(8.dp.toPx()))
        if (player) {
            if(value==PlayerChromeStyle.CONTROL_DECK) drawRoundRect(Color(0xAA1C354C),Offset(w*.03f,h*.55f),Size(w*.94f,h*.4f),CornerRadius(6.dp.toPx()))
            drawLine(Color.White.copy(alpha=.4f),Offset(w*.08f,h*.67f),Offset(w*.92f,h*.67f),2.dp.toPx())
            drawLine(accent,Offset(w*.08f,h*.67f),Offset(w*.39f,h*.67f),2.dp.toPx())
            repeat(5) { i -> drawCircle(if(i==0) accent else Color.White.copy(alpha=.7f),4.dp.toPx(),Offset(w*(.12f+i*.16f),h*.83f)) }
        } else {
            if(sidebar) drawRoundRect(Color(0xAA162B3B),Offset(w*.02f,h*.06f),Size(w*.14f,h*.88f),CornerRadius(5.dp.toPx()))
            else if (!liquid) drawRoundRect(if (black) Color(0xFF000000) else Color(0xBB08131D),Offset(w*.05f,h*.06f),Size(w*.9f,h*.14f),CornerRadius(3.dp.toPx()))
            if (obsidian) listOf(Color(0xFF9CC4FF), Color.White, Color(0xFFFFC98A)).forEachIndexed { i, c ->
                val d=i*1.dp.toPx()
                drawRoundRect(c.copy(alpha=.6f),Offset(w*.05f+d,h*.06f+d),Size(w*.9f-2*d,h*.14f-2*d),CornerRadius(3.dp.toPx()),style=Stroke(1.dp.toPx()))
            } else if (black) drawRoundRect(Color.White.copy(alpha=.16f),Offset(w*.05f,h*.06f),Size(w*.9f,h*.14f),CornerRadius(3.dp.toPx()),style=Stroke(1.dp.toPx()))
            drawLine(Color.White.copy(alpha=.8f),Offset(w*.21f,h*.31f),Offset(w*.48f,h*.31f),3.dp.toPx())
            drawLine(Color.White.copy(alpha=.4f),Offset(w*.21f,h*.43f),Offset(w*.56f,h*.43f),1.dp.toPx())
            repeat(6) { i ->
                val x=w*(.21f+i*.125f)
                drawRoundRect(if(i==0) Color(0xFFAA7748) else if (black) Color(0xFF1C1C1C) else Color(0xFF26323C),Offset(x,h*.55f),Size(w*.1f,h*.39f),CornerRadius(3.dp.toPx()))
                if(i==0 && focus && value==FocusStyle.GLOW) {
                    listOf(10f, 7f, 4f).forEach { width ->
                        drawRoundRect(accent.copy(alpha=.16f), Offset(x,h*.55f), Size(w*.1f,h*.39f),
                            CornerRadius(3.dp.toPx()), style=Stroke(width.dp.toPx()))
                    }
                }
                if(i==0) drawRoundRect(accent,
                    Offset(x,h*.55f),Size(w*.1f,h*.39f),CornerRadius(3.dp.toPx()),style=Stroke(1.5.dp.toPx()))
                // Glint: the light caught along the top edge as focus lands.
                if(i==0 && value==FocusStyle.GLINT) drawLine(Brush.horizontalGradient(listOf(Color.Transparent, Color.White, Color.Transparent),
                    startX=x, endX=x+w*.1f), Offset(x,h*.55f), Offset(x+w*.1f,h*.55f), 2.dp.toPx())
            }
        }
    }
    }
}

/** Clear glass over the picture: what is seen through it is bent out past its edge, and the light line runs round it. */
@Composable
private fun BoxScope.LiquidPreviewPane(image: coil3.request.ImageRequest?) {
    val shape = RoundedCornerShape(NuvioTheme.radii.sm)
    val radius = NuvioTheme.radii.sm
    Box(Modifier.matchParentSize().padding(4.dp).clip(shape).drawWithCache {
        val edge = with(ObsidianGlass) { cutEdge(shape, EdgeKind.LIGHT_LINE) }
        val band = 6.dp.toPx()
        val corner = (radius.toPx() - band).coerceAtLeast(0f)
        val middle = Path().apply {
            addRoundRect(RoundRect(band, band, size.width - band, size.height - band, CornerRadius(corner)))
        }
        onDrawWithContent {
            // Only the rim shows the bent picture; the middle stays clear onto the picture underneath.
            clipPath(middle, ClipOp.Difference) { this@onDrawWithContent.drawContent() }
            drawRect(Color.Black.copy(alpha = .22f))
            with(ObsidianGlass) { drawCutEdge(edge) }
        }
    }) {
        coil3.compose.AsyncImage(image, contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = 1.3f; scaleY = 1.3f })
    }
}
