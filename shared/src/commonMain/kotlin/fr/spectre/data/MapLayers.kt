package fr.spectre.data

data class RadioObservation(
    val position: Coordinates,
    val title: String,
    val result: String,
    val date: String?,
    val operator: String? = null,
    val source: String
)

data class CoverageArea(
    val operator: String,
    val level: String,
    val technology: String,
    val date: String?,
    val rings: List<List<Coordinates>>
) {
    fun contains(point: Coordinates): Boolean =
        rings.firstOrNull()?.containsPoint(point) == true &&
            rings.drop(1).none { it.containsPoint(point) }

    private fun List<Coordinates>.containsPoint(point: Coordinates): Boolean {
        var inside = false
        var previous = last()
        for (next in this) {
            if ((previous.latitude > point.latitude) != (next.latitude > point.latitude) &&
                point.longitude < (next.longitude - previous.longitude) *
                (point.latitude - previous.latitude) / (next.latitude - previous.latitude) + previous.longitude
            ) inside = !inside
            previous = next
        }
        return inside
    }
}
