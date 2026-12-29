package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.switchValue
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import com.vabugeode.app.ui.components.quietToggle
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.data.restartSeparator
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.theme.Palette
import java.time.Instant
import java.time.ZoneId
import kotlin.math.*
import kotlin.random.Random

private const val COVERS = "pixel-covers"
private const val W = 192
private const val H = 40

@Composable
internal fun JournalSettings() {
    val prefs = LocalContext.current.getSharedPreferences("journal", Context.MODE_PRIVATE)
    var enabled by remember { mutableStateOf(prefs.switchValue(COVERS, true)) }
    Row(
        Modifier.fillMaxWidth().quietToggle(enabled) {
            enabled = it
            prefs.edit().putBoolean(COVERS, it).apply()
        }.heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Пиксельные обложки походов", Modifier.weight(1f), color = Palette.Text,
            style = MaterialTheme.typography.bodyMedium)
        Switch(checked = enabled, onCheckedChange = null)
    }
}

@Composable
internal fun JournalPanorama(hike: HikeSummary, track: List<TrackPoint>?) {
    val prefs = LocalContext.current.getSharedPreferences("journal", Context.MODE_PRIVATE)
    if (!prefs.switchValue(COVERS, true) || track == null) return
    val image = remember(hike.device, hike.hike, hike.endMs, track) {
        journalLandscape(hike, track).asImageBitmap()
    }
    Image(
        image, "Пиксельная иллюстрация похода",
        Modifier.fillMaxWidth().aspectRatio(W.toFloat() / H).clip(RoundedCornerShape(6.dp)),
        contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.None,
    )
}

internal fun journalLandscape(hike: HikeSummary, track: List<TrackPoint>): Bitmap {
    val time = Instant.ofEpochMilli(hike.startMs).atZone(ZoneId.systemDefault())
    val profile = if (track.isEmpty()) emptyList() else List(25) { i ->
        val point = track[(track.lastIndex.toLong() * i / 24).toInt()]
        if (point.restartSeparator) null else (point.relativeAltitudeM ?: point.altBaro).takeIf(Double::isFinite)
    }
    val colors = journalPixels(hike.startMs xor (hike.completedAtMs ?: hike.endMs).rotateLeft(17), time.hour, hike.tempMin < 0, profile)
    return Bitmap.createBitmap(colors, W, H, Bitmap.Config.ARGB_8888)
}

// A postcard, not a reconstruction. Sampled heights bend the distant ridge. No animation or network.
internal fun journalPixels(seed: Long, hour: Int, frost: Boolean, profile: List<Double?>): IntArray {
    val random = Random(seed)
    val night = hour < 5 || hour >= 21
    val dusk = hour in 5..8 || hour in 17..20
    val sky = when {
        night -> intArrayOf(0x061124, 0x233d68, 0x5384a0, 0xc3eeff)
        dusk -> intArrayOf(0x20234c, 0x8c5a77, 0xff975e, 0xffe6a1)
        frost -> intArrayOf(0x153254, 0x518cae, 0xf0cebd, 0xffefca)
        else -> intArrayOf(0x133159, 0x3e7794, 0xa2c8bc, 0xffde90)
    }
    val pixels = IntArray(W * H)
    fun put(x: Int, y: Int, color: Int) {
        if (x in 0 until W && y in 0 until H) pixels[y * W + x] = color or 0xff000000.toInt()
    }
    fun mix(a: Int, b: Int, t: Double): Int {
        fun channel(shift: Int) = (((a shr shift) and 255) * (1 - t) + ((b shr shift) and 255) * t).roundToInt()
        return (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }
    for (y in 0..28) {
        val tint = if (y < 13) mix(sky[0], sky[1], y / 13.0) else mix(sky[1], sky[2], (y - 13) / 15.0)
        for (x in 0 until W) put(x, y, tint)
    }
    val sunX = random.nextInt(63, 135)
    val sunY = if (dusk) 17 else 9
    repeat(if (night) 53 else 9) {
        val x = random.nextInt(W)
        val y = random.nextInt(1, 15)
        if (night) put(x, y, mix(sky[1], sky[3], random.nextDouble()))
        else {
            val width = random.nextInt(6, 25)
            val haze = mix(pixels[y * W + x], sky[3], 0.19)
            for (dx in 0..width) put(x + dx, y, haze)
            for (dx in 3..width / 2) put(x + dx, y - 1, haze)
        }
    }
    for (dx in -6..6) for (dy in -6..6) {
        val r = if (night) 4 else 6
        if (dx * dx + dy * dy <= r * r && (!night || (dx - 2).let { it * it } + (dy + 1) * (dy + 1) > 12)) {
            put(sunX + dx, sunY + dy, sky[3])
        }
    }
    val samples = profile.filterNotNull().filter { it.isFinite() }
    val low = samples.minOrNull() ?: 0.0
    val span = ((samples.maxOrNull() ?: 0.0) - low).coerceAtLeast(35.0)
    val peaks = List(25) { i ->
        val alt = profile.getOrNull(i)?.takeIf(Double::isFinite) ?: low
        20 - 7 * (alt - low) / span - random.nextDouble(0.0, 6.0) + max(0, 7 - abs(i * 8 - sunX) / 4)
    }
    val ridge = mix(0x142440, sky[1], 0.52)
    val near = mix(0x06142a, sky[1], 0.23)
    val phase = random.nextDouble(0.0, 6.28)
    for (x in 0 until W) {
        val i = x / 8
        val peak = (peaks[i] + (peaks[i + 1] - peaks[i]) * (x % 8) / 8 + random.nextDouble(-0.7, 0.7)).roundToInt()
        for (y in peak..27) put(x, y, if (frost && y < peak + 2 && y < 18) 0xc4e4ee else ridge)
        val hill = (23 + 2 * cos(x * .082 + phase) + sin(x * .27)).roundToInt()
        for (y in hill..28) put(x, y, near)
        for (y in 29 until H) {
            val reflection = abs(x - sunX) <= random.nextInt(2, 10) && random.nextBoolean()
            put(x, y, if (reflection) mix(near, sky[3], .68) else mix(near, sky[1], random.nextDouble(.22, .58)))
        }
    }
    val bank = 0x040d18
    fun pine(x: Int, base: Int, height: Int) {
        for (d in 0..height) {
            val reach = if (d > height - 2) 0 else (d / 4 + if (d % 4 == 3) 1 else 0)
            for (dx in -reach..reach) put(x + dx, base - height + d, bank)
        }
    }
    for (x in 0 until W) {
        val edge = min(x, W - x)
        val land = 29 + edge / 6 + (sin(x / 8.0) * 1.5).roundToInt()
        for (y in land until H) put(x, y, bank)
        if (edge < 30 && random.nextInt(4) == 0) pine(x, land, random.nextInt(4, 17))
    }
    pine(7, 31, 24)
    pine(W - 14, 33, 21)
    // An amber tent in the foreground echoes the device shell.
    for (y in 0..6) for (x in -y..y) put(38 + x, 30 + y, if (x <= 0) 0xffac55 else 0xe45a23)
    for (y in 33..36) put(38, y, bank)
    return pixels
}
