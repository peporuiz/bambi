package bambi.apple

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Servicios debrid que entiende Torrentio (la clave de cada uno se pasa en la ruta de la petición). */
enum class Debrid(val id: String, val title: String, val keyLabel: String, val keyHelp: String) {
    REAL_DEBRID("realdebrid", "Real-Debrid", "Token de Real-Debrid", "En real-debrid.com/apitoken (ábrelo en Safari)"),
    ALL_DEBRID("alldebrid", "AllDebrid", "Clave API de AllDebrid", "La creas en alldebrid.com/apikeys"),
    TORBOX("torbox", "TorBox", "Clave API de TorBox", "En torbox.app → Settings"),
    PREMIUMIZE("premiumize", "Premiumize", "Clave API de Premiumize", "En premiumize.me/account"),
    DEBRID_LINK("debridlink", "Debrid-Link", "Clave API de Debrid-Link", "En debrid-link.com/webapp/apikey"),
    OFFCLOUD("offcloud", "Offcloud", "Clave API de Offcloud", "En offcloud.com/#/account");

    companion object {
        fun of(id: String): Debrid = entries.firstOrNull { it.id == id } ?: REAL_DEBRID
    }
}

/** Claves y preferencias. Se guardan en la carpeta privada de la app, no salen del iPhone o iPad. */
@Serializable
data class AppConfig(
    val tmdbKey: String = "",
    /** realdebrid, alldebrid, torbox, premiumize, debridlink u offcloud */
    val debridService: String = "realdebrid",
    val debridToken: String = "",
    /** Clave de cada servicio, para no perderla al cambiar de uno a otro. */
    val debridTokens: Map<String, String> = emptyMap(),
    /** auto, infuse o vlc */
    val player: String = "auto",
    /** Segundos que salta el botón flotante "Saltar introducción" de las series. */
    val skipIntroSeconds: Int = 85,
    /** Si no hay datos de la serie, ofrecer un salto fijo de [skipIntroSeconds] (por defecto no, para no saltar de más). */
    val skipFallback: Boolean = false,
    /** "es" = elegir sola la pista de audio en castellano al empezar; "orig" = no tocar el audio. */
    val audioLang: String = "es",
    /** Si el vídeo no trae audio en castellano, poner los subtítulos en español. */
    val subsFallback: Boolean = true,
    /** Iconos del reproductor en rojo (true) o blancos (false). */
    val redButtons: Boolean = true,

    // Fuentes
    /** Pone antes las fuentes en castellano. */
    val spanishFirst: Boolean = true,
    /** Solo enseña fuentes en castellano. */
    val spanishOnly: Boolean = false,
    /** Solo enseña las fuentes que ya están en caché del servicio debrid. */
    val onlyCached: Boolean = false,
    /** Si ninguna fuente está en caché, descargar la mejor en el servicio debrid y esperar a que esté lista. */
    val downloadUncached: Boolean = true,
    /** auto, 4k, 1080p o 720p */
    val preferredQuality: String = "auto",
    /** Tamaño máximo en GB; 0 = sin límite. */
    val maxSizeGb: Int = 0,
    /** Tamaño máximo en GB de lo que se descarga al dispositivo con «Descargar»; 0 = sin límite. */
    val downloadMaxGb: Int = 8,
    /** Nombres de [com.shieldstream.tv.model.Quality] excluidos. */
    val excludedQualities: Set<String> = emptySet(),
    /** Nombres de [com.shieldstream.tv.model.HdrType] excluidos. */
    val excludedHdr: Set<String> = emptySet(),
    /** Nombres de [com.shieldstream.tv.model.AudioCodec] excluidos. */
    val excludedAudio: Set<String> = emptySet(),
    /** Buscadores de fuentes activos (los identificadores de [Sources.providers]). */
    val providers: Set<String> = Sources.defaultProviders,
    /** Direcciones de manifiesto de addons de Stremio (AIOStreams…), una por línea. */
    val addonUrls: String = "",

    // Aplicación
    /** Reproduce al tocar un episodio (si no, solo lo selecciona). */
    val autoPlayEpisode: Boolean = true,
    /** Rota los destacados de la portada cada 10 segundos. */
    val featuredRotation: Boolean = true,
    /** Enseña la animación de entrada al abrir la app. */
    val intro: Boolean = true,
    /** Pregunta "¿Quién está viendo ahora?" al abrir la app (si no, entra directo con el último perfil). */
    val askProfile: Boolean = true,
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
    private const val FILE = "config.json"
    val path: String get() = Storage.location + "/" + FILE

    fun load(): AppConfig {
        val text = Storage.read(FILE) ?: return AppConfig()
        return runCatching { json.decodeFromString(AppConfig.serializer(), text) }.getOrDefault(AppConfig())
    }

    fun save(config: AppConfig) {
        Storage.write(FILE, json.encodeToString(AppConfig.serializer(), config))
    }
}
