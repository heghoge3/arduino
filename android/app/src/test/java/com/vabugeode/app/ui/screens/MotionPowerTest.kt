package com.vabugeode.app.ui.screens

import android.content.Intent
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MotionPowerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun powerBroadcastUpdatesMotionEvenWithoutOtherRecompositions() {
        val app = RuntimeEnvironment.getApplication()
        val manager = app.getSystemService(PowerManager::class.java)!!
        val previous = manager.isPowerSaveMode
        val prefs = app.getSharedPreferences("pocket-eyes", 0)
        val original = prefs.all["motion"] as? Boolean
        var allowed: Boolean? = null
        fun saving(value: Boolean) {
            Shadows.shadowOf(manager).setIsPowerSaveMode(value)
            app.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
            ShadowLooper.idleMainLooper()
        }
        try {
            prefs.edit().putBoolean("motion", true).commit()
            saving(false)
            compose.setContent {
                val motion = finishMotion()
                SideEffect { allowed = motion }
            }
            compose.runOnIdle { assertEquals(true, allowed) }
            saving(true)
            compose.runOnIdle { assertEquals(false, allowed) }
            saving(false)
            compose.runOnIdle { assertEquals(true, allowed) }
            prefs.edit().putBoolean("motion", false).commit()
            ShadowLooper.idleMainLooper()
            saving(true)
            saving(false)
            compose.runOnIdle { assertEquals(false, allowed) }
        } finally {
            saving(previous)
            if (original == null) prefs.edit().remove("motion").commit()
            else prefs.edit().putBoolean("motion", original).commit()
        }
    }
}
