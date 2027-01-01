package com.vabugeode.app.ui.screens

import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import java.util.Locale

private val mapNumber = Regex("""[+-]?\d{1,3}(?:\.\d{1,15})?""")
private val yandexPath = Regex("""/maps/(?:\d+/[a-zA-Z0-9_-]+/?)?""")
private val markerStyle = Regex("""pm[0-9a-z]{1,14}""")

/** Read a single explicit pin, never a map centre, route, place name or redirect.
 * Only parse the pasted text. This must also work in airplane mode. */
internal fun mapPointLink(text: String): Pair<Double, Double>? {
    if (text.length > 2048 || text.any { it.isISOControl() }) return null
    val uri = try { URI(text) } catch (_: URISyntaxException) { return null }
    if (!uri.scheme.equals("https", ignoreCase = true) || uri.host == null ||
        uri.rawAuthority != uri.host) return null
    val host = uri.host.lowercase(Locale.ROOT)
    val path = uri.rawPath
    val values = mutableMapOf<String, String>()
    for (field in (uri.rawQuery ?: return null).split('&')) {
        val key = URLDecoder.decode(field.substringBefore('='), "UTF-8")
        val value = URLDecoder.decode(field.substringAfter('=', ""), "UTF-8")
        if (value.isBlank() || values.put(key, value) != null) return null
    }
    fun only(vararg allowed: String) = values.keys.all { it in allowed }
    fun point(lat: String?, lon: String?): Pair<Double, Double>? {
        fun angle(s: String?, limit: Int): Double? {
            val value = s?.trim(' ') ?: return null
            return if (mapNumber.matches(value)) coordinate(value, limit) else null
        }
        val north = angle(lat, 90) ?: return null
        val east = angle(lon, 180) ?: return null
        return north to east
    }
    val fragment = uri.rawFragment
    if (host == "www.openstreetmap.org" || host == "openstreetmap.org") {
        if (path !in listOf("", "/") || !only("mlat", "mlon", "zoom", "layers")) return null
        if (fragment != null && !fragment.startsWith("map=")) return null
        return point(values["mlat"], values["mlon"])
    }
    if (fragment != null) return null
    if (host in listOf("yandex.ru", "yandex.com", "yandex.kz", "yandex.by") && yandexPath.matches(path)) {
        if (!only("pt", "whatshere[point]", "whatshere[zoom]", "ll", "z", "l", "source",
                "utm_source", "utm_medium", "utm_campaign")) return null
        val pin = values["pt"]
        val here = values["whatshere[point]"]
        if ((pin == null) == (here == null)) return null
        val fields = (pin ?: here ?: return null).split(',')
        if (fields.size != 2 && !(pin != null && fields.size == 3 && markerStyle.matches(fields[2]))) return null
        // Yandex specifies longitude before latitude. ll is the viewport.
        return point(fields[1], fields[0])
    }
    if (host !in listOf("maps.google.com", "www.google.com", "google.com")) return null
    val query = when {
        path in listOf("/maps/search/", "/maps/search") &&
            values["api"] == "1" && only("api", "query") -> values["query"]
        (path in listOf("/maps", "/maps/") || host == "maps.google.com" && path in listOf("", "/")) &&
            only("q", "z") -> values["q"]
        else -> null
    } ?: return null
    val fields = query.split(',')
    return if (fields.size == 2) point(fields[0], fields[1]) else null
}
