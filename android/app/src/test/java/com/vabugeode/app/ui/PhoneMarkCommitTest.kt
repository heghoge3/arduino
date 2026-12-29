package com.vabugeode.app.ui

import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.location.Location
import android.location.LocationManager.GPS_PROVIDER
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import com.vabugeode.app.ui.screens.PhoneMarkAction
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhoneMarkCommitTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val visible = mutableStateOf(true)
    private var fixes = 0
    private val saved = mutableListOf<Double>()

    private fun open() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(ACCESS_FINE_LOCATION)
        compose.setContent {
            VabuTheme {
                if (visible.value) PhoneMarkAction(
                    "Точка", save = { lat, _, _ -> saved.add(lat) },
                ) {
                    fixes++
                    Location(GPS_PROVIDER).apply {
                        latitude = 51.0 + fixes
                        longitude = 0.1
                        accuracy = 8f
                        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                    }
                }
            }
        }
    }

    private fun request(): () -> Boolean {
        compose.onNodeWithText("Взять GPS телефона").performClick()
        return checkNotNull(compose.onNodeWithText("Сохранить на телефоне")
            .fetchSemanticsNode().config[SemanticsActions.OnClick].action)
    }

    @Test fun queuedDoubleActivationBeforeRecompositionCannotSaveTwoMarks() {
        open()
        val commit = request()
        compose.runOnIdle { commit(); commit() }
        assertEquals(listOf(52.0), saved)
    }

    @Test fun cancelledPointCannotReplaceOrDismissANewerConfirmation() {
        open()
        val stale = request()
        compose.onNodeWithText("Отмена").performClick()
        val fresh = request()
        compose.runOnIdle { stale() }
        assertTrue(saved.isEmpty())
        compose.onNodeWithText("Сохранить на телефоне").assertExists()
        compose.runOnIdle { fresh() }
        assertEquals(listOf(53.0), saved)
    }

    @Test fun queuedConfirmationWhenTheAppIsPausedDoesNotSave() {
        open()
        val commit = request()
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.runOnUiThread { commit() }
        assertTrue(saved.isEmpty())
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.onNodeWithText("Сохранить на телефоне").performClick()
        assertEquals(listOf(52.0), saved)
    }

    @Test fun closedPaneCannotSaveAPreviouslyQueuedPoint() {
        open()
        val commit = request()
        compose.runOnIdle { visible.value = false }
        compose.onNodeWithText("Сохранить на телефоне").assertDoesNotExist()
        compose.runOnIdle { commit() }
        assertTrue(saved.isEmpty())
    }
}
