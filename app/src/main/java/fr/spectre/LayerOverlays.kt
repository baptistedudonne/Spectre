package fr.spectre

import android.graphics.Color
import fr.spectre.data.*
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon

internal data class LayerContent(
    val areas: List<CoverageArea> = emptyList(),
    val quality: List<RadioObservation> = emptyList(),
    val exposure: List<RadioObservation> = emptyList(),
    val broadcasts: List<RadioObservation> = emptyList()
)

internal fun MapView.addRadioLayers(
    content: LayerContent,
    icon: (Int, Int) -> android.graphics.drawable.Drawable,
    show: (RadioObservation) -> Unit
) {
    content.areas.forEach { area ->
        val color = when (operatorKey(area.operator)) {
            "ORANGE" -> Color.rgb(181, 85, 0)
            "SFR" -> Color.rgb(180, 34, 69)
            "BOUYGUES TELECOM" -> Color.rgb(0, 100, 177)
            else -> Color.rgb(100, 62, 188)
        }
        overlays.add(Polygon(this).apply {
            points = area.rings.first().map { it.geoPoint }
            holes = area.rings.drop(1).map { ring -> ring.map { it.geoPoint } }
            fillPaint.color = Color.argb(55, Color.red(color), Color.green(color), Color.blue(color))
            outlinePaint.color = color
            outlinePaint.strokeWidth = 2f
            title = "${area.operator} · ${area.technology}"
            snippet = listOfNotNull(area.level, area.date, "Couverture déclarée · Arcep").joinToString(" · ")
        })
    }
    fun addPoints(observations: List<RadioObservation>, markerIcon: () -> android.graphics.drawable.Drawable?) {
        observations.forEach { observation ->
            overlays.add(Marker(this).apply {
                position = observation.position.geoPoint
                title = observation.title
                setIcon(markerIcon())
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                setOnMarkerClickListener { _, _ -> show(observation); true }
            })
        }
    }
    addPoints(content.quality) { icon(Color.rgb(105, 61, 190), 18) }
    addPoints(content.broadcasts) { context.getDrawable(R.drawable.map_marker_radio) }
    addPoints(content.exposure) { icon(Color.rgb(0, 125, 91), 18) }
}

private val Coordinates.geoPoint: GeoPoint get() = GeoPoint(latitude, longitude)

internal fun MapView.addWebcamMarkers(webcams: List<PublicWebcam>, select: (PublicWebcam) -> Unit) {
    webcams.forEach { webcam ->
        overlays.add(Marker(this).apply {
            position = webcam.position.geoPoint
            title = webcam.name
            setIcon(context.getDrawable(R.drawable.map_marker_webcam))
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            setOnMarkerClickListener { _, _ -> select(webcam); true }
        })
    }
}
