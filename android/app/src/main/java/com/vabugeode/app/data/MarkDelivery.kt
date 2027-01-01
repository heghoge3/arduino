package com.vabugeode.app.data

/** A displayed form is valid for just one device connection and one hike revision. */
internal data class MarkDestination(val generation: Long, val startMs: Long?, val revision: Long?)

internal enum class MarkDelivery(val message: String?, val blocked: Boolean = false) {
    IDLE(null),
    PENDING("Ждём ответ устройства…", blocked = true),
    ACCEPTED("Устройство приняло метку", blocked = true),
    INVALID("Проверьте подпись метки"),
    NOT_SENT("Метка не отправлена. Проверьте связь и состояние похода."),
    BUSY("Сохранение не подтверждено. Перед повтором проверьте список меток, запись и карту SD."),
    REJECTED("Устройство отклонило метку"),
    UNKNOWN("Нет подтверждения. Проверьте список меток и переподключитесь. Автоповтора нет.", blocked = true),
    AWAITING_ROW("Прибор принял метку, но она ещё не пришла. Переподключитесь для синхронизации, не повторяйте отправку."),
    CHECK_LIST("Нет подтверждения. Проверьте список меток перед повтором."),
}
