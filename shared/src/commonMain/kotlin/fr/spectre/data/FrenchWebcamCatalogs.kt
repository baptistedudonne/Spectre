package fr.spectre.data

import kotlinx.serialization.json.*

internal const val ORLEANS_EXPORT =
    "https://data.orleans-metropole.fr/api/explore/v2.1/catalog/datasets/om-webcam-dispositif/exports/json"

internal const val LOIRE_DATASET = "https://data.loire-atlantique.fr/api/explore/v2.1/catalog/datasets/" +
    "224400028_webcams-du-pont-de-saint-nazaire-et-des-bacs-de-loire-rt"

private const val LOIRE_PAGE = "https://data.loire-atlantique.fr/explore/dataset/" +
    "224400028_webcams-du-pont-de-saint-nazaire-et-des-bacs-de-loire-rt/"

internal fun parseOrleansWebcams(text: String): List<PublicWebcam> =
    Json.parseToJsonElement(text).jsonArray.mapNotNull { item ->
        val entry = item.jsonObject
        val point = entry.obj("geo_point_webcam") ?: return@mapNotNull null
        val position = coordinates(point.text("lat")?.toDoubleOrNull(), point.text("lon")?.toDoubleOrNull())
            ?: return@mapNotNull null
        val page = entry.text("url_webcam")?.takeIf {
            it.startsWith("https://www.skaping.com/orleans/") || it.startsWith("https://www.orleans-metropole.fr/")
        } ?: return@mapNotNull null
        PublicWebcam(
            entry.text("id_webcam") ?: return@mapNotNull null,
            entry.text("nom_webcam") ?: return@mapNotNull null,
            position, WebcamProvider.Orleans, listOf("Ville"),
            pageUrl = page, note = "Le lecteur est disponible chez le diffuseur."
        )
    }

private data class Crossing(val name: String, val location: Coordinates)

// Repères des ouvrages et franchissements, pas des mâts des caméras.
private val crossings = mapOf(
    "psn.jpg" to Crossing("Pont de Saint-Nazaire", Coordinates(47.280, -2.175)),
    "indre1.jpg" to Crossing("Bac de Loire · Basse-Indre – Indret · Vue 1", Coordinates(47.206, -1.675)),
    "indre2.jpg" to Crossing("Bac de Loire · Basse-Indre – Indret · Vue 2", Coordinates(47.203, -1.673)),
    "coueron1.jpg" to Crossing("Bac de Loire · Couëron – Le Pellerin · Vue 1", Coordinates(47.213, -1.750)),
    "coueron2.jpg" to Crossing("Bac de Loire · Couëron – Le Pellerin · Vue 2", Coordinates(47.202, -1.755))
)

internal fun parseLoireWebcams(text: String): List<PublicWebcam> =
    Json.parseToJsonElement(text).jsonArray.mapNotNull { item ->
        val file = item.jsonObject.obj("file") ?: return@mapNotNull null
        val id = file.text("filename") ?: return@mapNotNull null
        val crossing = crossings[id] ?: return@mapNotNull null
        val image = file.text("url")?.takeIf { it.startsWith("$LOIRE_DATASET/files/") } ?: return@mapNotNull null
        PublicWebcam(
            id, crossing.name, crossing.location, WebcamProvider.LoireAtlantique, listOf("Trafic"),
            imageUrl = image, pageUrl = LOIRE_PAGE,
            note = "Le repère situe le franchissement. Le catalogue ne publie pas les coordonnées du mât."
        )
    }

internal fun parseSkiWebcams(text: String): List<PublicWebcam> =
    Json.parseToJsonElement(text).jsonObject.getValue("stations").jsonArray.mapNotNull { item ->
        val entry = item.jsonObject
        val count = entry["webcams"]?.jsonPrimitive?.intOrNull?.takeIf { it > 0 } ?: return@mapNotNull null
        val point = entry.obj("geo") ?: return@mapNotNull null
        val position = coordinates(point.text("lat")?.toDoubleOrNull(), point.text("lng")?.toDoubleOrNull())
            ?: return@mapNotNull null
        val page = entry.text("url")?.takeIf { it.startsWith("https://skiradar.fr/stations/") }
            ?: return@mapNotNull null
        PublicWebcam(
            entry.text("id") ?: return@mapNotNull null,
            entry.text("name") ?: return@mapNotNull null,
            position, WebcamProvider.SkiRadar, listOf("Montagne"),
            pageUrl = "${page.substringBefore('#')}#webcams",
            note = "$count vue(s) référencée(s). Le repère indique la station."
        )
    }
