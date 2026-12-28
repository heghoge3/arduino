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
import com.vabugeode.app.data.GoalFix
import com.vabugeode.app.ui.screens.nearestMarks
import com.vabugeode.app.ui.screens.MapMarkIcon
import com.vabugeode.app.ui.screens.pinIcon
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
        camp: Boolean = false,
        fontScale: Float = 1f,
        stillCurrent: (String) -> Boolean = { it == gps },
        available: () -> Boolean = { true },
        position: () -> GoalFix? = { GoalFix(start, 58.32677, 42.29192) },
    ) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                VabuTheme {
                    MarksContent(
                        items, start, gps.takeIf { available() }, blocker, receipt.value,
                        saveAtStop = if (camp) ({ _, _, _ -> true }) else null,
                        onAdded = { notice = it }, onClose = { closed = true },
                        modifier = Modifier.fillMaxSize(), onUseAsGoal = { goal = it }, stillCurrent = stillCurrent, takePosition = position,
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

    @Test fun fieldPinsShareIconsAndPreserveCategoryWithNote() {
        assertEquals(MapMarkIcon.WATER, marks[2].pinIcon())
        assertEquals(MapMarkIcon.CAMP, marks[1].pinIcon())
        assertEquals(MapMarkIcon.START, marks[0].copy(id = Int.MIN_VALUE).pinIcon())
        val icons = MapMarkIcon.entries.map { it.bitmap() }
        val bmp = Bitmap.createBitmap(icons.size * 140, 180, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(android.graphics.Color.rgb(10, 18, 30))
        icons.forEachIndexed { index, icon ->
            canvas.drawBitmap(icon, null, android.graphics.Rect(index * 140 + 14, 18, index * 140 + 126, 162), null)
        }
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "marks-icons.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun deliberatePhoneFixShowsPrecisionAndNeedsConfirmation() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION)
        var requests = 0
        var saved: String? = null
        compose.setContent {
            VabuTheme {
                com.vabugeode.app.ui.screens.PhoneMarkAction("Лагерь", { lat, lon, name ->
                    assertEquals(60.0, lat, 0.00001)
                    assertEquals(30.0, lon, 0.00001)
                    saved = name
                    true
                }) {
                    requests++
                    android.location.Location("gps").apply {
                        latitude = 60.0
                        longitude = 30.0
                        accuracy = 8.5f
                        elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos()
                    }
                }
            }
        }
        assertEquals(0, requests)
        compose.onNodeWithText("Взять GPS телефона").performClick()
        compose.onNodeWithText("GPS телефона · ±9 м", substring = true).assertIsDisplayed()
        assertNull(saved)
        compose.onNodeWithText("Отмена").performClick()
        assertNull(saved)
        compose.onNodeWithText("Взять GPS телефона").performClick()
        compose.onNodeWithText("Сохранить на телефоне").performClick()
        assertEquals("Лагерь", saved)
        assertEquals(2, requests)
    }

    @Test fun campDistinguishesSleepingReceiverAndStillOffersTimeOnly() {
        show(gps = null, camp = true)
        compose.onNodeWithText("GPS прибора выключен").assertIsDisplayed()
        compose.onNodeWithText("Нет надёжного GPS").assertDoesNotExist()
        compose.onNodeWithText("Взять GPS телефона").assertIsDisplayed()
        compose.onNodeWithText("Лагерь").performClick()
        shot("camp")
        compose.onNodeWithText("Поставить без GPS").performClick()
        assertEquals(MarkType.TEXT to "Лагерь", sent.single())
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

    @Test fun nearestIsFrozenUntilRefreshAndDropsLostFix() {
        var fix = GoalFix(start, 58.31247, 42.29510)
        val available = mutableStateOf(true)
        show(available = { available.value }, position = { fix })
        compose.onNodeWithContentDescription("Поиск меток").performClick()
        compose.onNodeWithText("Ближайшие").performClick()
        fun first() = compose.onNodeWithText("Старый мост").getUnclippedBoundsInRoot().top
        fun water() = compose.onNodeWithText("Вода · Родник").getUnclippedBoundsInRoot().top
        compose.waitUntil(5000) { compose.onAllNodesWithText("Рядом · 0 м").fetchSemanticsNodes().size == 1 }
        assertTrue(first() < water())
        compose.onNodeWithText("Лагерь · У сосен").assertDoesNotExist()
        shot("nearby")
        fix = GoalFix(start + 60000, 58.32490, 42.29229)
        assertTrue(first() < water())
        compose.onNodeWithContentDescription("Обновить позицию для поиска").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Рядом · 0 м").fetchSemanticsNodes().size == 1 }
        assertTrue(first() > water())
        compose.onNode(hasSetTextAction()).performTextReplacement("мост")
        compose.waitUntil(5000) { compose.onAllNodesWithText("Старый мост").fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText("Вода · Родник").assertDoesNotExist()
        compose.runOnIdle { available.value = false }
        compose.onNodeWithText("Ближайшие").assertDoesNotExist()
        compose.onNodeWithContentDescription("Обновить позицию для поиска").assertDoesNotExist()
        compose.onNodeWithText("Старый мост").assertIsDisplayed()
        assertTrue(sent.isEmpty())
    }

    @Test fun closestSkipsMissingPointsAndUsesLatestIdForTies() {
        val point = marks.first()
        val sample = marks + point.copy(id = 9) + point.copy(id = 11, lat = 0.0, lon = 0.0) +
            point.copy(id = 12, lat = Double.NaN) + point.copy(id = 13, lat = 100.0)
        val fix = GoalFix(start, 58.31247, 42.29510)
        assertEquals(listOf(9, 1, 3), nearestMarks(sample, fix).map { it.first.id })
        assertTrue(nearestMarks(sample, fix.copy(timeMs = 0)).isEmpty())
        assertTrue(nearestMarks(sample, fix.copy(lat = 0.0, lon = 0.0)).isEmpty())
    }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun bigNearestKeysCanBeUsedWithoutChangingTheTarget() {
        show(fontScale = 1.8f)
        compose.onNodeWithContentDescription("Поиск меток").performClick()
        compose.onNodeWithText("Ближайшие").performScrollTo().assertIsDisplayed().performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("ПО РАССТОЯНИЮ · 2").fetchSemanticsNodes().size == 1 }
        shot("nearby-large")
        compose.onNodeWithText("Ближайшие").performScrollTo().performClick()
        compose.onNodeWithText("Ближайшие").assertIsNotSelected()
        assertNull(goal)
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
