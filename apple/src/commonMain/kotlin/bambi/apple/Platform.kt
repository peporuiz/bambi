package bambi.apple

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontFamily
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig

/** Lo que cambia entre plataformas. En iPhone y iPad lo implementa `Platform.ios.kt`. */

/** Abre un enlace en otra app (Infuse, VLC, Safari…). Devuelve false si el sistema no puede abrirlo. */
expect fun openExternal(url: String): Boolean

/** ¿Hay alguna app instalada que sepa abrir este tipo de enlace (por ejemplo `infuse://`)? */
expect fun canOpen(url: String): Boolean

/** Copia un texto al portapapeles. */
expect fun copyToClipboard(text: String)

/** Cliente de internet de la plataforma. [config] se aplica encima de los ajustes propios del sistema. */
expect fun platformHttpClient(config: HttpClientConfig<*>.() -> Unit): HttpClient

/** Lee un archivo de recursos que viene dentro de la app (logo, piezas de la animación, tipografía). */
expect fun readAsset(name: String): ByteArray?

/** Fecha de hoy como [año, mes, día]. */
expect fun currentDateParts(): List<Int>

/** Convierte los bytes de un PNG o JPG en una imagen. */
expect fun decodeImage(bytes: ByteArray): ImageBitmap?

/** Crea una tipografía a partir de los bytes de un archivo .ttf. */
expect fun fontFamilyFromBytes(identity: String, data: ByteArray): FontFamily

/** Carpeta privada de la app donde se guardan ajustes y listas. */
expect object Storage {
    val location: String
    fun read(name: String): String?
    fun write(name: String, text: String)
}

/** Codifica un texto para meterlo dentro de un enlace (todo salvo letras, números y -._~ se convierte en %XX). */
fun encodeUrl(value: String): String = buildString {
    val hex = "0123456789ABCDEF"
    for (byte in value.encodeToByteArray()) {
        val code = byte.toInt() and 0xFF
        val ch = code.toChar()
        if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '.' || ch == '_' || ch == '~') {
            append(ch)
        } else {
            append('%')
            append(hex[code shr 4])
            append(hex[code and 15])
        }
    }
}

/** Reproductores externos de iPhone y iPad. Infuse y VLC abren casi cualquier formato, también MKV. */
object ExternalPlayer {
    private const val INFUSE = "infuse://"
    private const val VLC = "vlc-x-callback://"

    private fun infuseUrl(url: String) = "infuse://x-callback-url/play?url=" + encodeUrl(url)
    private fun vlcUrl(url: String) = "vlc-x-callback://x-callback-url/stream?url=" + encodeUrl(url)

    /** Abre [url] en el reproductor elegido (auto, infuse o vlc) y devuelve un mensaje para el usuario. */
    fun open(url: String, preference: String): String {
        val order = when (preference) {
            "infuse" -> listOf("infuse")
            "vlc" -> listOf("vlc")
            else -> listOf("infuse", "vlc")
        }
        for (player in order) {
            if (player == "infuse" && canOpen(INFUSE)) {
                if (openExternal(infuseUrl(url))) return "Abriendo en Infuse…"
            }
            if (player == "vlc" && canOpen(VLC)) {
                if (openExternal(vlcUrl(url))) return "Abriendo en VLC…"
            }
        }
        return when (preference) {
            "infuse" -> "Infuse no está instalado. Instálalo desde la App Store o elige otro reproductor en Ajustes."
            "vlc" -> "VLC no está instalado. Instálalo desde la App Store o elige otro reproductor en Ajustes."
            else -> "No hay Infuse ni VLC instalados. Instala uno desde la App Store (son gratuitos) o copia el enlace."
        }
    }

    fun openLink(url: String): Boolean = openExternal(url)
}
