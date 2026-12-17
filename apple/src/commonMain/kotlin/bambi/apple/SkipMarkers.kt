package bambi.apple

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Tiempos del resumen y de la introducción de cada episodio, sacados de TheIntroDB (base de datos comunitaria,
 * gratuita y sin clave): https://api.theintrodb.org/v4/media?tmdb_id=…&season=…&episode=…
 * Cada episodio tiene sus propios tiempos, así que el botón se ajusta solo a cada serie.
 */
object SkipMarkers {
    @Serializable
    private data class Segment(
        @SerialName("start_ms") val startMs: Long? = null,
        @SerialName("end_ms") val endMs: Long? = null,
    )

    @Serializable
    private data class Response(
        val intro: List<Segment> = emptyList(),
        val recap: List<Segment> = emptyList(),
        val credits: List<Segment> = emptyList(),
    )

    private val cache = mutableMapOf<String, PlayOptions>()

    /** Devuelve los tiempos del episodio (o [PlayOptions] vacío si no se encuentran o la web no responde a tiempo). */
    suspend fun fetch(
        tmdbId: Int,
        season: Int,
        episode: Int,
        durationMs: Long? = null,
        timeoutMs: Long = 5_000,
    ): PlayOptions {
        // Con la duración del vídeo la base de datos elige la versión que mejor encaja; se guarda por tramos de 20 s.
        val key = "$tmdbId/$season/$episode/${durationMs?.let { it / 20_000 } ?: 0}"
        cache[key]?.let { return it }
        return try {
            val response = withTimeoutOrNull(timeoutMs) {
                Net.getJson<Response>(
                    "https://api.theintrodb.org/v4/media",
                    params = buildMap {
                        put("tmdb_id", tmdbId.toString())
                        put("season", season.toString())
                        put("episode", episode.toString())
                        if (durationMs != null && durationMs > 0) put("duration_ms", durationMs.toString())
                    },
                )
            } ?: return PlayOptions()
            val recap = pick(response.recap)
            val intro = pick(response.intro)
            val found = PlayOptions(
                recapStartMs = recap?.first ?: -1,
                recapEndMs = recap?.second ?: -1,
                introStartMs = intro?.first ?: -1,
                introEndMs = intro?.second ?: -1,
                creditsStartMs = pickCredits(response.credits) ?: -1,
            )
            cache[key] = found
            found
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpStatusException) {
            // 404: la base de datos no conoce este episodio. Se recuerda para no volver a preguntar.
            val none = PlayOptions()
            if (e.code == 404) cache[key] = none
            none
        } catch (e: Exception) {
            PlayOptions()
        }
    }

    /** Cuándo empiezan los títulos de crédito del final: el primer tramo que empieza pasados los 5 minutos. */
    private fun pickCredits(list: List<Segment>): Int? =
        list.mapNotNull { it.startMs }
            .filter { it in 300_000 until Int.MAX_VALUE.toLong() }
            .minOrNull()
            ?.toInt()

    /** Se queda con el primer tramo razonable: tiene principio y fin, y dura entre 3 segundos y 8 minutos. */
    private fun pick(list: List<Segment>): Pair<Int, Int>? {
        for (segment in list.sortedBy { it.startMs ?: 0L }) {
            val start = segment.startMs ?: 0L
            val end = segment.endMs ?: continue
            val length = end - start
            if (start >= 0 && length in 3_000..480_000 && end < Int.MAX_VALUE) return start.toInt() to end.toInt()
        }
        return null
    }
}
