package fr.spectre

import androidx.compose.runtime.*
import fr.spectre.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch

internal data class WebcamLayerState(val webcams: List<PublicWebcam>, val categories: List<String>, val status: String)

@Composable
internal fun rememberWebcams(
    repository: WebcamRepository,
    enabled: Boolean,
    viewport: MapViewport?,
    windyKey: String,
    category: String?,
    retry: Int
): WebcamLayerState {
    val catalogs = remember { mutableStateMapOf<WebcamProvider, List<PublicWebcam>>() }
    val messages = remember { mutableStateMapOf<WebcamProvider, String>() }
    var windy by remember { mutableStateOf(WebcamPage(emptyList(), false)) }
    var windyMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(enabled, retry) {
        if (!enabled) return@LaunchedEffect
        for (provider in WebcamProvider.entries.filterNot { it == WebcamProvider.Windy }) {
            launch {
                messages[provider] = "Chargement · ${provider.label}"
                try {
                    catalogs[provider] = repository.catalog(provider)
                    messages.remove(provider)
                } catch (_: TimeoutCancellationException) {
                    messages[provider] = "Délai dépassé · ${provider.label}"
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    messages[provider] = "Catalogue indisponible · ${provider.label}"
                }
            }
        }
    }

    LaunchedEffect(enabled, viewport, windyKey, retry) {
        windy = WebcamPage(emptyList(), false)
        windyMessage = null
        if (!enabled || viewport == null || windyKey.isBlank()) return@LaunchedEffect
        if (viewport.toAnfrSearch() == null || viewport.west > viewport.east) {
            windyMessage = "Zoome pour chercher les webcams Windy."
            return@LaunchedEffect
        }
        windyMessage = "Recherche des webcams Windy…"
        try {
            windy = repository.windy(viewport, windyKey)
            windyMessage = if (windy.partial) "Windy · 50 webcams maximum. Zoome pour affiner." else null
        } catch (_: TimeoutCancellationException) {
            windyMessage = "Windy ne répond pas."
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            windyMessage = "Windy indisponible. Vérifie la clé et le quota de l’API."
        }
    }

    val national = catalogs.toMap()
    val visible = remember(national, windy, viewport, enabled) {
        if (!enabled || viewport == null) emptyList() else (national.values.flatten() + windy.webcams)
            .filter { viewport.contains(it.position) }.sortedBy { viewport.center.distanceTo(it.position) }
    }
    val filtered = if (category == null) visible else visible.filter { category in it.categories }
    val summary = if (filtered.isEmpty()) "Aucune webcam publique trouvée dans la zone visible."
        else "${filtered.size} webcams dans la zone visible"
    val statuses = listOfNotNull(summary,
        if (windyKey.isBlank()) "Ajoute une clé pour étendre la couverture avec Windy." else windyMessage
    ) + messages.values.sorted()
    return WebcamLayerState(filtered, visible.flatMap(PublicWebcam::categories).distinct().sorted(), statuses.joinToString("\n"))
}
