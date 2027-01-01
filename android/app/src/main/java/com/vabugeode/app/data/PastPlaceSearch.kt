package com.vabugeode.app.data

import com.vabugeode.app.model.Mark
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class PastPlace(val hike: PreviousHike, val mark: Mark)
internal data class PastPlaces(val places: List<PastPlace>, val incomplete: Boolean)
internal data class PastMatch(val place: PastPlace, val metres: Double?)

/** Only while the archive search is open. Never read a track or combine different devices. */
internal suspend fun loadPastPlaces(
    current: HikeGoalKey, sources: List<PreviousHike>, load: suspend (HikeGoalKey) -> List<Mark>,
): PastPlaces {
    val result = mutableListOf<PastPlace>()
    var incomplete = false
    for (hike in sources.distinctBy { it.hike }) {
        currentCoroutineContext().ensureActive()
        if (hike.hike <= 0L || hike.hike >= current.hike || hike.hike > Long.MAX_VALUE / 1000) continue
        val marks = try {
            load(HikeGoalKey(current.device, hike.hike))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            incomplete = true
            continue
        }
        for (mark in marks) if (mark.canNavigate) result += PastPlace(hike, mark)
    }
    return PastPlaces(result, incomplete)
}

internal fun GoalFix?.placeOrigin() = this?.takeIf { it.valid && (it.lat != 0.0 || it.lon != 0.0) }

private val separator = Regex("\\s+")
private fun String.foldPlace() = lowercase().replace('ё', 'е')

/** Snapshot the position when the user asks for distance order. Avoid moving a row under a finger. */
internal suspend fun PastPlaces.matches(query: String, from: GoalFix?): List<PastMatch> {
    val origin = from.placeOrigin()
    val words = query.trim().foldPlace().split(separator).filter(String::isNotEmpty)
    val context = currentCoroutineContext()
    val result = mutableListOf<PastMatch>()
    for (place in places) {
        context.ensureActive()
        val mark = place.mark
        if (words.isNotEmpty()) {
            val text = (place.hike.title + " " + mark.text + " " + mark.type.title).foldPlace()
            if (!words.all { it in text || it.removePrefix("№").removePrefix("#").toIntOrNull() == mark.id }) continue
        }
        val metres = origin?.let { distanceM(it.lat, it.lon, mark.lat!!, mark.lon!!) }
        result += PastMatch(place, metres)
    }
    result.sortWith(compareBy<PastMatch> { it.metres }.thenByDescending { it.place.hike.hike }
        .thenByDescending { it.place.mark.tsUtcMs })
    return result
}
