package com.vabugeode.app.ota

import com.vabugeode.app.protocol.OtaStatus
import com.vabugeode.app.protocol.OtaWire.hex

/** Read-only interpretation of the existing V2 QUERY. Never authorizes a transfer. */
internal data class StartupCheck(
    val message: String,
    val installed: String,
    val recorded: String,
    val code: String,
    val recheck: Boolean,
)

internal fun OtaStatus.startupCheck(): StartupCheck? {
    if (!supported || !commissioned || confirmed || phase !in listOf(0, 4, 5)) return null

    // In 0.1.64 a verified, saved transaction is exposed in pendingHash even after
    // a USB upload. Another slot can legitimately have a different hash (phase 5).
    val readImage = imageSize in 1..slotSize && imageHash.any { it != 0.toByte() }
    val hasRecord = operation != 0L && targetRelease in 1L..0xffffffL &&
        pendingHash.any { it != 0.toByte() }
    val mismatch = phase == 0 && readImage && hasRecord && !imageHash.contentEquals(pendingHash)
    val switchedOn = flags and 16 != 0
    val message = when {
        !switchedOn -> "Для проверки переведите ползунок в ON."
        !readImage -> "Прибор не подтвердил чтение прошивки. Нужна проверка по USB."
        phase == 5 -> "Запуск не подтверждён. Прибор сообщил об ошибке OTA."
        mismatch -> "Прошивка отличается от сохранённой записи OTA. Такое бывает после прошивки по USB."
        hasRecord && imageHash.contentEquals(pendingHash) ->
            "Прошивка совпадает с записью OTA. Прибор пока не подтвердил запуск."
        else -> "Прибор пока не подтвердил запуск. OTA включена."
    }
    fun ByteArray.shortId() = take(4).toByteArray().hex()
    val recordedVersion = "${targetRelease shr 16}.${(targetRelease shr 8) and 255}.${targetRelease and 255}"
    return StartupCheck(
        message,
        if (readImage) "$version · ${imageHash.shortId()}" else "$version · нет данных",
        if (hasRecord) "$recordedVersion · ${pendingHash.shortId()}" else "нет данных",
        "$phase / $bootState / $flags / $imageSize",
        phase == 0 && switchedOn && readImage && !mismatch,
    )
}
