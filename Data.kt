package bambi.apple

import com.shieldstream.tv.model.AudioCodec
import com.shieldstream.tv.model.HdrType
import com.shieldstream.tv.model.Quality
import com.shieldstream.tv.network.dto.TmdbEpisodeDto
import com.shieldstream.tv.network.dto.TmdbMovieDto
import com.shieldstream.tv.network.dto.TmdbPersonCrewCreditDto
import com.shieldstream.tv.network.dto.TmdbSearchResultDto
import com.shieldstream.tv.network.dto.TmdbTvDto
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable

/** Un título (película o serie) tal y como se enseña en las listas. */
@Serializable
data class Poster(
    val id: Int,
    val isTv: Boolean,
    val title: String,
    val poster: String?,
    val backdrop: String?,
    val year: String,
    val rating: Double,
    val overview: String,
    val genreIds: List<Int> = emptyList(),
)

data class PosterRow(val title: String, val items: List<Poster>)

data class Person(
    val id: Int,
    val name: String,
    val role: String?,
    val photo: String?,
    /** Dirección o creación (se enseña con etiqueta). */
    val crew: Boolean = false,
)

data class Detail(
    val poster: Poster,
    val genres: String,
    val tagline: String?,
    val imdbId: String?,
    val seasons: List<Int>,
    /** Minutos: duración de la película o de un episodio medio. */
    val runtime: Int? = null,
    val people: List<Person> = emptyList(),
    val trailerKey: String? = null,
    val collectionId: Int? = null,
    val collectionName: String? = null,
)

data class PersonInfo(
    val name: String,
    val biography: String,
    val photo: String?,
    val department: String?,
    val birthday: String?,
    val place: String?,
    val movies: List<Poster>,
    val shows: List<Poster>,
)

/** Qué se oye en una fuente, deducido del título que da Torrentio. */
enum class SourceLang(val badge: String) {
    CASTELLANO("ES"),
    LATINO("LAT"),

    /** Solo subtítulos en español (el audio no está en español). */
    SUBS("SUBS"),
    OTHER(""),
}

private val ES_FLAG = "\uD83C\uDDEA\uD83C\uDDF8"
private val LATAM_FLAGS = listOf("\uD83C\uDDF2\uD83C\uDDFD", "\uD83C\uDDE6\uD83C\uDDF7", "\uD83C\uDDE8\uD83C\uDDF4", "\uD83C\uDDE8\uD83C\uDDF1")
private val SUB_PHRASES = Regex(
    "((es|spa|esp|spanish|espa(ñ|n)ol|castellano|latino)[ ._-]*subs?|multi[ ._-]*subs?|subs?[ ._-]*(es|spa|esp|spanish|espa(ñ|n)ol|castellano|latino)?|subtitulad[oa]s?|subtitles?|vose|vos)",
    RegexOption.IGNORE_CASE,
)
private val CASTELLANO_WORDS = Regex(
    "(^|[^a-z])(castellano|castilian|espa(ñ|n)ol|spanish|spa|esp|es-en|es-es|iberico)([^a-z]|$)",
    RegexOption.IGNORE_CASE,
)
private val LATINO_WORDS = Regex("(^|[^a-z])(latino|latin|lat|es-419|es-mx)([^a-z]|$)", RegexOption.IGNORE_CASE)

/**
 * Deduce el idioma del audio. Las banderas de Torrentio no bastan: una release con muchas banderas suele traer
 * solo subtítulos en muchos idiomas y el audio original en inglés. Por eso:
 *  - un buscador español (MejorTorrent, Wolfmax4k) o la palabra "Castellano" en el nombre cuentan como audio en castellano;
 *  - la bandera de España solo vale si hay pocas banderas (versión doblada o dual);
 *  - lo que viene detrás de "Subs" no cuenta como audio.
 */
