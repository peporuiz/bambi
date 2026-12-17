package bambi.apple

import com.shieldstream.tv.network.dto.TmdbTranslationsDto
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/*
 * Cómo se llama un título en los torrents y cómo reconocer qué release es de qué título.
 * Es la parte "inteligente" de los buscadores propios de la app original (ReleaseTitles, ShowNameFilter y
 * CastellanoMatcher), escrita sin nada de Java para que funcione en iPhone y iPad.
 */

private const val ACCENTS_FROM = "áàâäãåéèêëíìîïóòôöõúùûüñçÁÀÂÄÃÅÉÈÊËÍÌÎÏÓÒÔÖÕÚÙÛÜÑÇ"
private const val ACCENTS_TO = "aaaaaaeeeeiiiiooooouuuuncAAAAAAEEEEIIIIOOOOOUUUUNC"
private val ACCENT_MAP: Map<Char, Char> =
    ACCENTS_FROM.indices.associate { ACCENTS_FROM[it] to ACCENTS_TO.getOrElse(it) { ACCENTS_FROM[it] } }

/** Quita las tildes (los buscadores de torrents no las llevan). */
fun deaccent(s: String): String = buildString {
    for (c in s) append(ACCENT_MAP[c] ?: c)
}.trim()

/** Solo letras y números en minúscula: sirve para comparar nombres. */
fun nameKey(s: String): String = deaccent(s).lowercase().filter { it in 'a'..'z' || it in '0'..'9' }

/** Los nombres de un título: el que se usa para buscar y todos los demás para reconocer sus releases. */
class TitleInfo(
    /** Nombre en inglés (el que suelen llevar los torrents). */
    val releaseTitle: String,
    /** Todos los nombres: español, inglés y original. */
    val names: List<String>,
    /** Anime japonés: episodios por temporada (para la numeración absoluta). null si no es anime. */
    val animeSeasons: Map<Int, Int>?,
)

object ReleaseTitles {
    private val lock = Mutex()
    private val cache = HashMap<String, TitleInfo>()
    private val seasonStarts = HashMap<String, Int>()

    private fun englishTitle(t: TmdbTranslationsDto?): String? =
        t?.translations?.firstOrNull { it.iso_639_1 == "en" }?.data
            ?.let { it.title ?: it.name }
            ?.takeIf { it.isNotBlank() }

    /** Los nombres de [poster] en TMDB (una petición por título, se guarda en memoria). Si falla, vale el nombre de la app. */
    suspend fun of(poster: Poster, key: String): TitleInfo = lock.withLock {
        val cacheKey = (if (poster.isTv) "tv" else "movie") + poster.id
        cache[cacheKey]?.let { return@withLock it }
        val fallback = TitleInfo(poster.title, listOf(poster.title), null)
        val info = try {
            if (poster.isTv) {
                val d = Net.tmdb.tvDetails(poster.id, key, append = "translations")
                val names = buildList {
                    add(poster.title)
                    add(d.name)
                    d.original_name?.let { add(it) }
                    d.translations?.translations.orEmpty()
                        .filter { it.iso_639_1 == "es" || it.iso_639_1 == "en" }
                        .forEach { t -> t.data?.name?.let { add(it) } }
                }.filter { it.isNotBlank() }.distinct()
                val anime = if (d.original_language == "ja" && d.genres.any { it.id == 16 }) {
                    d.seasons.filter { it.season_number > 0 }.associate { it.season_number to it.episode_count }
                } else {
                    null
                }
                TitleInfo(englishTitle(d.translations) ?: d.original_name ?: poster.title, names, anime)
            } else {
                val d = Net.tmdb.movieDetails(poster.id, key, append = "translations")
                val names = buildList {
                    add(poster.title)
                    add(d.title)
                    d.original_title?.let { add(it) }
                    d.translations?.translations.orEmpty()
                        .filter { it.iso_639_1 == "es" || it.iso_639_1 == "en" }
                        .forEach { t -> t.data?.title?.let { add(it) } }
                }.filter { it.isNotBlank() }.distinct()
                TitleInfo(englishTitle(d.translations) ?: d.original_title ?: poster.title, names, null)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            fallback
        }
        val fixed = if (info.releaseTitle.isBlank()) fallback else info
        cache[cacheKey] = fixed
        fixed
    }

    /** Número absoluto del capítulo en un anime (los fansubs numeran 1, 2… 75 sin temporadas), o null. */
    suspend fun absoluteEpisode(poster: Poster, info: TitleInfo, season: Int, episode: Int, key: String): Int? {
        val counts = info.animeSeasons ?: return null
        val cacheKey = "${poster.id}:$season"
        val start = seasonStarts[cacheKey] ?: run {
            val first = try {
                Net.tmdb.tvSeason(poster.id, season, key).episodes.minOfOrNull { it.episode_number }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } ?: 1
            seasonStarts[cacheKey] = first
            first
        }
        if (start > 1) return episode
        var before = 0
        for (s in 1 until season) before += counts[s] ?: return null
        return before + episode
    }
}

/**
 * Las webs españolas (MejorTorrent, Wolfmax4k, DonTorrent…) se buscan por título y los addons mezclan series parecidas
 * ("Dragon Ball" trae Dragon Ball Z, "Juego de tronos" trae "El juego de la pirámide"…): se reproducía OTRA serie.
 * Aquí se saca el nombre de la serie de cada release y se compara con los nombres de TMDB.
 * Es prudente: si no se puede sacar un nombre claro, se deja pasar.
 */
object ShowNameFilter {
    private val ARTICLES = setOf("the", "a", "an", "el", "la", "los", "las", "un", "una", "les", "le", "il", "lo", "gli")

