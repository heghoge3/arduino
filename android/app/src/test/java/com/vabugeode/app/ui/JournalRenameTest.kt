package com.vabugeode.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextRange
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.ui.screens.RenameHikeDialog
import com.vabugeode.app.ui.theme.VabuTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h740dp-xhdpi")
class JournalRenameTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val first = HikeSummary("unit-a", 77, "Каменная тропа", 77000, 97000, 0.1, 7.0, 9.0, 0, 0, 3)
    private val second = first.copy(device = "unit-b", name = "Лес")

    @Test fun restoreDraftAndSelectionWithoutRenamingAnotherHikeAtTheSameTime() {
        val restore = StateRestorationTester(compose)
        val current = mutableStateOf(first)
        val writes = mutableListOf<Pair<String, String>>()
        var closed = 0
        compose.mainClock.autoAdvance = true
        restore.setContent {
            VabuTheme {
                val h = current.value
                key(h.device, h.hike) {
                    RenameHikeDialog(h, onDismiss = { closed++ }) { target, value ->
                        writes += target.device to value
                        true
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(300)
        val draft = "Каменная тропа у озера"
        val selection = TextRange(9, 14)
        val input = compose.onNode(hasSetTextAction())
        input.performTextReplacement(draft)
        compose.mainClock.advanceTimeBy(300)
        input.performSemanticsAction(SemanticsActions.SetSelection) {
            assertTrue(it(selection.start, selection.end, false))
        }
        compose.mainClock.advanceTimeBy(300)
        restore.emulateSavedInstanceStateRestore()
        compose.mainClock.advanceTimeBy(350)
        compose.onNodeWithText("Название похода").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertTextEquals(draft)
        assertEquals(selection, compose.onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        assertTrue(writes.isEmpty())
        compose.onNodeWithText("Сохранить").performClick()
        compose.mainClock.advanceTimeBy(300)
        assertEquals(1, closed)
        assertEquals(listOf(first.device to draft), writes)
        compose.runOnIdle { current.value = second }
        compose.mainClock.advanceTimeBy(300)
        compose.onNode(hasSetTextAction()).assertTextEquals(second.name!!)
        compose.onNodeWithText("Отмена").performClick()
        compose.mainClock.advanceTimeBy(300)
        assertEquals(2, closed)
        assertEquals(1, writes.size)
    }

    @Test fun delayedSaveThenFailureKeepsTheDraftAndOnlyOnePendingWrite() {
        var calls = 0
        var closed = 0
        val firstAttempt = CompletableDeferred<Boolean>()
        compose.setContent {
            VabuTheme {
                RenameHikeDialog(first, onDismiss = { closed++ }) { target, value ->
                    assertEquals(first, target)
                    assertEquals("У берега", value)
                    calls++
                    if (calls == 1) firstAttempt.await() else true
                }
            }
        }
        compose.onNode(hasSetTextAction()).performTextReplacement("У берега")
        val save = compose.onNodeWithText("Сохранить")
        val press = requireNotNull(save.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnUiThread { press(); press() }
        save.assertIsNotEnabled()
        compose.onNodeWithText("Отмена").assertIsNotEnabled()
        assertEquals(1, calls)
        assertEquals(0, closed)
        firstAttempt.complete(false)
        compose.onNodeWithText("Не удалось сохранить", substring = true).assertIsDisplayed()
        assertEquals("У берега", compose.onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        assertEquals(0, closed)
        save.assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(1, closed)
        assertEquals(2, calls)
    }
}
