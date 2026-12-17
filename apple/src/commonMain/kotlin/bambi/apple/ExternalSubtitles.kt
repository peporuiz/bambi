package bambi.apple

import io.ktor.client.request.get
import io.ktor.client.statement.readRawBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

/**
 * Subtítulos en español descargados de internet, para cuando el vídeo no trae audio en castellano ni subtítulos propios.
 * Se piden a OpenSubtitles (a través de su addon de Stremio, sin clave) con el código de IMDb y el nombre de la versión,
 * igual que hace la app de Android con su proveedor «OpenSubtitles».
 */
object ExternalSubtitles {
    @Serializable
    private data class Item(val id: String = "", val url: String = "", val lang: String = "")

    @Serializable
    private data class Reply(val subtitles: List<Item> = emptyList())

    private val castellano = setOf("spa", "es", "es-es", "spa-es")
    private val latino = setOf("spl", "spn", "ea", "es-419", "es-mx")

    /** Ruta del archivo .srt guardado (listo para dárselo al reproductor), o null si no se ha encontrado ninguno. */
    suspend fun spanish(imdbId: String, season: Int?, episode: Int?, release: String, saveAs: String? = null): String? {
        return try {
            val id = if (season != null && episode != null) "series/$imdbId:$season:$episode" else "movie/$imdbId"
            val extra = if (release.isNotBlank()) "/filename=" + encodeUrl(release.take(200)) else ""
            val reply = withTimeoutOrNull(12_000) {
                Net.getJson<Reply>("https://opensubtitles-v3.strem.io/subtitles/$id$extra.json")
            } ?: return null
            val usable = reply.subtitles.filter { it.url.startsWith("http") }
            // Primero el de España; si no hay, el de Latinoamérica (siguen el orden de relevancia de la web).
            val chosen = usable.firstOrNull { it.lang.lowercase() in castellano }
                ?: usable.firstOrNull { it.lang.lowercase() in latino }
                ?: return null
            val bytes = withTimeoutOrNull(20_000) {
                val response = Net.http.get(chosen.url)
                if (response.status.value !in 200..299) null else response.readRawBytes()
            } ?: return null
            if (bytes.isEmpty() || bytes.size > 3_000_000) return null
            val name = saveAs ?: ("subtitle_es_" + (imdbId + season + episode).hashCode().toString(16) + ".srt")
            Storage.write(name, toUtf8(bytes))
            Storage.location + "/" + name
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** Casi todos llegan en UTF-8; los antiguos vienen en Windows-1252/Latin-1 y se pasan a UTF-8 para que salgan bien las tildes. */
    private fun toUtf8(bytes: ByteArray): String {
        val text = try {
            bytes.decodeToString(throwOnInvalidSequence = true)
        } catch (e: Exception) {
            buildString { for (b in bytes) append((b.toInt() and 0xFF).toChar()) }
        }
        return text.removePrefix("\uFEFF")
    }
}
