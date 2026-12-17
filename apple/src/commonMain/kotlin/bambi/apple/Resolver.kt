package bambi.apple

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.ktor.client.request.delete
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.plugins.timeout
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.request
import io.ktor.http.parameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Fuentes que el usuario ha descartado por no funcionar: no vuelven a salir. Se restauran en Ajustes. */
object BrokenSources {
    private const val FILE = "broken_sources.json"
    private val listSerializer = ListSerializer(String.serializer())

    private fun load(): Set<String> {
        val text = Storage.read(FILE) ?: return emptySet()
        return try {
            Net.parser.decodeFromString(listSerializer, text).toSet()
        } catch (e: Exception) {
            emptySet()
        }
    }

    var keys: Set<String> by mutableStateOf(load())
        private set

    fun add(key: String) {
        keys = keys + key
        save()
    }

    fun clear() {
        keys = emptySet()
        save()
    }

    private fun save() {
        try {
            Storage.write(FILE, Net.parser.encodeToString(listSerializer, keys.toList()))
        } catch (e: Exception) {
            // Si no se puede guardar, la lista sigue valiendo hasta cerrar la app.
        }
    }
}

/** El resultado de comprobar una fuente: el enlace que se puede reproducir, o por qué no vale. */
class Resolution(
    val url: String?,
    val message: String? = null,
    /** El servicio no la tiene en caché (descargaría primero). */
    val notCached: Boolean = false,
    /** Hay que dejar de probar más fuentes (el servicio pide calma o ha bloqueado el acceso). */
    val stop: Boolean = false,
    /** El servicio ya la está descargando: esperando un poco, estará lista. */
    val downloading: Boolean = false,
)

/** La primera fuente de la lista que funciona (o el motivo de que ninguna lo haga). */
class WorkingSource(
    val option: StreamOption?,
    val url: String?,
    val message: String?,
    /** Había que dejar de probar (el servicio pide calma o ha bloqueado el acceso). */
    val stopped: Boolean = false,
    /** Ninguna fuente está en caché: lo que queda es descargar una en el servicio. */
    val needsDownload: Boolean = false,
)

/**
 * Comprueba las fuentes antes de abrirlas: «Reproducir» prueba las fuentes en orden hasta que una funciona. Se salta
 * las que el servicio bloquea, las que no son vídeo y las que no están en caché, y frena si Real-Debrid pide calma.
 */
object Resolver {
    private const val RD = "https://api.real-debrid.com/rest/1.0"

    suspend fun resolve(option: StreamOption, cfg: AppConfig): Resolution {
        if (option.packSeason != null) return realDebridPack(option, cfg)
        return probe(option.url, cfg.debrid.title)
    }

