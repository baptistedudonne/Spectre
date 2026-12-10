package fr.spectre.data

import kotlin.math.*

data class MapViewport(
    val center: Coordinates,
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double
) {
    fun contains(point: Coordinates): Boolean =
        point.latitude in south..north &&
            if (west <= east) point.longitude in west..east
            else point.longitude >= west || point.longitude <= east

    fun toAnfrSearch(): TowerSearch? {
        val widthDegrees = if (east >= west) east - west else east + 360 - west
        if (widthDegrees <= 0 || north <= south) return null
        val widthKm = widthDegrees * 111.2 * cos(center.latitude * PI / 180)
        val heightKm = (north - south) * 111.2
        if (max(widthKm, heightKm) > 100) return null
        val radius = ceil(hypot(widthKm, heightKm) * 550).toInt().coerceIn(100, 100_000)
        return TowerSearch(center, radius, this)
    }

    internal fun polygonFilter(): String? {
        if (west > east) return null
        return "geofilter.polygon=($south,$west),($north,$west),($north,$east),($south,$east),($south,$west)"
    }
}
