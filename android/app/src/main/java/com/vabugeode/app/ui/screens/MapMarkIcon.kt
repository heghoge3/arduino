package com.vabugeode.app.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.PathParser
import com.vabugeode.app.data.START_MARK
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.MarkType
import com.vabugeode.app.ui.theme.Palette

// Same density-independent, bottom-anchored pin on the offline drawing and MapLibre.
internal enum class MapMarkIcon(val tint: Color, private val glyph: String) {
    START(Palette.Good, "M8 21V7L21 11L8 16"),
    WATER(Palette.Humidity, "M14 6C12 10 8.5 13 8.5 16A5.5 5.5 0 0 0 19.5 16C19.5 13 16 10 14 6ZM12 16Q12 18 14 18"),
    CAMP(Palette.Good, "M11 7L22 20H6L17 7M11 20L14 15L17 20"),
    FORK(Palette.Geo, "M14 21V15L8 9M8 14V9H13M14 15L20 9M15 9H20V14"),
    VIEW(Palette.Altitude, "M5.5 19L11 10L17 19ZM14 14L17 9L22.5 19H17M10 19H21"),
    RISK(Palette.Warn, "M14 6.5L22 20.5H6ZM14 12V15M14 18V18.1"),
    FOUND(Palette.Good, "M7 14L12 19L21 9"),
    POINT(Palette.Geo, "M14 7A5.5 5.5 0 1 1 13.99 7M14 18V22M14 12V13");

    val image get() = "hike-mark-$name"
    fun bitmap(): Bitmap {
        val scale = 4
        val out = Bitmap.createBitmap(28 * scale, 36 * scale, Bitmap.Config.ARGB_8888)
        out.density = 160 * scale
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        Canvas(out).apply {
            scale(4f, 4f)
            p.color = Palette.Bg.toArgb()
            drawCircle(14f, 14f, 13.7f, p)
            p.color = tint.toArgb()
            drawPath(PathParser.createPathFromPathData("M9 25L14 35.5L19 25Z")!!, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.65f
            drawCircle(14f, 14f, 12.1f, p)
            p.strokeWidth = 1.95f
            drawPath(PathParser.createPathFromPathData(glyph)!!, p)
        }
        return out
    }
}

internal fun Mark.pinIcon(): MapMarkIcon {
    if (id == START_MARK) return MapMarkIcon.START
    return when (text.substringBefore(" · ").trim().lowercase()) {
        "вода", "родник", "источник" -> MapMarkIcon.WATER
        "лагерь", "стоянка", "привал" -> MapMarkIcon.CAMP
        "развилка" -> MapMarkIcon.FORK
        "вид", "вершина" -> MapMarkIcon.VIEW
        "риск", "опасность" -> MapMarkIcon.RISK
        else -> when (type) {
            MarkType.GUARD -> MapMarkIcon.RISK
            MarkType.FOUND -> MapMarkIcon.FOUND
            MarkType.INTERESTING -> MapMarkIcon.VIEW
            else -> MapMarkIcon.POINT
        }
    }
}
