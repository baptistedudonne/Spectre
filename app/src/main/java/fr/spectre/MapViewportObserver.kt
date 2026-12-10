package fr.spectre

import android.view.View
import fr.spectre.data.Coordinates
import fr.spectre.data.MapViewport
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.views.MapView

/** Emits the final bounds after a burst of scroll, zoom or layout events. */
internal class MapViewportObserver(
    private val map: MapView,
    private val onViewport: (MapViewport) -> Unit
) : MapListener, View.OnLayoutChangeListener, AutoCloseable {
    private val publish = Runnable {
        if (map.width > 0 && map.height > 0) {
            val bounds = map.boundingBox
            val center = map.mapCenter
            onViewport(MapViewport(
                Coordinates(center.latitude, center.longitude),
                bounds.latSouth, bounds.lonWest, bounds.latNorth, bounds.lonEast
            ))
        }
    }

    init {
        map.addMapListener(this)
        map.addOnLayoutChangeListener(this)
        schedule()
    }

    private fun schedule(): Boolean {
        map.removeCallbacks(publish)
        map.postDelayed(publish, 450)
        return false
    }

    override fun onScroll(event: ScrollEvent?) = schedule()
    override fun onZoom(event: ZoomEvent?) = schedule()
    override fun onLayoutChange(
        view: View, left: Int, top: Int, right: Int, bottom: Int,
        oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int
    ) {
        schedule()
    }

    override fun close() {
        map.removeCallbacks(publish)
        map.removeOnLayoutChangeListener(this)
        map.removeMapListener(this)
    }
}