    suspend fun firstWorking(
        options: List<StreamOption>,
        cfg: AppConfig,
        max: Int = 8,
        onTry: (Int, Int) -> Unit = { _, _ -> },
    ): WorkingSource {
        // Con fuentes en caché solo se prueban esas (las demás obligarían al servicio a descargar primero).
        val cached = options.filter { it.cached }
        if (cached.isEmpty()) return WorkingSource(null, null, null, needsDownload = true)
        val pool = cached.take(max)
        var last: String? = null
        for ((i, option) in pool.withIndex()) {
            onTry(i + 1, pool.size)
            val r = try {
                resolve(option, cfg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Resolution(null, Repo.explain(e))
            }
            if (r.url != null) return WorkingSource(option, r.url, null)
            if (r.message != null) last = r.message
            if (r.stop) return WorkingSource(null, null, r.message, stopped = true)
        }
        val detail = last?.let { " ($it)" }.orEmpty()
        val why = "Ninguna de las ${pool.size} fuentes probadas funcionó$detail. Prueba otra desde «Fuentes»."
        return WorkingSource(null, null, why)
    }

    /**
     * Lo que hace «Reproducir»: la primera fuente en caché que funciona y, si no hay ninguna en caché, descarga la mejor
     * en el servicio y espera a que esté lista ([onStatus] va contando cómo va).
     */
    suspend fun playable(
        options: List<StreamOption>,
        cfg: AppConfig,
        onTry: (Int, Int) -> Unit = { _, _ -> },
        onStatus: (String) -> Unit = {},
    ): WorkingSource {
        val first = firstWorking(options, cfg, 8, onTry)
        if (first.url != null || first.stopped || !first.needsDownload) return first
        if (!cfg.downloadUncached) {
            return WorkingSource(
                null, null,
                "Ninguna fuente de la lista está en caché de ${cfg.debrid.title}. Activa «Descargar las que no están en caché» en Ajustes o elige una desde «Fuentes».",
            )
        }
        val target = downloadCandidate(options)
            ?: return WorkingSource(null, null, "Ninguna fuente tiene semillas para descargarla ahora mismo.")
        onStatus("Ninguna está en caché: descargando «${target.release.ifBlank { target.name }.take(60)}» en ${cfg.debrid.title}…")
        val r = try {
            downloadAndWait(target, cfg, onStatus)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Resolution(null, Repo.explain(e))
        }
        return if (r.url != null) {
            WorkingSource(target, r.url, null)
        } else {
            WorkingSource(null, null, r.message ?: "No se ha podido descargar la fuente.", stopped = r.stop)
        }
    }

    /** La mejor fuente para descargar: con semillas, a ser posible sana (5 o más) y de un tamaño razonable (hasta 15 GB). */
    fun downloadCandidate(options: List<StreamOption>): StreamOption? {
        val alive = options.filter { (it.seeds ?: 1) > 0 }
        if (alive.isEmpty()) return null
        val healthy = alive.filter { (it.seeds ?: 5) >= 5 }.ifEmpty { alive }
        val reasonable = healthy.filter { (it.sizeGb ?: 0.0) <= 15.0 }.ifEmpty { healthy }
        return reasonable.first()
    }

    /**
     * Pide al servicio que descargue la fuente (no estaba en caché) y espera a que esté lista, hasta unos 4 minutos.
     * Con Real-Debrid se hace directamente con su API; con los demás, pidiendo el enlace a través de Torrentio, que lo añade.
     */
    suspend fun downloadAndWait(option: StreamOption, cfg: AppConfig, onStatus: (String) -> Unit): Resolution {
        val direct = cfg.debrid == Debrid.REAL_DEBRID && cfg.debridToken.isNotBlank() &&
            (option.magnet != null || option.hash != null)
        return if (direct) realDebridDownload(option, cfg, onStatus) else waitWithProbe(option, cfg, onStatus)
    }

    private suspend fun waitWithProbe(option: StreamOption, cfg: AppConfig, onStatus: (String) -> Unit): Resolution {
        val service = cfg.debrid.title
        if (option.packSeason != null) return Resolution(null, "Los packs de temporada solo se pueden abrir con Real-Debrid.")
        repeat(24) { n ->
            val r = probe(option.url, service)
            if (r.url != null || r.stop || !r.downloading) return r
            onStatus("$service está descargando la fuente… (${(n + 1) * 10} s)")
            delay(10_000)
        }
        return Resolution(
            null,
            "$service sigue descargando esta fuente. Vuelve a pulsar Reproducir en unos minutos: estará lista.",
            notCached = true,
        )
    }

    // ───────────────────────── Comprobar un enlace ─────────────────────────

    private fun staticVideoProblem(finalUrl: String, service: String): Resolution? {
        if (!finalUrl.contains("torrentio") || !finalUrl.contains("/videos/")) return null
        val file = finalUrl.substringBefore('?').substringAfterLast('/')
        return when {
            file.startsWith("downloading") -> Resolution(null, "$service no la tiene en caché: empezaría a descargarla.", notCached = true, downloading = true)
            file.startsWith("download_failed") -> Resolution(null, "La descarga en $service ha fallado.", notCached = true)
            file.startsWith("failed_access") -> Resolution(null, "$service rechaza tu clave.", stop = true)
            file.startsWith("failed_rar") -> Resolution(null, "Viene empaquetada en RAR.", notCached = true)
            file.startsWith("failed_too_big") -> Resolution(null, "Es demasiado grande para $service.", notCached = true)
            file.startsWith("failed_opening") -> Resolution(null, "$service no puede abrirla.", notCached = true)
            file.startsWith("failed_infringement") -> Resolution(null, "$service la ha bloqueado por derechos de autor.", notCached = true)
            file.startsWith("limits_exceeded") -> Resolution(null, "Has superado el límite de $service.", stop = true)
            file.startsWith("blocked_access") -> Resolution(null, "$service ha bloqueado el acceso desde esta conexión.", stop = true)
            file.startsWith("failed_unavailable") -> Resolution(null, "$service no está disponible ahora.", stop = true)
            else -> Resolution(null, "El enlace no ha funcionado.", notCached = true)
        }
    }

    /** Pide el primer byte del enlace (siguiendo las redirecciones) para saber si es un vídeo de verdad. */
    private suspend fun probe(url: String, service: String): Resolution {
        if (url.isBlank()) return Resolution(null, "Esta fuente no tiene enlace.")
        return try {
            Net.http.prepareGet(url) {
                header("Range", "bytes=0-0")
                header("User-Agent", "Bambi")
                timeout {
                    requestTimeoutMillis = 100_000
                    socketTimeoutMillis = 100_000
                }
            }.execute { response ->
                val code = response.status.value
                val finalUrl = response.request.url.toString()
                val type = (response.headers["Content-Type"] ?: "").lowercase()
                staticVideoProblem(finalUrl, service)?.let { return@execute it }
                when {
                    code == 429 -> Resolution(null, "$service pide calma: espera un momento y vuelve a intentarlo.", stop = true)
                    code == 403 -> Resolution(null, "$service rechaza este enlace (403).")
                    code == 404 || code == 410 -> Resolution(null, "El enlace ya no existe.")
                    code !in 200..299 -> Resolution(null, "El servidor ha respondido con el error $code.")
                    type.startsWith("text/") || type.contains("json") || type.contains("xml") ->
                        Resolution(null, "No es un vídeo (el servidor devuelve una página).")
                    // Si el enlace de Torrentio acabó en el servicio, se usa ese directamente.
                    !finalUrl.contains("torrentio") -> Resolution(finalUrl)
                    else -> Resolution(url)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Resolution(null, "No se pudo comprobar el enlace: " + (e.message ?: "sin respuesta") + ".")
        }
    }

    // ───────────────────────── Packs de temporada con Real-Debrid ─────────────────────────

    private suspend fun rdGet(path: String, token: String): Pair<Int, String> {
        val response = Net.http.get("$RD$path") { header("Authorization", "Bearer $token") }
        return response.status.value to response.bodyAsText()
    }

    private suspend fun rdPost(path: String, token: String, form: Map<String, String>): Pair<Int, String> {
        val response = Net.http.submitForm(
            url = "$RD$path",
            formParameters = parameters { for ((k, v) in form) append(k, v) },
        ) { header("Authorization", "Bearer $token") }
        return response.status.value to response.bodyAsText()
    }

    private suspend fun rdDelete(id: String, token: String) {
        try {
            Net.http.delete("$RD/torrents/delete/$id") { header("Authorization", "Bearer $token") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Si no se puede borrar, no pasa nada: queda en la lista de Real-Debrid.
        }
    }

    private fun rdProblem(code: Int, body: String): Resolution {
        val reason = try {
            Net.parser.parseToJsonElement(body).jsonObject["error"]?.jsonPrimitive?.contentOrNull
        } catch (e: Exception) {
            null
        }
        return when (code) {
            429 -> Resolution(null, "Real-Debrid pide calma: espera un momento y vuelve a intentarlo.", stop = true)
            401 -> Resolution(null, "Real-Debrid rechaza tu clave. Revísala en Ajustes.", stop = true)
            403 -> Resolution(null, "Real-Debrid no permite esta descarga" + (reason?.let { " ($it)" } ?: "") + ".", stop = true)
            else -> Resolution(null, "Real-Debrid ha respondido con el error $code" + (reason?.let { " ($it)" } ?: "") + ".")
        }
    }

    private val VIDEO = Regex("\\.(mkv|mp4|avi|m4v|mov|ts|wmv|webm)$", RegexOption.IGNORE_CASE)

    /** Número de archivo del capítulo dentro del pack, o null si no se encuentra. */
    private fun pickEpisodeFile(files: List<JsonObject>, season: Int, episode: Int): Int? {
        val videos = files.filter { VIDEO.containsMatchIn(it["path"]?.jsonPrimitive?.contentOrNull.orEmpty()) }
        val strict = Regex(
            "s0*${season}\\W?e0*$episode(?!\\d)|(?:^|\\D)0*${season}x0*$episode(?!\\d)|cap(?:itulo)?[\\s._-]*${season * 100 + episode}(?!\\d)",
            RegexOption.IGNORE_CASE,
        )
        val lenient = Regex("(?:^|[^a-z0-9])e0*$episode(?!\\d)", RegexOption.IGNORE_CASE)
        for (rx in listOf(strict, lenient)) {
            val hits = videos.filter { rx.containsMatchIn(it["path"]?.jsonPrimitive?.contentOrNull.orEmpty()) }
            val best = hits.maxByOrNull { it["bytes"]?.jsonPrimitive?.longOrNull ?: 0L }
            if (best != null) return best["id"]?.jsonPrimitive?.intOrNull
        }
        return null
    }

    /** Texto con la velocidad de descarga, sin librerías de formato: «4,2 MB/s». */
    private fun speedText(bytesPerSecond: Long): String {
        val tenths = bytesPerSecond / 100_000
        return "${tenths / 10},${tenths % 10} MB/s"
    }

    /** Archivo que hay que descargar dentro del torrent: el capítulo (pack), el que dice la fuente, o el vídeo más grande. */
    private fun pickDownloadFile(files: List<JsonObject>, o: StreamOption): Int? {
        val season = o.packSeason
        val episode = o.packEpisode
        if (season != null && episode != null) return pickEpisodeFile(files, season, episode)
        val videos = files.filter { VIDEO.containsMatchIn(it["path"]?.jsonPrimitive?.contentOrNull.orEmpty()) }
        if (videos.isEmpty()) return null
        o.fileIdx?.let { idx ->
            val byIndex = videos.firstOrNull { it["id"]?.jsonPrimitive?.intOrNull == idx + 1 }
            if (byIndex != null) return idx + 1
        }
        val biggest = videos.maxByOrNull { it["bytes"]?.jsonPrimitive?.longOrNull ?: 0L }
        return biggest?.get("id")?.jsonPrimitive?.intOrNull
    }

    private suspend fun realDebridDownload(o: StreamOption, cfg: AppConfig, onStatus: (String) -> Unit): Resolution {
        val token = cfg.debridToken
        val magnet = o.magnet ?: o.hash?.let { "magnet:?xt=urn:btih:$it" }
            ?: return Resolution(null, "Falta el enlace magnet de esta fuente.")
        val (addCode, addBody) = rdPost("/torrents/addMagnet", token, mapOf("magnet" to magnet))
        if (addCode !in 200..299) return rdProblem(addCode, addBody)
        val id = Net.parser.parseToJsonElement(addBody).jsonObject["id"]?.jsonPrimitive?.contentOrNull
            ?: return Resolution(null, "Real-Debrid no ha aceptado la fuente.")

        var selected = false
        var noSeedPolls = 0
        var lastProgress = 0
        // Unos 4 minutos: 80 vueltas de 3 segundos.
        repeat(80) { attempt ->
            val (code, body) = rdGet("/torrents/info/$id", token)
            if (code !in 200..299) return rdProblem(code, body)
            val info = Net.parser.parseToJsonElement(body).jsonObject
            val status = info["status"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val progress = info["progress"]?.jsonPrimitive?.intOrNull ?: 0
            lastProgress = progress
            when (status) {
                "waiting_files_selection" -> {
                    if (!selected) {
                        val files = info["files"]?.jsonArray?.map { it.jsonObject }.orEmpty()
                        val fileId = pickDownloadFile(files, o)
                        if (fileId == null) {
                            rdDelete(id, token)
                            return Resolution(null, "No encuentro el vídeo dentro de esta fuente.")
                        }
                        val (selectCode, selectBody) = rdPost("/torrents/selectFiles/$id", token, mapOf("files" to fileId.toString()))
                        if (selectCode !in 200..299) {
                            rdDelete(id, token)
                            return rdProblem(selectCode, selectBody)
                        }
                        selected = true
                        onStatus("Real-Debrid ha empezado a descargarla…")
                    }
                }
                "downloaded" -> {
                    val link = info["links"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull
                        ?: return Resolution(null, "Real-Debrid no ha dado el enlace del vídeo.")
                    val (unCode, unBody) = rdPost("/unrestrict/link", token, mapOf("link" to link))
                    if (unCode !in 200..299) return rdProblem(unCode, unBody)
                    val download = Net.parser.parseToJsonElement(unBody).jsonObject["download"]?.jsonPrimitive?.contentOrNull
                        ?: return Resolution(null, "Real-Debrid no ha dado el enlace de descarga.")
                    return Resolution(download)
                }
                "magnet_error", "error", "virus", "dead" -> {
                    rdDelete(id, token)
                    return Resolution(null, "Real-Debrid no puede descargar esta fuente ($status).", notCached = true)
                }
                "downloading" -> {
                    val seeders = info["seeders"]?.jsonPrimitive?.intOrNull ?: -1
                    val speed = info["speed"]?.jsonPrimitive?.longOrNull ?: 0L
                    if (progress == 0 && seeders == 0) noSeedPolls++ else noSeedPolls = 0
                    if (noSeedPolls >= 8) {
                        rdDelete(id, token)
                        return Resolution(null, "Esta fuente no tiene semillas: no se puede descargar.", notCached = true)
                    }
                    onStatus("Descargando en Real-Debrid: $progress %" + if (speed > 0) " · ${speedText(speed)}" else "")
                }
                "queued", "magnet_conversion", "compressing", "uploading" ->
                    onStatus("Real-Debrid la tiene en cola (${(attempt + 1) * 3} s)…")
                else -> {}
            }
            delay(3_000)
        }
        // No se borra: sigue descargándose en Real-Debrid y la próxima vez ya estará en caché.
        return Resolution(
            null,
            "Real-Debrid sigue descargándola ($lastProgress %). Vuelve a pulsar Reproducir en unos minutos: estará lista.",
            notCached = true,
        )
    }

    private suspend fun realDebridPack(o: StreamOption, cfg: AppConfig): Resolution {
        if (cfg.debrid != Debrid.REAL_DEBRID) {
            return Resolution(null, "Los packs de temporada solo se pueden abrir con Real-Debrid.")
        }
        val token = cfg.debridToken
        val magnet = o.magnet ?: return Resolution(null, "Falta el enlace magnet de esta fuente.")
        val season = o.packSeason ?: return Resolution(null, "Falta la temporada.")
        val episode = o.packEpisode ?: return Resolution(null, "Falta el episodio.")

        val (addCode, addBody) = rdPost("/torrents/addMagnet", token, mapOf("magnet" to magnet))
        if (addCode !in 200..299) return rdProblem(addCode, addBody)
        val id = Net.parser.parseToJsonElement(addBody).jsonObject["id"]?.jsonPrimitive?.contentOrNull
            ?: return Resolution(null, "Real-Debrid no ha aceptado el pack.")

        var selected = false
        repeat(8) { attempt ->
            val (code, body) = rdGet("/torrents/info/$id", token)
            if (code !in 200..299) {
                rdDelete(id, token)
                return rdProblem(code, body)
            }
            val info = Net.parser.parseToJsonElement(body).jsonObject
            val status = info["status"]?.jsonPrimitive?.contentOrNull.orEmpty()
            when (status) {
                "waiting_files_selection" -> {
                    val files = info["files"]?.jsonArray?.map { it.jsonObject }.orEmpty()
                    val fileId = pickEpisodeFile(files, season, episode)
                    if (fileId == null) {
                        rdDelete(id, token)
                        return Resolution(null, "No encuentro el capítulo $episode dentro de este pack.")
                    }
                    val (selectCode, selectBody) = rdPost("/torrents/selectFiles/$id", token, mapOf("files" to fileId.toString()))
                    if (selectCode !in 200..299) {
                        rdDelete(id, token)
                        return rdProblem(selectCode, selectBody)
                    }
                    selected = true
                }
                "downloaded" -> {
                    val link = info["links"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull
                    if (link == null) {
                        rdDelete(id, token)
                        return Resolution(null, "Real-Debrid no ha dado el enlace del capítulo.")
                    }
                    val (unCode, unBody) = rdPost("/unrestrict/link", token, mapOf("link" to link))
                    if (unCode !in 200..299) return rdProblem(unCode, unBody)
                    val download = Net.parser.parseToJsonElement(unBody).jsonObject["download"]?.jsonPrimitive?.contentOrNull
                        ?: return Resolution(null, "Real-Debrid no ha dado el enlace de descarga.")
                    return Resolution(download)
                }
                "magnet_error", "error", "virus", "dead" -> {
                    rdDelete(id, token)
                    return Resolution(null, "Real-Debrid no puede usar este pack ($status).", notCached = true)
                }
                else -> {
                    // «downloading», «queued»… ya con el archivo elegido: no estaba en caché.
                    if (selected || attempt >= 2) {
                        rdDelete(id, token)
                        return Resolution(null, "Este pack no está en caché de Real-Debrid.", notCached = true)
                    }
                }
            }
            delay(1_000)
        }
        rdDelete(id, token)
        return Resolution(null, "Real-Debrid tarda demasiado con este pack.", notCached = true)
    }
}
