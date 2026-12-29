package com.vabugeode.app.widget

import android.appwidget.AppWidgetHostView
import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Parcel
import android.view.View
import android.view.ViewGroup
import android.widget.RemoteViews
import android.widget.TextView
import com.vabugeode.app.MainActivity
import com.vabugeode.app.R
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-xhdpi")
class HikeWidgetRenderTest {
    private val app = RuntimeEnvironment.getApplication()
    private val midnight = LocalDateTime.parse("2026-12-30T00:01").atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val sample = HikeSnapshot(5.52, 7345, midnight)
    private fun capture(name: String, sample: HikeSnapshot?, widthDp: Int, heightDp: Int) {
        val host = AppWidgetHostView(app)
        val parcel = Parcel.obtain()
        val rv = try {
            HikeProgressWidget.views(app, sample, widthDp >= 210).writeToParcel(parcel, 0)
            assertTrue("Widget payload should stay small", parcel.dataSize() < 12_288)
            parcel.setDataPosition(0)
            RemoteViews.CREATOR.createFromParcel(parcel)
        } finally { parcel.recycle() }
        val root = rv.apply(app, host)
        val density = app.resources.displayMetrics.density
        val w = (widthDp * density).roundToInt()
        val h = (heightDp * density).roundToInt()
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w, h)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "snapshot-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        fun checkVisible(view: View) {
            if (view.visibility != View.VISIBLE) return
            if (view is ViewGroup) repeat(view.childCount) { checkVisible(view.getChildAt(it)) }
            if (view !is TextView) return
            val l = checkNotNull(view.layout)
            val bounds = "$name ${view.text}, ${l.width} x ${view.height}, font=${view.textSize / density}"
            println("RemoteViews $bounds")
            assertTrue(bounds, l.lineCount > 0)
            assertEquals(bounds, view.text.length, l.getLineEnd(l.lineCount - 1))
            for (i in 0 until l.lineCount) assertTrue(bounds, l.getLineWidth(i) <= l.width + 1)
            assertTrue(bounds, l.height <= view.height + 1)
        }
        checkVisible(root)
        assertTrue(root.hasOnClickListeners())
        val description = root.contentDescription.toString()
        assertTrue(description, description.contains("Снимок похода"))
        if (sample != null) {
            assertTrue(description, description.contains(sample.count))
            assertTrue(description, description.contains(sample.date(ZoneId.systemDefault())))
        }
    }

    @Test fun smallAndLargeCardsSurviveRealRemoteViewsParcel() {
        capture("normal", sample, 236, 134)
        capture("compact", sample, 146, 136)
        capture("empty", null, 148, 120)
        capture("wide", HikeSnapshot(24.72, 32_960, midnight - 120_000L), 304, 156)
        capture("before-midnight", sample.copy(phoneMs = midnight - 120_000L), 236, 134)
    }

    @Test fun largeTypeStillFitsSmallestHostAndLongestCounters() {
        val previous = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(1.6f)
        try {
            capture("narrow", HikeSnapshot(18.39, 24_521, midnight), 128, 112)
            capture("minimum", HikeSnapshot(152.4, 201_683, midnight), 116, 106)
            capture("large", HikeSnapshot(152.4, 201_683, midnight), 228, 142)
            capture("long-count", HikeSnapshot(1234.5, 1_234_567, midnight), 116, 110)
            capture("empty-large", null, 116, 106)
        } finally { RuntimeEnvironment.setFontScale(previous) }
    }

    @Test fun reapplyingTheSameRemoteViewErasesEvenHiddenTextAndOnlyOpensTheAppOnTap() {
        val root = HikeProgressWidget.views(app, sample, false).apply(app, AppWidgetHostView(app))
        assertEquals("7 345 шагов", root.findViewById<TextView>(R.id.hike_steps).text.toString())
        HikeProgressWidget.views(app, sample.copy(steps = 1321), true).reapply(app, root)
        assertTrue(root.findViewById<TextView>(R.id.hike_steps).text.isNullOrEmpty())
        assertEquals("1 321", root.findViewById<TextView>(R.id.hike_count).text.toString())
        HikeProgressWidget.views(app, null, false).reapply(app, root)
        for (id in listOf(R.id.hike_km, R.id.hike_steps, R.id.hike_count, R.id.hike_distance)) {
            assertTrue(root.findViewById<TextView>(id).text.isNullOrEmpty())
        }
        assertFalse(root.contentDescription.contains("1 321"))
        assertNull(shadowOf(app).nextStartedActivity)
        root.performClick()
        val intent = shadowOf(app).nextStartedActivity
        assertEquals(ComponentName(app, MainActivity::class.java), intent.component)
        assertNull(intent.data)
        assertTrue(intent.extras?.isEmpty != false)
        val component = ComponentName(app, HikeProgressWidget::class.java)
        val info = app.packageManager.getReceiverInfo(component, PackageManager.GET_META_DATA)
        assertFalse(info.exported)
        assertEquals(R.xml.hike_progress_widget, info.metaData.getInt("android.appwidget.provider"))
    }
}
