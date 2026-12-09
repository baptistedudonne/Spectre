package fr.spectre

import java.text.Normalizer
import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import androidx.core.view.doOnLayout
import androidx.compose.foundation.rememberScrollState
import android.os.Bundle
import android.os.CancellationSignal
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import fr.spectre.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import kotlin.coroutines.resume
import kotlin.math.cos
import kotlin.math.log2

class MainActivity : ComponentActivity() {
    private val repository by lazy { AnfrTowerRepository() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().apply {
            userAgentValue = "Spectre/0.1 (fr.spectre)"
            osmdroidBasePath = cacheDir.resolve("maps")
            osmdroidTileCache = osmdroidBasePath.resolve("tiles")
        }
        setContent { MaterialTheme { Screen() } }
    }

    @Composable
    private fun Screen() {
        var latitude by rememberSaveable { mutableStateOf("48.8566") }
        var longitude by rememberSaveable { mutableStateOf("2.3522") }
        var placeQuery by rememberSaveable(stateSaver = TextFieldValue.Saver) {
            mutableStateOf(TextFieldValue(""))
        }
        var selectedPlaceQuery by remember { mutableStateOf("") }
        var searchedPlaceQuery by remember { mutableStateOf("") }
        var suggestions by remember { mutableStateOf<List<PlaceSuggestion>>(emptyList()) }
        var placeSearchLoading by remember { mutableStateOf(false) }
        var placeSearchError by remember { mutableStateOf<String?>(null) }
        var attempt by remember { mutableIntStateOf(0) }
        var centerLatitude by rememberSaveable { mutableDoubleStateOf(48.8566) }
        var centerLongitude by rememberSaveable { mutableDoubleStateOf(2.3522) }
        val center = Coordinates(centerLatitude, centerLongitude)
        var result by remember { mutableStateOf<TowerResults?>(null) }
        var selected by remember { mutableStateOf<Tower?>(null) }
        var loading by remember { mutableStateOf(true) }
        var error by remember { mutableStateOf<String?>(null) }
        var locationMessage by remember { mutableStateOf<String?>(null) }
        var locating by remember { mutableStateOf(false) }
        var manual by rememberSaveable { mutableStateOf(false) }
        var accuracy by rememberSaveable { mutableStateOf<Int?>(null) }
        var centerLabel by rememberSaveable { mutableStateOf("Paris · zone de départ") }
        var cameraReset by remember { mutableIntStateOf(0) }
        var showEstimatedCoverage by rememberSaveable { mutableStateOf(true) }
        val scope = rememberCoroutineScope()

        fun updatePlaceQuery(value: TextFieldValue) {
            val textChanged = value.text != placeQuery.text
            placeQuery = value
            if (!textChanged) return
            selectedPlaceQuery = ""
            searchedPlaceQuery = ""
            suggestions = emptyList()
            placeSearchError = null
        }

        fun search(position: Coordinates) {
            centerLatitude = position.latitude
            centerLongitude = position.longitude
            attempt++
            cameraReset++
        }

        fun selectPlace(place: PlaceSuggestion) {
            placeQuery = TextFieldValue(place.label, TextRange(place.label.length))
            selectedPlaceQuery = place.label
            searchedPlaceQuery = ""
            suggestions = emptyList()
            placeSearchError = null
            accuracy = null
            centerLabel = place.label
            locationMessage = null
            manual = false
            search(place.position)
        }

        fun locate() {
            locating = true
            locationMessage = null
            scope.launch {
                try {
                    val fix = currentPosition()
                    if (fix == null) {
                        locationMessage = "Position indisponible. Vérifiez la localisation de l’émulateur ou saisissez une adresse."
                    } else {
                        val point = Coordinates(fix.location.latitude, fix.location.longitude)
                        accuracy = fix.location.accuracy.toInt()
                        centerLabel = when {
                            fix.cached -> "Dernière position connue"
                            fix.location.provider == LocationManager.GPS_PROVIDER -> "Position GPS"
                            else -> "Position estimée"
                        }
                        placeQuery = TextFieldValue("")
                        manual = false
                        latitude = point.latitude.toString()
                        longitude = point.longitude.toString()
                        search(point)
                    }
                } catch (_: SecurityException) {
                    locationMessage = "Localisation refusée. Saisissez les coordonnées."
                } catch (_: IllegalArgumentException) {
                    locationMessage = "Position indisponible. Saisissez les coordonnées."
                } finally {
                    locating = false
                }
            }
        }

        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (hasLocation()) locate()
            else locationMessage = "Localisation refusée. Saisissez les coordonnées."
        }

