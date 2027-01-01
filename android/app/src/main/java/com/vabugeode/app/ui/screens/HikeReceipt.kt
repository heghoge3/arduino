package com.vabugeode.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.ui.Fmt

// Explicit allowlist. In particular even the hike name can identify a place.
internal fun hikeReceipt(h: HikeSummary): String? {
    val totals = mutableListOf("Поход")
    if (h.km.isFinite() && h.km > 0) {
        totals += if (h.km < 0.1) {
            if (h.km < 0.001) "< 1 м" else "${Fmt.num(h.km * 1000, 0)} м"
        } else "${Fmt.num(h.km)} км"
    }
    val end = h.completedAtMs ?: h.endMs
    if (h.startMs >= 0 && end > h.startMs) totals += Fmt.activityDuration(end - h.startMs)
    val temperature = if (h.tempMin.isFinite() && h.tempMax.isFinite() && h.tempMin <= h.tempMax) {
        listOf(Fmt.signed(h.tempMin), Fmt.signed(h.tempMax)).distinct().joinToString("…")
    } else null
    if (totals.size == 1 && temperature == null) return null
    return totals.joinToString(" · ") + (temperature?.let { "\nТемпература $it °C" } ?: "")
}

internal fun copyHikeReceipt(context: Context, text: String) {
    try {
        val clipboard = checkNotNull(context.getSystemService(ClipboardManager::class.java))
        clipboard.setPrimaryClip(ClipData.newPlainText("Итоги похода", text))
    } catch (_: RuntimeException) {
        Toast.makeText(context, "Не удалось скопировать итоги", Toast.LENGTH_SHORT).show()
        return
    }
    if (Build.VERSION.SDK_INT < 33) {
        Toast.makeText(context, "Итоги скопированы", Toast.LENGTH_SHORT).show()
    }
}
