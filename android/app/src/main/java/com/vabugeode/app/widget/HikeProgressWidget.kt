package com.vabugeode.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.View
import android.widget.RemoteViews
import com.vabugeode.app.MainActivity
import com.vabugeode.app.R
import com.vabugeode.app.data.ProtocolDeviceRepository
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Home screen only. The launcher owns the RemoteViews. No preferences, alarm or service. */
class HikeProgressWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) =
        refresh(context, manager)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        refresh(context, manager, id, options)

    override fun onDeleted(context: Context, ids: IntArray) {
        slots = slots - ids.toSet()
        if (slots.isEmpty()) disable()
    }

    override fun onDisabled(context: Context) = disable()

    internal companion object {
        // Receiver and LinkManager run on the main thread. A token also fences
        // removal + reinstallation before collectLatest has resumed.
        private val session = MutableStateFlow<Any?>(null)
        private var slots = emptyMap<Int, Boolean>()
        private var last: HikeSnapshot? = null

        private fun disable() {
            session.value = null
            slots = emptyMap()
            last = null
        }

        fun bind(context: Context, scope: CoroutineScope, repo: ProtocolDeviceRepository, selected: StateFlow<String?>) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            // Reconcile the installed widgets once on app startup. Until a home
            // widget exists the collector subscribes to no telemetry or selection.
            last = null
            refresh(context, manager)
            scope.launch {
                session.collectLatest { token ->
                    if (token == null) return@collectLatest
                    collectHikeSnapshots(repo, selected) { sample ->
                        if (session.value === token) {
                            last = sample
                            for ((id, wide) in slots) render(context, manager, id, wide, sample)
                        }
                    }
                }
            }
        }

        private fun refresh(
            context: Context, manager: AppWidgetManager, resized: Int? = null, options: Bundle? = null,
        ) {
            val provider = ComponentName(context, HikeProgressWidget::class.java)
            val ids = try { manager.getAppWidgetIds(provider) } catch (_: RuntimeException) {
                disable()
                return
            }
            slots = buildMap {
                for (id in ids) {
                    val config = if (id == resized) options else try {
                        manager.getAppWidgetOptions(id)
                    } catch (_: RuntimeException) { null }
                    val home = config?.getInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY,
                        AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN) == AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN
                    val wide = (config?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) ?: 0) >= 210
                    if (home) put(id, wide)
                    render(context, manager, id, wide, last.takeIf { home })
                }
            }
            if (slots.isEmpty()) disable()
            else if (session.value == null) session.value = Any()
        }

        private fun render(context: Context, manager: AppWidgetManager, id: Int, wide: Boolean, sample: HikeSnapshot?) {
            try {
                manager.updateAppWidget(id, views(context, sample, wide))
            } catch (_: RuntimeException) {
                // A launcher can remove the widget while an update is being delivered.
                // Its failure must not interrupt the connection or recording.
            }
        }

        fun views(context: Context, sample: HikeSnapshot?, wide: Boolean): RemoteViews {
            val card = RemoteViews(context.packageName, R.layout.hike_progress_widget)
            fun visible(view: Int, show: Boolean) = card.setViewVisibility(view, if (show) View.VISIBLE else View.GONE)
            visible(R.id.hike_empty, sample == null)
            visible(R.id.hike_km, sample != null && !wide)
            visible(R.id.hike_steps, sample != null && !wide)
            visible(R.id.hike_wide, sample != null && wide)
            val title = if (sample == null) "Снимок похода. Откройте ПОЛИМЕР во время похода" else
                "Снимок похода. ${sample.distance} км, ${sample.count} ${sample.unit}. ${sample.date(ZoneId.systemDefault())}"
            card.setContentDescription(R.id.hike_card, title)
            // Set even hidden values on every update. Some launchers reapply
            // RemoteViews instead of inflating again when the device changes.
            card.setTextViewText(R.id.hike_stamp, sample?.date(ZoneId.systemDefault()) ?: "Во время похода")
            card.setTextViewText(R.id.hike_count, if (wide) sample?.count else null)
            card.setTextViewText(R.id.hike_count_label, if (wide) sample?.unit else null)
            card.setTextViewText(R.id.hike_distance, if (wide) sample?.distance else null)
            val compact = sample?.takeUnless { wide }
            val distance = compact?.let {
                SpannableString("${it.distance} км").apply {
                    setSpan(RelativeSizeSpan(.55f), length - 2, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            card.setTextViewText(R.id.hike_km, distance)
            card.setTextViewText(R.id.hike_steps, compact?.let { "${it.count} ${it.unit}" })
            val intent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            card.setOnClickPendingIntent(R.id.hike_card, PendingIntent.getActivity(
                context, 702, intent, PendingIntent.FLAG_IMMUTABLE,
            ))
            return card
        }
    }
}