fun classifyLanguage(name: String, title: String): Pair<SourceLang, String> {
    val lines = title.lines()
    val release = lines.firstOrNull().orEmpty()
    val providerLine = lines.firstOrNull { it.contains("\u2699") }.orEmpty()
    val provider = providerLine.substringAfter("\u2699", "").replace("\uFE0F", "").trim()
    val flagLine = lines.lastOrNull { it.contains("\uD83C") }.orEmpty()
    val audioText = release.replace(SUB_PHRASES, " ").lowercase()
    val hadSubs = SUB_PHRASES.containsMatchIn(release)

    val spanishTracker = provider.equals("MejorTorrent", true) || provider.equals("Wolfmax4k", true)
    val castellanoWord = CASTELLANO_WORDS.containsMatchIn(audioText)
    // Cada bandera son dos símbolos especiales seguidos, de ahí la división entre 2.
    val flags = flagLine.count { it == '\uD83C' } / 2
    val esFlag = flagLine.contains(ES_FLAG)
    val latinoMark = LATINO_WORDS.containsMatchIn(audioText) || LATAM_FLAGS.any { flagLine.contains(it) } ||
        provider.equals("Cinecalidad", true)

    val lang = when {
        castellanoWord -> SourceLang.CASTELLANO
        spanishTracker -> SourceLang.CASTELLANO
        esFlag && flags in 1..3 && !hadSubs -> SourceLang.CASTELLANO
        latinoMark -> SourceLang.LATINO
        esFlag || CASTELLANO_WORDS.containsMatchIn(release.lowercase()) -> SourceLang.SUBS
        else -> SourceLang.OTHER
    }
    return lang to provider
}

/** Una fuente de vídeo ya lista para reproducir (enlace directo del servicio debrid vía Torrentio). */
data class StreamOption(
    val name: String,
    val detail: String,
    val url: String,
    val cached: Boolean,
    /** Nombre de la versión (primera línea que da Torrentio). */
    val release: String = "",
    val quality: Quality = Quality.UNKNOWN,
    val hdr: HdrType = HdrType.SDR,
    val audio: List<AudioCodec> = emptyList(),
    val size: String = "",
    val sizeGb: Double? = null,
    val seeds: Int? = null,
    /** Idioma del audio según lo que se deduce del título (ver [classifyLanguage]). */
    val lang: SourceLang = SourceLang.OTHER,
    /** Buscador de donde sale la fuente (MejorTorrent, Wolfmax4k, EXT…). */
    val provider: String = "",
) {
    /** Audio en castellano (lo único que cuenta para "Solo castellano" y "Castellano primero"). */
    val spanish: Boolean get() = lang == SourceLang.CASTELLANO

    val qualityLabel: String get() = if (quality == Quality.UNKNOWN) "" else quality.label
}

object Repo {

