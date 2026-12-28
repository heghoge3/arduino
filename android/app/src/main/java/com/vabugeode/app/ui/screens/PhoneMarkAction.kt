package com.vabugeode.app.ui.screens

import android.Manifest
import android.location.Location
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.vabugeode.app.data.*
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.ceil

@Composable
internal fun PhoneMarkAction(
    label: String,
    save: (Double, Double, String) -> Boolean,
    locate: suspend () -> Location?,
) {
    val context = LocalContext.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var request by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Location?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (context.hasPreciseLocation()) request = true
        else error = "Для этой метки разрешите точное местоположение телефона."
    }
    LaunchedEffect(request, lifecycle) {
        if (lifecycle < Lifecycle.State.STARTED) {
            request = false
            result = null
        } else if (request && lifecycle == Lifecycle.State.RESUMED) {
            result = locate()
            if (result == null) error = "Нет точной позиции. Проверьте GPS телефона или выберите точку на карте."
            request = false
        }
    }
    CompactHikeButton(if (request) "Поиск GPS · отменить" else "Взять GPS телефона",
        if (request) Icons.Filled.Close else Icons.Filled.MyLocation, Palette.Geo, true, false,
        Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        error = null
        if (request) request = false
        else if (context.hasPreciseLocation()) request = true
        else permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
    }
    error?.let { Text(it, color = Palette.Warn, style = MaterialTheme.typography.bodyMedium) }
    result?.let { point ->
        AlertDialog(onDismissRequest = { result = null },
            title = { Text(label) },
            text = { Text("GPS телефона · ±${ceil(point.accuracy).toInt()} м\n" + Fmt.coord(point.latitude, point.longitude)) },
            confirmButton = { TextButton(onClick = {
                result = null
                if (!context.hasPreciseLocation() || !point.usableMark(0, SystemClock.elapsedRealtimeNanos()))
                    error = "Позиция устарела. Запросите GPS ещё раз."
                else if (!save(point.latitude, point.longitude, label)) error = "Проверьте связь и состояние похода."
            }) { Text("Сохранить на телефоне") } },
            dismissButton = { TextButton({ result = null }) { Text("Отмена") } })
    }
}