    private val SEPARATOR = Regex(
        "^\\d{1,4}(?=[\\s._-])|\\s+-\\s+|\\(|\\[|" +
            "(?:^|[^a-z0-9])(?:s\\d{1,2}(?:e\\d{0,3})?|t\\d{1,2}e\\d{1,3}|e\\d{2,4}|\\d{1,2}x\\d{1,3}|" +
            "episod(?:e|io)|epis[oó]dio|ep|temporada|season|temp|cap(?:itulo)?|complet[ao]|parte|primera|segunda|tercera|" +
            "cuarta|quinta|(?:19|20)\\d{2}|\\d{3,4}p|hdtv|web|webrip|bluray|bdrip|dvdrip|microhd)(?![a-z0-9])",
        RegexOption.IGNORE_CASE,
    )
    private val AKA = Regex("(?:^|[^a-z])a\\.?k\\.?a\\.?(?![a-z])", RegexOption.IGNORE_CASE)
    private val LEADING_TAGS = Regex("^(\\[[^\\]]*\\]\\s*)+")
    private val YEAR_IN_PARENS = Regex("\\(\\d{4}\\)")

    /** true = la release es de este título (o no se puede saber). [movie]: en películas basta con que empiece igual. */
    fun matches(release: String, titles: List<String>, movie: Boolean = false): Boolean {
        val keys = titleKeys(titles)
        return showPart(release).split(AKA).any { part ->
            val releaseKey = key(words(part))
            releaseKey.length < 3 || releaseKey.none { it.isLetter() } || releaseKey in keys ||
                (movie && keys.any { it.startsWith(releaseKey) })
        }
    }

    private fun showPart(release: String): String {
        val s = release.trim().replace(LEADING_TAGS, "")
        val m = SEPARATOR.find(s) ?: return s
        return s.substring(0, m.range.first)
    }

    private fun titleKeys(titles: List<String>): Set<String> = buildSet {
        titles.forEach { t ->
            val base = t.replace(YEAR_IN_PARENS, "")
            add(key(words(base)))
            if (':' in base) add(key(words(base.substringBefore(':'))))
        }
    }

    private fun words(s: String): List<String> =
        deaccent(s).lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }

    private fun key(words: List<String>): String {
        var i = 0
        while (i < words.size - 1 && words[i] in ARTICLES) i++
        return words.drop(i).joinToString("")
    }
}

/**
 * Buscador de castellano: las webs españolas publican con el título en español y a su manera
 * ("Juego de Tronos - Temporada 1 [HDTV][Cap.101][Castellano]"), así que las búsquedas normales no las encuentran.
 * Aquí se preparan búsquedas con los títulos en español y se decide qué resultados valen: tienen que decir que traen
 * castellano, ser de este título y, en series, cubrir el episodio (S01E01, 1x01, "Cap.101" o la temporada completa).
 */
