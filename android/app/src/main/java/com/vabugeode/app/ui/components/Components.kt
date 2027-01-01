package com.vabugeode.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.layout.Layout
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.R
import com.vabugeode.app.ui.theme.Fonts
import com.vabugeode.app.ui.theme.Palette

@Composable
internal fun pocketLogoSize(inDetail: Boolean = false): TextUnit {
    val narrow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 350
    return with(LocalDensity.current) {
        when {
            narrow && inDetail || fontScale > 1.3f && (inDetail || narrow) -> 13.dp
            fontScale > 1.3f || inDetail || narrow -> 17.dp
            else -> 20.dp
        }.toSp()
    }
}

/** Shared ten-unit cap height. The second glyph doubles as the instrument's orange bezel. */
@Composable
fun Logo(size: TextUnit = 20.sp, modifier: Modifier = Modifier, eyes: (@Composable (Modifier) -> Unit)? = null) {
    val name = stringResource(R.string.app_name)
    val unit = with(LocalDensity.current) { size.toDp() / 10f }
    Box(modifier.height(unit * 14).width(unit * 74), contentAlignment = Alignment.CenterStart) {
        androidx.compose.foundation.Canvas(
            Modifier.size(unit * 74, unit * 10).semantics { text = AnnotatedString(name) },
        ) {
            val ink = Color(0xffc7e4f2)
            val orange = Color(0xffff9444)
            fun letter(x: Float, vararg points: Float, color: Color = ink) {
                val path = Path().apply {
                    moveTo(x + points[0], points[1])
                    for (i in 2 until points.size step 2) lineTo(x + points[i], points[i+1])
                    close()
                }
                drawPath(path, color)
            }
            scale(this.size.width / 74, this.size.height / 10, Offset.Zero) {
                letter(0f, 0f,10f, 0f,0f, 8f,0f, 8f,10f, 5.7f,10f, 5.7f,2f, 2.3f,2f, 2.3f,10f)
                letter(9.6f, 0f,2f, 2f,0f, 11f,0f, 13f,2f, 13f,8f, 11f,10f, 2f,10f, 0f,8f, color = orange)
                letter(11.25f, 0f,2.65f, 1f,1.65f, 8.7f,1.65f, 9.7f,2.65f, 9.7f,7.35f, 8.7f,8.35f,
                    1f,8.35f, 0f,7.35f, color = Color(0xff080e16))
                letter(23.6f, 0f,10f, 0f,8f, 1.1f,8f, 2.5f,0f, 9f,0f, 9f,10f, 6.7f,10f, 6.7f,2f,
                    4.4f,2f, 3.2f,9f, 2.1f,10f)
                letter(34.4f, 0f,0f, 2.2f,0f, 2.2f,6.1f, 6.4f,0f, 8.6f,0f, 8.6f,10f, 6.4f,10f,
                    6.4f,3.9f, 2.2f,10f, 0f,10f)
                letter(44.8f, 0f,10f, 0f,0f, 2.3f,0f, 5f,4.7f, 7.7f,0f, 10f,0f, 10f,10f,
                    7.8f,10f, 7.8f,4f, 5.6f,7.7f, 4.4f,7.7f, 2.2f,4f, 2.2f,10f)
                letter(56.6f, 0f,0f, 7.3f,0f, 7.3f,2f, 2.2f,2f, 2.2f,4f, 6.4f,4f, 6.4f,6f,
                    2.2f,6f, 2.2f,8f, 7.3f,8f, 7.3f,10f, 0f,10f)
                letter(65.5f, 0f,10f, 0f,0f, 6.8f,0f, 8.5f,1.7f, 8.5f,4.9f, 6.8f,6.6f, 2.2f,6.6f, 2.2f,10f)
                letter(67.7f, 0f,2f, 3.5f,2f, 4.1f,2.6f, 4.1f,4f, 3.5f,4.6f, 0f,4.6f, color = Palette.Bg)
            }
        }
        eyes?.invoke(Modifier.offset(x = unit * 12.1f).size(unit * 8, unit * 6))
    }
}

/**
 * Блок-рамка терминала. title — подпись в разрыве верхней линии (как legend у fieldset).
 * accent — цвет рамки и подписи по смыслу блока; fill — заливка (тревога); thick — рамка 2 dp.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Panel(
    modifier: Modifier = Modifier,
    accent: Color? = null,
    padding: PaddingValues = PaddingValues(14.dp),
    title: String? = null,
    titleRight: String? = null,
    fill: Color? = null,
    thick: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val line = accent ?: Palette.Outline
    val titled = title != null || titleRight != null
    @Composable fun Body() {
        Column(
            Modifier
                .fillMaxWidth()
                .background(fill ?: Palette.Bg)
                .border(if (thick) 2.dp else 1.dp, line)
                .padding(padding)
                .padding(top = if (titled) 4.dp else 0.dp),
            content = content,
        )
    }
    if (!titled) {
        Box(modifier) { Body() }
        return
    }
    // A scaled legend can wrap. Keep it on the border without covering the first reading.
    Layout(modifier = modifier, content = {
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp),
            horizontalArrangement = if (title == null) Arrangement.End else Arrangement.SpaceBetween,
        ) {
            if (title != null) Legend(title, accent ?: Palette.TextDim, fill = thick && fill != null, Modifier)
            if (titleRight != null) Legend(titleRight, accent ?: Palette.TextDim, fill = false, Modifier)
        }
        Body()
    }) { parts, constraints ->
        val label = parts[0].measure(constraints.copy(minHeight = 0))
        val top = maxOf(7.dp.roundToPx(), label.height - padding.calculateTopPadding().roundToPx())
            .coerceAtMost(constraints.maxHeight)
        val body = parts[1].measure(constraints.copy(
            minHeight = (constraints.minHeight - top).coerceAtLeast(0),
            maxHeight = if (constraints.hasBoundedHeight) constraints.maxHeight - top else constraints.maxHeight,
        ))
        layout(maxOf(label.width, body.width), top + body.height) {
            body.placeRelative(0, top)
            label.placeRelative(0, 0)
        }
    }
}

@Composable
private fun Legend(text: String, color: Color, fill: Boolean, modifier: Modifier) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = if (fill) Palette.Bg else color,
        modifier = modifier
            .background(if (fill) color else Palette.Bg)
            .padding(horizontal = 6.dp),
    )
}

/** Подпись секции капсом. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, color: Color = Palette.TextDim) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = modifier,
    )
}

/** Текст, который мягко сменяется при изменении: новое значение приплывает снизу и проявляется */
@Composable
fun AnimatedValue(text: String, content: @Composable (String) -> Unit) {
    AnimatedContent(
        targetState = text,
        transitionSpec = {
            (fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 4 }) togetherWith fadeOut(tween(150))
        },
        label = "value",
    ) { content(it) }
}

