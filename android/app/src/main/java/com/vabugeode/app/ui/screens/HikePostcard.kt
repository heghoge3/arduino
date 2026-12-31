package com.vabugeode.app.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import com.vabugeode.app.ui.components.readingPanelSurface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.vabugeode.app.R
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.theme.Palette
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun HikePostcardButton(hike: HikeSummary, track: List<TrackPoint>?) {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(enabled = track != null, onClick = { open = true },
        modifier = Modifier.fillMaxWidth().readingPanelSurface(Palette.Geo)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Photo, null, tint = Palette.Geo)
            Text("Открытка", Modifier.weight(1f), color = Palette.Text)
            Text(if (track != null) "PNG  ↗" else "Загрузка…", color = Palette.Geo)
        }
    }
    if (!open || track == null) return
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val image by produceState<Bitmap?>(null) {
        try {
            value = withContext(Dispatchers.Default) { renderHikePostcard(context, hike, track) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "Не удалось создать открытку."
        }
    }
    val output = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        saving = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val bitmap = image ?: renderHikePostcard(context, hike, track)
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use {
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                saved = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "Не удалось сохранить файл. Выберите другую папку."
            } finally {
                saving = false
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!saving) open = false },
        title = { Text("Открытка похода") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                image?.let { Image(it.asImageBitmap(), "Открытка", Modifier.fillMaxWidth().aspectRatio(1f)) }
                Text(
                    error ?: when {
                        saving -> "Сохраняем…"
                        saved -> "Открытка сохранена"
                        image == null -> "Рисуем…"
                        else -> "PNG · 1080 × 1080\nБез координат, названия, заметки и фото."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (error == null) Palette.TextDim else Palette.Warn,
                )
            }
        },
        confirmButton = {
            if (!saved) TextButton(enabled = image != null && !saving, onClick = {
                error = null
                try {
                    output.launch("polimer.png")
                } catch (_: android.content.ActivityNotFoundException) {
                    error = "На телефоне нет приложения для выбора папки."
                }
            }) { Text("Сохранить PNG") }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = { open = false }) { Text("Закрыть") } },
    )
}

// A fresh canvas avoids copying user text, photo metadata, map positions or the device identifier.
internal fun renderHikePostcard(context: Context, hike: HikeSummary, track: List<TrackPoint>): Bitmap {
    val result = Bitmap.createBitmap(1080, 1080, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(result)
    val scenery = journalLandscape(hike, track)
    val ink = 0xffd7eeff.toInt()
    val light = 0xff9fd8ff.toInt()
    val subdued = 0xffa4bbcf.toInt()
    val amber = 0xffffb362.toInt()
    val border = 0xff2e465f.toInt()
    val background = 0xff060d18.toInt()
    val mono = context.resources.getFont(R.font.ibm_plex_mono_medium)
    val pixels = context.resources.getFont(R.font.vt323)
    val logo = context.resources.getFont(R.font.press_start_2p)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    fun label(
        value: String, x: Float, y: Float, size: Float, color: Int, max: Float,
        font: Typeface = mono, align: Paint.Align = Paint.Align.CENTER,
    ) {
        paint.color = color
        paint.typeface = font
        paint.textAlign = align
        paint.textSize = size
        val width = paint.measureText(value)
        if (width > max) paint.textSize = size * max / width
        canvas.drawText(value, x, y, paint)
    }
    fun bar(x: Float, y: Float, w: Float, h: Float, color: Int) {
        paint.color = color
        canvas.drawRect(x, y, x + w, y + h, paint)
    }
    canvas.drawColor(background)
    label("ПОЛИМЕР", 60f, 104f, 46f, light, 410f, logo, Paint.Align.LEFT)
    label(if (hike.demo) "ДЕМО-ПОХОД" else "ПОЛЕВОЙ ЖУРНАЛ", 1020f, 101f, 34f,
        if (hike.demo) amber else subdued, 490f, align = Paint.Align.RIGHT)
    bar(60f, 142f, 960f, 2f, border)
    bar(60f, 142f, 72f, 3f, amber)

    paint.shader = LinearGradient(0f, 146f, 0f, 500f, background, scenery.getPixel(0, 0), Shader.TileMode.CLAMP)
    canvas.drawRect(60f, 146f, 1020f, 500f, paint)
    paint.shader = null
    val stars = Random(hike.startMs)
    repeat(50) {
        val x = stars.nextInt(20, 250)
        if (x !in 57..212) bar(x * 4f, stars.nextInt(40, 122) * 4f, 4f, 4f, 0x7488bbd0)
    }
    canvas.drawBitmap(scenery, null, Rect(60, 500, 1020, 700), Paint().apply { isFilterBitmap = false })

    val end = (hike.completedAtMs ?: hike.endMs).coerceAtLeast(hike.startMs)
    val zone = ZoneId.systemDefault()
    val startDay = Instant.ofEpochMilli(hike.startMs).atZone(zone).toLocalDate()
    val lastDay = Instant.ofEpochMilli(end).atZone(zone).toLocalDate()
    val date = if (lastDay == startDay) {
        startDay.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale("ru")))
    } else {
        val format = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ROOT)
        "${startDay.format(format)} — ${lastDay.format(format)}"
    }
    label(date, 540f, 228f, 37f, ink, 780f)
    label(Fmt.num(hike.km), 540f, 410f, 222f, ink, 780f, pixels)
    label("ПРОЙДЕНО · КМ", 540f, 466f, 30f, light, 740f)

    bar(60f, 744f, 960f, 2f, border)
    bar(539f, 784f, 2f, 122f, border)
    label("ДЛИТЕЛЬНОСТЬ", 295f, 814f, 29f, subdued, 436f)
    label("ТЕМПЕРАТУРА", 785f, 814f, 29f, subdued, 436f)
    val elapsed = end - hike.startMs
    val duration = if (elapsed < 60_000L) "${elapsed / 1000} с" else Fmt.duration(elapsed)
    val temperatures = when {
        !hike.tempMin.isFinite() || !hike.tempMax.isFinite() -> "нет данных"
        hike.tempMin == hike.tempMax -> "${Fmt.signed(hike.tempMin)} °C"
        else -> "${Fmt.signed(hike.tempMin)}…${Fmt.signed(hike.tempMax)} °C"
    }
    label(duration, 295f, 886f, 52f, ink, 430f)
    label(temperatures, 785f, 886f, 52f, amber, 430f)
    bar(60f, 946f, 960f, 2f, border)
    for (i in 0..60) bar(60f + 16 * i, 948f, 2f, if (i % 5 == 0) 23f else 10f, border)
    label(if (hike.demo) "СИМУЛЯЦИЯ  /  ЭМУЛЯТОР" else "ПОХОД ЗАВЕРШЁН",
        540f, 1025f, 27f, if (hike.demo) amber else subdued, 880f)
    return result
}
