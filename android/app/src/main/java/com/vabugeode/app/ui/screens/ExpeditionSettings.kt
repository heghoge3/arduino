package com.vabugeode.app.ui.screens

import androidx.compose.runtime.Composable
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.components.Panel

@Composable
internal fun ExpeditionSettings(vm: AppViewModel) {
    CampClockButton(vm)
    GlassSettings()
    PocketSettings(vm)
    CueSettings()
    Panel(title = "Журнал путешествий") {
        JournalSettings()
        PatchSwitch()
    }
}
