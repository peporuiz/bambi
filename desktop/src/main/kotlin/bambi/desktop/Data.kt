package bambi.desktop

import com.shieldstream.tv.model.Lang
import com.shieldstream.tv.network.api.RealDebridApi
import com.shieldstream.tv.network.api.TmdbApi
import com.shieldstream.tv.network.api.TorrentioApi
import com.shieldstream.tv.network.dto.TmdbEpisodeDto
import com.shieldstream.tv.network.dto.TmdbMovieDto
import com.shieldstream.tv.network.dto.TmdbSearchResultDto
import com.shieldstream.tv.network.dto.TmdbTvDto
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Un título (película o serie) tal y como se enseña en las listas. */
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

data class Detail(
    val poster: Poster,
    val genres: String,
    val tagline: String?,
    val imdbId: String?,
    val seasons: List<Int>,
    /** Minutos: duración de la película o de un episodio medio. */
    val runtime: Int? = null,
)

/** Una fuente de vídeo ya lista para reproducir (enlace directo de Real-Debrid vía Torrentio). */
data class StreamOption(
    val name: String,
    val detail: String,
    val url: String,
    val cached: Boolean,
    /** Nombre de la versión (primera línea que da Torrentio). */
    val release: String = "",
    /** 4K, 1080p, 720p… (vacío si no se sabe). */
    val quality: String = "",
    val size: String = "",
    val seeds: Int? = null,
    val spanish: Boolean = false,
)

object Net {
    val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private fun retrofit(baseUrl: String, httpClient: OkHttpClient): Retrofit =
        Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(httpClient)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()

    val tmdb: TmdbApi by lazy {
        val withLanguage = client.newBuilder()
            .addInterceptor { chain ->
                val request = chain.request()
                val url = request.url.newBuilder().addQueryParameter("language", Lang.current.tmdb).build()
                chain.proceed(request.newBuilder().url(url).build())
            }
            .build()
        retrofit("https://api.themoviedb.org/", withLanguage).create(TmdbApi::class.java)
    }

    val torrentio: TorrentioApi by lazy {
        retrofit("https://torrentio.strem.fun/", client).create(TorrentioApi::class.java)
    }

    val realDebrid: RealDebridApi by lazy {
        retrofit("https://api.real-debrid.com/", client).create(RealDebridApi::class.java)
    }
}

object Repo {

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

    /** Botones de categoría bajo la portada del Inicio. */
    data class CategorySpec(val id: String, val title: String)

    val categories = listOf(
        CategorySpec("acclaimed", "Aclamadas"),
        CategorySpec("classics", "Películas Clásicas"),
        CategorySpec("drama", "Dramas"),
        CategorySpec("spanish", "Cine Español"),
        CategorySpec("action", "Acción"),
        CategorySpec("comedy", "Comedia"),
        CategorySpec("scifi", "Ciencia Ficción"),
        CategorySpec("kids", "Infantil"),
        CategorySpec("family", "Familia"),
        CategorySpec("docs", "Documentales"),
    )

    private fun <T> interleave(a: List<T>, b: List<T>): List<T> {
        val out = ArrayList<T>(a.size + b.size)
        for (i in 0 until maxOf(a.size, b.size)) {
            a.getOrNull(i)?.let { out.add(it) }
            b.getOrNull(i)?.let { out.add(it) }
        }
        return out
    }

