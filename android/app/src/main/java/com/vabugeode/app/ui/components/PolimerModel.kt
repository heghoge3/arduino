package com.vabugeode.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.vabugeode.app.R
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.launch

private enum class PolimerView(@DrawableRes val image: Int, val title: String) {
    LEFT(R.drawable.polimer_v2_left, "Слева"),
    FRONT(R.drawable.polimer_v2_front, "Спереди"),
    RIGHT(R.drawable.polimer_v2_right, "Справа"),
}

/** Three original views from docs/hardware-v2/concept/polimer-v2-render-2026-11-25.png. */
@Composable
internal fun PolimerModel(modifier: Modifier = Modifier) {
    val views = PolimerView.entries
    val pager = rememberPagerState(initialPage = PolimerView.FRONT.ordinal) { views.size }
    val scope = rememberCoroutineScope()
    val glow = Palette.Geo.copy(alpha = .085f)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxWidth().weight(1f)
                .testTag("polimer-views")
                .semantics {
                    contentDescription = "Ракурсы корпуса ПОЛИМЕРА"
                    stateDescription = views[pager.currentPage].title
                }
                .drawBehind {
                    drawCircle(
                        brush = Brush.radialGradient(listOf(glow, Color.Transparent), radius = size.minDimension * .53f),
                        radius = size.minDimension * .53f,
                    )
                },
        ) { page ->
            Image(
                painterResource(views[page].image),
                contentDescription = null,
                modifier = Modifier.fillMaxSize().padding(top = 4.dp),
                contentScale = ContentScale.Fit,
            )
        }
        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.Center) {
            views.forEachIndexed { index, view ->
                val selected = index == pager.currentPage
                Box(
                    Modifier.size(width = 44.dp, height = 40.dp)
                        .selectable(selected, role = Role.Tab, onClick = {
                            scope.launch { pager.animateScrollToPage(index) }
                        })
                        .semantics { contentDescription = view.title },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(width = if (selected) 20.dp else 7.dp, height = 5.dp)
                            .background(if (selected) Palette.Geo else Palette.TextDim.copy(alpha = .48f), CircleShape),
                    )
                }
            }
        }
    }
}
