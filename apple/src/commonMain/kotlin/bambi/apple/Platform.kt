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

/** ¿Puede la app reproducir [url] dentro de sí misma? (con VLC integrado, casi todo; si no, solo MP4/HLS) */
expect fun canPlayEmbedded(url: String): Boolean

/** Reproduce [url] dentro de la app, a pantalla completa. [title] se ve arriba; con [introSkipSeconds] > 0 sale el botón "Saltar introducción". */
expect fun playEmbedded(url: String, title: String, introSkipSeconds: Int): Boolean

/** Lo último que se copió (para el botón Pegar de las claves). */
expect fun readClipboard(): String?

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

/** Reproducción: el reproductor integrado de la app (VLC) y, si no estuviera, Infuse o VLC como apps externas. */
object ExternalPlayer {
    private const val INFUSE = "infuse://"
    private const val VLC = "vlc-x-callback://"

    private fun infuseUrl(url: String) = "infuse://x-callback-url/play?url=" + encodeUrl(url)
    private fun vlcUrl(url: String) = "vlc-x-callback://x-callback-url/stream?url=" + encodeUrl(url)

    /** ¿El reproductor de Apple (sin VLC) sabe abrir este enlace? Se mira la extensión del archivo. */
    fun isNativeFormat(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return listOf(".mp4", ".m4v", ".mov", ".m3u8").any { path.endsWith(it) }
    }

    /** Reproduce [url] según la preferencia (auto, embedded, infuse o vlc) y devuelve un mensaje para el usuario. */
    fun open(url: String, preference: String, title: String = "", introSkipSeconds: Int = 0): String {
        val embedded = canPlayEmbedded(url)
        if (preference == "embedded" || (preference == "auto" && embedded)) {
            if (embedded && playEmbedded(url, title, introSkipSeconds)) return "Reproduciendo…"
            return "El reproductor integrado no puede abrir este vídeo. " + openExternalPlayer(url, "auto")
        }
        return openExternalPlayer(url, preference)
    }

    private fun openExternalPlayer(url: String, preference: String): String {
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
