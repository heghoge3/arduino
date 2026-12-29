package com.vabugeode.app.ui.screens

import androidx.compose.ui.graphics.toArgb
import com.vabugeode.app.data.RulerPoint
import com.vabugeode.app.data.rulerSegments
import com.vabugeode.app.ui.theme.Palette
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private const val LEGS = "polimer-ruler-legs"
private const val PINS = "polimer-ruler-pins"

private fun RulerPoint.geo() = Point.fromLngLat(lon, lat)

internal fun rulerLines(points: List<RulerPoint>) = FeatureCollection.fromFeatures(
    rulerSegments(points).map { (a, b) -> Feature.fromGeometry(LineString.fromLngLats(listOf(a.geo(), b.geo()))) }
)

internal fun updateRuler(style: Style, points: List<RulerPoint>) {
    if (!style.isFullyLoaded) return
    // Keep the normal map free of measurement sources and listeners until the first tap.
    if (style.getSource(LEGS) == null) {
        if (points.isEmpty()) return
        style.addSource(GeoJsonSource(LEGS))
        style.addSource(GeoJsonSource(PINS))
        style.addLayer(LineLayer("polimer-ruler-outline", LEGS).withProperties(
            lineWidth(5f), lineColor(Palette.Bg.toArgb()), lineCap(Property.LINE_CAP_ROUND)))
        style.addLayer(LineLayer("polimer-ruler-line", LEGS).withProperties(
            lineWidth(2.5f), lineColor(Palette.Warn.toArgb()), lineCap(Property.LINE_CAP_ROUND)))
        style.addLayer(CircleLayer("polimer-ruler-dots", PINS).withProperties(
            circleRadius(5f), circleColor(Palette.Bg.toArgb()),
            circleStrokeWidth(2.5f), circleStrokeColor(Palette.Warn.toArgb())))
    }
    style.getSourceAs<GeoJsonSource>(LEGS)?.setGeoJson(rulerLines(points))
    style.getSourceAs<GeoJsonSource>(PINS)?.setGeoJson(
        FeatureCollection.fromFeatures(points.map { Feature.fromGeometry(it.geo()) }))
}
