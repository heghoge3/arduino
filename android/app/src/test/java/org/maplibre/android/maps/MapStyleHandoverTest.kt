package org.maplibre.android.maps

import com.vabugeode.app.ui.screens.TRACK_ONLY_STYLE
import com.vabugeode.app.ui.screens.publishMapStyle
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MapStyleHandoverTest {
    // Exercise the SDK's Java Style, including the real clear() and validity checks.
    // No native rendering or network access is needed for an empty local style.
    private fun loaded(): Style {
        val native = Proxy.newProxyInstance(NativeMap::class.java.classLoader,
            arrayOf(NativeMap::class.java)) { _, method, _ ->
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                else -> null
            }
        } as NativeMap
        return Style.Builder().fromJson(TRACK_ONLY_STYLE).build(native).also { it.onDidFinishLoadingStyle() }
    }

    @Test fun previousCallbackCannotPublishWhileTheNextStyleFileIsBeingRead() = runTest {
        val shown = mutableListOf<Style>()
        lateinit var pending: Style.OnStyleLoaded
        val old = loaded()
        val loader = launch(start = CoroutineStart.UNDISPATCHED) {
            publishMapStyle({ pending = it }) { shown += it }
        }
        loader.cancel()
        pending.onStyleLoaded(old)
        runCurrent()
        old.clear()
        assertFalse(old.isFullyLoaded)
        assertThrows(IllegalStateException::class.java) { old.getSource("track") }
        val fresh = loaded()
        publishMapStyle({ it.onStyleLoaded(fresh) }) { shown += it }
        assertEquals(listOf(fresh), shown)
    }

    @Test fun leavingAfterTheCallbackButBeforeDispatchAlsoPreventsPublication() = runTest {
        val seen = mutableListOf<Style>()
        lateinit var pending: Style.OnStyleLoaded
        val old = loaded()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            publishMapStyle({ pending = it }) { seen += it }
        }
        pending.onStyleLoaded(old)
        job.cancel()
        runCurrent()
        assertTrue(seen.isEmpty())
    }

    @Test fun noWritesToAReplacedStyleAndNoDoubleLayerInstallation() = runTest {
        val seen = mutableListOf<Style>()
        lateinit var pending: Style.OnStyleLoaded
        val old = loaded()
        launch(start = CoroutineStart.UNDISPATCHED) { publishMapStyle({ pending = it }) { seen += it } }
        pending.onStyleLoaded(old)
        old.clear()
        runCurrent()
        val current = loaded()
        launch(start = CoroutineStart.UNDISPATCHED) { publishMapStyle({ pending = it }) { seen += it } }
        pending.onStyleLoaded(current)
        pending.onStyleLoaded(current)
        runCurrent()
        assertEquals(listOf(current), seen)
    }
}
