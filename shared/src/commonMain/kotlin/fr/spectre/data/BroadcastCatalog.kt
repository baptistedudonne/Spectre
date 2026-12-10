package fr.spectre.data

enum class BroadcastTechnology(val label: String) {
    FM("FM"),
    DAB("DAB+")
}

data class Broadcast(
    val technology: BroadcastTechnology,
    val frequency: String,
    val operator: String,
    val serviceDate: String?
) {
    val description: String
        get() = listOfNotNull(technology.label, "$frequency MHz", operator.ifBlank { null })
            .joinToString(" · ")
}

data class BroadcastSite(
    val id: String,
    val position: Coordinates,
    val name: String,
    val broadcasts: List<Broadcast>
) {
    fun filter(technologies: Set<BroadcastTechnology>, query: String): BroadcastSite? {
        val retained = broadcasts.filter {
            it.technology in technologies && (query.isBlank() || name.contains(query, ignoreCase = true) ||
                it.description.contains(query.replace(',', '.'), ignoreCase = true))
        }
        return if (retained.isEmpty()) null else copy(broadcasts = retained)
    }
}

fun readBroadcastCatalog(lines: Sequence<String>): List<BroadcastSite> =
    lines.filter(String::isNotBlank).map { line ->
        val fields = line.split('\t', limit = 8)
        val (id, latitude, longitude) = fields
        BroadcastSite(
            id, Coordinates(latitude.toDouble(), longitude.toDouble()), fields[6].ifBlank { "Support ANFR $id" },
            listOf(Broadcast(BroadcastTechnology.valueOf(fields[3]), fields[4],
                fields[5], fields[7].ifBlank { null }))
        )
    }.groupBy(BroadcastSite::id).values.map { rows ->
        rows.first().copy(broadcasts = rows.flatMap { it.broadcasts }.distinct()
            .sortedWith(compareBy({ it.technology }, { it.frequency.substringBefore('–').toDouble() })))
    }

