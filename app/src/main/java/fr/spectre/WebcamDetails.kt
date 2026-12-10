package fr.spectre

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import fr.spectre.data.PublicWebcam
import fr.spectre.data.WebcamProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun WindyKeyDialog(
    configured: Boolean, busy: Boolean, error: String?, save: (String) -> Unit, close: () -> Unit
) {
    var key by remember { mutableStateOf("") }
    val browser = LocalUriHandler.current
    AlertDialog(
        title = { Text("Clé Windy Webcams") },
        onDismissRequest = { if (!busy) close() },
        text = {
            Column {
                Text("La clé est chiffrée et enregistrée sur cet appareil.")
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                OutlinedTextField(key, { key = it }, enabled = !busy, label = { Text("Clé API") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                TextButton(onClick = { browser.openUri("https://api.windy.com/keys") }) { Text("Obtenir une clé") }
                if (configured) TextButton(enabled = !busy, onClick = { save("") }) { Text("Retirer la clé") }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && key.isNotBlank(), onClick = { save(key.trim()) }) { Text("Activer") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = close) { Text("Annuler") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WebcamDetails(
    webcam: PublicWebcam,
    loadDetails: suspend () -> PublicWebcam?,
    dismiss: () -> Unit
) {
    var details by remember(webcam) { mutableStateOf(webcam) }
    var bitmap by remember(webcam) { mutableStateOf<Bitmap?>(null) }
    var loading by remember(webcam) { mutableStateOf(true) }
    var refresh by remember(webcam) { mutableIntStateOf(0) }
    var player by remember(webcam) { mutableStateOf<String?>(null) }
    var fullScreen by remember(webcam) { mutableStateOf(false) }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val browser = LocalUriHandler.current
    val publisher = when (details.provider) {
        WebcamProvider.Windy -> details.pageUrl.takeIf(::isWindyUrl)
            ?: "https://www.windy.com/webcams/${webcam.id}"
        else -> webcam.pageUrl
    }

    LaunchedEffect(webcam, refresh) {
        loading = true
        bitmap = null
        try {
            details = try {
                loadDetails() ?: webcam
            } catch (_: TimeoutCancellationException) {
                webcam
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                webcam
            }
            bitmap = details.imageUrl?.let { fetchImage(it, details.provider) }
        } catch (_: TimeoutCancellationException) {
            // The publisher's page remains available when the preview times out.
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            android.util.Log.w("SpectreWebcam", "Preview failed: ${failure.javaClass.simpleName}")
        } finally {
            loading = false
        }
    }

    ModalBottomSheet(onDismissRequest = dismiss, sheetState = sheet) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
        ) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(details.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = dismiss) { Text("Fermer") }
            }
            Text(details.categories.joinToString(" · "))
            Text(details.provider.label, style = MaterialTheme.typography.labelMedium)
            details.note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            val image = bitmap
            if (!fullScreen) {
                when {
                    player != null -> WindyPlayer(requireNotNull(player), Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                    loading -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 12.dp))
                    image != null -> WebcamImage(
                        image, details, publisher,
                        Modifier.fillMaxWidth().aspectRatio((image.width.toFloat() / image.height).coerceIn(0.75f, 3f))
                    )
                    details.imageUrl != null || details.provider == WebcamProvider.Windy -> Text("Aperçu indisponible.")
                }
            }
            if (player != null || image != null) {
                OutlinedButton(onClick = { fullScreen = true }) { Text("Plein écran") }
            }
            if (player == null && (image != null || details.updatedAt != null)) {
                Text("Dernière image", style = MaterialTheme.typography.labelLarge)
                details.updatedAt?.let { Text(formatTime(it), style = MaterialTheme.typography.bodySmall) }
            }
            details.liveUrl?.takeIf(::isWindyUrl)?.let { url ->
                TextButton(onClick = { player = url }) { Text("Direct") }
            }
            details.timelapseUrl?.takeIf(::isWindyUrl)?.let { url ->
                TextButton(onClick = { player = url }) { Text("Timelapse") }
            }
            if (player != null) TextButton(onClick = { player = null }) { Text("Dernière image") }
            else if (details.imageUrl != null || details.provider == WebcamProvider.Windy) {
                TextButton(enabled = !loading, onClick = { refresh++ }) { Text("Actualiser l’image") }
            }
            TextButton(onClick = { browser.openUri(publisher) }) {
                Text(if (details.provider == WebcamProvider.SkiRadar) "Voir les webcams de la station" else "Ouvrir chez le diffuseur")
            }
            if (details.provider == WebcamProvider.Windy) {
                TextButton(onClick = { browser.openUri("https://www.windy.com/webcams/add") }) {
                    Text("Ajouter une webcam sur Windy.com")
                }
            }
        }
    }
    if (fullScreen) {
        Dialog(
            onDismissRequest = { fullScreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(details.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { fullScreen = false }) { Text("Fermer") }
                    }
                    val media = Modifier.fillMaxWidth().weight(1f)
                    val playing = player
                    if (playing != null) WindyPlayer(playing, media)
                    else bitmap?.let { WebcamImage(it, details, publisher, media) }
                    TextButton(onClick = { browser.openUri(publisher) }) { Text(details.provider.label) }
                }
            }
        }
    }

}

@Composable
private fun WebcamImage(image: Bitmap, details: PublicWebcam, publisher: String, modifier: Modifier) {
    val browser = LocalUriHandler.current
    Image(
        image.asImageBitmap(), "Dernière image de ${details.name}",
        modifier.clickable { browser.openUri(publisher) },
        contentScale = if (details.provider == WebcamProvider.Windy) ContentScale.Inside else ContentScale.Fit
    )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WindyPlayer(url: String, modifier: Modifier) {
    key(url) {
        AndroidView(
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mediaPlaybackRequiresUserGesture = true
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                            request.isForMainFrame && !isWindyUrl(request.url.toString())
                    }
                    loadUrl(url)
                }
            },
            modifier = modifier,
            onReset = null,
            onRelease = { it.stopLoading(); it.destroy() }
        )
    }
}

private fun isWindyUrl(url: String): Boolean {
    val parsed = Uri.parse(url)
    return parsed.scheme == "https" && parsed.host?.let {
        it == "windy.com" || it.endsWith(".windy.com")
    } == true
}

private suspend fun fetchImage(url: String, provider: WebcamProvider): Bitmap? = withContext(Dispatchers.IO) {
    val parsed = Uri.parse(url)
    val allowed = when (provider) {
        WebcamProvider.Lyon -> parsed.scheme == "https" && parsed.host == "download.data.grandlyon.com"
        WebcamProvider.Windy -> isWindyUrl(url)
        WebcamProvider.LoireAtlantique -> parsed.scheme == "https" && parsed.host == "data.loire-atlantique.fr"
        else -> false
    }
    if (!allowed) return@withContext null
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 8_000
        connection.readTimeout = 8_000
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.setRequestProperty("Accept", "image/*")
        val responseCode = connection.responseCode
        if (responseCode != 200 || connection.contentType?.startsWith("image/") != true) {
            android.util.Log.w("SpectreWebcam", "Unexpected image response: HTTP $responseCode")
            return@withContext null
        }
        connection.inputStream.use(BitmapFactory::decodeStream)
    } finally {
        connection.disconnect()
    }
}

private fun formatTime(value: String): String = runCatching {
    OffsetDateTime.parse(value).atZoneSameInstant(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("dd/MM/yyyy · HH:mm"))
}.getOrDefault(value)
