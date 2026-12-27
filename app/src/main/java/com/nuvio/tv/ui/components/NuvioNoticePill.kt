package com.nuvio.tv.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.ui.Alignment
import androidx.tv.material3.Icon
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.components.GlassRole
import com.nuvio.tv.ui.v2.components.nuvioGlass
import com.nuvio.tv.ui.v2.components.arcSurface
import com.nuvio.tv.ui.v2.components.SurfaceKind
import com.nuvio.tv.ui.v2.components.ArcLook
import com.nuvio.tv.ui.v2.components.arcLook
import com.nuvio.tv.ui.v2.components.arcGlassTint
import com.nuvio.tv.ui.v2.components.liquidPane
import com.nuvio.tv.ui.v2.components.liquidLensOn
import com.nuvio.tv.ui.v2.appearance.LiquidTint

@Composable
internal fun NuvioNoticePill(
    text: String,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    textColor: Color = NuvioTheme.colors.TextPrimary,
    warning: Boolean = false,
    /** Over a page with words: near solid in the looks that are clear without a blurred page, so nothing shines through. */
    solid: Boolean = false
) {
    val liquid = arcLook() == ArcLook.LIQUID_GLASS
    val shape = if (liquid) RoundedCornerShape(percent = 50) else RoundedCornerShape(NuvioTheme.radii.md)
    if (warning) {
        Row(
            modifier = modifier
                .then(
                    if (LocalV2Appearance.current != null) {
                        Modifier.nuvioGlass(GlassRole.HUD, shape = shape, neutralBackdrop = solid)
                    } else {
                        Modifier
                            .clip(shape)
                            .arcSurface(SurfaceKind.PLAIN, shape, NuvioTheme.colors.BackgroundElevated.copy(alpha = if (solid) 1f else 0.86f))
                    }
                )
                .border(NuvioTheme.spacing.hairline, NuvioTheme.colors.Warning.copy(alpha = WARNING_LINE_ALPHA), shape)
                .padding(horizontal = NuvioTheme.spacing.lg, vertical = NuvioTheme.spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                tint = NuvioTheme.colors.Warning,
                modifier = Modifier.size(NuvioTheme.spacing.lg)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.titleSmall,
                color = textColor,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
        return
    }
    Box(
        modifier = modifier
            .then(
                if (liquid) {
                    // Liquid Glass in either interface: the capsule, a lens on strong boxes made once each time it shows.
                    Modifier.liquidPane(shape, arcGlassTint(), LiquidTint.PLAYER_ALPHA, liquidLensOn(), capsule = true)
                        .padding(horizontal = NuvioTheme.spacing.sm)
                } else if (LocalV2Appearance.current != null) {
                    Modifier.nuvioGlass(GlassRole.HUD, shape = shape, neutralBackdrop = solid)
                } else {
                    Modifier
                        .clip(shape)
                        .arcSurface(SurfaceKind.PLAIN, shape, NuvioTheme.colors.BackgroundElevated.copy(alpha = if (solid) 1f else 0.86f))
                }
            )
            .padding(horizontal = NuvioTheme.spacing.md, vertical = NuvioTheme.spacing.xs),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = textColor,
            textAlign = TextAlign.Center,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private const val WARNING_LINE_ALPHA = .6f
