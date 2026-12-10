package fr.spectre

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.spectre.data.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal enum class MapLayout(val label: String, val mapFraction: Float) {
    Map("Grande carte", 0.82f),
    Balanced("Équilibré", 0.70f),
    List("Grande liste", 0.50f)
}

internal enum class RadioLayer(val label: String, val legend: String) {
    Towers("Antennes relais", "Pylône orange · antennes relais"),
    Webcams("Webcams publiques", "Caméra bleue · images publiées par les diffuseurs"),
    Broadcast("Radio FM et DAB+", "Poste radio turquoise · émetteurs FM et DAB+"),
    Coverage("Couverture déclarée", "Zones de couverture Arcep · couleur par opérateur"),
    Quality("Qualité mesurée", "Violet · tests ponctuels Arcep"),
    Exposure("Exposition mesurée", "Vert · mesures ANFR en V/m"),
    Circles("Portée indicative", "Cercles conventionnels selon la génération")
}

@Composable
internal fun LayerControls(
    enabled: Set<RadioLayer>,
    onLayer: (RadioLayer, Boolean) -> Unit,
    layout: MapLayout,
    onLayout: (MapLayout) -> Unit,
    generations: Set<String>,
    onGenerations: (Set<String>) -> Unit,
    coverageStatus: String,
    qualityStatus: String,
    exposureStatus: String,
    broadcastTechnologies: Set<BroadcastTechnology>,
    onBroadcastTechnology: (BroadcastTechnology) -> Unit,
    broadcastQuery: String,
    onBroadcastQuery: (String) -> Unit,
    webcams: WebcamLayerState,
    webcamCategory: String?,
    onWebcamCategory: (String?) -> Unit,
    windyConfigured: Boolean,
    configureWindy: () -> Unit,
    retryWebcams: () -> Unit,
    importCoverage: () -> Unit,
    importQuality: () -> Unit,
    compare: () -> Unit,
    close: () -> Unit
) {
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Couches et affichage") },
        text = {
            Column(
                Modifier.heightIn(max = 490.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("Disposition", style = MaterialTheme.typography.titleSmall)
                ChoiceChips(MapLayout.entries.map { it.label }, { it == layout.label }) { label ->
                    onLayout(MapLayout.entries.first { it.label == label })
                }
                Text("Générations des antennes", style = MaterialTheme.typography.titleSmall)
                ChoiceChips(listOf("Toutes", "2G", "3G", "4G", "5G"),
                    { if (it == "Toutes") generations.isEmpty() else it in generations }) { value ->
                    onGenerations(when {
                        value == "Toutes" -> emptySet()
                        value in generations -> generations - value
                        else -> generations + value
                    })
                }
                for (layer in RadioLayer.entries) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(layer.label, Modifier.weight(1f))
                        Switch(checked = layer in enabled, onCheckedChange = { onLayer(layer, it) })
                    }
                    if (layer in enabled) Text(layer.legend, style = MaterialTheme.typography.bodySmall)
                    when (layer) {
                        RadioLayer.Webcams -> if (layer in enabled) {
                            Text(webcams.status, style = MaterialTheme.typography.bodySmall)
                            if (webcams.categories.isNotEmpty() || webcamCategory != null) {
                                ChoiceChips(listOf("Toutes les catégories") + (webcams.categories + listOfNotNull(webcamCategory)).distinct(),
                                    { if (it == "Toutes les catégories") webcamCategory == null else it == webcamCategory }) {
                                    onWebcamCategory(it.takeUnless { category -> category == "Toutes les catégories" })
                                }
                            }
                            TextButton(onClick = configureWindy) {
                                Text(if (windyConfigured) "Modifier la clé Windy" else "Configurer Windy")
                            }
                            TextButton(onClick = retryWebcams) { Text("Actualiser les webcams") }
                        }
                        RadioLayer.Coverage -> {
                            Text(coverageStatus, style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = importCoverage) { Text("Importer la couverture GeoJSON") }
                            TextButton(onClick = { uri.openUri("https://www.data.gouv.fr/datasets/mon-reseau-mobile") }) {
                                Text("Source des cartes Arcep")
                            }
                        }
                        RadioLayer.Quality -> {
                            Text(qualityStatus, style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = importQuality) { Text("Importer les mesures CSV") }
                            TextButton(onClick = { uri.openUri("https://data.arcep.fr/mobile/mesures_qualite_arcep/") }) {
                                Text("Télécharger les campagnes Arcep")
                            }
                        }
                        RadioLayer.Broadcast -> if (layer in enabled) {
                            ChoiceChips(BroadcastTechnology.entries.map { it.label },
                                { label -> broadcastTechnologies.any { it.label == label } }) { label ->
                                onBroadcastTechnology(BroadcastTechnology.entries.first { it.label == label })
                            }
                            OutlinedTextField(
                                value = broadcastQuery,
                                onValueChange = onBroadcastQuery,
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Site, exploitant ou fréquence") },
                                singleLine = true
                            )
                            TextButton(onClick = {
                                uri.openUri("https://www.arcom.fr/radio-et-audio-numerique/radio-fm-dab")
                            }) { Text("Consulter les radios par nom sur l’Arcom") }
                        }
                        RadioLayer.Exposure -> if (layer in enabled) {
                            Text(exposureStatus, style = MaterialTheme.typography.bodySmall)
                        }
                        else -> Unit
                    }
                    HorizontalDivider()
                }
                OutlinedButton(onClick = compare) { Text("Comparer deux opérateurs") }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Fermer") } }
    )
}

