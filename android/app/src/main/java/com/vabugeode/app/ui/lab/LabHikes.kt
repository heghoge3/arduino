package com.vabugeode.app.ui.lab

import android.app.Application
import com.vabugeode.app.data.SharedLinkPrefs
import com.vabugeode.app.data.Source
import java.time.LocalDate

/** The lab package owns its database, checkpoints and preferences. Nothing is imported from night. */
internal fun prepareLab(app: Application) {
    SharedLinkPrefs(app).source = Source.EMULATOR
    val day = LocalDate.now()
    val days = (0L..3L).joinToString(",") { "\"${day.plusDays(it)}\"" }
    val now = System.currentTimeMillis()
    app.getSharedPreferences("weather", 0).edit()
        .putString("json", """{"daily":{"time":[$days],"weather_code":[3,61,2,0],"temperature_2m_max":[8.5,4.2,6.0,8.1],"temperature_2m_min":[-1.4,-3.0,1.0,3.0],"precipitation_probability_max":[10,70,25,0],"wind_speed_10m_max":[4.0,7.5,5.5,2.0]}}""")
        .putLong("at", now).putLong("location_at", now)
        .putString("place", "Учебный прогноз").apply()
}

internal data class LabHike(val ago: Long, val duration: Int, val title: String)
internal val labHikes = listOf(
    LabHike(1, 202, "По берегу залива"), LabHike(3, 80, "Хвойная тропа"),
    LabHike(7, 136, "Песчаный мыс"), LabHike(10, 64, "Каменный ручей"),
    LabHike(14, 288, "До старого маяка"), LabHike(19, 173, "Две переправы"),
    LabHike(28, 94, "Выход за город"), LabHike(41, 52, "Тихая заводь"),
    LabHike(53, 246, "Вдоль реки"), LabHike(65, 98, "К озеру"),
    LabHike(87, 155, "Верхняя тропа"), LabHike(102, 113, "Сосновый бор"),
    LabHike(124, 219, "Дальний кордон"), LabHike(165, 266, "Вечер на острове"),
    LabHike(202, 48, "Ветер с Ладоги"), LabHike(244, 179, "За перевалом"),
    LabHike(280, 69, "Выше по течению"), LabHike(329, 117, "На север"),
)
