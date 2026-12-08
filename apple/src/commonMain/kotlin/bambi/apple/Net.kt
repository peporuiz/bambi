package bambi.apple

import com.shieldstream.tv.model.Lang
import com.shieldstream.tv.network.dto.TmdbCollectionDto
import com.shieldstream.tv.network.dto.TmdbMovieDetailDto
import com.shieldstream.tv.network.dto.TmdbMovieDto
import com.shieldstream.tv.network.dto.TmdbPaginated
import com.shieldstream.tv.network.dto.TmdbPersonDto
import com.shieldstream.tv.network.dto.TmdbSearchResponse
import com.shieldstream.tv.network.dto.TmdbSearchResultDto
import com.shieldstream.tv.network.dto.TmdbSeasonDto
import com.shieldstream.tv.network.dto.TmdbTvDetailDto
import com.shieldstream.tv.network.dto.TmdbTvDto
import com.shieldstream.tv.network.dto.TorrentioStreamResponse
import com.shieldstream.tv.network.dto.RdUserDto
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.Json

/** Error de servidor (por ejemplo 401 = clave rechazada). */
class HttpStatusException(val code: Int) : Exception("Error HTTP $code")

object Net {
    val parser = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    val http: HttpClient by lazy {
        platformHttpClient {
            install(HttpTimeout) {
                connectTimeoutMillis = 10_000
                requestTimeoutMillis = 45_000
                socketTimeoutMillis = 45_000
            }
        }
    }

    /** Pide [url] (con [params] y [headers]) y convierte la respuesta JSON en [T]. */
    suspend inline fun <reified T> getJson(
        url: String,
        params: Map<String, String> = emptyMap(),
        headers: Map<String, String> = emptyMap(),
    ): T {
        val response = http.get(url) {
            for ((name, value) in params) parameter(name, value)
            for ((name, value) in headers) header(name, value)
        }
        val code = response.status.value
        if (code !in 200..299) throw HttpStatusException(code)
        return parser.decodeFromString<T>(response.bodyAsText())
    }

    /** Pide [url] y devuelve el texto tal cual, con el código de respuesta. */
    suspend fun getText(url: String, headers: Map<String, String> = emptyMap()): Pair<Int, String> {
        val response = http.get(url) {
            for ((name, value) in headers) header(name, value)
        }
        return response.status.value to response.bodyAsText()
    }

    val tmdb = TmdbClient()
    val torrentio = TorrentioClient()
    val realDebrid = RealDebridClient()
}

/** Las peticiones de TMDB que usa la app, con los mismos nombres que en la versión de Mac. */
class TmdbClient {
    private val base = "https://api.themoviedb.org/3/"

    private suspend inline fun <reified T> call(path: String, key: String, extra: Map<String, String> = emptyMap()): T =
        Net.getJson(base + path, mapOf("api_key" to key, "language" to Lang.current.tmdb) + extra)

    private fun page(n: Int) = mapOf("page" to n.toString())

    suspend fun trendingAllWeek(key: String, page: Int = 1): TmdbPaginated<TmdbSearchResultDto> =
        call("trending/all/week", key, page(page))

    suspend fun nowPlayingMovies(key: String, page: Int = 1): TmdbPaginated<TmdbMovieDto> =
        call("movie/now_playing", key, page(page) + ("region" to Lang.current.region))

    suspend fun popularMovies(key: String, page: Int = 1): TmdbPaginated<TmdbMovieDto> = call("movie/popular", key, page(page))

    suspend fun popularTv(key: String, page: Int = 1): TmdbPaginated<TmdbTvDto> = call("tv/popular", key, page(page))

    suspend fun topRatedMovies(key: String, page: Int = 1): TmdbPaginated<TmdbMovieDto> = call("movie/top_rated", key, page(page))

    suspend fun topRatedTv(key: String, page: Int = 1): TmdbPaginated<TmdbTvDto> = call("tv/top_rated", key, page(page))

    suspend fun trendingMovies(key: String, page: Int = 1): TmdbPaginated<TmdbMovieDto> = call("trending/movie/week", key, page(page))

    suspend fun trendingTv(key: String, page: Int = 1): TmdbPaginated<TmdbTvDto> = call("trending/tv/week", key, page(page))

    suspend fun discoverMovies(key: String, genres: String, page: Int = 1): TmdbPaginated<TmdbMovieDto> =
        call(
            "discover/movie", key,
            mapOf("with_genres" to genres, "sort_by" to "popularity.desc", "vote_count.gte" to "300") + page(page),
        )

    suspend fun discoverTv(key: String, genres: String, page: Int = 1): TmdbPaginated<TmdbTvDto> =
        call(
            "discover/tv", key,
            mapOf("with_genres" to genres, "sort_by" to "popularity.desc", "vote_count.gte" to "100") + page(page),
        )

    suspend fun discoverMovieQuery(key: String, params: Map<String, String>): TmdbPaginated<TmdbMovieDto> =
        call("discover/movie", key, params)

    suspend fun discoverTvQuery(key: String, params: Map<String, String>): TmdbPaginated<TmdbTvDto> =
        call("discover/tv", key, params)

    suspend fun search(key: String, query: String): TmdbSearchResponse =
        call("search/multi", key, mapOf("query" to query))

    suspend fun movieDetails(id: Int, key: String, append: String = "credits,videos"): TmdbMovieDetailDto =
        call(
            "movie/$id",
            key,
            mapOf(
                "append_to_response" to append,
                "include_image_language" to "es,en,null",
                "include_video_language" to "es,en,null",
            ),
        )

    suspend fun tvDetails(id: Int, key: String, append: String = "external_ids,credits,videos"): TmdbTvDetailDto =
        call(
            "tv/$id",
            key,
            mapOf(
                "append_to_response" to append,
                "include_image_language" to "es,en,null",
                "include_video_language" to "es,en,null",
            ),
        )

    suspend fun tvSeason(id: Int, season: Int, key: String): TmdbSeasonDto = call("tv/$id/season/$season", key)

    suspend fun collection(id: Int, key: String): TmdbCollectionDto = call("collection/$id", key)

    suspend fun person(id: Int, key: String, append: String = "combined_credits"): TmdbPersonDto =
        call("person/$id", key, mapOf("append_to_response" to append))

    /** "Más como esto". */
    suspend fun recommendations(type: String, id: Int, key: String): TmdbPaginated<TmdbSearchResultDto> =
        call("$type/$id/recommendations", key)
}

class TorrentioClient {
    /** [config] es, por ejemplo, `realdebrid=CLAVE` (la clave ya codificada para un enlace). */
    suspend fun streamsWithConfig(config: String, type: String, id: String): TorrentioStreamResponse =
        Net.getJson("https://torrentio.strem.fun/$config/stream/$type/$id.json")
}

class RealDebridClient {
    suspend fun user(token: String): RdUserDto =
        Net.getJson("https://api.real-debrid.com/rest/1.0/user", headers = mapOf("Authorization" to "Bearer $token"))
}
