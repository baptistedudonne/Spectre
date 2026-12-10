package fr.spectre.data

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*

class ExposureRepository {
    private val http = platformHttpClient()

    suspend fun nearby(search: TowerSearch): List<RadioObservation> = withTimeout(15_000) {
        val response = http.get(
            "https://data.anfr.fr/d4c/api/records/1.0/search/" +
                "dataset=mesures-sondes-autonomes&${search.geographicFilter}" +
                "&rows=100&sort=-id"
        )
        val records = Json.parseToJsonElement(response.bodyAsText()).jsonObject.getValue("records").jsonArray
        records.mapNotNull { item ->
            val fields = item.jsonObject["fields"] as? JsonObject ?: return@mapNotNull null
            fun field(key: String) = (fields[key] as? JsonPrimitive)?.contentOrNull
            val latitude = field("latitude")?.replace(',', '.')?.toDoubleOrNull() ?: return@mapNotNull null
            val longitude = field("longitude")?.replace(',', '.')?.toDoubleOrNull() ?: return@mapNotNull null
            if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return@mapNotNull null
            val position = Coordinates(latitude, longitude)
            if (!search.contains(position)) return@mapNotNull null
            val value = field("e_volt_par_metre") ?: return@mapNotNull null
            RadioObservation(position, field("adresse") ?: field("ville") ?: "Sonde ANFR",
                "$value V/m", field("date"), source = "Sondes ANFR")
        }.distinctBy { it.position }
    }
}