class CastellanoMatcher(
    titles: List<String>,
    private val season: Int?,
    private val episode: Int?,
    private val year: Int?,
) {
    // Solo títulos en alfabeto latino: con el original en japonés o coreano no se encuentra nada en webs españolas.
    private val latin = titles.map { deaccent(it) }.filter { t -> t.any { it.isLetter() } && t.all { it.code < 0x250 } }.distinct()

    /** Búsquedas que se lanzan (sin tildes: los índices no las llevan). */
    val queries: List<String> = buildList {
        latin.take(MAX_TITLES).forEach { t ->
            if (season != null) add("$t temporada $season")
            add("$t castellano")
            if (season == null && year != null) add("$t $year")
        }
    }.distinct()

    private val titleRxs: List<Regex> = latin.mapNotNull { t ->
        val parts = t.split(Regex("[^A-Za-z0-9]+")).filter { it.isNotBlank() }
        if (parts.isEmpty()) {
            null
        } else {
            Regex(
                "^(?:\\[[^\\]]*\\]\\s*)*" + parts.joinToString("[\\W_]+") { Regex.escape(it) } +
                    "(?:$|[\\W_]+(?:\\(?(?:19|20)\\d{2}|s\\d|season|temporada|temp\\b|\\d{1,2}\\s*[ªºa°]\\s*temporada|" +
                    "complet|\\d{3,4}p|\\d+x\\d|cap|castellano|spanish|espa[ñn]ol|\\[|\\())",
                RegexOption.IGNORE_CASE,
            )
        }
    }
    private val episodeRx: Regex? = if (season != null && episode != null) {
        Regex("s0*${season}\\W?e0*$episode(?!\\d)|(?:^|\\D)0*${season}x0*$episode(?!\\d)", RegexOption.IGNORE_CASE)
    } else {
        null
    }
    private val packRx: Regex? = season?.let {
        Regex(
            "\\bS0*$it\\b(?!\\s*E\\d)|season\\s*0*$it\\b|temporada[\\s._-]*0*$it(?!\\d)|temp\\.?\\s*0*$it(?!\\d)|" +
                "(?:^|\\D)0*$it\\s*[ªºa°]\\s*temporada|serie\\s+completa",
            RegexOption.IGNORE_CASE,
        )
    }

    /** ¿Es de este título, dice castellano y cubre el episodio? */
    fun accepts(name: String): Boolean {
        if (!saysCastellano(name)) return false
        val plain = deaccent(name)
        if (titleRxs.none { it.containsMatchIn(plain) }) return false
        if (season == null || episode == null) return year == null || plain.contains(year.toString())
        // Con capítulo indicado ("Cap.103", "1x03") manda el capítulo; si no, vale el pack de la temporada.
        capRange(plain)?.let { return season * 100 + episode in it }
        if (ANY_EPISODE.containsMatchIn(plain)) return episodeRx!!.containsMatchIn(plain)
        return packRx!!.containsMatchIn(plain)
    }

    /** true = es un episodio suelto; false = un pack de temporada del que hay que elegir el capítulo. */
    fun isSingle(name: String): Boolean {
        val plain = deaccent(name)
        return capRange(plain) != null || ANY_EPISODE.containsMatchIn(plain)
    }

    private fun capRange(name: String): IntRange? {
        val m = CAP.find(name) ?: return null
        val first = m.groupValues[1].toIntOrNull() ?: return null
        val last = m.groupValues[2].toIntOrNull() ?: first
        return first..maxOf(first, last)
    }

    private companion object {
        const val MAX_TITLES = 3
        val CAP = Regex("cap(?:itulo)?s?[\\s._-]*(\\d{3,4})(?:\\s*[_-]\\s*(\\d{3,4}))?", RegexOption.IGNORE_CASE)
        val ANY_EPISODE = Regex("s\\d{1,2}\\W?e\\d{1,3}|(?:^|\\D)\\d{1,2}x\\d{1,3}(?!\\d)", RegexOption.IGNORE_CASE)
    }
}

/** ¿El nombre de la release dice que el audio es castellano? (misma regla que las etiquetas "ES" de la lista). */
fun saysCastellano(release: String): Boolean = classifyLanguage("", release).first == SourceLang.CASTELLANO
