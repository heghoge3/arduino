package com.vabugeode.app.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.CancellationException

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

    // Use the same ownership and reference rules as replace(null).
    fun removalEffect(uri: Uri): PhotoRemoval = when {
        !isImported(uri) -> PhotoRemoval.EXTERNAL
        prefs.all.any { (other, value) -> other != key && value == uri.toString() } -> PhotoRemoval.SHARED
        else -> PhotoRemoval.LAST_COPY
    }

    fun replace(uri: Uri?): Boolean = change(read(), uri) == PhotoChange.SAVED

    fun change(expected: Uri?, uri: Uri?, active: () -> Boolean = { true }): PhotoChange {
        if (read() != expected) return PhotoChange.CHANGED
        if (uri == expected) return PhotoChange.SAVED
        if (uri != null) {
            if (uri.scheme != "content" || uri.authority.isNullOrEmpty() || uri.authority == "$contextPackage.files")
                return PhotoChange.UNREADABLE
            // A persistable URI grant does not guarantee that the document is a readable image.
            val thumbnail = resolver.decodeJournalSample(uri) ?: return PhotoChange.UNREADABLE
            thumbnail.recycle()
        }
        return synchronized(changes) {
            if (!active() || read() != expected) return@synchronized PhotoChange.CHANGED
            val held = if (uri != null) {
                try {
                    val previous = resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
                    resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    previous
                } catch (_: RuntimeException) {
                    return@synchronized PhotoChange.ACCESS
                }
            } else false

            if (!prefs.commitJournalValue(key, expected?.toString(), uri?.toString())) {
                if (uri != null && !held && uri.toString() !in prefs.all.values) release(uri)
                return@synchronized PhotoChange.STORAGE
            }
            if (expected != null && expected.toString() !in prefs.all.values) {
                if (isImported(expected)) runCatching { resolver.delete(expected, null, null) }
                else release(expected)
            }
            PhotoChange.SAVED
        }
    }

    private fun release(uri: Uri) {
        try {
            resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: RuntimeException) {
            // The provider may already have revoked its grant.
        }
    }

    fun settled() = synchronized(changes) { read() }

    private companion object { val changes = Any() }
}

internal enum class PhotoChange(val warning: String?) {
    SAVED(null),
    UNREADABLE("Не удалось открыть выбранное фото. Прежнее фото сохранено."),
    ACCESS("Не удалось сохранить доступ. Выберите фото из памяти телефона."),
    STORAGE("Не удалось сохранить изменение. Проверьте свободное место."),
    CHANGED("Фото уже изменилось. Откройте его снова."),
}

@Composable
internal fun JournalPhotoButton(store: JournalPhoto, current: Uri, onChanged: (Uri?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var opened by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var pending by rememberSaveable { mutableStateOf<Uri?>(null) }
    var changing by remember { mutableStateOf(false) }
    LaunchedEffect(store) {
        // A previous instance of this screen may have finished writing during rotation.
        val actual = withContext(Dispatchers.IO) { store.settled() }
        if (!changing && actual != current) onChanged(actual)
    }
    fun update(expected: Uri, uri: Uri?) {
        if (changing) return
        changing = true
        error = null
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val change = store.change(expected, uri) { isActive }
                    if (change == PhotoChange.SAVED) com.vabugeode.app.backup.HikeBackups.schedule(context)
                    change
                }
                error = result.warning
                if (result == PhotoChange.SAVED) {
                    if (uri == null) opened = false
                    onChanged(uri)
                } else if (result == PhotoChange.CHANGED) onChanged(store.read())
            } finally {
                changing = false
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val expected = pending
        pending = null
        if (uri != null && expected != null) {
            opened = true
            update(expected, uri)
        }
    }
    fun choose() {
        try {
            pending = current
            picker.launch(arrayOf("image/*"))
        } catch (_: RuntimeException) {
            pending = null
            opened = true
            error = "На телефоне нет приложения для выбора файлов."
        }
    }
    IconButton(onClick = { opened = true }) {
        Icon(Icons.Filled.Photo, "Фото похода", tint = Palette.Geo)
    }
    if (!opened) return
    // Restored state may outlive the photo link. Confirm only the image that was shown.
    var confirmPhoto by rememberSaveable(current) { mutableStateOf<Uri?>(null) }
    var replaceLast by rememberSaveable(current) { mutableStateOf(false) }
    fun confirm(replace: Boolean) {
        replaceLast = replace
        confirmPhoto = current
    }
    var copying by remember { mutableStateOf(false) }
    fun close() { opened = false; error = null }
    val confirming = confirmPhoto == current
    // Keep an imported preview only while its own dialog is open. An external gallery
    // can change bytes under the same URI, so it gets a fresh read on return.
    val externalConfirmation = confirming && !store.isImported(current)
    var preview by remember(current, externalConfirmation) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var metadata by remember(current, externalConfirmation) { mutableStateOf<JournalExif?>(null) }
    var previewFailed by remember(current, externalConfirmation) { mutableStateOf(false) }
    if (confirming) {
        fun cancel() { confirmPhoto = null; replaceLast = false }
        AlertDialog(
            onDismissRequest = ::cancel,
            title = { Text(if (replaceLast) "Заменить единственную копию фото?" else "Убрать фото из похода?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    PhotoRemovalWarning(store, copying) { copying = it }
                }
            },
            confirmButton = {
                TextButton(enabled = !copying, onClick = {
                    if (replaceLast) {
                        cancel()
                        choose()
                    } else {
                        cancel()
                        update(current, null)
                    }
                }) { Text(if (replaceLast) "Выбрать другое" else "Убрать", color = Palette.BadText) }
            },
            dismissButton = { TextButton(onClick = ::cancel) { Text("Отмена") } },
        )
        return
    }
    LaunchedEffect(current) {
        if (preview != null) return@LaunchedEffect
        previewFailed = false
        val resolver = context.contentResolver
        val exif = withContext(Dispatchers.IO) { resolver.journalExif(current) }
        metadata = exif
        preview = withContext(Dispatchers.IO) {
            resolver.journalThumbnail(current, provider = !store.isImported(current), metadata = exif)
        }
        previewFailed = preview == null
    }
    // Read the latest state in the owner composition. The dialog has its own composition.
    val image = preview
    val details = metadata
    AlertDialog(
        onDismissRequest = { close() },
        title = { Text("Фото похода") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                image?.let {
                    Image(it.asImageBitmap(), "Снимок", Modifier.fillMaxWidth().height(160.dp))
                }
                if (previewFailed && error == null && !changing) {
                    Text("Не удалось показать фото", color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
                }
                if (details?.coordinates == true) PhotoLocationNotice()
                if (changing) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = Palette.Warn) }
                TextButton(enabled = details != null, onClick = {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(current, "image/*")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        })
                    } catch (_: RuntimeException) {
                        error = "Фото недоступно или нет приложения для просмотра."
                    }
                }) { Text(if (store.isImported(current)) "Открыть фото" else "Открыть оригинал") }
                TextButton(enabled = !changing, onClick = { confirm(replace = false) }) { Text("Убрать фото", color = Palette.BadText) }
            }
        },
        confirmButton = {
            TextButton(enabled = !changing, onClick = {
                if (store.removalEffect(current) == PhotoRemoval.LAST_COPY) confirm(replace = true)
                else choose()
            }) { Text("Заменить") }
        },
        dismissButton = { TextButton(onClick = { close() }) { Text("Закрыть") } },
    )
}


