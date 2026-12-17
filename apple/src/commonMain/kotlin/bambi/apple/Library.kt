package bambi.apple

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class LibraryData(
    val myList: List<Poster> = emptyList(),
    /** Lo último que has reproducido, lo más reciente primero. */
    val recent: List<Poster> = emptyList(),
    /** Qué se estaba viendo (y por dónde iba), un registro por título, el más reciente primero. */
    val resume: List<ResumeEntry> = emptyList(),
)

/** Dónde se quedó un título: para películas solo la posición; para series, también temporada y episodio. */
@Serializable
data class ResumeEntry(
    val poster: Poster,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeName: String = "",
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    /** true cuando el episodio anterior se acabó y este es el siguiente (empieza desde cero). */
    val isNext: Boolean = false,
) {
    val fraction: Float
        get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    /** "T2 · E5" para series, vacío para películas. */
    val episodeCode: String
        get() = if (season != null && episode != null) "T$season · E$episode" else ""
}

/** "Mi lista" y "Seguir viendo" de un perfil: se guardan en un archivo propio junto a los ajustes. */
class Library(private val fileName: String = "library.json") {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    var data by mutableStateOf(load())
        private set

    private fun load(): LibraryData =
        Storage.read(fileName)
            ?.let { text -> runCatching { json.decodeFromString(LibraryData.serializer(), text) }.getOrNull() }
            ?: LibraryData()

    private fun update(new: LibraryData) {
        data = new
        runCatching { Storage.write(fileName, json.encodeToString(LibraryData.serializer(), new)) }
    }

    fun contains(p: Poster): Boolean = data.myList.any { it.id == p.id && it.isTv == p.isTv }

    fun toggle(p: Poster) {
        update(
            if (contains(p)) {
                data.copy(myList = data.myList.filterNot { it.id == p.id && it.isTv == p.isTv })
            } else {
                data.copy(myList = listOf(p) + data.myList)
            },
        )
    }

    fun played(p: Poster) {
        val rest = data.recent.filterNot { it.id == p.id && it.isTv == p.isTv }
        update(data.copy(recent = (listOf(p) + rest).take(20)))
    }

    fun clearRecent() = update(data.copy(recent = emptyList()))

    /** Lo que se estaba viendo de este título, si hay algo guardado. */
    fun resumeFor(p: Poster): ResumeEntry? = data.resume.firstOrNull { it.poster.id == p.id && it.poster.isTv == p.isTv }

    /**
     * Guarda por dónde va la reproducción. Al llegar casi al final (95 %) la película se da por vista y se quita;
     * en una serie se deja preparado el episodio siguiente.
     */
    fun saveProgress(
        poster: Poster,
        season: Int?,
        episode: Int?,
        episodeName: String,
        positionMs: Long,
        durationMs: Long,
    ) {
        if (positionMs < 3_000) return
        val rest = data.resume.filterNot { it.poster.id == poster.id && it.poster.isTv == poster.isTv }
        val finished = durationMs > 0 && positionMs >= durationMs * 95 / 100
        val entry = when {
            finished && poster.isTv && season != null && episode != null ->
                ResumeEntry(poster, season, episode + 1, "", 0, 0, isNext = true)
            finished -> null
            else -> ResumeEntry(poster, season, episode, episodeName, positionMs, durationMs)
        }
        update(data.copy(resume = (listOfNotNull(entry) + rest).take(12)))
    }

    fun dropResume(p: Poster) =
        update(data.copy(resume = data.resume.filterNot { it.poster.id == p.id && it.poster.isTv == p.isTv }))
}
