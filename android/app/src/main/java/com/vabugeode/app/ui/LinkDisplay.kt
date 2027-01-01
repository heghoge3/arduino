package com.vabugeode.app.ui

import androidx.compose.ui.graphics.Color
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.ui.theme.Palette

/** A log or track transfer confirms BLE traffic, but only a fresh STATUS confirms SD and recording. */
internal enum class LinkDisplay(val title: String, val lamp: Color?) {
    OFFLINE("Нет связи", null),
    CONNECTING("Подключение…", Palette.Warn),
    WAITING("Ожидаем данные", Palette.Warn),
    SYNCING("Синхронизация", Palette.Geo),
    LIVE("Подключено", Palette.Good),
}

internal fun linkDisplay(link: LinkState, fresh: Boolean, syncing: Boolean): LinkDisplay = when {
    link == LinkState.DISCONNECTED -> LinkDisplay.OFFLINE
    link == LinkState.CONNECTING -> LinkDisplay.CONNECTING
    syncing -> LinkDisplay.SYNCING
    !fresh -> LinkDisplay.WAITING
    else -> LinkDisplay.LIVE
}
