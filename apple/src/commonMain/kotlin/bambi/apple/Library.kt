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
)

/** "Mi lista" y "Seguir viendo": se guardan en un archivo junto a los ajustes. */
class Library {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val fileName = "library.json"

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
}
