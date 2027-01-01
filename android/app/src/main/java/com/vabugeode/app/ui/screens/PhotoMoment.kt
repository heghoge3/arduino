package com.vabugeode.app.ui.screens

import android.content.ContentResolver
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.PictureMoment
import com.vabugeode.app.data.pictureMoment
import com.vabugeode.app.ui.theme.Palette
import java.time.ZoneId
import kotlinx.coroutines.*

internal fun ContentResolver.photoMoment(uri: Uri, zone: ZoneId): PictureMoment? {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    return openInputStream(uri)?.use { stream ->
        val exif = ExifInterface(stream)
        val offset = if (Build.VERSION.SDK_INT >= 30)
            exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL) else null
        pictureMoment(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL), offset, zone)
    }
}

@Composable
internal fun PhotoMomentButton(
    busy: Boolean, reading: (Boolean) -> Unit, zone: ZoneId,
    result: (PictureMoment?, String?) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var waiting by rememberSaveable { mutableStateOf(false) }
    val response by rememberUpdatedState(result)
    val choose = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (waiting && uri != null) {
            reading(true)
            scope.launch {
                try {
                    val moment = withContext(Dispatchers.IO) { context.contentResolver.photoMoment(uri, zone) }
                    if (moment == null) response(null, "Нет времени съёмки")
                    else response(moment, null)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    response(null, "Не удалось прочитать время")
                } finally {
                    reading(false)
                }
            }
        }
        waiting = false
    }
    TextButton(onClick = {
        waiting = true
        try {
            choose.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
        } catch (_: RuntimeException) {
            waiting = false
            result(null, "Не удалось открыть галерею")
        }
    }, enabled = !busy && !waiting) {
        Icon(Icons.Filled.PhotoLibrary, null, Modifier.size(19.dp), tint = Palette.Geo)
        Spacer(Modifier.width(6.dp))
        Text(if (busy) "Читаем время…" else "По фото", color = Palette.Geo)
    }
}
