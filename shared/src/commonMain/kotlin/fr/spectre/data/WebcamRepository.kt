package fr.spectre.data

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*

enum class WebcamProvider(val label: String) {
    Lyon("Métropole de Lyon · Criter"),
    Orleans("Orléans Métropole"),
    LoireAtlantique("Département de Loire-Atlantique"),
    SkiRadar("SkiRadar.fr"),
    Windy("Windy.com")
}

data class PublicWebcam(
    val id: String,
    val name: String,
    val position: Coordinates,
    val provider: WebcamProvider,
    val categories: List<String>,
    val updatedAt: String? = null,
    val imageUrl: String? = null,
    val liveUrl: String? = null,
    val timelapseUrl: String? = null,
    val pageUrl: String,
    val note: String? = null
)

data class WebcamPage(val webcams: List<PublicWebcam>, val partial: Boolean)

class WebcamRepository {
    private val http = platformHttpClient()

    suspend fun catalog(provider: WebcamProvider): List<PublicWebcam> = when (provider) {
        WebcamProvider.Lyon -> lyon()
        WebcamProvider.Orleans -> withTimeout(12_000) {
            parseOrleansWebcams(http.get(ORLEANS_EXPORT).bodyAsText())
        }
        WebcamProvider.LoireAtlantique -> withTimeout(12_000) {
            parseLoireWebcams(http.get("$LOIRE_DATASET/exports/json").bodyAsText())
        }
        WebcamProvider.SkiRadar -> withTimeout(20_000) {
            parseSkiWebcams(http.get("https://api.skiradar.fr/api/v1/geo-feed") {
                parameter("niche", "montagne")
                parameter("limit", 500)
            }.bodyAsText())
        }
        WebcamProvider.Windy -> error("Windy requiert une zone visible et une clé.")
    }

    suspend fun lyon(): List<PublicWebcam> = withTimeout(12_000) {
        val response = http.get(
            "https://data.grandlyon.com/geoserver/ogc/features/v1/collections/" +
                "metropole-de-lyon:pvo_patrimoine_voirie.pvocameracriter/items"
        ) {
            parameter("limit", 100)
            parameter("f", "application/geo+json")
        }
        parseLyonWebcams(response.bodyAsText())
    }

    suspend fun windy(viewport: MapViewport, apiKey: String): WebcamPage = withTimeout(12_000) {
        val response = http.get("$WINDY/webcams") {
            header("x-windy-api-key", apiKey)
            parameter("bbox", "${viewport.north},${viewport.east},${viewport.south},${viewport.west}")
            parameter("include", "categories,location,urls")
            parameter("limit", 50)
            parameter("lang", "fr")
        }
        val payload = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        val entries = payload.getValue("webcams").jsonArray
        val webcams = entries.mapNotNull { parseWindy(it.jsonObject) }.filter { viewport.contains(it.position) }
        WebcamPage(webcams, (payload["total"]?.jsonPrimitive?.intOrNull ?: entries.size) > entries.size)
    }

    suspend fun windyDetail(id: String, apiKey: String): PublicWebcam? = withTimeout(12_000) {
        require(id.all(Char::isDigit) && id.isNotEmpty())
        val response = http.get("$WINDY/webcams/$id") {
            header("x-windy-api-key", apiKey)
            parameter("include", "categories,location,urls,images,player")
            parameter("lang", "fr")
        }
        parseWindy(Json.parseToJsonElement(response.bodyAsText()).jsonObject)
    }
}

internal fun parseLyonWebcams(text: String): List<PublicWebcam> =
    Json.parseToJsonElement(text).jsonObject.getValue("features").jsonArray.mapNotNull { feature ->
        val entry = feature.jsonObject
        val properties = entry.obj("properties") ?: return@mapNotNull null
        val position = entry.obj("geometry")?.get("coordinates") as? JsonArray ?: return@mapNotNull null
        val coordinates = coordinates(
            position.getOrNull(1)?.jsonPrimitive?.doubleOrNull,
            position.getOrNull(0)?.jsonPrimitive?.doubleOrNull
        ) ?: return@mapNotNull null
        val image = properties.text("url")?.takeIf {
            it.startsWith("https://download.data.grandlyon.com/files/rdata/pvo_patrimoine_voirie.pvocameracriter/")
        } ?: return@mapNotNull null
        val name = listOfNotNull(properties.text("nom"), properties.text("libellelong"))
            .distinct().joinToString(" · ").ifBlank { "Webcam de trafic" }
        PublicWebcam(
            entry.text("id") ?: return@mapNotNull null, name, coordinates, WebcamProvider.Lyon,
            listOf("Trafic"), properties.text("last_update"), imageUrl = image, pageUrl = image
        )
    }

private fun parseWindy(entry: JsonObject): PublicWebcam? {
    if (entry.text("status")?.let { it != "active" } == true) return null
    val id = entry.text("webcamId")?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null
    val location = entry.obj("location") ?: return null
    val position = coordinates(location.text("latitude")?.toDoubleOrNull(),
        location.text("longitude")?.toDoubleOrNull()) ?: return null
    val player = entry.obj("player")
    val name = entry.text("title") ?: location.text("city") ?: "Webcam"
    val categories = (entry["categories"] as? JsonArray).orEmpty().mapNotNull {
        (it as? JsonObject)?.text("name")
    }.ifEmpty { listOf("Autres") }
    val images = entry.obj("images")?.obj("current")
    return PublicWebcam(
        id, name, position, WebcamProvider.Windy, categories, entry.text("lastUpdatedOn"),
        imageUrl = images?.text("full") ?: images?.text("preview") ?: images?.text("thumbnail") ?: images?.text("icon"),
        liveUrl = player?.text("live"), timelapseUrl = player?.text("day"),
        pageUrl = entry.obj("urls")?.text("detail") ?: "https://www.windy.com/webcams/$id"
    )
}

internal fun JsonObject.obj(key: String) = this[key] as? JsonObject
internal fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
internal fun coordinates(lat: Double?, lon: Double?): Coordinates? =
    if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) Coordinates(lat, lon) else null

private const val WINDY = "https://api.windy.com/webcams/api/v3"
