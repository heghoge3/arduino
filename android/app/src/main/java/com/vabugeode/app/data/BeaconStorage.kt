package com.vabugeode.app.data

import android.content.Context
import com.vabugeode.app.log.AppLog
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.store.StoreDao
import com.vabugeode.app.store.saveBeacon
import com.vabugeode.app.transport.FoundGadget
import kotlinx.coroutines.CancellationException

/** Последняя известная позиция телефона без запроса нового замера GPS. */
internal suspend fun StoreDao.rememberBeacon(context: Context, gadget: FoundGadget) {
    try {
        val pos = PhoneLocation.last(context, maxAgeMs = 5 * 60_000)
        saveBeacon(gadget.id, Codec.encodeBeacon(gadget.beacon), gadget.seenAtMs, pos?.lat, pos?.lon, pos?.accuracyM)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Ошибка записи отдельного маячка не должна прерывать поиск и работу приложения.
        AppLog.w("WATCH", "не удалось сохранить маячок: ${e.javaClass.simpleName}")
    }
}
