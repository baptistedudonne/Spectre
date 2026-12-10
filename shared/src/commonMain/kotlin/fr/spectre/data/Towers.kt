package fr.spectre.data

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import kotlin.math.*

data class Coordinates(val latitude: Double, val longitude: Double) {
    init { require(latitude in -90.0..90.0 && longitude in -180.0..180.0) }

    fun distanceTo(other: Coordinates): Double {
        val radians = PI / 180
        val lat = sin((other.latitude - latitude) * radians / 2)
        val lon = sin((other.longitude - longitude) * radians / 2)
        val a = lat * lat + cos(latitude * radians) * cos(other.latitude * radians) * lon * lon
        return 12_742_000 * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }
}

data class TowerSearch(
    val center: Coordinates,
    val radiusMeters: Int = 2000,
    val viewport: MapViewport? = null
) {
    init { require(radiusMeters in 100..100_000) }

    internal val geographicFilter: String
        get() = viewport?.polygonFilter() ?: "geofilter.distance=${center.latitude},${center.longitude},$radiusMeters"

    internal fun contains(point: Coordinates): Boolean =
        viewport?.contains(point) ?: (center.distanceTo(point) <= radiusMeters + 10)
}

data class MobileSystem(val operator: String?, val generation: String?, val status: String?)
data class Tower(val id: String, val position: Coordinates, val systems: Set<MobileSystem>)
data class TowerResults(val towers: List<Tower>, val partial: Boolean)
data class PlaceSuggestion(val label: String, val position: Coordinates)

interface TowerRepository {
    suspend fun nearby(search: TowerSearch, onPage: (TowerResults) -> Unit = {}): TowerResults
}

internal expect fun platformHttpClient(): HttpClient

class AnfrTowerRepository : TowerRepository {
    private val http = platformHttpClient()

    suspend fun suggestPlaces(query: String): List<PlaceSuggestion> = withTimeout(10_000) {
        val suggestions = searchPlaces(query)
        if (suggestions.isNotEmpty()) suggestions
        else {
            val normalizedQuery = query.foldAccents()
            if (normalizedQuery == query) emptyList() else searchPlaces(normalizedQuery)
        }
    }

    private suspend fun searchPlaces(query: String): List<PlaceSuggestion> {
        val response = Json.parseToJsonElement(
            http.get("https://data.geopf.fr/geocodage/search/") {
                parameter("q", query)
                parameter("limit", 5)
            }.bodyAsText()
        ).jsonObject

        return response["features"]?.jsonArray.orEmpty().mapNotNull { feature ->
            val objectValue = feature as? JsonObject ?: return@mapNotNull null
            val properties = objectValue["properties"] as? JsonObject ?: return@mapNotNull null
            val point = (objectValue["geometry"] as? JsonObject)
                ?.get("coordinates") as? JsonArray ?: return@mapNotNull null
            val longitude = (point.getOrNull(0) as? JsonPrimitive)?.doubleOrNull
                ?: return@mapNotNull null
            val latitude = (point.getOrNull(1) as? JsonPrimitive)?.doubleOrNull
                ?: return@mapNotNull null
            val label = (properties["label"] as? JsonPrimitive)?.contentOrNull
                ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return@mapNotNull null
            PlaceSuggestion(label, Coordinates(latitude, longitude))
        }
    }

    private fun String.foldAccents(): String = map { character ->
        when (character.lowercaseChar()) {
            'à', 'á', 'â', 'ã', 'ä', 'å' -> 'a'
            'ç' -> 'c'
            'è', 'é', 'ê', 'ë' -> 'e'
            'ì', 'í', 'î', 'ï' -> 'i'
            'ñ' -> 'n'
            'ò', 'ó', 'ô', 'õ', 'ö' -> 'o'
            'ù', 'ú', 'û', 'ü' -> 'u'
            'ý', 'ÿ' -> 'y'
            else -> character
        }
    }.joinToString("").replace("œ", "oe", ignoreCase = true).replace("æ", "ae", ignoreCase = true)

    override suspend fun nearby(search: TowerSearch, onPage: (TowerResults) -> Unit): TowerResults = withTimeout(45_000) {
        val grouped = linkedMapOf<String, Tower>()
        var offset = 0
        var total: Int
        var skipped = false
        do {
            val url = "https://data.anfr.fr/d4c/api/records/1.0/search/" +
                "dataset=observatoire_2g_3g_4g&${search.geographicFilter}" +
                "&rows=100&start=$offset"
            val page = Json.parseToJsonElement(http.get(url).bodyAsText()).jsonObject
            total = page.getValue("nhits").jsonPrimitive.int
            val records = page.getValue("records").jsonArray
            if (records.isEmpty()) break
            for (record in records) {
                val tower = parseTower(record.jsonObject)
                if (tower == null) {
                    skipped = true
                    continue
                }
                if (!search.contains(tower.position)) continue
                val existing = grouped[tower.id]
                grouped[tower.id] = if (existing == null) tower
                    else existing.copy(systems = existing.systems + tower.systems)
            }
            offset += records.size
            if (grouped.isNotEmpty() && offset < total) {
                onPage(TowerResults(grouped.values.sortedBy { search.center.distanceTo(it.position) }, true))
            }
        } while (offset < total && offset < 1000)
        check(grouped.isNotEmpty() || total == 0 || (!skipped && offset >= total)) { "Aucune ligne ANFR exploitable" }
        TowerResults(grouped.values.sortedBy { search.center.distanceTo(it.position) }, skipped || offset < total)
    }

    private fun parseTower(record: JsonObject): Tower? {
        val fields = record["fields"] as? JsonObject ?: return null
        fun field(name: String) = (fields[name] as? JsonPrimitive)?.contentOrNull
        val id = field("sup_id")?.takeIf { it.isNotBlank() } ?: return null
        val geometry = record["geometry"] as? JsonObject
        val geoJson = geometry?.get("coordinates") as? JsonArray
        val point = field("coordonnees")?.split(',')
        val lat = point?.getOrNull(0)?.trim()?.toDoubleOrNull()
            ?: (geoJson?.getOrNull(1) as? JsonPrimitive)?.doubleOrNull
        val lon = point?.getOrNull(1)?.trim()?.toDoubleOrNull()
            ?: (geoJson?.getOrNull(0) as? JsonPrimitive)?.doubleOrNull
        if (lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        val system = MobileSystem(field("adm_lb_nom"), field("generation"), field("statut"))
        return Tower(id, Coordinates(lat, lon), setOf(system))
    }
}