/** Крупное число шрифтом VT323 + единицы мелко. Всегда в одну строку — не переносится и не прыгает */
@Composable
fun BigValue(value: String, unit: String, color: Color, size: TextUnit = 42.sp) {
    Row(verticalAlignment = Alignment.Bottom) {
        AnimatedValue(value) {
            Text(it, fontFamily = Fonts.Pixel, fontSize = size, lineHeight = size, color = color, maxLines = 1, softWrap = false)
        }
        if (unit.isNotEmpty()) {
            Spacer(Modifier.width(4.dp))
            Text(unit, style = MaterialTheme.typography.labelMedium, color = color, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 6.dp))
        }
    }
}

/** Плитка показателя с общей высотой в паре. */
@Composable
fun StatTile(
    icon: ImageVector,
    label: String,
    value: String,
    unit: String,
    color: Color,
    modifier: Modifier = Modifier,
    sub: String = "",
    sub2: String = "",
    subColor: Color = Palette.TextDim,
    valueAccessory: (@Composable () -> Unit)? = null,
) {
    val size = when {
        unit.isEmpty() && value.length >= 6 -> 34.sp
        value.length + unit.length <= 6 -> 42.sp
        value.length + unit.length <= 8 -> 34.sp
        else -> 28.sp
    }
    Column(
        modifier.fillMaxWidth().readingPanelSurface().padding(12.dp).semantics(mergeDescendants = true) {},
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel(label, Modifier.weight(1f))
            Icon(icon, null, tint = color.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
        }
        Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
            BigValue(value, unit, color, size)
            if (valueAccessory != null) {
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) { valueAccessory() }
            }
        }
        if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.labelMedium, color = subColor)
        if (sub2.isNotEmpty()) Text(sub2, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
    }
}

@Composable
fun IconBadge(icon: ImageVector, color: Color, size: Dp = 32.dp) {
    Box(
        Modifier
            .size(size)
            .border(1.dp, color.copy(alpha = 0.6f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(size * 0.6f))
    }
}

/** Статус строкой терминала: «● ЗАПИСЬ» (или «[ТЕКСТ]» без точки). blink — точка мигает, как курсор */
@Composable
fun Pill(text: String, color: Color, modifier: Modifier = Modifier, dot: Boolean = true, blink: Boolean = false) {
    val a = if (blink) {
        val inf = rememberInfiniteTransition(label = "blink")
        inf.animateFloat(1f, 0.15f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse), label = "dot").value
    } else 1f
    Text(
        buildAnnotatedString {
            if (dot) {
                withStyle(SpanStyle(color = color.copy(alpha = a))) { append("● ") }
                append(text.uppercase())
            } else append("[${text.uppercase()}]")
        },
        style = MaterialTheme.typography.labelMedium,
        color = color,
        modifier = modifier.padding(vertical = 4.dp),
    )
}

/** Сегментная полоска (заряд, SD): ████████░░░ */
@Composable
fun Meter(fraction: Float, color: Color, modifier: Modifier = Modifier, height: Dp = 8.dp, segments: Int = 20) {
    val target = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
    val animated by animateFloatAsState(target, tween(500), label = "meter")
    Row(modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        repeat(segments) { i ->
            Box(
                Modifier
                    .weight(1f)
                    .height(height)
                    .background(color.copy(alpha = 0.15f)),
            ) {
                val fill = (animated * segments - i).coerceIn(0f, 1f)
                if (fill > 0f) Box(Modifier.fillMaxWidth(fill).height(height).background(color))
            }
        }
    }
}

/** Кнопка-рамка в стиле терминала; selected — инверсный блок (выбранная вкладка) */
@Composable
fun TermButton(text: String, color: Color, modifier: Modifier = Modifier, selected: Boolean = false, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = if (selected) Palette.Bg else color,
        maxLines = 1,
        modifier = modifier
            .border(1.dp, color.copy(alpha = if (selected) 1f else 0.7f))
            .background(if (selected) color else color.copy(alpha = 0.08f))
            .frameAction(if (selected) Palette.Bg else color, shape = RectangleShape, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

/** Заглушка, пока данных с устройства ещё нет. */
@Composable
fun Waiting(contentPadding: PaddingValues, text: String = "Ждём данные с устройства…") {
    Box(Modifier.fillMaxSize().padding(contentPadding), contentAlignment = Alignment.Center) {
        Text(text, color = Palette.TextDim, style = MaterialTheme.typography.bodyLarge)
    }
}

/** Строка «подпись — значение». */
@Composable
fun KeyValue(key: String, value: String, valueColor: Color = Palette.Text) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(key, style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = valueColor, fontWeight = FontWeight.Medium)
    }
}
