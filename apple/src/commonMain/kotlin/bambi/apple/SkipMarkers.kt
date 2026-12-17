package bambi.apple

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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

    // Respaldo: SkipDB (https://skipdb.tv), otra base comunitaria que se consulta con el código de IMDb.
    @Serializable
    private data class BackupSegment(
        @SerialName("start_ms") val startMs: Long? = null,
        @SerialName("end_ms") val endMs: Long? = null,
        val match: String? = null,
        val confidence: Double? = null,
    )

    @Serializable
    private data class BackupSegments(
        val intro: BackupSegment? = null,
        val recap: BackupSegment? = null,
        val outro: BackupSegment? = null,
    )

    @Serializable
    private data class BackupResponse(val segments: BackupSegments? = null)

    private val cache = mutableMapOf<String, PlayOptions>()

    /**
     * Devuelve los tiempos del episodio (o [PlayOptions] vacío si no se encuentran o la web no responde a tiempo).
     * Pregunta a TheIntroDB y, a la vez, a SkipDB (si se conoce el código de IMDb): lo que falte en una se rellena con la otra.
     */
    suspend fun fetch(
        tmdbId: Int,
        season: Int,
        episode: Int,
        durationMs: Long? = null,
        timeoutMs: Long = 5_000,
        imdbId: String? = null,
    ): PlayOptions {
        // Con la duración del vídeo las bases eligen la versión que mejor encaja; se guarda por tramos de 20 s.
        val key = "$tmdbId/$season/$episode/${durationMs?.let { it / 20_000 } ?: 0}/${imdbId.orEmpty()}"
        cache[key]?.let { return it }
        return coroutineScope {
            val main = async { primary(tmdbId, season, episode, durationMs, timeoutMs) }
            val backup = async {
                if (imdbId.isNullOrBlank()) null else backup(imdbId, season, episode, durationMs, timeoutMs)
            }
            val first = main.await()
            val second = backup.await()
            val merged = if (second == null) first.options else fill(first.options, second)
            if (first.cacheable) cache[key] = merged
            merged
        }
    }

    private class Primary(val options: PlayOptions, val cacheable: Boolean)

    private suspend fun primary(tmdbId: Int, season: Int, episode: Int, durationMs: Long?, timeoutMs: Long): Primary {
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
            } ?: return Primary(PlayOptions(), false)
            val recap = pick(response.recap)
            val intro = pick(response.intro)
            Primary(
                PlayOptions(
                    recapStartMs = recap?.first ?: -1,
                    recapEndMs = recap?.second ?: -1,
                    introStartMs = intro?.first ?: -1,
                    introEndMs = intro?.second ?: -1,
                    creditsStartMs = pickCredits(response.credits) ?: -1,
                ),
                true,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpStatusException) {
            // 404: la base de datos no conoce este episodio. Se recuerda para no volver a preguntar.
            Primary(PlayOptions(), e.code == 404)
        } catch (e: Exception) {
            Primary(PlayOptions(), false)
        }
    }

    private suspend fun backup(imdbId: String, season: Int, episode: Int, durationMs: Long?, timeoutMs: Long): PlayOptions? {
        return try {
            val response = withTimeoutOrNull(timeoutMs) {
                Net.getJson<BackupResponse>(
                    "https://api.skipdb.tv/api/segments",
                    params = buildMap {
                        put("imdb_id", imdbId)
                        put("season", season.toString())
                        put("episode", episode.toString())
                        if (durationMs != null && durationMs > 0) put("duration", (durationMs / 1000).toString())
                    },
                )
            } ?: return null
            val segments = response.segments ?: return null
            val recap = pickBackup(segments.recap)
            val intro = pickBackup(segments.intro)
            val credits = segments.outro?.takeIf { usable(it) }?.startMs
                ?.takeIf { it in 300_000 until Int.MAX_VALUE.toLong() }?.toInt()
            PlayOptions(
                recapStartMs = recap?.first ?: -1,
                recapEndMs = recap?.second ?: -1,
                introStartMs = intro?.first ?: -1,
                introEndMs = intro?.second ?: -1,
                creditsStartMs = credits ?: -1,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** Un tramo de SkipDB solo vale si no está marcado como fuera de rango y la base lo da por razonablemente seguro. */
    private fun usable(segment: BackupSegment): Boolean =
        segment.match != "out-of-range" && (segment.confidence == null || segment.confidence >= 0.4)

    private fun pickBackup(segment: BackupSegment?): Pair<Int, Int>? {
        if (segment == null || !usable(segment)) return null
        val start = segment.startMs ?: 0L
        val end = segment.endMs ?: return null
        val length = end - start
        return if (start >= 0 && length in 3_000..480_000 && end < Int.MAX_VALUE) start.toInt() to end.toInt() else null
    }

    /** Lo que ya hay manda; lo que falta se rellena con la segunda base. */
    private fun fill(a: PlayOptions, b: PlayOptions): PlayOptions {
        val recapOk = a.recapEndMs >= 0
        val introOk = a.introEndMs >= 0
        return a.copy(
            recapStartMs = if (recapOk) a.recapStartMs else b.recapStartMs,
            recapEndMs = if (recapOk) a.recapEndMs else b.recapEndMs,
            introStartMs = if (introOk) a.introStartMs else b.introStartMs,
            introEndMs = if (introOk) a.introEndMs else b.introEndMs,
            creditsStartMs = if (a.creditsStartMs >= 0) a.creditsStartMs else b.creditsStartMs,
        )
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
