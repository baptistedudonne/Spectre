package fr.spectre.data

import kotlinx.serialization.json.*

/** Reads a regional WGS84 GeoJSON export of the Arcep coverage polygons. */
fun parseArcepCoverage(text: String): List<CoverageArea> {
    val features = Json.parseToJsonElement(text).jsonObject.getValue("features").jsonArray
    return features.flatMap { value ->
        val feature = value.jsonObject
        val properties = feature["properties"] as? JsonObject ?: return@flatMap emptyList()
        fun field(vararg names: String) = names.firstNotNullOfOrNull { name ->
            (properties[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
        }
        val operator = field("operator", "operateur", "nom_operateur", "nom_op") ?: return@flatMap emptyList()
        val level = when (val code = field("niveau", "level")) {
            "TBC" -> "Très bonne couverture"
            "BC" -> "Bonne couverture"
            "CL" -> "Couverture limitée"
            else -> code ?: "Couverture déclarée, niveau non précisé"
        }
        val geometry = feature["geometry"] as? JsonObject ?: return@flatMap emptyList()
        val coordinates = geometry["coordinates"] as? JsonArray ?: return@flatMap emptyList()
        val polygons = when (geometry["type"]?.jsonPrimitive?.content) {
            "Polygon" -> listOf(coordinates)
            "MultiPolygon" -> coordinates.map { it.jsonArray }
            else -> emptyList()
        }
        polygons.mapNotNull { polygon ->
            val rings = polygon.map { ring ->
                ring.jsonArray.mapNotNull { vertex ->
                    val pair = vertex.jsonArray
                    coordinatesOrNull(pair.getOrNull(1)?.jsonPrimitive?.content, pair.getOrNull(0)?.jsonPrimitive?.content)
                }
            }
            if (rings.isEmpty() || rings.any { it.size < 4 }) null else CoverageArea(
                operator, level, listOfNotNull(field("technologie", "technology", "techno"), field("usage")).joinToString(" ")
                    .ifBlank { "Technologie non renseignée" },
                field("date", "date_reference", "trimestre"), rings
            )
        }
    }.also { require(it.isNotEmpty()) { "Aucun polygone Arcep WGS84 avec opérateur." } }
}

/** Reads the official Arcep semicolon-delimited QoS format (2022 and later). */
fun parseArcepQuality(lines: Sequence<String>): List<RadioObservation> {
    val rows = lines.iterator()
    require(rows.hasNext()) { "Le fichier de mesures est vide." }
    val header = splitCsv(rows.next().removePrefix("\uFEFF")).map { it.trim().lowercase() }
    val columns = header.withIndex().associate { it.value to it.index }
    require(listOf("latitude_start", "longitude_start", "operator", "protocole").all { it in columns }) {
        "Le CSV doit contenir latitude_start, longitude_start, operator et protocole."
    }
    return rows.asSequence().mapNotNull { line ->
        val values = splitCsv(line)
        fun field(name: String) = columns[name]?.let(values::getOrNull)?.trim()
            ?.takeIf { it.isNotEmpty() && !it.equals("null", true) }
        val position = coordinatesOrNull(field("latitude_start"), field("longitude_start")) ?: return@mapNotNull null
        val operator = field("operator") ?: return@mapNotNull null
        val type = field("protocole") ?: return@mapNotNull null
        val result = buildList {
            field("bitrate_dl")?.let { add("↓ $it Mbit/s") }
            field("bitrate_ul")?.let { add("↑ $it Mbit/s") }
            field("result")?.let(::add)
            field("ping_result")?.let { add(if (it == "1") "Ping réussi" else "Ping échoué") }
            field("mos_average")?.let { add("Qualité d’appel $it/5") }
        }.joinToString(" · ").ifBlank { "Résultat non renseigné" }
        RadioObservation(position, type, result, field("date_time_start") ?: field("date_start"), operator, "Arcep")
    }.toList().also { require(it.isNotEmpty()) { "Aucune mesure Arcep géolocalisée dans le CSV." } }
}

private fun coordinatesOrNull(latitude: String?, longitude: String?): Coordinates? {
    val lat = latitude?.replace(',', '.')?.toDoubleOrNull() ?: return null
    val lon = longitude?.replace(',', '.')?.toDoubleOrNull() ?: return null
    return if (lat in -90.0..90.0 && lon in -180.0..180.0) Coordinates(lat, lon) else null
}

private fun splitCsv(line: String): List<String> = buildList {
    val value = StringBuilder()
    var quoted = false
    var index = 0
    while (index < line.length) {
        val character = line[index++]
        when {
            character == '"' && quoted && line.getOrNull(index) == '"' -> {
                value.append('"')
                index++
            }
            character == '"' -> quoted = !quoted
            character == ';' && !quoted -> {
                add(value.toString())
                value.clear()
            }
            else -> value.append(character)
        }
    }
    add(value.toString())
}
