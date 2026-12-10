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
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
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
    private val webcamRepository by lazy { WebcamRepository() }
    private val windyKeyStore by lazy { WindyKeyStore(applicationContext) }
    private val exposureRepository by lazy { ExposureRepository() }
    private val arcepDocuments by lazy { ArcepDocuments(contentResolver) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().apply {
            userAgentValue = "Spectre/0.1 (fr.spectre)"
            osmdroidBasePath = cacheDir.resolve("maps")
            osmdroidTileCache = osmdroidBasePath.resolve("tiles")
        }
        setContent { MaterialTheme { Screen() } }
    }

    @OptIn(ExperimentalMaterial3Api::class)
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
        var viewport by remember { mutableStateOf<MapViewport?>(null) }
        val visibleCenter = viewport?.center ?: center
        val visibleSearch = remember(viewport) { viewport?.toAnfrSearch() }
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
        var layerNames by rememberSaveable { mutableStateOf(arrayListOf(RadioLayer.Towers.name)) }
        val layers = RadioLayer.entries.filter { it.name in layerNames }.toSet()
        var layout by rememberSaveable { mutableStateOf(MapLayout.Balanced) }
        var generationNames by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
        val generations = generationNames.toSet()
        var showLayers by rememberSaveable { mutableStateOf(false) }
        var showComparison by rememberSaveable { mutableStateOf(false) }
        var selectedObservation by remember { mutableStateOf<RadioObservation?>(null) }

        fun setLayer(layer: RadioLayer, enabled: Boolean) {
            layerNames = ArrayList(if (enabled) (layerNames + layer.name).distinct() else layerNames - layer.name)
        }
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

        LaunchedEffect(visibleSearch, attempt) {
            error = null
            val search = visibleSearch
            if (search == null) {
                result = null
                loading = false
                return@LaunchedEffect
            }
            loading = true
            try {
                result = repository.nearby(search) { result = it }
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

        var coverageUris by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
        var qualityUris by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
        var coverage by remember { mutableStateOf<List<CoverageArea>>(emptyList()) }
        var quality by remember { mutableStateOf<List<RadioObservation>>(emptyList()) }
        var exposure by remember { mutableStateOf<List<RadioObservation>>(emptyList()) }
        var coverageStatus by remember { mutableStateOf("Sélectionne un export local de Mon réseau mobile.") }
        var qualityStatus by remember { mutableStateOf("Sélectionne un CSV de campagne Arcep.") }
        var exposureStatus by remember { mutableStateOf("") }

        fun retainDocument(uri: Uri): String {
            try {
                contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
                // Some document providers only grant temporary read access.
            }
            return uri.toString()
        }

        val coveragePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) {
                coverageUris = ArrayList(uris.map(::retainDocument))
                setLayer(RadioLayer.Coverage, true)
            }
        }
        val qualityPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) {
                qualityUris = ArrayList(uris.map(::retainDocument))
                setLayer(RadioLayer.Quality, true)
            }
        }

        LaunchedEffect(coverageUris) {
            if (coverageUris.isEmpty()) return@LaunchedEffect
            coverageStatus = "Import de la couverture…"
            try {
                coverage = coverageUris.flatMap { arcepDocuments.coverage(Uri.parse(it)) }
                coverageStatus = "${coverage.size} zones chargées"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                coverageUris = arrayListOf()
                coverageStatus = failure.localizedMessage ?: "Impossible de lire la couverture."
            }
        }
        LaunchedEffect(qualityUris) {
            if (qualityUris.isEmpty()) return@LaunchedEffect
            qualityStatus = "Import des mesures…"
            try {
                quality = qualityUris.flatMap { arcepDocuments.quality(Uri.parse(it)) }
                qualityStatus = "${quality.size} mesures chargées"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                qualityUris = arrayListOf()
                qualityStatus = failure.localizedMessage ?: "Impossible de lire les mesures."
            }
        }
        val showExposure = RadioLayer.Exposure in layers
        LaunchedEffect(visibleSearch, showExposure, attempt) {
            exposure = emptyList()
            if (!showExposure) return@LaunchedEffect
            val search = visibleSearch
            if (search == null) {
                exposureStatus = "Zoome pour charger les mesures ANFR."
                return@LaunchedEffect
            }
            exposureStatus = "Recherche des sondes ANFR…"
            try {
                exposure = exposureRepository.nearby(search)
                exposureStatus = if (exposure.isEmpty()) "Aucune sonde publiée dans cette zone."
                    else "${exposure.size} points de mesure · jusqu’à 100 relevés récents"
            } catch (_: TimeoutCancellationException) {
                exposureStatus = "Le service des sondes ne répond pas."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                exposureStatus = "Mesures ANFR indisponibles."
            }
        }

        val showRadio = RadioLayer.Broadcast in layers
        var radioTypes by rememberSaveable { mutableStateOf(ArrayList(BroadcastTechnology.entries.map { it.name })) }
        var radioQuery by rememberSaveable { mutableStateOf("") }
        var radioSites by remember { mutableStateOf<List<BroadcastSite>?>(null) }
        var radioLoadFailed by remember { mutableStateOf(false) }
        LaunchedEffect(showRadio) {
            if (showRadio && radioSites == null) {
                try {
                    radioSites = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        assets.open("radio-anfr.tsv").bufferedReader().useLines(::readBroadcastCatalog)
                    }
                    radioLoadFailed = false
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    radioLoadFailed = true
                }
            }
        }
        val broadcastTechnologies = BroadcastTechnology.entries.filter { it.name in radioTypes }.toSet()
        val nearbyRadio = remember(viewport, radioSites, showRadio) {
            val area = viewport
            if (showRadio && area != null) radioSites.orEmpty().filter { area.contains(it.position) }
                .sortedBy { area.center.distanceTo(it.position) } else emptyList()
        }
        val broadcasts = remember(nearbyRadio, broadcastTechnologies, radioQuery) {
            nearbyRadio.asSequence().mapNotNull { it.filter(broadcastTechnologies, radioQuery.trim()) }
                .take(351).map { site ->
                RadioObservation(
                    site.position, site.name,
                    site.broadcasts.joinToString("\n") { broadcast ->
                        listOfNotNull(broadcast.description, broadcast.serviceDate).joinToString(" · ")
                    },
                    date = null, source = "ANFR · support ${site.id} · bandes déclarées (novembre 2026)"
                )
            }.toList()
        }

        val showWebcams = RadioLayer.Webcams in layers
        var webcamCategory by rememberSaveable { mutableStateOf<String?>(null) }
        var windyKey by remember { mutableStateOf("") }
        var windyKeyBusy by remember { mutableStateOf(true) }
        var windyKeyError by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(Unit) {
            try {
                windyKey = windyKeyStore.read()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                windyKeyError = "Impossible de relire la clé enregistrée. Saisis-la à nouveau."
            } finally {
                windyKeyBusy = false
            }
        }
        var showWindyKey by remember { mutableStateOf(false) }
        var webcamRetry by remember { mutableIntStateOf(0) }
        var selectedWebcam by remember { mutableStateOf<PublicWebcam?>(null) }
        val webcams = rememberWebcams(webcamRepository, showWebcams, viewport, windyKey, webcamCategory, webcamRetry)

        val uri = androidx.compose.ui.platform.LocalUriHandler.current
        var excludedOperators by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
        var showOperatorFilters by rememberSaveable { mutableStateOf(false) }
        val allTowers = remember(result, viewport) {
            val area = viewport
            if (area == null) emptyList() else result?.towers.orEmpty().filter { area.contains(it.position) }
                .sortedBy { area.center.distanceTo(it.position) }
        }
        val operators = remember(allTowers, coverage, quality) {
            (allTowers.flatMap { tower -> tower.systems.map { it.operatorLabel } } +
                coverage.map { operatorKey(it.operator) } + quality.mapNotNull { it.operator?.let(::operatorKey) })
                .distinct().sorted()
        }
        val towers = remember(allTowers, excludedOperators, generations) {
            val excluded = excludedOperators.toSet()
            allTowers.mapNotNull { tower ->
                val systems = tower.systems.filter {
                    it.operatorLabel !in excluded &&
                        (generations.isEmpty() || it.generation?.uppercase() in generations)
                }.toSet()
                if (systems.isEmpty()) null else tower.copy(systems = systems)
            }
        }
        val nearbyQuality = remember(quality, viewport) {
            val area = viewport
            if (area == null) emptyList() else quality.filter { area.contains(it.position) }
                .sortedBy { area.center.distanceTo(it.position) }
        }
        val layerContent = remember(layers, towers, coverage, nearbyQuality, exposure, excludedOperators, broadcasts) {
            LayerContent(
                areas = if (RadioLayer.Coverage in layers) coverage.filter {
                    operatorKey(it.operator) !in excludedOperators
                } else emptyList(),
                quality = if (RadioLayer.Quality in layers) nearbyQuality.filter {
                    it.operator?.let(::operatorKey) !in excludedOperators
                }.take(350) else emptyList(),
                exposure = if (showExposure) exposure else emptyList(),
                broadcasts = broadcasts.take(350)
            )
        }
        val selectedOperatorCount = operators.count { it !in excludedOperators }
        val sheetState = rememberBottomSheetScaffoldState()
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            val mapHeight = maxHeight * layout.mapFraction
            val sheetPeekHeight = maxHeight - mapHeight
            val sheetMaxHeight = maxHeight * 0.88f
            BottomSheetScaffold(
                modifier = Modifier.fillMaxSize(),
                scaffoldState = sheetState,
                sheetPeekHeight = sheetPeekHeight,
                sheetContent = {
                    Text(
                        if (RadioLayer.Towers in layers) "Antennes relais" else "Données de la zone",
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                        style = MaterialTheme.typography.titleLarge
                    )
                    LazyColumn(
                        Modifier.fillMaxWidth().height((sheetMaxHeight - 80.dp).coerceAtLeast(1.dp)),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp)
                    ) {
                        item {
                            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                            error?.let {
                                Text(it, color = MaterialTheme.colorScheme.error)
                                TextButton(onClick = { attempt++ }) { Text("Réessayer") }
                            }
                            if (viewport != null && visibleSearch == null && RadioLayer.Towers in layers) {
                                Text("Zoome pour charger les antennes ANFR.")
                            } else if (towers.isNotEmpty() || (result != null && !loading)) {
                                Text(
                                    if (towers.isEmpty() && allTowers.isNotEmpty()) "Aucun support pour les opérateurs sélectionnés"
                                    else "${towers.size} supports dans la zone visible"
                                )
                            } else if (loading) {
                                Text("Chargement des supports ANFR…")
                            }
                            if (result?.partial == true && !loading) Text("Inventaire ANFR partiel.")
                            if (RadioLayer.Coverage in layers) Text("Couverture Arcep · $coverageStatus")
                            if (RadioLayer.Quality in layers) Text("Qualité Arcep · $qualityStatus")
                            if (layerContent.quality.size == 350) Text("350 mesures de qualité les plus proches affichées.")
                            if (showExposure) Text(exposureStatus)
                            if (showWebcams) Text(webcams.status)
                            if (showRadio) {
                                Text(when {
                                    radioLoadFailed -> "Catalogue radio indisponible."
                                    radioSites == null -> "Chargement des émetteurs radio…"
                                    broadcasts.isEmpty() -> "Aucun émetteur radio correspondant dans la zone visible."
                                    broadcasts.size > 350 -> "350 émetteurs radio les plus proches affichés."
                                    else -> "${broadcasts.size} sites FM et DAB+ dans la zone visible"
                                })
                            }
                        }
                        items(webcams.webcams, key = { "webcam-${it.provider}-${it.id}" }) { webcam ->
                            TextButton(onClick = { selectedWebcam = webcam }) {
                                Column(Modifier.fillMaxWidth()) {
                                    Text(webcam.name)
                                    Text(webcam.categories.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            HorizontalDivider()
                        }
                        items(layerContent.broadcasts) { observation ->
                            TextButton(onClick = { selectedObservation = observation }) {
                                Column(Modifier.fillMaxWidth()) {
                                    Text(observation.title)
                                    Text(observation.result.lineSequence().first(),
                                        style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            HorizontalDivider()
                        }
                        items(if (RadioLayer.Towers in layers) towers else emptyList(), key = { it.id }) { tower ->
                            val networks = tower.systems.mapNotNull { it.generation }.distinct().sorted()
                            val operators = tower.systems.mapNotNull { it.operator }.distinct().sorted()
                            TextButton(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { selected = tower }
                            ) {
                                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                    Text("Support ${tower.id} · ${visibleCenter.distanceTo(tower.position).toInt()} m")
                                    Text(
                                        (operators + networks).joinToString(" · ").ifBlank { "Détails du support" },
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                            HorizontalDivider()
                        }
                        items(layerContent.quality + layerContent.exposure) { observation ->
                            TextButton(onClick = { selectedObservation = observation }) {
                                Text(listOfNotNull(observation.operator, observation.title, observation.result).joinToString(" · "))
                            }
                        }
                        item {
                            TextButton(onClick = {
                                uri.openUri("https://data.anfr.fr/visualisation/?id=observatoire_2g_3g_4g")
                            }) { Text("Données ANFR") }
                        }
                    }
                }
            ) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxWidth().fillMaxHeight(layout.mapFraction)) {
                        TowerMap(
                            center, cameraReset, showRadio,
                            if (RadioLayer.Towers in layers || RadioLayer.Circles in layers) towers else emptyList(),
                            RadioLayer.Towers in layers, RadioLayer.Circles in layers, layerContent,
                            Modifier.fillMaxSize(), { viewport = it }, { selected = it }, { selectedObservation = it },
                            webcams.webcams, { selectedWebcam = it }
                        )
                        Row(
                            Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 98.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ExtendedFloatingActionButton(onClick = { showLayers = true }) { Text("Couches") }
                            ExtendedFloatingActionButton(onClick = { showOperatorFilters = true }) {
                                Text(if (selectedOperatorCount == operators.size) "Opérateurs"
                                    else "Opérateurs $selectedOperatorCount/${operators.size}")
                            }
                        }
                        Surface(
                            modifier = Modifier.align(Alignment.TopCenter).padding(8.dp).fillMaxWidth(),
                            shape = MaterialTheme.shapes.large,
                            shadowElevation = 4.dp
                        ) {
                            Column(Modifier.heightIn(max = mapHeight * 0.75f)
                                .verticalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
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
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    TextButton(enabled = !locating, onClick = {
                                        if (hasLocation()) locate()
                                        else permission.launch(arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION))
                                    }) { Text(if (locating) "Recherche de votre position…" else "Ma position") }
                                    TextButton(onClick = { manual = !manual }) {
                                        Text(if (manual) "Fermer la saisie" else "Coordonnées")
                                    }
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
                            }
                        }
                        Surface(
                            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)
                        ) {
                            Column(Modifier.padding(horizontal = 8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(accuracy?.let { "$centerLabel · ± $it m" } ?: centerLabel,
                                        Modifier.weight(1f), maxLines = 1)
                                    TextButton(onClick = { cameraReset++ }) { Text("Recentrer") }
                                }
                                TextButton(onClick = { uri.openUri("https://www.openstreetmap.org/copyright") }) {
                                    Text("© OpenStreetMap contributors", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showLayers) {
            LayerControls(
                layers, ::setLayer, layout, { layout = it }, generations,
                { generationNames = ArrayList(it) },
                coverageStatus, qualityStatus, exposureStatus,
                broadcastTechnologies, { type ->
                    radioTypes = ArrayList(if (type.name in radioTypes) radioTypes - type.name else radioTypes + type.name)
                }, radioQuery, { radioQuery = it },
                webcams, webcamCategory, { webcamCategory = it }, windyKey.isNotBlank(),
                { showLayers = false; showWindyKey = true }, { webcamRetry++ },
                { coveragePicker.launch(arrayOf("*/*")) }, { qualityPicker.launch(arrayOf("*/*")) },
                { showLayers = false; showComparison = true }, { showLayers = false }
            )
        }
        if (showComparison) {
            OperatorComparison(visibleCenter, operators.filterNot { it == "Opérateur non renseigné" },
                allTowers, coverage, nearbyQuality, loading || result?.partial == true) { showComparison = false }
        }
        if (showWindyKey) {
            WindyKeyDialog(
                configured = windyKey.isNotBlank(),
                busy = windyKeyBusy,
                error = windyKeyError,
                save = { key ->
                    windyKeyBusy = true
                    windyKeyError = null
                    scope.launch {
                        try {
                            windyKeyStore.save(key)
                            windyKey = key
                            showWindyKey = false
                            showLayers = true
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            windyKeyError = "Impossible d’enregistrer la clé sur cet appareil."
                        } finally {
                            windyKeyBusy = false
                        }
                    }
                },
                close = { showWindyKey = false; showLayers = true }
            )
        }
        selectedWebcam?.let { webcam ->
            WebcamDetails(
                webcam,
                loadDetails = {
                    when (webcam.provider) {
                        WebcamProvider.Windy -> webcamRepository.windyDetail(webcam.id, windyKey)
                        WebcamProvider.Lyon, WebcamProvider.LoireAtlantique ->
                            webcamRepository.catalog(webcam.provider).firstOrNull { it.id == webcam.id }
                        else -> webcam
                    }
                },
                dismiss = { selectedWebcam = null }
            )
        }
        selectedObservation?.let { observation ->
            AlertDialog(
                onDismissRequest = { selectedObservation = null },
                title = { Text(observation.title) },
                text = {
                    Text(listOfNotNull(observation.operator, observation.result, observation.date, observation.source)
                        .joinToString("\n"), Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()))
                },
                confirmButton = { TextButton(onClick = { selectedObservation = null }) { Text("Fermer") } }
            )
        }

        if (showOperatorFilters) {
            AlertDialog(
                onDismissRequest = { showOperatorFilters = false },
                title = { Text("Opérateurs") },
                text = {
                    Column {
                        if (operators.isEmpty()) {
                            Text(if (loading) "Chargement des opérateurs…" else "Aucun opérateur dans cette zone.")
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { excludedOperators = arrayListOf() }) { Text("Tout cocher") }
                                TextButton(onClick = {
                                    excludedOperators = ArrayList((excludedOperators + operators).distinct())
                                }) { Text("Tout décocher") }
                            }
                            LazyColumn(Modifier.heightIn(max = 300.dp)) {
                                items(operators, key = { it }) { operator ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().toggleable(
                                            value = operator !in excludedOperators,
                                            role = Role.Checkbox,
                                            onValueChange = { checked ->
                                                excludedOperators = ArrayList(
                                                    if (checked) excludedOperators - operator
                                                    else excludedOperators + operator
                                                )
                                            }
                                        ).padding(vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Checkbox(checked = operator !in excludedOperators, onCheckedChange = null)
                                        Text(operator, Modifier.padding(start = 12.dp))
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showOperatorFilters = false }) { Text("Fermer") } }
            )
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
                            appendLine("${visibleCenter.distanceTo(tower.position).toInt()} m du centre de la carte")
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
        showRadio: Boolean,
        towers: List<Tower>,
        showTowers: Boolean,
        showEstimatedCoverage: Boolean,
        layerContent: LayerContent,
        modifier: Modifier,
        onViewport: (MapViewport) -> Unit,
        select: (Tower) -> Unit,
        selectObservation: (RadioObservation) -> Unit,
        webcams: List<PublicWebcam>,
        selectWebcam: (PublicWebcam) -> Unit
    ) {
        val map = remember { MapView(this).apply {
            setTileSource(XYTileSource("OpenStreetMap", 0, 19, 256, ".png",
                arrayOf("https://tile.openstreetmap.org/")))
            setMultiTouchControls(true)
        } }
        val publishViewport by rememberUpdatedState(onViewport)
        DisposableEffect(map) {
            val viewportObserver = MapViewportObserver(map) { publishViewport(it) }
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
                viewportObserver.close()
                map.onDetach()
            }
        }
        LaunchedEffect(center, cameraReset) {
            map.doOnLayout {
                val widthOrHeight = minOf(map.width, map.height).coerceAtLeast(1)
                val latitudeRadians = Math.toRadians(center.latitude.coerceIn(-85.0, 85.0))
                val metersPerTile = 40_075_016 * cos(latitudeRadians)
                val zoom = log2(metersPerTile / 256 * widthOrHeight / if (showRadio) 55_000 else 4_800)
                map.controller.setZoom(zoom.coerceIn(2.0, 18.0))
                map.controller.setCenter(GeoPoint(center.latitude, center.longitude))
            }
        }
        LaunchedEffect(center, towers, showTowers, showEstimatedCoverage, layerContent, webcams) {
            map.overlays.clear()
            map.addRadioLayers(layerContent.copy(quality = emptyList(), exposure = emptyList(), broadcasts = emptyList()), ::markerIcon, selectObservation)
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
                if (showTowers) map.overlays.add(Marker(map).apply {
                    position = GeoPoint(tower.position.latitude, tower.position.longitude)
                    title = "Support ${tower.id}"
                    icon = getDrawable(R.drawable.map_marker_cell_tower)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    setOnMarkerClickListener { _, _ -> select(tower); true }
                })
            }
            map.addRadioLayers(layerContent.copy(areas = emptyList()), ::markerIcon, selectObservation)
            map.addWebcamMarkers(webcams, selectWebcam)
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

private val MobileSystem.operatorLabel: String
    get() = operator?.let(::operatorKey)?.takeIf { it.isNotEmpty() } ?: "Opérateur non renseigné"
