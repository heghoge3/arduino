package com.vabugeode.app.ui

import android.content.ClipDescription
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.MarkDelivery
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.MarkType
import com.vabugeode.app.ui.screens.MarksContent
import com.vabugeode.app.ui.theme.VabuTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class MarksScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val start = 1_715_000_000_000L
    private val marks = listOf(
        Mark(1, start + 35_000, MarkType.FOUND, "Старый мост", 58.31247, 42.29510),
        Mark(2, start + 83_000, MarkType.TEXT, "Лагерь · У сосен", null, null),
        Mark(3, start + 172_000, MarkType.TEXT, "Вода · Родник", 58.32490, 42.29229),
    )
    private val receipt = mutableStateOf(MarkDelivery.IDLE)
    private var goal: Mark? = null
    private var closed = false
    private var notice: String? = null
    private val sent = mutableListOf<Pair<MarkType, String>>()

    private fun show(
        gps: String? = "58.32677, 42.29192",
        blocker: String? = null,
        items: List<Mark> = marks,
        fontScale: Float = 1f,
        stillCurrent: (String) -> Boolean = { it == gps },
    ) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                VabuTheme {
                    MarksContent(
                        items, start, gps, blocker, receipt.value,
                        onAdded = { notice = it }, onClose = { closed = true },
                        modifier = Modifier.fillMaxSize(), onUseAsGoal = { goal = it }, stillCurrent = stillCurrent,
                    ) { type, label ->
                        sent += type to label
                        receipt.value = MarkDelivery.PENDING
                        true
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        val root = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { root.draw(Canvas(bmp)) }
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "marks-" + name + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    @Config(qualifiers = "w393dp-h873dp-xxhdpi")
    fun emptyRecordingHasNoImplicitSelectionAndLargeTapTargets() {
        show(items = emptyList())
        val submit = compose.onNodeWithTag("marks-submit")
        submit.assertIsNotEnabled()
        val inputs = listOf("Точка", "Лагерь", "Развилка", "Вода", "Вид", "Риск").map {
            compose.onNodeWithText(it).assertIsNotSelected()
        } + submit
        for (input in inputs) {
            val bounds = input.assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(bounds.bottom - bounds.top >= 48.dp && bounds.right - bounds.left >= 48.dp)
        }
        compose.onNodeWithContentDescription("Поиск меток").assertDoesNotExist()
        shot("empty")
        assertTrue(sent.isEmpty())
    }

    @Test fun deliberateSelectionNeedsConfirmationAndOnlyAckClosesSheet() {
        show()
        val submit = compose.onNodeWithTag("marks-submit")
        submit.assertIsNotEnabled()
        compose.onNodeWithText("Хлопушка").assertDoesNotExist()
        val water = compose.onNodeWithText("Вода")
        water.performClick().assertIsSelected()
        assertTrue(sent.isEmpty())
        submit.assertIsEnabled()
        water.performClick()
        submit.assertIsNotEnabled()
        water.performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("Чистый ручей")
        shot("active")
        submit.performClick()
        submit.assertIsNotEnabled()
        compose.onNodeWithText("Ждём ответ устройства…").assertIsDisplayed()
        compose.onNodeWithContentDescription("Поиск меток").assertIsNotEnabled()
        water.assertIsNotEnabled()
        shot("pending")
        assertEquals(listOf(MarkType.TEXT to "Вода · Чистый ручей"), sent)
        assertFalse(closed)
        assertNull(notice)
        compose.runOnIdle { receipt.value = MarkDelivery.ACCEPTED }
        compose.waitForIdle()
        assertTrue(closed)
        assertEquals("Устройство приняло метку", notice)
    }

    @Test fun countsCategoryAndSeparatorsInUtf8LimitAndKeepsNoteOnRejectedCommand() {
        show()
        compose.onNodeWithText("Лагерь").performClick()
        val submit = compose.onNodeWithTag("marks-submit")
        val note = compose.onNode(hasSetTextAction())
        val exact = "я".repeat(20) + "🌲" // 12 + 4 + 40 + 4
        note.performTextReplacement(exact + "а")
        compose.onNodeWithText("Превышен лимит · 62/60 байт").assertExists()
        submit.assertIsNotEnabled()
        note.performTextReplacement(exact)
        compose.onNodeWithText("Осталось 0 из 60 байт").assertExists()
        submit.assertIsEnabled().performClick()
        compose.runOnIdle { receipt.value = MarkDelivery.BUSY }
        compose.onNodeWithText(exact).assertExists()
        compose.onNodeWithText("Сохранение не подтверждено", substring = true).assertExists()
        assertEquals("Лагерь · " + exact, sent.single().second)
        assertFalse(closed)
        assertNull(notice)
    }

    @Test fun absentGpsIsVisibleAndDoesNotInventCoordinatesOrOfferAnInvalidGoal() {
        show(gps = null, items = listOf(
            marks[0].copy(lat = 0.0, lon = 0.0), marks[1], marks[2].copy(lon = Double.NaN),
        ))
        compose.onNodeWithText("Нет надёжного GPS", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Как цель").assertDoesNotExist()
        compose.onNodeWithText("Точка").performClick()
        shot("no-gps")
        compose.onNodeWithText("Поставить без GPS").assertIsEnabled().performClick()
        assertEquals(MarkType.MARK to "", sent.single())
        compose.runOnIdle { receipt.value = MarkDelivery.UNKNOWN }
        compose.onNodeWithText("Автоповтора нет", substring = true).assertIsDisplayed()
        shot("unknown")
        compose.onNodeWithTag("marks-submit").assertDoesNotExist()
        assertFalse(closed)
    }

    @Test fun offlineHistoryKeepsOriginalTitlesAndCanHandOffOnlySelectedPosition() {
        show(blocker = "Подключите устройство, чтобы поставить метку")
        compose.onNodeWithTag("marks-submit").assertDoesNotExist()
        compose.onNodeWithText("Нашли").assertIsDisplayed()
        compose.onNodeWithText("Без GPS").assertIsDisplayed()
        compose.onNodeWithText("58.32490, 42.29229").assertIsDisplayed()
        compose.onAllNodesWithText("Как цель").assertCountEquals(2).onFirst().performClick()
        assertEquals(marks.last(), goal)
        assertTrue(sent.isEmpty())
        shot("offline")
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun smallScreenWithLargeFontCanScrollFromTypesToConfirmationAndHistory() {
        show(fontScale = 1.8f)
        compose.onNodeWithText("Развилка").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("marks-submit").performScrollTo().assertIsEnabled().assertIsDisplayed()
        compose.onNodeWithText("Точка").assertIsDisplayed()
        compose.onNodeWithText("Развилка").assertIsSelected()
        shot("large-font")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Старый мост"))
        compose.onNodeWithText("Старый мост").assertIsDisplayed()
        compose.onNodeWithContentDescription("Скопировать координаты метки 1").performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText("Как цель").onLast().performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("58.31247, 42.29510").assertIsDisplayed()
        shot("large-history")
        compose.onNodeWithContentDescription("Закрыть метки").assertIsDisplayed().performClick()
        assertTrue(closed)
        assertTrue(sent.isEmpty())
    }

    @Test fun searchRespectsCaseVariantsIdsAndGpsWithoutDiscardingTheDraft() {
        show()
        compose.onNodeWithText("Лагерь").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("Мой черновик")
        compose.onNodeWithContentDescription("Поиск меток").performClick()
        compose.onNodeWithTag("marks-submit").assertDoesNotExist()
        val search = compose.onNode(hasSetTextAction())
        search.performTextReplacement("РОДНИК")
        compose.onNodeWithText("Вода · Родник").assertIsDisplayed()
        compose.onNodeWithText("Старый мост").assertDoesNotExist()
        search.performTextReplacement("#2")
        compose.onNodeWithText("Лагерь · У сосен").assertIsDisplayed()
        compose.onNodeWithText("Только с GPS").performClick()
        compose.onNodeWithText("НИЧЕГО НЕ НАЙДЕНО").assertIsDisplayed()
        search.performTextReplacement("нашли")
        compose.onNodeWithText("Старый мост").assertIsDisplayed()
        compose.onNodeWithContentDescription("Очистить запрос").performClick()
        compose.onNodeWithText("Лагерь · У сосен").assertDoesNotExist()
        shot("search")
        compose.onNodeWithContentDescription("Завершить поиск").performClick()
        compose.onNodeWithText("Мой черновик").assertExists()
        compose.onNodeWithText("Лагерь").assertIsSelected()
        assertTrue(sent.isEmpty())
    }

    @Test fun currentGpsCanBeCopiedWithoutPlacingAMarkOrOverwritingOnLoss() {
        var fresh = true
        show(stillCurrent = { fresh })
        val button = compose.onNodeWithContentDescription("Скопировать текущие координаты")
        button.assertIsDisplayed().performClick()
        val clipboard = checkNotNull(compose.activity.getSystemService(ClipboardManager::class.java))
        compose.runOnIdle {
            val copied = checkNotNull(clipboard.primaryClip)
            assertEquals("58.32677, 42.29192", copied.getItemAt(0).text)
            assertTrue(copied.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true)
            fresh = false
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("test", "unchanged"))
        }
        button.performClick()
        compose.runOnIdle {
            assertEquals("unchanged", checkNotNull(clipboard.primaryClip).getItemAt(0).text)
        }
        assertTrue(sent.isEmpty())
        assertNull(goal)
    }

    @Test fun copyOnlyIncludesCoordinatesAndMasksTheSystemPreview() {
        show(blocker = "Нет связи")
        compose.onNodeWithContentDescription("Скопировать координаты метки 2").assertDoesNotExist()
        compose.onNodeWithContentDescription("Скопировать координаты метки 3").performClick()
        compose.runOnIdle {
            val clipboard = compose.activity.getSystemService(ClipboardManager::class.java)
            val clip = requireNotNull(clipboard?.primaryClip)
            assertEquals(1, clip.itemCount)
            assertEquals("58.32490, 42.29229", clip.getItemAt(0).text)
            assertTrue(clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true)
        }
        assertTrue(sent.isEmpty())
        assertNull(goal)
    }
}
