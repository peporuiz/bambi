package bambi.apple

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import io.ktor.client.request.get
import io.ktor.client.statement.readRawBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object TmdbImages {
    fun poster(path: String?): String? = path?.let { "https://image.tmdb.org/t/p/w342$it" }
    fun backdrop(path: String?): String? = path?.let { "https://image.tmdb.org/t/p/w1280$it" }
    fun still(path: String?): String? = path?.let { "https://image.tmdb.org/t/p/w300$it" }
}

private object ImageCache {
    private val cache = HashMap<String, ImageBitmap>()
    private var bytes = 0L

    /** Tope de memoria para las imágenes guardadas (en iPhone y iPad no conviene pasarse). */
    private const val MAX_BYTES = 150L * 1024 * 1024

    suspend fun load(url: String): ImageBitmap? {
        cache[url]?.let { return it }
        val bitmap = try {
            val response = Net.http.get(url)
            if (response.status.value in 200..299) {
                val data = response.readRawBytes()
                // Se decodifica fuera del hilo principal para que el desplazamiento no se entrecorte.
                withContext(Dispatchers.Default) { decodeImage(data) }
            } else {
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (bitmap != null) {
            val size = bitmap.width.toLong() * bitmap.height * 4
            if (bytes + size > MAX_BYTES) {
                cache.clear()
                bytes = 0
            }
            cache[url] = bitmap
            bytes += size
        }
        return bitmap
    }
}

/** Imagen de internet con marcador gris mientras carga. */
@Composable
fun RemoteImage(
    url: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    var bitmap by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) {
        bitmap = if (url == null) null else ImageCache.load(url)
    }
    Box(modifier.background(Color(0xFF1E1E26))) {
        val loaded = bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded,
                contentDescription = null,
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
