package com.vabugeode.app.watch

import android.content.Context
import com.vabugeode.app.data.SharedLinkPrefs
import com.vabugeode.app.data.Source
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.transport.VIRTUAL_ID

internal fun selectedDevice(context: Context): String? {
    val link = SharedLinkPrefs(context)
    return link.gadgetId?.takeIf { link.source == Source.GADGET && it.isNotBlank() && it != VIRTUAL_ID }
}

internal class WatchPrefs(ctx: Context, private val device: String? = selectedDevice(ctx)) {
    private val sp = ctx.getSharedPreferences("watch", Context.MODE_PRIVATE)
    var enabled: Boolean
        get() = sp.getBoolean("enabled", false)
        set(v) = sp.edit().putBoolean("phoneAlerts", phoneAlerts).putBoolean("enabled", v).apply()

    // В предыдущей версии отдельные тревоги входили в уже включённое наблюдение.
    var phoneAlerts: Boolean
        get() = sp.getBoolean("phoneAlerts", enabled)
        set(v) = sp.edit().putBoolean("phoneAlerts", v).apply()

    var notifiedAlerts: Int
        get() = device?.let { sp.getInt("notified:$it", 0) } ?: 0
        set(v) {
            if (device != null && v != notifiedAlerts) sp.edit().putInt("notified:$device", v).apply()
        }

    /** Снятые тревоги забываем даже при запрете уведомлений. Остальные ждут успешной публикации. */
    fun processAlerts(mask: Int, post: (Int) -> Boolean) {
        if (device == null) return
        val active = mask and (Proto.AL_CRIT_BATT or Proto.AL_LOW_BATT or Proto.AL_SD_ERROR)
        val seen = notifiedAlerts and active
        val fresh = active and seen.inv()
        notifiedAlerts = if (fresh != 0 && enabled && phoneAlerts && post(fresh)) active else seen
    }
}