    suspend fun category(key: String, id: String): List<Poster> = coroutineScope {
        val api = Net.tmdb
        suspend fun both(movie: Map<String, String>, tv: Map<String, String>?): List<Poster> = coroutineScope {
            val movies = async {
                (1..2).flatMap { page -> api.discoverMovieQuery(key, movie + ("page" to page.toString())).results }
                    .map { it.toPoster() }
            }
            val shows = async {
                if (tv == null) {
                    emptyList()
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
            "spanish" -> both(
                mapOf("with_original_language" to "es", "sort_by" to "popularity.desc", "vote_count.gte" to "200"),
                mapOf("with_original_language" to "es", "sort_by" to "popularity.desc", "vote_count.gte" to "100"),
            )
            "action" -> both(genreQuery("28", 300), genreQuery("10759", 100))
            "comedy" -> both(genreQuery("35", 300), genreQuery("35", 100))
            "scifi" -> both(genreQuery("878", 300), genreQuery("10765", 100))
            "kids" -> both(genreQuery("16", 300), genreQuery("10762", 50))
            "family" -> both(genreQuery("10751", 300), genreQuery("10751", 100))
            "docs" -> both(genreQuery("99", 50), genreQuery("99", 30))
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

    suspend fun detail(base: Poster, key: String): Detail {
        if (!base.isTv) {
            val d = Net.tmdb.movieDetails(base.id, key)
            val poster = base.copy(
                overview = d.overview.ifBlank { base.overview },
                backdrop = d.backdrop_path ?: base.backdrop,
            )
            return Detail(poster, d.genres.joinToString(" · ") { it.name }, d.tagline, d.imdb_id, emptyList(), d.runtime?.takeIf { it > 0 })
        }
        val d = Net.tmdb.tvDetails(base.id, key)
        val poster = base.copy(
            overview = d.overview.ifBlank { base.overview },
            backdrop = d.backdrop_path ?: base.backdrop,
        )
        val seasons = d.seasons.map { it.season_number }.filter { it > 0 }
        return Detail(poster, d.genres.joinToString(" · ") { it.name }, d.tagline, d.external_ids?.imdb_id, seasons, d.episode_run_time.firstOrNull()?.takeIf { it > 0 })
    }

    suspend fun episodes(tvId: Int, season: Int, key: String): List<TmdbEpisodeDto> =
        Net.tmdb.tvSeason(tvId, season, key).episodes

    /**
     * Fuentes para un título. Torrentio, con la clave de Real-Debrid en la ruta, devuelve enlaces
     * que Real-Debrid convierte en descarga directa; basta con pasárselos a un reproductor.
     */
    suspend fun streams(imdbId: String, season: Int?, episode: Int?, debridService: String, debridToken: String): List<StreamOption> {
        val type = if (season != null && episode != null) "series" else "movie"
        val id = if (type == "series") "$imdbId:$season:$episode" else imdbId
        val service = if (debridService == "alldebrid") "alldebrid" else "realdebrid"
        val config = service + "=" + URLEncoder.encode(debridToken, "UTF-8")
        val response = Net.torrentio.streamsWithConfig(config, type, id)
        return response.streams
            .filter { !it.url.isNullOrBlank() }
            .map { s -> parseStream(s.name, s.title.ifBlank { s.description.orEmpty() }, s.url.orEmpty()) }
    }

    private val SIZE_REGEX = Regex("(\\d+(?:[.,]\\d+)?)\\s*(GB|MB)", RegexOption.IGNORE_CASE)
    private val SEEDS_REGEX = Regex("\\uD83D\\uDC64\\s*(\\d+)")
    private val QUALITY_REGEX = Regex("(2160p|4k|1080p|720p|480p)", RegexOption.IGNORE_CASE)
    private val SPANISH_REGEX = Regex("\\uD83C\\uDDEA\\uD83C\\uDDF8|castellano|espa(ñ|n)ol|spanish|\\bspa\\b|\\blatino\\b", RegexOption.IGNORE_CASE)

    private fun parseStream(name: String, title: String, url: String): StreamOption {
        val quality = QUALITY_REGEX.find(name + " " + title)?.value?.lowercase().orEmpty().let {
            when (it) {
                "2160p", "4k" -> "4K"
                "" -> ""
                else -> it
            }
        }
        val size = SIZE_REGEX.find(title)?.let { it.groupValues[1].replace(',', '.') + " " + it.groupValues[2].uppercase() }.orEmpty()
        return StreamOption(
            name = name.replace("\n", " · "),
            detail = title.replace("\n", "  "),
            url = url,
            cached = CACHED_TAG.containsMatchIn(name),
            release = title.lineSequence().firstOrNull().orEmpty(),
            quality = quality,
            size = size,
            seeds = SEEDS_REGEX.find(title)?.groupValues?.get(1)?.toIntOrNull(),
            spanish = SPANISH_REGEX.containsMatchIn(title),
        )
    }

    private fun qualityRank(q: String): Int = when (q) {
        "4K" -> 4
        "1080p" -> 3
        "720p" -> 2
        "" -> 0
        else -> 1
    }

    /** Orden de la lista y de "Reproducir": en caché primero, luego castellano, calidad y semillas. */
    fun sortSources(list: List<StreamOption>, spanishOnly: Boolean): List<StreamOption> =
        list.filter { !spanishOnly || it.spanish }
            .sortedWith(
                compareByDescending<StreamOption> { it.cached }
                    .thenByDescending { it.spanish }
                    .thenByDescending { qualityRank(it.quality) }
                    .thenByDescending { it.seeds ?: 0 },
            )

    private val CACHED_TAG = Regex("\\[\\w+\\+\\]")

    /** Comprueba el token del servicio elegido y devuelve un mensaje para mostrar. */
    suspend fun testDebrid(service: String, token: String): String {
        if (service == "alldebrid") {
            val request = okhttp3.Request.Builder()
                .url("https://api.alldebrid.com/v4/user?agent=bambi")
                .header("Authorization", "Bearer $token")
                .build()
            val body = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                Net.client.newCall(request).execute().use { it.body?.string().orEmpty() }
            }
            return if (body.contains("\"status\":\"success\"") || body.contains("\"status\": \"success\"")) {
                "AllDebrid correcto"
            } else {
                "AllDebrid: la clave no es válida"
            }
        }
        val user = Net.realDebrid.user("Bearer $token")
        return "Real-Debrid correcto: ${user.username}"
    }

    /** Texto legible para errores de red o de claves. */
    fun explain(e: Throwable): String = when {
        e is HttpException && e.code() == 401 -> "Clave rechazada (error 401). Revisa las claves en Ajustes."
        e is HttpException -> "Error del servidor (${e.code()})."
        else -> e.message ?: "Error desconocido."
    }
}