@Composable
private fun ChoiceChips(options: List<String>, selected: (String) -> Boolean, choose: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { option ->
            FilterChip(selected = selected(option), onClick = { choose(option) }, label = { Text(option) })
        }
    }
}

internal fun operatorKey(label: String) = when (val key = label.trim().uppercase()) {
    "20801", "OF" -> "ORANGE"
    "20810" -> "SFR"
    "20815", "FREE", "FM" -> "FREE MOBILE"
    "20820", "BYT", "BOUYGUES TÉLÉCOM" -> "BOUYGUES TELECOM"
    else -> key
}

@Composable
internal fun OperatorComparison(
    center: Coordinates,
    operators: List<String>,
    towers: List<Tower>,
    areas: List<CoverageArea>,
    quality: List<RadioObservation>,
    partial: Boolean,
    close: () -> Unit
) {
    val choices = (operators + areas.map { it.operator } + quality.mapNotNull { it.operator })
        .map(::operatorKey).distinct().sorted()
    var first by rememberSaveable { mutableStateOf<String?>(null) }
    var second by rememberSaveable { mutableStateOf<String?>(null) }
    val left = first?.takeIf { it in choices } ?: choices.firstOrNull { it != second }
    val right = second?.takeIf { it in choices && it != left } ?: choices.firstOrNull { it != left }

    AlertDialog(
        onDismissRequest = close,
        title = { Text("Comparer au centre de la carte") },
        text = {
            if (left == null || right == null) {
                Text("Il faut des données pour au moins deux opérateurs.")
            } else {
                Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                    ChoiceChips(choices.filter { it != right }, { it == left }) { first = it }
                    ChoiceChips(choices.filter { it != left }, { it == right }) { second = it }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        listOf(left, right).forEach { operator ->
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(operator, style = MaterialTheme.typography.titleSmall)
                                val count = towers.count { tower ->
                                    tower.systems.any { it.operator?.let(::operatorKey) == operator }
                                }
                                Text("$count supports dans la zone visible")
                                val coverage = areas.filter { operatorKey(it.operator) == operator && it.contains(center) }
                                Text("Couverture publiée", style = MaterialTheme.typography.labelMedium)
                                Text(coverage.map { listOfNotNull(it.technology, it.level, it.date).joinToString(" · ") }.distinct()
                                    .joinToString("\n").ifBlank { "Indisponible à ce point" })
                                Text("Tests à proximité", style = MaterialTheme.typography.labelMedium)
                                val latest = quality.filter { it.operator?.let(::operatorKey) == operator }
                                    .sortedByDescending { observationDate(it.date) }.take(3)
                                if (latest.isEmpty()) Text("Aucun test disponible")
                                latest.forEach { Text(listOfNotNull(it.title, it.result, it.date).joinToString(" · ")) }
                            }
                        }
                    }
                    if (partial) Text("Inventaire ANFR partiel.", Modifier.padding(top = 12.dp))
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Fermer") } }
    )
}

private val arcepDateFormat = DateTimeFormatter.ofPattern("dd/MM/uuuu")

private fun observationDate(date: String?): LocalDate =
    date?.take(10)?.let {
        runCatching { LocalDate.parse(it, arcepDateFormat) }.getOrNull()
            ?: runCatching { LocalDate.parse(it) }.getOrNull()
    } ?: LocalDate.MIN
