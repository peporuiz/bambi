package bambi.apple

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontFamily
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Lo que cambia entre plataformas. En iPhone y iPad lo implementa `Platform.ios.kt`. */

/** Abre un enlace en otra app (Infuse, VLC, Safari…). Devuelve false si el sistema no puede abrirlo. */
expect fun openExternal(url: String): Boolean

/** ¿Hay alguna app instalada que sepa abrir este tipo de enlace (por ejemplo `infuse://`)? */
expect fun canOpen(url: String): Boolean

/** ¿Puede la app reproducir [url] dentro de sí misma? (con VLC integrado, casi todo; si no, solo MP4/HLS) */
expect fun canPlayEmbedded(url: String): Boolean

/** Reproduce [url] dentro de la app, a pantalla completa. [title] se ve arriba; [options] es un [PlayOptions] en JSON. */
expect fun playEmbedded(url: String, title: String, options: String): Boolean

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

/**
 * Lo que el reproductor integrado necesita saber además del enlace. Todo en milisegundos; -1 = no hay dato.
 * Se pasa a Swift como JSON para no depender de tipos numéricos del puente.
 */
@Serializable
data class PlayOptions(
    val startMs: Int = 0,
    val recapStartMs: Int = -1,
    val recapEndMs: Int = -1,
    val introStartMs: Int = -1,
    val introEndMs: Int = -1,
    /** Cuándo empiezan los títulos de crédito del final (-1 = no se sabe: el botón sale en el último minuto). */
    val creditsStartMs: Int = -1,
    /** "T2 · E6": el episodio que viene después (vacío = no hay siguiente, no se enseña el botón). */
    val nextLabel: String = "",
    /** Salto fijo en segundos cuando no hay datos de la serie (0 = no ofrecerlo). */
    val fallbackSkipSec: Int = 0,
    /** Segunda línea bajo el título: "T2 · E5 · Nombre del episodio". */
    val subtitle: String = "",
    /** "es" = elegir sola la pista de audio en castellano; "orig" = dejar la que traiga el vídeo. */
    val audioLang: String = "es",
    /** Si no hay audio en castellano, activar los subtítulos en español. */
    val subsFallback: Boolean = true,
    /** Botones del reproductor en rojo (true) o en blanco (false). */
    val redButtons: Boolean = true,
)

private val optionsJson = Json { encodeDefaults = true }

/** Las opciones de reproducción como texto JSON, tal como las lee el reproductor. */
fun optionsToJson(options: PlayOptions): String = optionsJson.encodeToString(PlayOptions.serializer(), options)

/** Aviso de progreso de lo que se está reproduciendo (lo llama el reproductor cada pocos segundos y al cerrar). */
object PlaybackHub {
    var listener: ((Long, Long) -> Unit)? = null

    /** Lo llama el reproductor cuando ya sabe cuánto dura el vídeo (sirve para afinar los tiempos de saltar). */
    var onDuration: ((Long) -> Unit)? = null

    /** Lo pone la parte Swift: recibe opciones nuevas (JSON de [PlayOptions]) para el vídeo que se está viendo. */
    var sendPlan: ((String) -> Unit)? = null

    /** Lo llama el reproductor al pulsar "Siguiente episodio". */
    var onNext: (() -> Unit)? = null

    /** Lo pone la parte Swift: enseña un aviso corto en el reproductor (por ejemplo, "No hay más episodios"). */
    var sendNotice: ((String) -> Unit)? = null

    /** Lo llama el reproductor cuando no hay audio ni subtítulos en español y quiere buscar unos en internet. */
    var onSubtitles: (() -> Unit)? = null

    /** Lo pone la parte Swift: carga en el reproductor un archivo de subtítulos (la ruta del .srt). */
    var sendSubtitle: ((String) -> Unit)? = null

    fun requestNext() {
        onNext?.invoke()
    }

    fun requestSubtitles() {
        onSubtitles?.invoke()
    }

    fun notice(text: String) {
        sendNotice?.invoke(text)
    }

    fun report(positionMs: Long, durationMs: Long) {
        listener?.invoke(positionMs, durationMs)
    }

    fun duration(durationMs: Long) {
        onDuration?.invoke(durationMs)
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
    fun open(url: String, preference: String, title: String = "", options: PlayOptions = PlayOptions()): String {
        val embedded = canPlayEmbedded(url)
        if (preference == "embedded" || (preference == "auto" && embedded)) {
            if (embedded && playEmbedded(url, title, optionsToJson(options))) return "Reproduciendo…"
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
