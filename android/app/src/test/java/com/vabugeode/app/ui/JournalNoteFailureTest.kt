package com.vabugeode.app.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.ui.screens.HikeNote
import com.vabugeode.app.ui.screens.JournalNoteButton
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h740dp-xhdpi")
class JournalNoteFailureTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = RuntimeEnvironment.getApplication()
    private val original = "Сосновый лес"
    private val draft = "Сосновый лес\nНочевали у озера"
    private var outOfSpace = false
    private var callbacks = 0

    private fun context(): Context = object : ContextWrapper(app) {
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val real = app.getSharedPreferences(name, mode)
            return object : SharedPreferences by real {
                override fun edit(): SharedPreferences.Editor {
                    val realEdit = real.edit()
                    return object : SharedPreferences.Editor by realEdit {
                        override fun putString(key: String, value: String?) = apply { realEdit.putString(key, value) }
                        override fun remove(key: String) = apply { realEdit.remove(key) }
                        override fun commit(): Boolean {
                            if (!outOfSpace) return realEdit.commit()
                            realEdit.apply()
                            return false
                        }
                    }
                }
            }
        }
    }

    private fun waitFor(condition: () -> Boolean) {
        compose.waitUntil(10_000) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(100)
            condition()
        }
        compose.mainClock.advanceTimeBy(300)
    }

    private fun open(): StateRestorationTester {
        app.getSharedPreferences("backups", 0).edit().putBoolean("enabled", false).commit()
        val store = HikeNote(context(), "unit-a", 77)
        store.save(original)
        HikeNote(app, "unit-b", 77).save("Вершина")
        compose.mainClock.autoAdvance = false
        val restore = StateRestorationTester(compose)
        restore.setContent {
            VabuTheme {
                var saved by remember { mutableStateOf(store.read()) }
                JournalNoteButton(store, saved, Modifier.fillMaxWidth()) { callbacks++; saved = it }
            }
        }
        compose.onNodeWithText(original).performClick()
        compose.mainClock.advanceTimeBy(350)
        compose.onNode(hasSetTextAction()).performTextReplacement(draft)
        compose.mainClock.advanceTimeBy(300)
        return restore
    }

    @Test fun failedSaveKeepsTheDraftAndPreviousValueThenAllowsRetry() {
        val restore = open()
        val selected = TextRange(9, 12)
        compose.mainClock.autoAdvance = true
        val field = compose.onNode(hasSetTextAction())
        field.performSemanticsAction(SemanticsActions.SetSelection) {
            assertTrue(it(selected.start, selected.end, false))
        }
        val originalId = field.fetchSemanticsNode().id
        restore.emulateSavedInstanceStateRestore()
        val restored = compose.onNode(hasSetTextAction()).assertTextEquals(draft).fetchSemanticsNode()
        assertNotEquals(originalId, restored.id)
        assertEquals(selected, restored.config[SemanticsProperties.TextSelectionRange])
        compose.mainClock.autoAdvance = false
        outOfSpace = true
        compose.onNodeWithText("Сохранить").performClick()
        waitFor { callbacks > 0 || compose.onAllNodesWithText("Не удалось", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, callbacks)
        assertEquals(original, HikeNote(app, "unit-a", 77).read())
        assertEquals("Вершина", HikeNote(app, "unit-b", 77).read())
        compose.onNode(hasSetTextAction()).assertTextEquals(draft)
        compose.onNodeWithText("Не удалось", substring = true).assertExists()
        outOfSpace = false
        compose.onNodeWithText("Сохранить").performClick()
        waitFor { callbacks == 1 }
        assertEquals(draft, HikeNote(app, "unit-a", 77).read())
        compose.onNodeWithText("Полевая заметка").assertDoesNotExist()
    }

    @Test fun failedRemovalKeepsSavedTextAndTheUnsavedDraft() {
        open()
        outOfSpace = true
        compose.onNodeWithText("Удалить заметку").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Удалить").performClick()
        waitFor { callbacks > 0 || compose.onAllNodesWithText("Не удалось", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, callbacks)
        assertEquals(original, HikeNote(app, "unit-a", 77).read())
        compose.onNode(hasSetTextAction()).assertTextEquals(draft)
        compose.onNodeWithText("Отмена").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Закрыть без сохранения?").assertIsDisplayed()
    }

    @Test fun tooLongPasteLeavesThePreviousDraftVisible() {
        open()
        compose.onNode(hasSetTextAction()).performTextReplacement("Т".repeat(HikeNote.LIMIT + 1))
        compose.mainClock.advanceTimeBy(350)
        compose.onNodeWithText("Максимум 4000 символов").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertTextEquals(draft)
        assertEquals(original, HikeNote(app, "unit-a", 77).read())
        assertEquals(0, callbacks)
    }

    @Test fun oldEditorCannotOverwriteTextChangedElsewhere() {
        open()
        val other = HikeNote(app, "unit-a", 77)
        other.save("Уже исправлено")
        compose.onNodeWithText("Сохранить").performClick()
        waitFor { callbacks > 0 || compose.onAllNodesWithText("изменилась", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, callbacks)
        assertEquals("Уже исправлено", other.read())
        compose.onNode(hasSetTextAction()).assertTextEquals(draft)
    }
}
