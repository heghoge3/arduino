package com.vabugeode.app.ui.screens

import com.vabugeode.app.model.CheckLevel
import com.vabugeode.app.model.DeviceInfo

/** STATUS may arrive either side of INFO. A failed capacity read encodes zero
 * on the wire, exactly like a genuinely full card. Only check 6 disambiguates it.
 * Leave the repository and the other self-checks untouched.
 */
internal fun DeviceInfo.withCardStatus(available: Boolean?): DeviceInfo {
    val sd = checks.firstOrNull { it.id == 6 } ?: return this
    if (available == null) return this
    val readFailed = sd.code == 9
    val updated = when {
        !available && !readFailed -> sd.copy(level = CheckLevel.ERROR, code = 9, detail = "Карта недоступна")
        available && readFailed -> sd.copy(level = CheckLevel.DEFERRED, detail = "Нет свежих данных о карте")
        else -> return this
    }
    return copy(sdTotalMb = 0, sdFreeMb = 0, checks = checks.map { if (it.id == 6) updated else it })
}