@Composable
private fun PhotoLocationNotice() {
    Text("В фото есть координаты.", color = Palette.Warn, style = MaterialTheme.typography.bodyMedium)
}

internal enum class PhotoRemoval { EXTERNAL, SHARED, LAST_COPY }

@Composable
internal fun PhotoRemovalWarning(store: JournalPhoto, copying: Boolean, onCopying: (Boolean) -> Unit) {
    val source = store.read() ?: return
    when (store.removalEffect(source)) {
        PhotoRemoval.EXTERNAL -> Text("Исходный файл фото останется на месте.", color = Palette.TextDim)
        PhotoRemoval.SHARED -> Text("Фото сохранится в других походах.", color = Palette.TextDim)
        PhotoRemoval.LAST_COPY -> {
            val resolver = LocalContext.current.contentResolver
            val mime = remember(source) {
                try { resolver.getType(source) } catch (_: RuntimeException) { null } ?: "application/octet-stream"
            }
            // The previous image's metadata must not enable export of a different image.
            var metadata by remember(source) { mutableStateOf<JournalExif?>(null) }
            LaunchedEffect(source) {
                metadata = withContext(Dispatchers.IO) { resolver.journalExif(source) }
            }
            val scope = rememberCoroutineScope()
            // The saveable state can be restored after the hike has received a new photo.
            var resultPhoto by rememberSaveable(source) { mutableStateOf<Uri?>(null) }
            var saved by rememberSaveable(source) { mutableStateOf(false) }
            fun report(success: Boolean) {
                resultPhoto = source
                saved = success
            }
            var pending by rememberSaveable { mutableStateOf<Uri?>(null) }
            val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) { destination ->
                val expected = pending
                pending = null
                if (destination == null) return@rememberLauncherForActivityResult
                // The picker can outlive this screen. Never export a different photo on return.
                if (expected != source || expected != store.read() || destination.scheme != "content" ||
                    destination.authority.isNullOrEmpty() || destination.authority == source.authority) {
                    report(false)
                    return@rememberLauncherForActivityResult
                }
                onCopying(true)
                scope.launch {
                    try {
                        val success = withContext(Dispatchers.IO) {
                            checkNotNull(resolver.openInputStream(source)).use { input ->
                                checkNotNull(resolver.openOutputStream(destination)).use { output ->
                                    input.copyTo(output) > 0
                                }
                            }
                        }
                        report(success)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        report(false)
                    } finally {
                        onCopying(false)
                    }
                }
            }
            Column {
                Text("Фото из резервной копии удалится из приложения.", color = Palette.Warn)
                if (metadata?.coordinates == true) PhotoLocationNotice()
                when {
                    copying -> Text("Сохраняем фото…")
                    resultPhoto == source && saved -> Text("Отдельная копия сохранена", color = Palette.Good)
                    else -> {
                        if (resultPhoto == source && !saved) Text("Не удалось сохранить фото", color = Palette.BadText)
                        TextButton(enabled = metadata != null && pending == null, onClick = {
                            try {
                                pending = source
                                export.launch("Полимер.${source.lastPathSegment?.substringAfterLast('.') ?: "img"}")
                            } catch (_: RuntimeException) {
                                pending = null
                                report(false)
                            }
                        }) { Text("Сохранить фото") }
                    }
                }
            }
        }
    }
}
