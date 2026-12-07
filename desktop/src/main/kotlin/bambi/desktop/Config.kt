package bambi.desktop

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** Servicios debrid que entiende Torrentio (la clave de cada uno se pasa en la ruta de la petición). */
enum class Debrid(val id: String, val title: String, val keyLabel: String, val keyHelp: String) {
    REAL_DEBRID("realdebrid", "Real-Debrid", "Token de Real-Debrid", "Lo encuentras en real-debrid.com/apitoken"),
    ALL_DEBRID("alldebrid", "AllDebrid", "Clave API de AllDebrid", "La creas en alldebrid.com/apikeys"),
    TORBOX("torbox", "TorBox", "Clave API de TorBox", "En torbox.app → Settings"),
    PREMIUMIZE("premiumize", "Premiumize", "Clave API de Premiumize", "En premiumize.me/account"),
    DEBRID_LINK("debridlink", "Debrid-Link", "Clave API de Debrid-Link", "En debrid-link.com/webapp/apikey"),
    OFFCLOUD("offcloud", "Offcloud", "Clave API de Offcloud", "En offcloud.com/#/account");

    companion object {
        fun of(id: String): Debrid = entries.firstOrNull { it.id == id } ?: REAL_DEBRID
    }
}

/** Claves y preferencias. Se guardan en un archivo del usuario, no salen del Mac. */
@Serializable
data class AppConfig(
    val tmdbKey: String = "",
    /** realdebrid, alldebrid, torbox, premiumize, debridlink u offcloud */
    val debridService: String = "realdebrid",
    val debridToken: String = "",
    /** Clave de cada servicio, para no perderla al cambiar de uno a otro. */
    val debridTokens: Map<String, String> = emptyMap(),
    /** auto, vlc o iina */
    val player: String = "auto",

    // Fuentes
    /** Pone antes las fuentes en castellano. */
    val spanishFirst: Boolean = true,
    /** Solo enseña fuentes en castellano. */
    val spanishOnly: Boolean = false,
    /** Solo enseña las fuentes que ya están en caché del servicio debrid. */
    val onlyCached: Boolean = false,
    /** auto, 4k, 1080p o 720p */
    val preferredQuality: String = "auto",
    /** Tamaño máximo en GB; 0 = sin límite. */
    val maxSizeGb: Int = 0,
    /** Nombres de [com.shieldstream.tv.model.Quality] excluidos. */
    val excludedQualities: Set<String> = emptySet(),
    /** Nombres de [com.shieldstream.tv.model.HdrType] excluidos. */
    val excludedHdr: Set<String> = emptySet(),
    /** Nombres de [com.shieldstream.tv.model.AudioCodec] excluidos. */
    val excludedAudio: Set<String> = emptySet(),

    // Aplicación
    /** Reproduce al pulsar un episodio (si no, solo lo selecciona). */
    val autoPlayEpisode: Boolean = true,
    /** Rota los destacados de la portada cada 10 segundos. */
    val featuredRotation: Boolean = true,
    /** Enseña la animación de entrada al abrir la app. */
    val intro: Boolean = true,
    /** Identificadores de las categorías visibles bajo la portada del Inicio. */
    val homeCategories: List<String> = listOf(
        "acclaimed", "classics", "drama", "spanish", "action", "comedy", "scifi", "kids", "family", "docs",
    ),
) {
    val debrid: Debrid get() = Debrid.of(debridService)
    val hasExclusions: Boolean
        get() = excludedQualities.isNotEmpty() || excludedHdr.isNotEmpty() || excludedAudio.isNotEmpty() || maxSizeGb > 0
}

object ConfigStore {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }
    val dir = File(System.getProperty("user.home"), "Library/Application Support/Bambi")
    private val file = File(dir, "config.json")
    val path: String get() = file.absolutePath

    fun load(): AppConfig =
        runCatching { json.decodeFromString(AppConfig.serializer(), file.readText()) }.getOrDefault(AppConfig())

    fun save(config: AppConfig) {
        dir.mkdirs()
        file.writeText(json.encodeToString(AppConfig.serializer(), config))
        // Solo lectura y escritura para el propio usuario.
        runCatching {
            file.setReadable(false, false)
            file.setReadable(true, true)
            file.setWritable(false, false)
            file.setWritable(true, true)
        }
    }
}
