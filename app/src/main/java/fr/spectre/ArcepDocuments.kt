package fr.spectre

import android.content.ContentResolver
import android.net.Uri
import fr.spectre.data.parseArcepCoverage
import fr.spectre.data.parseArcepQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

internal class ArcepDocuments(private val resolver: ContentResolver) {
    suspend fun coverage(uri: Uri) = withContext(Dispatchers.IO) {
        open(uri).use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                require(output.size() + count <= 20_000_000) { "Découpe le GeoJSON à ta zone (maximum 20 Mo)." }
                output.write(buffer, 0, count)
            }
            parseArcepCoverage(output.toString(Charsets.UTF_8.name()))
        }
    }

    suspend fun quality(uri: Uri) = withContext(Dispatchers.IO) {
        open(uri).bufferedReader().useLines { lines ->
            var size = 0L
            parseArcepQuality(lines.map { line ->
                size += line.length + 1
                require(size <= 35_000_000) { "Découpe le CSV à ta zone (maximum 35 millions de caractères)." }
                line
            })
        }
    }

    private fun open(uri: Uri) = requireNotNull(resolver.openInputStream(uri)) { "Fichier inaccessible." }
}