    /** Ejecuta algo secundario (reparto, relacionadas…): si falla, devuelve null sin molestar al usuario. */
    suspend fun <T> quiet(block: suspend () -> T): T? = try {
        block()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun String?.yearOf(): String = this?.take(4).orEmpty()

    private fun TmdbMovieDto.toPoster() =
        Poster(id, false, title, poster_path, backdrop_path, release_date.yearOf(), vote_average, overview)

    private fun TmdbTvDto.toPoster() =
        Poster(id, true, name, poster_path, backdrop_path, first_air_date.yearOf(), vote_average, overview)

    private fun TmdbSearchResultDto.toPoster(): Poster? = when (media_type) {
        "movie" -> Poster(id, false, title.orEmpty(), poster_path, backdrop_path, release_date.yearOf(), vote_average, overview, genre_ids)
        "tv" -> Poster(id, true, name.orEmpty(), poster_path, backdrop_path, first_air_date.yearOf(), vote_average, overview, genre_ids)
        else -> null
    }

    suspend fun home(key: String): List<PosterRow> = coroutineScope {
        val api = Net.tmdb
        val trending = async { api.trendingAllWeek(key).results.mapNotNull { it.toPoster() } }
        val nowPlaying = async { api.nowPlayingMovies(key).results.map { it.toPoster() } }
        val popularMovies = async { api.popularMovies(key).results.map { it.toPoster() } }
        val popularTv = async { api.popularTv(key).results.map { it.toPoster() } }
        val topMovies = async { api.topRatedMovies(key).results.map { it.toPoster() } }
        val topTv = async { api.topRatedTv(key).results.map { it.toPoster() } }
        listOf(
            PosterRow("Tendencias de la semana", trending.await()),
            PosterRow("En cines", nowPlaying.await()),
            PosterRow("Películas populares", popularMovies.await()),
            PosterRow("Series populares", popularTv.await()),
            PosterRow("Películas mejor valoradas", topMovies.await()),
            PosterRow("Series mejor valoradas", topTv.await()),
        ).filter { it.items.isNotEmpty() }
    }

    suspend fun search(key: String, query: String): List<Poster> =
        Net.tmdb.search(key, query).results.mapNotNull { it.toPoster() }

    enum class Section { HOME, MOVIES, SERIES }

    /** Filas de las pestañas Películas y Series (la de Inicio es [home]). */
    suspend fun section(key: String, section: Section): List<PosterRow> = coroutineScope {
        val api = Net.tmdb
        when (section) {
            Section.HOME -> home(key)
            Section.MOVIES -> {
                val trending = async { api.trendingMovies(key).results.map { it.toPoster() } }
                val nowPlaying = async { api.nowPlayingMovies(key).results.map { it.toPoster() } }
                val popular = async { api.popularMovies(key).results.map { it.toPoster() } }
                val top = async { api.topRatedMovies(key).results.map { it.toPoster() } }
                val action = async { api.discoverMovies(key, "28").results.map { it.toPoster() } }
                val comedy = async { api.discoverMovies(key, "35").results.map { it.toPoster() } }
                val scifi = async { api.discoverMovies(key, "878").results.map { it.toPoster() } }
                val animation = async { api.discoverMovies(key, "16").results.map { it.toPoster() } }
                listOf(
                    PosterRow("Tendencias de la semana", trending.await()),
                    PosterRow("En cines", nowPlaying.await()),
                    PosterRow("Populares", popular.await()),
                    PosterRow("Mejor valoradas", top.await()),
                    PosterRow("Acción", action.await()),
                    PosterRow("Comedia", comedy.await()),
                    PosterRow("Ciencia ficción", scifi.await()),
                    PosterRow("Animación", animation.await()),
                ).filter { it.items.isNotEmpty() }
            }
            Section.SERIES -> {
                val trending = async { api.trendingTv(key).results.map { it.toPoster() } }
                val popular = async { api.popularTv(key).results.map { it.toPoster() } }
                val top = async { api.topRatedTv(key).results.map { it.toPoster() } }
                val drama = async { api.discoverTv(key, "18").results.map { it.toPoster() } }
                val comedy = async { api.discoverTv(key, "35").results.map { it.toPoster() } }
                val scifi = async { api.discoverTv(key, "10765").results.map { it.toPoster() } }
                val action = async { api.discoverTv(key, "10759").results.map { it.toPoster() } }
                listOf(
                    PosterRow("Tendencias de la semana", trending.await()),
                    PosterRow("Populares", popular.await()),
                    PosterRow("Mejor valoradas", top.await()),
                    PosterRow("Drama", drama.await()),
                    PosterRow("Comedia", comedy.await()),
                    PosterRow("Ciencia ficción y fantasía", scifi.await()),
                    PosterRow("Acción y aventura", action.await()),
                ).filter { it.items.isNotEmpty() }
            }
        }
    }

    /** Botones de categoría bajo la portada del Inicio (los que se ven los elige el usuario en Ajustes). */
    data class CategorySpec(val id: String, val title: String)

    val categories = listOf(
        CategorySpec("acclaimed", "Aclamadas"),
        CategorySpec("classics", "Películas Clásicas"),
        CategorySpec("drama", "Dramas"),
        CategorySpec("thrillers", "Suspense"),
        CategorySpec("horror", "Terror"),
        CategorySpec("crime", "Crimen"),
        CategorySpec("mystery", "Misterio"),
        CategorySpec("spanish", "Cine Español"),
        CategorySpec("action", "Acción"),
        CategorySpec("adventure", "Aventuras"),
        CategorySpec("comedy", "Comedia"),
        CategorySpec("fantasy", "Fantasía"),
        CategorySpec("scifi", "Ciencia Ficción"),
        CategorySpec("animation", "Animación"),
        CategorySpec("kids", "Infantil"),
        CategorySpec("romance", "Romance"),
        CategorySpec("family", "Familia"),
        CategorySpec("anime", "Anime"),
        CategorySpec("korean", "Coreano"),
        CategorySpec("docs", "Documentales"),
        CategorySpec("war", "Bélicas e Historia"),
        CategorySpec("western", "Western"),
        CategorySpec("music", "Música"),
        CategorySpec("reality", "Reality"),
    )

    private fun <T> interleave(a: List<T>, b: List<T>): List<T> {
        val out = ArrayList<T>(a.size + b.size)
        for (i in 0 until maxOf(a.size, b.size)) {
            a.getOrNull(i)?.let { out.add(it) }
            b.getOrNull(i)?.let { out.add(it) }
        }
        return out
    }

    private fun languageQuery(language: String, minVotes: Int) =
        mapOf("with_original_language" to language, "sort_by" to "popularity.desc", "vote_count.gte" to minVotes.toString())

    suspend fun category(key: String, id: String): List<Poster> = coroutineScope {
        val api = Net.tmdb
        suspend fun both(movie: Map<String, String>?, tv: Map<String, String>?): List<Poster> = coroutineScope {
            val movies = async {
                if (movie == null) {
                    emptyList<Poster>()
                } else {
                    (1..2).flatMap { page -> api.discoverMovieQuery(key, movie + ("page" to page.toString())).results }
                        .map { it.toPoster() }
                }
            }
            val shows = async {
                if (tv == null) {
                    emptyList<Poster>()
                } else {
                    (1..2).flatMap { page -> api.discoverTvQuery(key, tv + ("page" to page.toString())).results }
                        .map { it.toPoster() }
                }
            }
            interleave(movies.await(), shows.await()).distinctBy { it.isTv to it.id }
        }
        when (id) {
            "acclaimed" -> {
                val movies = async { (1..2).flatMap { api.topRatedMovies(key, it).results }.map { it.toPoster() } }
                val shows = async { (1..2).flatMap { api.topRatedTv(key, it).results }.map { it.toPoster() } }
                interleave(movies.await(), shows.await())
            }
            "classics" -> both(
                mapOf(
                    "sort_by" to "vote_average.desc",
                    "primary_release_date.lte" to "1985-12-31",
                    "vote_count.gte" to "1500",
                ),
                null,
            )
            "drama" -> both(genreQuery("18", 300), genreQuery("18", 100))
            "thrillers" -> both(genreQuery("53", 300), null)
            "horror" -> both(genreQuery("27", 300), null)
            "crime" -> both(genreQuery("80", 300), genreQuery("80", 100))
            "mystery" -> both(genreQuery("9648", 200), genreQuery("9648", 100))
            "spanish" -> both(languageQuery("es", 200), languageQuery("es", 100))
            "action" -> both(genreQuery("28", 300), genreQuery("10759", 100))
            "adventure" -> both(genreQuery("12", 300), genreQuery("10759", 100))
            "comedy" -> both(genreQuery("35", 300), genreQuery("35", 100))
            "fantasy" -> both(genreQuery("14", 300), genreQuery("10765", 100))
            "scifi" -> both(genreQuery("878", 300), genreQuery("10765", 100))
            "animation" -> both(genreQuery("16", 300), genreQuery("16", 100))
            "kids" -> both(genreQuery("16", 300), genreQuery("10762", 50))
            "romance" -> both(genreQuery("10749", 300), null)
            "family" -> both(genreQuery("10751", 300), genreQuery("10751", 100))
            "anime" -> both(
                languageQuery("ja", 100) + ("with_genres" to "16"),
                languageQuery("ja", 50) + ("with_genres" to "16"),
            )
            "korean" -> both(languageQuery("ko", 100), languageQuery("ko", 50))
            "docs" -> both(genreQuery("99", 50), genreQuery("99", 30))
            "war" -> both(genreQuery("10752|36", 300), genreQuery("10768", 50))
            "western" -> both(genreQuery("37", 100), genreQuery("37", 30))
            "music" -> both(genreQuery("10402", 100), null)
            "reality" -> both(null, genreQuery("10764", 30))
            else -> emptyList()
        }
    }

    private fun genreQuery(genre: String, minVotes: Int) =
        mapOf("with_genres" to genre, "sort_by" to "popularity.desc", "vote_count.gte" to minVotes.toString())

    private val GENRES = mapOf(
        28 to "Acción", 12 to "Aventura", 16 to "Animación", 35 to "Comedia", 80 to "Crimen",
        99 to "Documental", 18 to "Drama", 10751 to "Familia", 14 to "Fantasía", 36 to "Historia",
        27 to "Terror", 10402 to "Música", 9648 to "Misterio", 10749 to "Romance",
        878 to "Ciencia ficción", 53 to "Suspense", 10752 to "Bélica", 37 to "Western",
        10759 to "Acción y aventura", 10762 to "Infantil", 10764 to "Reality",
        10765 to "Ciencia ficción y fantasía", 10768 to "Bélica y política",
    )

    fun genreName(poster: Poster): String? = poster.genreIds.firstNotNullOfOrNull { GENRES[it] }

    private fun profileUrl(path: String?): String? = path?.let { "https://image.tmdb.org/t/p/w185$it" }

    private fun trailerOf(videos: List<com.shieldstream.tv.network.dto.TmdbVideoDto>?): String? {
        val youtube = videos.orEmpty().filter { it.site.equals("YouTube", true) }
        return (
            youtube.firstOrNull { it.type == "Trailer" && it.official }
                ?: youtube.firstOrNull { it.type == "Trailer" }
                ?: youtube.firstOrNull { it.type == "Teaser" }
            )?.key?.takeIf { it.isNotBlank() }
    }

    suspend fun detail(base: Poster, key: String): Detail {
        if (!base.isTv) {
            val d = Net.tmdb.movieDetails(base.id, key, append = "credits,videos")
            val poster = base.copy(
                overview = d.overview.ifBlank { base.overview },
                backdrop = d.backdrop_path ?: base.backdrop,
            )
            val directors = d.credits?.crew.orEmpty().filter { it.job == "Director" }.distinctBy { it.id }
                .map { Person(it.id, it.name, "Dirección", profileUrl(it.profile_path), crew = true) }
            val cast = d.credits?.cast.orEmpty().sortedBy { it.order }.take(24)
                .map { Person(it.id, it.name, it.character, profileUrl(it.profile_path)) }
            return Detail(
                poster = poster,
                genres = d.genres.joinToString(" · ") { it.name },
                tagline = d.tagline,
                imdbId = d.imdb_id,
                seasons = emptyList(),
                runtime = d.runtime?.takeIf { it > 0 },
                people = (directors + cast).distinctBy { it.id },
                trailerKey = trailerOf(d.videos?.results),
                collectionId = d.belongs_to_collection?.id,
                collectionName = d.belongs_to_collection?.name,
            )
        }
        val d = Net.tmdb.tvDetails(base.id, key, append = "external_ids,credits,videos")
        val poster = base.copy(
            overview = d.overview.ifBlank { base.overview },
            backdrop = d.backdrop_path ?: base.backdrop,
        )
        val seasons = d.seasons.map { it.season_number }.filter { it > 0 }
        val creators = d.created_by.distinctBy { it.id }
            .map { Person(it.id, it.name, "Creación", profileUrl(it.profile_path), crew = true) }
        val cast = d.credits?.cast.orEmpty().sortedBy { it.order }.take(24)
            .map { Person(it.id, it.name, it.character, profileUrl(it.profile_path)) }
        return Detail(
            poster = poster,
            genres = d.genres.joinToString(" · ") { it.name },
            tagline = d.tagline,
            imdbId = d.external_ids?.imdb_id,
            seasons = seasons,
            runtime = d.episode_run_time.firstOrNull()?.takeIf { it > 0 },
            people = (creators + cast).distinctBy { it.id },
            trailerKey = trailerOf(d.videos?.results),
        )
    }

    private fun TmdbSearchResultDto.toPosterAs(tv: Boolean): Poster =
        if (tv) {
            Poster(id, true, name ?: title.orEmpty(), poster_path, backdrop_path, first_air_date.yearOf(), vote_average, overview, genre_ids)
        } else {
            Poster(id, false, title ?: name.orEmpty(), poster_path, backdrop_path, release_date.yearOf(), vote_average, overview, genre_ids)
        }

    private fun TmdbPersonCrewCreditDto.toPoster(): Poster? = when (media_type) {
        "movie" -> Poster(id, false, title.orEmpty(), poster_path, backdrop_path, release_date.yearOf(), vote_average, overview, genre_ids)
        "tv" -> Poster(id, true, name.orEmpty(), poster_path, backdrop_path, first_air_date.yearOf(), vote_average, overview, genre_ids)
        else -> null
    }

    /** "Más como esto": recomendaciones de TMDB para el título. */
    suspend fun related(base: Poster, key: String): List<Poster> =
        Net.tmdb.recommendations(if (base.isTv) "tv" else "movie", base.id, key).results
            .filter { it.poster_path != null }
            .map { it.toPosterAs(base.isTv) }
            .take(20)

    /** Las películas de una saga, por orden de estreno. */
    suspend fun collection(id: Int, key: String): List<Poster> =
        Net.tmdb.collection(id, key).parts.map { it.toPosterAs(false) }.sortedBy { it.year }

    suspend fun person(id: Int, key: String): PersonInfo {
        val p = Net.tmdb.person(id, key)
        val credits = p.combined_credits
        val noise = setOf(10763, 10767) // noticias y programas de charla
        val fromCast = credits?.cast.orEmpty()
            .filter { it.genre_ids.none { g -> g in noise } }
            .mapNotNull { dto -> dto.toPoster()?.let { it to dto.popularity } }
        val fromCrew = credits?.crew.orEmpty()
            .filter { it.job == "Director" }
            .mapNotNull { dto -> dto.toPoster()?.let { it to dto.popularity } }
        val all = (fromCast + fromCrew)
            .filter { it.first.poster != null }
            .sortedByDescending { it.second }
            .map { it.first }
            .distinctBy { it.isTv to it.id }
            .take(60)
        return PersonInfo(
            name = p.name,
            biography = p.biography,
            photo = profileUrl(p.profile_path),
            department = p.known_for_department,
            birthday = p.birthday,
            place = p.place_of_birth,
            movies = all.filter { !it.isTv },
            shows = all.filter { it.isTv },
        )
    }

    suspend fun episodes(tvId: Int, season: Int, key: String): List<TmdbEpisodeDto> =
        Net.tmdb.tvSeason(tvId, season, key).episodes

    /**
     * Fuentes para un título. Torrentio, con la clave de Real-Debrid en la ruta, devuelve enlaces
     * que Real-Debrid convierte en descarga directa; basta con pasárselos a un reproductor.
     */
    suspend fun streams(
        imdbId: String,
        season: Int?,
        episode: Int?,
        debridService: String,
        debridToken: String,
        spanishBoost: Boolean = false,
    ): List<StreamOption> {
        val type = if (season != null && episode != null) "series" else "movie"
        val id = if (type == "series") "$imdbId:$season:$episode" else imdbId
        val service = Debrid.of(debridService).id
        // "language=spanish" hace que Torrentio ponga primero las versiones en español (MejorTorrent, Wolfmax4k…).
        val config = (if (spanishBoost) "language=spanish|" else "") + service + "=" + encodeUrl(debridToken)
        val response = Net.torrentio.streamsWithConfig(config, type, id)
        return response.streams
            .filter { !it.url.isNullOrBlank() }
            .map { s -> parseStream(s.name, s.title.ifBlank { s.description.orEmpty() }, s.url.orEmpty()) }
    }

    private val SIZE_REGEX = Regex("(\\d+(?:[.,]\\d+)?)\\s*(GB|MB)", RegexOption.IGNORE_CASE)
    private val CACHED_REGEX = Regex("\\[[A-Za-z0-9_]+\\+\\]")

    /** Número de personas que comparten (aparece tras el icono 👤 en el título que da Torrentio). */
    private fun seedsOf(title: String): Int? {
        val at = title.indexOf("\uD83D\uDC64")
        if (at < 0) return null
        val digits = title.substring(at + 2).trimStart().takeWhile { it.isDigit() }
        return digits.toIntOrNull()
    }

    private fun parseStream(name: String, title: String, url: String): StreamOption {
        val text = "$name $title"
        val (lang, provider) = classifyLanguage(name, title)
        val sizeMatch = SIZE_REGEX.find(title)
        val sizeGb = sizeMatch?.let { m ->
            val value = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: 0.0
            if (m.groupValues[2].equals("MB", ignoreCase = true)) value / 1024.0 else value
        }
        return StreamOption(
            name = name.replace("\n", " · "),
            detail = title.replace("\n", "  "),
            url = url,
            cached = CACHED_REGEX.containsMatchIn(name),
            release = title.lineSequence().firstOrNull().orEmpty(),
            quality = Quality.fromName(text),
            hdr = HdrType.fromName(text),
            audio = AudioCodec.parse(title).toList(),
            size = sizeMatch?.let { it.groupValues[1].replace(',', '.') + " " + it.groupValues[2].uppercase() }.orEmpty(),
            sizeGb = sizeGb,
            seeds = seedsOf(title),
            lang = lang,
            provider = provider,
        )
    }

    private fun isExcluded(o: StreamOption, cfg: AppConfig): Boolean =
        o.quality.name in cfg.excludedQualities ||
            o.hdr.name in cfg.excludedHdr ||
            o.audio.any { it.name in cfg.excludedAudio } ||
            (cfg.maxSizeGb > 0 && (o.sizeGb ?: 0.0) > cfg.maxSizeGb)

    /**
     * Orden de la lista y de "Reproducir", según los ajustes: en caché primero, castellano (si se pide), calidad
     * preferida y semillas. [showAll] se salta las exclusiones.
     */
    fun sortSources(
        list: List<StreamOption>,
        cfg: AppConfig,
        spanishOnly: Boolean = cfg.spanishOnly,
        showAll: Boolean = false,
    ): List<StreamOption> {
        val preferred = when (cfg.preferredQuality) {
            "4k" -> Quality.UHD_2160
            "1080p" -> Quality.FHD_1080
            "720p" -> Quality.HD_720
            else -> null
        }
        fun score(q: Quality): Int = when {
            preferred == null -> q.rank
            q.rank == preferred.rank -> 100
            q.rank < preferred.rank -> q.rank
            else -> -q.rank
        }
        return list
            .filter { !spanishOnly || it.spanish }
            .filter { !cfg.onlyCached || it.cached }
            .filter { showAll || !isExcluded(it, cfg) }
            .sortedWith(
                compareByDescending<StreamOption> { it.cached }
                    .thenByDescending { cfg.spanishFirst && it.spanish }
                    .thenByDescending { score(it.quality) }
                    .thenByDescending { it.seeds ?: 0 },
            )
    }

    private val CACHED_TAG = Regex("\\[\\w+\\+\\]")

    /** Comprueba la clave del servicio elegido y devuelve un mensaje para mostrar. */
    suspend fun testDebrid(service: String, token: String): String {
        if (token.isBlank()) return "Escribe primero la clave."
        return when (Debrid.of(service)) {
            Debrid.ALL_DEBRID -> {
                val (code, body) = Net.getText(
                    "https://api.alldebrid.com/v4/user?agent=bambi",
                    mapOf("Authorization" to "Bearer $token"),
                )
                if (code in 200..299 && body.replace(" ", "").contains("\"status\":\"success\"")) {
                    "AllDebrid correcto"
                } else {
                    "AllDebrid: la clave no es válida"
                }
            }
            Debrid.REAL_DEBRID -> "Real-Debrid correcto: ${Net.realDebrid.user(token).username}"
            else -> "Este servicio no se puede comprobar desde aquí; la clave se usará al buscar fuentes."
        }
    }

    /** Texto legible para errores de red o de claves. */
    fun explain(e: Throwable): String = when {
        e is HttpStatusException && e.code == 401 -> "Clave rechazada (error 401). Revisa las claves en Ajustes."
        e is HttpStatusException -> "Error del servidor (${e.code})."
        else -> e.message ?: "Error desconocido."
    }
}
