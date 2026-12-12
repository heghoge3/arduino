package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.roundToInt

@Composable
fun CompassPanel(vm: AppViewModel) {
    val settings by vm.pdrSettings.collectAsStateWithLifecycle()
    val nav by vm.repo.navigationState.collectAsStateWithLifecycle()
    var advanced by rememberSaveable { mutableStateOf(false) }
    var stride by rememberSaveable(settings) { mutableStateOf((settings.strideCm / 100.0).toString()) }
    val strideM = stride.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.30..1.50 }
    Panel(accent = Palette.Pdr) {
        SectionLabel("GPS и шаги", color = Palette.Pdr)
        Spacer(Modifier.height(6.dp))
        Text(
            "Без GPS прибор оценивает путь по шагам. Пунктир соединяет известные позиции и не показывает повороты.",
            color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium,
        )
        if (nav != null && nav != 19) Text("Для этого режима нужна прошивка 0.1.16 или новее.", color = Palette.Pdr)
        TextButton(onClick={advanced=!advanced}) { Text(if(advanced) "Скрыть дополнительные настройки" else "Дополнительные настройки") }
        if (advanced) {
            Text(
                "В экономном режиме гироскоп и компас выключены. Шаги считаются в любом положении прибора.",
                color = Palette.TextDim, style = MaterialTheme.typography.labelMedium,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value=stride,onValueChange={stride=it},label={Text("Длина одного шага, м (0,30–1,50)")},
                keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),singleLine=true,isError=strideM==null,modifier=Modifier.fillMaxWidth())
            OutlinedButton(enabled=strideM!=null,onClick={vm.setPdrSettings((strideM!!*100).roundToInt(),settings.headingOffset10,settings.inverted)}) { Text("Сохранить длину шага") }
            Text("Телефон передаст длину шага при подключении.",color=Palette.TextDim,style=MaterialTheme.typography.labelMedium)
        }
    }
}
