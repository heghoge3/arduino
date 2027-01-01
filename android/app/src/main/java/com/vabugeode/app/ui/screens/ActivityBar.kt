package com.vabugeode.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.HikeActivity
import com.vabugeode.app.ui.theme.Palette

/** The same light falls across all three spans. No padding or dividers consume measured time. */
@Composable
internal fun ActivityBar(activity: HikeActivity, unknown: Long, modifier: Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(2.dp))
            .background(lerp(Palette.Outline, Palette.TextFaint, .42f))
            .drawWithCache {
                val relief = Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = .46f),
                    .17f to Color.White.copy(alpha = .43f),
                    .42f to Color.White.copy(alpha = .07f),
                    .62f to Color.Transparent,
                    1f to Color.Black.copy(alpha = .47f),
                )
                onDrawWithContent {
                    drawContent()
                    drawRect(relief)
                }
            },
    ) {
        if (activity.movingMs > 0) Box(Modifier.weight(activity.movingMs.toFloat()).fillMaxHeight().background(Palette.Geo))
        if (activity.stoppedMs > 0) Box(Modifier.weight(activity.stoppedMs.toFloat()).fillMaxHeight().background(Palette.Warn))
        if (unknown > 0) Spacer(Modifier.weight(unknown.toFloat()).fillMaxHeight())
    }
}