        LaunchedEffect(placeQuery.text) {
            val query = placeQuery.text.trim()
            suggestions = emptyList()
            placeSearchError = null
            if (query.isNotEmpty() && query == selectedPlaceQuery) {
                selectedPlaceQuery = ""
                placeSearchLoading = false
                return@LaunchedEffect
            }
            if (query.length < 3) {
                searchedPlaceQuery = ""
                placeSearchLoading = false
                return@LaunchedEffect
            }
            delay(300)
            placeSearchLoading = true
            try {
                suggestions = repository.suggestPlaces(Normalizer.normalize(query, Normalizer.Form.NFC))
                searchedPlaceQuery = query
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                placeSearchError = "La recherche d’adresses est indisponible."
            } finally {
                placeSearchLoading = false
            }
        }

        LaunchedEffect(center, attempt) {
            loading = true
            selected = null
            result = null
            error = null
            try {
                result = repository.nearby(TowerSearch(center)) { result = it }
            } catch (_: TimeoutCancellationException) {
                error = "L’ANFR met trop de temps à répondre."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "Impossible de charger les données ANFR."
            } finally {
                loading = false
            }
        }

        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Spectre", style = MaterialTheme.typography.headlineMedium)
                OutlinedTextField(
                    value = placeQuery,
                    onValueChange = ::updatePlaceQuery,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Ville ou adresse") },
                    placeholder = { Text("Ex. Saint-Étienne ou 10 rue de la Paix") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search)
                )
                if (placeSearchLoading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                placeSearchError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                }
                suggestions.forEach { suggestion ->
                    TextButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { selectPlace(suggestion) }
                    ) {
                        Text(suggestion.label, modifier = Modifier.fillMaxWidth())
                    }
                }
                if (searchedPlaceQuery == placeQuery.text.trim() && !placeSearchLoading &&
                    placeSearchError == null && suggestions.isEmpty()
                ) {
                    Text("Aucune suggestion trouvée.", style = MaterialTheme.typography.bodySmall)
                }
                Button(enabled = !locating, modifier = Modifier.fillMaxWidth(), onClick = {
                    if (hasLocation()) locate()
                    else permission.launch(arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION))
                }) { Text(if (locating) "Recherche de votre position…" else "Ma position") }
                OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { manual = !manual }) {
                    Text(if (manual) "Fermer la saisie" else "Saisir des coordonnées")
                }
                if (manual) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(latitude, { latitude = it }, Modifier.weight(1f),
                            label = { Text("Latitude") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
                        OutlinedTextField(longitude, { longitude = it }, Modifier.weight(1f),
                            label = { Text("Longitude") }, singleLine = true)
                    }
                    val lat = latitude.trim().replace(',', '.').toDoubleOrNull()
                    val lon = longitude.trim().replace(',', '.').toDoubleOrNull()
                    Button(
                        enabled = !locating && lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0,
                        onClick = {
                            accuracy = null
                            centerLabel = "Coordonnées saisies"
                            locationMessage = null
                            placeQuery = TextFieldValue("")
                            searchedPlaceQuery = ""
                            manual = false
                            search(Coordinates(requireNotNull(lat), requireNotNull(lon)))
                        }
                    ) { Text("Rechercher les antennes") }
                }
                locationMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(accuracy?.let { "$centerLabel · précision ± $it m" } ?: centerLabel, Modifier.weight(1f))
                    TextButton(onClick = { cameraReset++ }) { Text("Recentrer") }
                }
                Card(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Affichage", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Cercles indicatifs selon la génération, pas une couverture mesurée.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Switch(
                            checked = showEstimatedCoverage,
                            onCheckedChange = { showEstimatedCoverage = it }
                        )
                    }
                }
                TowerMap(center, cameraReset, result?.towers.orEmpty(), showEstimatedCoverage, Modifier.height(260.dp)) {
                    selected = it
                }
                val uri = androidx.compose.ui.platform.LocalUriHandler.current
                Text("Bleu : centre · Orange : support · Cercles : portée indicative (2G 1,5 km · 3G 1 km · 4G 700 m · 5G 300 m)",
                    style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { uri.openUri("https://www.openstreetmap.org/copyright") }) {
                    Text("© OpenStreetMap contributors")
                }
                if (loading) {
                    Text("Chargement des supports ANFR…")
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = { attempt++ }) { Text("Réessayer") }
                }
                result?.let { data ->
                    if (data.towers.isNotEmpty() || !loading) {
                        Text(if (data.towers.isEmpty()) "Aucun support trouvé dans un rayon de 2 km."
                            else "${data.towers.size} supports trouvés dans un rayon de 2 km")
                    }
                    if (data.partial && !loading) Text("Résultats partiels.")
                    data.towers.take(5).forEach { tower ->
                        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { selected = tower }) {
                            Text("Support ${tower.id} · ${center.distanceTo(tower.position).toInt()} m")
                        }
                    }
                }
                TextButton(onClick = { uri.openUri("https://data.anfr.fr/visualisation/?id=observatoire_2g_3g_4g") }) {
                    Text("Données ANFR")
                }
            }
        }

        selected?.let { tower ->
            AlertDialog(onDismissRequest = { selected = null },
                title = { Text("Support ANFR ${tower.id}") },
                text = {
                    val scroll = androidx.compose.foundation.rememberScrollState()
                    androidx.compose.foundation.layout.Box(
                        Modifier.heightIn(max = 280.dp).verticalScroll(scroll)
                    ) {
                        Text(buildString {
                            appendLine("${tower.position.latitude}, ${tower.position.longitude}")
                            appendLine("${center.distanceTo(tower.position).toInt()} m du centre de recherche")
                            tower.systems.forEach { system ->
                                appendLine(listOfNotNull(system.operator, system.generation, system.status)
                                    .joinToString(" · ").ifBlank { "Système sans détail" })
                            }
                        })
                    }
                },
                confirmButton = { TextButton(onClick = { selected = null }) { Text("Fermer") } })
        }
    }

    @Composable
    private fun TowerMap(
        center: Coordinates,
        cameraReset: Int,
        towers: List<Tower>,
        showEstimatedCoverage: Boolean,
        modifier: Modifier,
        select: (Tower) -> Unit
    ) {
        val map = remember { MapView(this).apply {
            setTileSource(XYTileSource("OpenStreetMap", 0, 19, 256, ".png",
                arrayOf("https://tile.openstreetmap.org/")))
            setMultiTouchControls(true)
        } }
        DisposableEffect(map) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> map.onResume()
                    Lifecycle.Event.ON_PAUSE -> map.onPause()
                    else -> Unit
                }
            }
            lifecycle.addObserver(observer)
            onDispose {
                lifecycle.removeObserver(observer)
                map.onDetach()
            }
        }
        LaunchedEffect(center, cameraReset) {
            map.doOnLayout {
                val widthOrHeight = minOf(map.width, map.height).coerceAtLeast(1)
                val latitudeRadians = Math.toRadians(center.latitude.coerceIn(-85.0, 85.0))
                val metersPerTile = 40_075_016 * cos(latitudeRadians)
                val zoom = log2(metersPerTile / 256 * widthOrHeight / 4_800)
                map.controller.setZoom(zoom.coerceIn(2.0, 18.0))
                map.controller.setCenter(GeoPoint(center.latitude, center.longitude))
            }
        }
        LaunchedEffect(center, towers, showEstimatedCoverage) {
            map.overlays.clear()
            for (tower in towers) {
                if (showEstimatedCoverage) {
                    estimatedCoverage(tower).forEach { estimate ->
                        map.overlays.add(Polygon(map).apply {
                            val point = GeoPoint(tower.position.latitude, tower.position.longitude)
                            setPoints(Polygon.pointsAsCircle(point, estimate.radiusMeters))
                            setFillColor(Color.argb(36, Color.red(estimate.color), Color.green(estimate.color), Color.blue(estimate.color)))
                            setStrokeColor(Color.argb(150, Color.red(estimate.color), Color.green(estimate.color), Color.blue(estimate.color)))
                            setStrokeWidth(2f)
                            title = "Portée indicative ${estimate.generation} · ${estimate.radiusMeters.toInt()} m"
                        })
                    }
                }
                map.overlays.add(Marker(map).apply {
                    position = GeoPoint(tower.position.latitude, tower.position.longitude)
                    title = "Support ${tower.id}"
                    icon = markerIcon(Color.rgb(192, 65, 0), 22)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    setOnMarkerClickListener { _, _ -> select(tower); true }
                })
            }
            map.overlays.add(Marker(map).apply {
                position = GeoPoint(center.latitude, center.longitude)
                icon = markerIcon(Color.rgb(0, 83, 190), 24)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                title = "Centre de recherche"
                setOnMarkerClickListener { _, _ -> false }
            })
            map.invalidate()
        }
        AndroidView(
            factory = { context ->
                FrameLayout(context).apply {
                    clipChildren = true
                    addView(map, FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
                    ))
                }
            },
            modifier = modifier.fillMaxWidth().clipToBounds()
        )
    }

    private fun hasLocation(): Boolean =
        checkSelfPermission(ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun markerIcon(color: Int, diameter: Int) = GradientDrawable().apply {
        val density = resources.displayMetrics.density
        shape = GradientDrawable.OVAL
        setSize((diameter * density).toInt(), (diameter * density).toInt())
        setColor(color)
        setStroke((2 * density).toInt(), Color.WHITE)
    }

    private data class CoverageEstimate(val generation: String, val radiusMeters: Double, val color: Int)

    private fun estimatedCoverage(tower: Tower): List<CoverageEstimate> {
        val profiles = listOf(
            CoverageEstimate("2G", 1_500.0, Color.rgb(80, 145, 210)),
            CoverageEstimate("3G", 1_000.0, Color.rgb(80, 170, 125)),
            CoverageEstimate("4G", 700.0, Color.rgb(225, 160, 55)),
            CoverageEstimate("5G", 300.0, Color.rgb(165, 105, 195))
        )
        val generations = tower.systems.mapNotNull { it.generation?.uppercase() }.toSet()
        return profiles.filter { profile -> generations.any { it.contains(profile.generation) } }
    }

    private data class PositionFix(val location: Location, val cached: Boolean)

    private suspend fun currentPosition(): PositionFix? {
        val manager = getSystemService(LocationManager::class.java)
        if (!manager.isLocationEnabled) return null
        val precise = checkSelfPermission(ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

        val providers = buildList {
            add("fused")
            add(LocationManager.NETWORK_PROVIDER)
            if (precise) add(LocationManager.GPS_PROVIDER)
        }.filter { it in manager.allProviders && manager.isProviderEnabled(it) }

        val recentFix = providers.mapNotNull { provider ->
            manager.getLastKnownLocation(provider)
        }.filter { location ->
            val age = System.currentTimeMillis() - location.time
            location.hasAccuracy() && location.accuracy <= 1_000 && age in 0..120_000
        }.maxByOrNull { it.time }
        if (recentFix != null) return PositionFix(recentFix, cached = true)

        for (provider in providers) {
            val timeout = if (provider == LocationManager.GPS_PROVIDER) 20_000L else 10_000L
            val fix = withTimeoutOrNull(timeout) { requestFix(manager, provider) }
            if (fix != null) return PositionFix(fix, cached = false)
        }
        return null
    }

    @android.annotation.SuppressLint("MissingPermission")
    private suspend fun requestFix(manager: LocationManager, provider: String): Location? =
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            manager.getCurrentLocation(provider, signal, mainExecutor) { location ->
                continuation.resume(location)
            }
        }
}
