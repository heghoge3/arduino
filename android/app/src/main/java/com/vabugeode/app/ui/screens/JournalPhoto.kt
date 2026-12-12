package com.vabugeode.app.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Gallery references belong to the user. Imported copies belong to the app. */
internal class JournalPhoto(context: Context, device: String, hike: Long) {
    constructor(context: Context, h: HikeSummary) : this(context, h.device, h.hike) {
        require(!h.demo)
    }
    private val prefs = context.getSharedPreferences("journal-photos", Context.MODE_PRIVATE)
    private val resolver = context.contentResolver
    private val contextPackage = context.packageName
    private val key = "$device/$hike"

    fun read(): Uri? = prefs.getString(key, null)?.let(Uri::parse)

    fun isImported(uri: Uri?) = uri != null && uri.authority == contextPackage + ".files" &&
        uri.pathSegments.firstOrNull() == "restored-photos"

    // Serialized on the main thread. Acquire first so that a failed replacement leaves the old link intact.
    fun replace(uri: Uri?): Boolean {
        val old = read()
        if (uri != null) {
            if (uri.scheme != "content") return false
            try {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: RuntimeException) {
                return false
            }
        }
        prefs.edit().putString(key, uri?.toString()).apply()
        if (old != null && old != uri && old.toString() !in prefs.all.values) {
            if (isImported(old)) {
                runCatching { resolver.delete(old, null, null) }
                return true
            }
            try {
                resolver.releasePersistableUriPermission(old, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
                // A deleted document can already have its grant revoked.
            }
        }
        return true
    }
}

@Composable
internal fun JournalPhotoButton(store: JournalPhoto) {
    val context = LocalContext.current
    var photo by remember(store) { mutableStateOf(store.read()) }
    var opened by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            opened = true
            if (store.replace(uri)) {
                photo = uri
                error = null
            } else error = "Не удалось сохранить доступ. Выберите фото из памяти телефона."
        }
    }
    fun choose() {
        try {
            picker.launch(arrayOf("image/*"))
        } catch (_: android.content.ActivityNotFoundException) {
            opened = true
            error = "На телефоне нет приложения для выбора файлов."
        }
    }
    IconButton(onClick = { if (photo == null) choose() else opened = true }) {
        if (photo == null) Icon(Icons.Filled.AddAPhoto, "Добавить фото", tint = Palette.Geo)
        else Icon(Icons.Filled.Photo, "Фото похода", tint = Palette.Geo)
    }
    if (!opened) return
    val current = photo
    var detach by rememberSaveable { mutableStateOf(false) }
    fun close() { opened = false; error = null }
    if (detach) {
        AlertDialog(
            onDismissRequest = { detach = false },
            title = { Text("Убрать фото из похода?") },
            text = { Text(if (store.isImported(current)) "Фотография из копии будет удалена с телефона." else "Исходный файл останется на месте.") },
            confirmButton = {
                TextButton(onClick = {
                    store.replace(null)
                    photo = null
                    close()
                }) { Text("Убрать", color = Palette.BadText) }
            },
            dismissButton = { TextButton(onClick = { detach = false }) { Text("Отмена") } },
        )
        return
    }
    val preview by produceState<android.graphics.Bitmap?>(null, current) {
        value = null
        if (current != null && Build.VERSION.SDK_INT >= 29) {
            value = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.loadThumbnail(current, Size(768, 768), null)
                } catch (_: Exception) {
                    null // Older providers may have no thumbnail. Keep the system viewer available.
                }
            }
        }
    }
    AlertDialog(
        onDismissRequest = { close() },
        title = { Text("Фото похода") },
        text = {
            Column {
                preview?.let {
                    Image(it.asImageBitmap(), "Снимок", Modifier.fillMaxWidth().height(160.dp))
                }
                error?.let { Text(it, color = Palette.Warn) }
                if (current != null) {
                    TextButton(onClick = {
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(current, "image/*")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            })
                        } catch (_: RuntimeException) {
                            error = "Фото недоступно или нет приложения для просмотра."
                        }
                    }) { Text(if (store.isImported(current)) "Открыть фото" else "Открыть оригинал") }
                    TextButton(onClick = { detach = true }) { Text("Убрать фото", color = Palette.BadText) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { choose() }) { Text(if (current == null) "Выбрать" else "Заменить") } },
        dismissButton = { TextButton(onClick = { close() }) { Text("Закрыть") } },
    )
}
