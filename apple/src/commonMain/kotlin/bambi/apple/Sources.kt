package bambi.apple

import com.shieldstream.tv.network.dto.TorrentioStreamDto
import com.shieldstream.tv.network.dto.TorrentioStreamResponse
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.math.roundToInt

/*
 * Varios buscadores a la vez, cada uno en su sección, como en la app original:
 *  - Torrentio y Peerflix (addons de Stremio con la clave de tu servicio debrid),
 *  - The Pirate Bay, Knaben y Nyaa (buscadores de torrents propios; se resuelven con tu servicio debrid),
 *  - Comet y cualquier addon de Stremio que pegues en Ajustes (AIOStreams, etc.).
 * Cada sección aparece en cuanto responde su buscador; las demás siguen en «Buscando…».
 */

/** Lo que se pide: el título, el episodio (si es serie) y los ajustes del momento. */
class SearchRequest(
    val poster: Poster,
    val imdbId: String,
    val season: Int?,
    val episode: Int?,
    val config: AppConfig,
) {
    val isSeries: Boolean get() = season != null && episode != null
    val type: String get() = if (isSeries) "series" else "movie"
    val streamId: String get() = if (isSeries) "$imdbId:$season:$episode" else imdbId
}

/** Una sección de la lista: un buscador con lo que ha encontrado, o con el motivo de que no haya nada. */
data class SectionState(
    val title: String,
    val options: List<StreamOption>,
    /** Todavía no ha respondido. */
    val pending: Boolean,
    /** Por qué no hay resultados («Sin resultados», «No responde ahora»…). */
    val note: String?,
)

data class SourceResults(val sections: List<SectionState>) {
    val options: List<StreamOption> get() = sections.flatMap { it.options }
    val pending: Boolean get() = sections.any { it.pending }
}

private class SearchJob(val title: String, val run: suspend () -> List<StreamOption>)

private class IndexerHit(val name: String, val hash: String, val size: Long, val seeders: Int)

private enum class Match { SINGLE, PACK }

object Sources {
    private const val TIMEOUT_MS = 25_000L
    private const val TORRENTIO = "https://torrentio.strem.fun"
    private const val PEERFLIX = "https://addon.peerflix.mov"
    private const val COMET = "https://comet.elfhosted.com"
    private const val KNABEN = "https://api.knaben.org/v1"
    private const val PIRATEBAY = "https://apibay.org"
    private const val NYAA = "https://nyaa.si"
    private const val BROWSER_UA =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15"

    /** Los buscadores que se pueden apagar en Ajustes: identificador, nombre y qué hacen. */
    val providers: List<Triple<String, String, String>> = listOf(
        Triple("torrentio", "Torrentio", "El de siempre en Stremio. Incluye las webs españolas (MejorTorrent, Wolfmax4k…)."),
        Triple("peerflix", "Peerflix", "Mucho contenido en castellano (DonTorrent, MejorTorrent, Wolfmax4k…)."),
        Triple("knaben", "Knaben", "Agrupa muchos índices (1337x, Nyaa…). Sirve para castellano y para anime."),
        Triple("piratebay", "The Pirate Bay", "Buscador propio de Bambi: torrents sueltos que se resuelven con tu servicio."),
        Triple("nyaa", "Nyaa (anime)", "Solo se usa con anime: busca también por número absoluto («One Piece - 894»)."),
        Triple("comet", "Comet", "Addon con su propia caché. Apagado por defecto."),
    )

    val defaultProviders: Set<String> = setOf("torrentio", "peerflix", "knaben", "piratebay", "nyaa")

    // ───────────────────────── Búsqueda ─────────────────────────

    /** Lanza todos los buscadores activos a la vez y llama a [onUpdate] cada vez que uno responde. */
    suspend fun search(r: SearchRequest, onUpdate: (SourceResults) -> Unit) {
        val jobs = plan(r)
        val done = HashMap<String, Result<List<StreamOption>>>()
        val lock = Mutex()

        fun snapshot(): SourceResults {
            val sections = jobs.map { job ->
                val result = done[job.title]
                val options = result?.getOrNull().orEmpty().map { it.copy(section = job.title) }.distinctBy { it.key }
                SectionState(
                    title = job.title,
                    options = options,
                    pending = result == null,
                    note = when {
                        result == null -> null
                        result.isFailure -> failureNote(result.exceptionOrNull())
                        options.isEmpty() -> "Sin resultados"
                        else -> null
                    },
                )
            }
            // Lo que un buscador sabe que está en caché se marca también en los demás.
            val cachedHashes = sections.flatMap { it.options }.filter { it.cached }.mapNotNull { it.hash }.toSet()
            return SourceResults(
                sections.map { s ->
                    s.copy(
                        options = s.options.map { o ->
                            val h = o.hash
                            if (!o.cached && h != null && h in cachedHashes) o.copy(cached = true) else o
                        },
                    )
                },
            )
        }

        onUpdate(snapshot())
        coroutineScope {
            for (job in jobs) {
                launch {
                    val result: Result<List<StreamOption>> = try {
                        Result.success(withTimeout(TIMEOUT_MS) { job.run() })
                    } catch (e: TimeoutCancellationException) {
                        Result.failure(e)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                    lock.withLock {
                        done[job.title] = result
                        onUpdate(snapshot())
                    }
                }
            }
        }
    }

    private fun failureNote(e: Throwable?): String = when (e) {
        is TimeoutCancellationException -> "Tarda demasiado en responder"
        is IllegalStateException -> e.message ?: "No responde ahora"
        is HttpStatusException -> "No responde ahora (error ${e.code})"
        else -> "No responde ahora"
    }

    private fun plan(r: SearchRequest): List<SearchJob> {
        val on = r.config.providers
        val jobs = mutableListOf<SearchJob>()
        if ("torrentio" in on) jobs += SearchJob("Torrentio") { torrentio(r) }
        if ("peerflix" in on) jobs += SearchJob("Peerflix") { peerflix(r) }
        if ("knaben" in on) jobs += SearchJob("Knaben") { scraper("knaben", "Knaben", r) }
        if ("piratebay" in on) jobs += SearchJob("The Pirate Bay") { scraper("piratebay", "The Pirate Bay", r) }
        if ("nyaa" in on) jobs += SearchJob("Nyaa") { scraper("nyaa", "Nyaa", r) }
        if ("comet" in on) jobs += SearchJob("Comet") { comet(r) }
        val addons = parseAddons(r.config.addonUrls)
        val used = HashSet<String>()
        addons.forEachIndexed { i, addon ->
            var label = if (addons.size == 1) "Addon de Stremio" else addon.label
            if (!used.add(label)) label = "$label ${i + 1}"
            used += label
            jobs += SearchJob(label) { addonStreams(addon, r) }
        }
        return jobs
    }

    // ───────────────────────── Ayudas ─────────────────────────

    private suspend fun <T> soft(default: T, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        default
    }

    private suspend fun fetchStreams(url: String): List<TorrentioStreamDto> =
        Net.getJson<TorrentioStreamResponse>(url).streams

    private fun pad2(n: Int): String = n.toString().padStart(2, '0')

    private val HASH_RX = Regex("^[0-9a-fA-F]{40}$")
    private val CACHED_TAG = Regex("\\[[A-Za-z0-9_]+\\+\\]")
    private val UNSUPPORTED = Regex("(?:^|[^a-z0-9])(x266|vvc|h\\.?266)(?![a-z0-9])", RegexOption.IGNORE_CASE)
    private val SPANISH_SITE = Regex("\u2699\uFE0F?\\s*(MejorTorrent|Wolfmax4k|Cinecalidad)", RegexOption.IGNORE_CASE)

    /** El config de Torrentio va en la ruta; la barra vertical se escribe ya codificada. */
    private fun cfgPath(vararg parts: String): String = parts.filter { it.isNotEmpty() }.joinToString("%7C")

    private fun isDebridError(s: TorrentioStreamDto): Boolean =
        s.url?.contains("/videos/") == true && s.name.contains("error", ignoreCase = true)

    private fun debridErrorMessage(title: String, service: String): String = when {
        title.contains("expired", ignoreCase = true) -> "Tu suscripción de $service ha caducado."
        title.contains("invalid", ignoreCase = true) -> "$service rechaza tu clave. Revísala en Ajustes."
        title.contains("blocked", ignoreCase = true) -> "$service ha bloqueado el acceso desde esta conexión."
        else -> "$service no responde a través de este buscador."
    }

    /** Enlace de Torrentio que resuelve este torrent con tu servicio (sirve con cualquiera de ellos). */
    private fun torrentioResolve(cfg: AppConfig, hash: String, fileIdx: Int?, fileName: String?): String =
        "$TORRENTIO/resolve/${cfg.debrid.id}/${encodeUrl(cfg.debridToken)}/$hash/null/" +
            "${fileIdx ?: "null"}/${encodeUrl(fileName ?: "video")}"

    private fun hashFromResolve(url: String): String? {
        val parts = url.substringBefore('?').split('/')
        val at = parts.indexOf("resolve")
        if (at < 0) return null
        return parts.drop(at + 3).firstOrNull { HASH_RX.matches(it) }
    }

    private fun magnetFor(hash: String, name: String): String = "magnet:?xt=urn:btih:$hash&dn=${encodeUrl(name)}"

    /**
     * Un resultado de Torrentio o de un addon de Stremio, ya como fuente de la app. Si trae enlace directo se usa tal
     * cual; si solo trae el torrent, se resuelve con tu servicio a través de Torrentio.
     */
    private fun optionFrom(dto: TorrentioStreamDto, section: String, r: SearchRequest): StreamOption? {
        if (isDebridError(dto)) return null
        var text = dto.title.ifBlank { dto.description.orEmpty() }
        val file = dto.behaviorHints?.filename
        val first = text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        // Addons con formato propio (AIOStreams): la primera línea puede ser solo "HEVC"; vale más el nombre del archivo.
        if (file != null && first.count { it.isLetterOrDigit() } < 10) text = file + "\n" + text
        if (UNSUPPORTED.containsMatchIn(dto.name + " " + text)) return null
        val direct = dto.url?.takeIf { it.startsWith("http") }
        val hash = (dto.infoHash ?: direct?.let { hashFromResolve(it) })?.lowercase()
        val url = direct ?: hash?.let { torrentioResolve(r.config, it, dto.fileIdx, file) } ?: return null
        val parsed = Repo.parseStream(dto.name, text, url)
        return parsed.copy(
            section = section,
            hash = hash,
            fileIdx = dto.fileIdx,
            cached = parsed.cached || CACHED_TAG.containsMatchIn(dto.name) || dto.name.contains("\u26A1"),
        )
    }

    /**
     * Las webs españolas de Torrentio se buscan por título y a veces cuelan otra serie parecida: aquí se descartan
     * las que no son de este título (solo las de esas webs; el resto ya viene por identificador de IMDb).
     */
    private suspend fun withoutOtherShows(streams: List<TorrentioStreamDto>, r: SearchRequest): List<TorrentioStreamDto> {
        fun TorrentioStreamDto.text() = title.ifBlank { description.orEmpty() }
        if (streams.none { SPANISH_SITE.containsMatchIn(it.text()) }) return streams
        val names = ReleaseTitles.of(r.poster, r.config.tmdbKey).names
        return streams.filter { dto ->
            !SPANISH_SITE.containsMatchIn(dto.text()) ||
                ShowNameFilter.matches(
                    dto.text().lineSequence().firstOrNull { it.isNotBlank() }.orEmpty(),
                    names,
                    movie = !r.poster.isTv,
                )
        }
    }

    // ───────────────────────── Torrentio y Peerflix ─────────────────────────

    private suspend fun torrentio(r: SearchRequest): List<StreamOption> = coroutineScope {
        val cfg = r.config
        val service = cfg.debrid.id + "=" + encodeUrl(cfg.debridToken)
        val wantSpanish = cfg.spanishFirst || cfg.spanishOnly
        val tail = "/stream/${r.type}/${r.streamId}.json"
        val main = async {
            fetchStreams("$TORRENTIO/" + cfgPath(if (wantSpanish) "language=spanish" else "", service) + tail)
        }
        // Las webs españolas, con el castellano delante (si falla, se sigue con lo general).
        val sites = async {
            if (!wantSpanish) {
                emptyList<TorrentioStreamDto>()
            } else {
                soft(emptyList<TorrentioStreamDto>()) {
                    fetchStreams(
                        "$TORRENTIO/" + cfgPath("providers=mejortorrent,wolfmax4k,cinecalidad", "language=spanish", service) + tail,
                    )
                }
            }
        }
        val raw = main.await() + sites.await()
        val options = withoutOtherShows(raw, r).mapNotNull { optionFrom(it, "Torrentio", r) }
        if (options.isEmpty()) {
            raw.firstOrNull { isDebridError(it) }?.let { error(debridErrorMessage(it.title, cfg.debrid.title)) }
        }
        options
    }

    private suspend fun peerflix(r: SearchRequest): List<StreamOption> {
        val cfg = r.config
        val url = "$PEERFLIX/${cfg.debrid.id}=${encodeUrl(cfg.debridToken)}/stream/${r.type}/${r.streamId}.json"
        val raw = fetchStreams(url)
        // Peerflix busca por título en webs españolas y mezcla series parecidas: fuera las de otra serie.
        val names = ReleaseTitles.of(r.poster, cfg.tmdbKey).names
        val options = raw.mapNotNull { optionFrom(it, "Peerflix", r) }
            .filter { ShowNameFilter.matches(it.release, names, movie = !r.poster.isTv) }
        if (options.isEmpty()) {
            raw.firstOrNull { isDebridError(it) }?.let { error(debridErrorMessage(it.title, cfg.debrid.title)) }
        }
        return options
    }

    // ───────────────────────── Comet y addons del usuario ─────────────────────────

    private const val B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    private fun base64(bytes: ByteArray): String {
        val sb = StringBuilder()
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = if (i + 1 < bytes.size) bytes[i + 1].toInt() and 0xFF else -1
            val b2 = if (i + 2 < bytes.size) bytes[i + 2].toInt() and 0xFF else -1
            sb.append(B64[b0 shr 2])
            sb.append(B64[((b0 and 3) shl 4) or (if (b1 >= 0) b1 shr 4 else 0)])
            sb.append(if (b1 >= 0) B64[((b1 and 15) shl 2) or (if (b2 >= 0) b2 shr 6 else 0)] else '=')
            sb.append(if (b2 >= 0) B64[b2 and 63] else '=')
            i += 3
        }
        return sb.toString()
    }

    /** Base64 sin «/» ni «+» (rompen la ruta de la URL): como JSON admite espacios al final, se añaden hasta que salga limpio. */
    private fun cometPath(json: String): String {
        var padded = json
        repeat(8) {
            val b64 = base64(padded.encodeToByteArray())
            if ('/' !in b64 && '+' !in b64) return b64
            padded += " "
        }
        return base64(json.encodeToByteArray()).replace('+', '-').replace('/', '_')
    }

    private suspend fun comet(r: SearchRequest): List<StreamOption> {
        val cfg = r.config
        val params = buildJsonObject {
            put("cachedOnly", false)
            put("removeTrash", true)
            putJsonArray("resultFormat") { add("all") }
            put("maxResultsPerResolution", 0)
            put("maxSize", 0)
            putJsonArray("debridServices") {
                add(
                    buildJsonObject {
                        put("service", cfg.debrid.id)
                        put("apiKey", cfg.debridToken)
                    },
                )
            }
            put("enableTorrent", false)
            put("deduplicateStreams", true)
            put("debridStreamProxyPassword", "")
        }.toString()
        val raw = fetchStreams("$COMET/${cometPath(params)}/stream/${r.type}/${r.streamId}.json")
        val options = withoutOtherShows(raw, r).mapNotNull { optionFrom(it, "Comet", r) }
        if (options.isEmpty()) {
            raw.firstOrNull { isDebridError(it) }?.let { error(debridErrorMessage(it.title, "Comet")) }
        }
        return options
    }

    private class Addon(val label: String, val base: String)

    /** Direcciones de manifiesto (una por línea o separadas por espacios); las que no valen se ignoran. */
    private fun parseAddons(raw: String): List<Addon> {
        val tokens = raw.replace(Regex("manifest\\.json[,;]+"), "manifest.json ").split(Regex("\\s+")).filter { it.isNotBlank() }
        return tokens.mapNotNull { token ->
            val url = token.trim().replaceFirst("stremio://", "https://")
            if (!url.startsWith("http") || !url.endsWith("/manifest.json")) {
                null
            } else {
                val host = url.substringAfter("://").substringBefore('/').removePrefix("www.")
                Addon(host.substringBefore('.').replaceFirstChar { it.uppercase() }, url.removeSuffix("/manifest.json"))
            }
        }.distinctBy { it.base }
    }

    private suspend fun addonStreams(addon: Addon, r: SearchRequest): List<StreamOption> {
        val raw = fetchStreams("${addon.base}/stream/${r.type}/${r.streamId}.json")
        val options = withoutOtherShows(raw, r).mapNotNull { optionFrom(it, addon.label, r) }
        if (options.isEmpty()) {
            raw.firstOrNull { isDebridError(it) }?.let { error(debridErrorMessage(it.title, addon.label)) }
        }
        return options
    }

    // ───────────────────────── The Pirate Bay, Knaben y Nyaa ─────────────────────────

    private fun JsonObject.text(key: String): String = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()

    private fun JsonObject.number(key: String): Long = text(key).toDoubleOrNull()?.toLong() ?: 0L

    private suspend fun pirateBay(query: String): List<IndexerHit> {
        val clean = query.replace(Regex("[^A-Za-z0-9\\s.-]+"), "")
        val (code, body) = Net.getText("$PIRATEBAY/q.php?q=${encodeUrl(clean)}&cat=0")
        if (code !in 200..299) throw HttpStatusException(code)
        val array: JsonArray = Net.parser.parseToJsonElement(body).jsonArray
        return array.mapNotNull { element ->
            val o = element.jsonObject
            val hash = o.text("info_hash")
            // id 0 = «No results returned» de apibay.
            if (o.text("id") == "0" || hash.isBlank() || hash.all { it == '0' }) {
                null
            } else {
                IndexerHit(o.text("name"), hash, o.number("size"), o.number("seeders").toInt())
            }
        }
    }

    /** [categories] null: sin categoría (las webs españolas suben a menudo sin clasificar). */
    private suspend fun knaben(query: String, categories: List<Int>?): List<IndexerHit> {
        val body = buildJsonObject {
            put("search_type", "100%")
            put("search_field", "title")
            put("query", query)
            put("order_by", "seeders")
            put("order_direction", "desc")
            put("size", 150)
            put("hide_xxx", true)
            if (categories != null) putJsonArray("categories") { categories.forEach { add(it) } }
        }.toString()
        val response = Net.http.post(KNABEN) {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        if (response.status.value !in 200..299) throw HttpStatusException(response.status.value)
        val hits = Net.parser.parseToJsonElement(response.bodyAsText()).jsonObject["hits"]?.jsonArray ?: return emptyList()
        return hits.mapNotNull { element ->
            val h = element.jsonObject
            var hash = h.text("hash")
            if (hash.isBlank()) {
                hash = Regex("btih:([a-fA-F0-9]{40})").find(h.text("magnetUrl"))?.groupValues?.get(1).orEmpty()
            }
            if (hash.length != 40) null else IndexerHit(h.text("title"), hash, h.number("bytes"), h.number("seeders").toInt())
        }
    }

    private fun decodeUrl(s: String): String {
        val bytes = ArrayList<Byte>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 <= s.lastIndex) {
                val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (v != null) {
                    bytes.add(v.toByte())
                    i += 3
                    continue
                }
            }
            if (c == '+') bytes.add(' '.code.toByte()) else c.toString().encodeToByteArray().forEach { bytes.add(it) }
            i++
        }
        return bytes.toByteArray().decodeToString()
    }

    private val MAGNET = Regex("magnet:\\?xt=urn:btih:([a-fA-F0-9]{40})([^\"'<>\\s]*)")

    private suspend fun nyaa(query: String): List<IndexerHit> {
        val (code, html) = Net.getText("$NYAA/?f=0&c=0_0&q=${encodeUrl(query)}", mapOf("User-Agent" to BROWSER_UA))
        if (code !in 200..299) throw HttpStatusException(code)
        return MAGNET.findAll(html).mapNotNull { m ->
            val params = m.groupValues[2].replace("&amp;", "&")
            val name = Regex("[?&]dn=([^&]+)").find(params)?.groupValues?.get(1)?.let { decodeUrl(it) }
                ?: return@mapNotNull null
            val size = Regex("[?&]xl=(\\d+)").find(params)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            IndexerHit(name, m.groupValues[1], size, 0)
        }.toList()
    }

    private fun sizeText(bytes: Long): String {
        if (bytes <= 0) return ""
        val gb = bytes / 1_073_741_824.0
        return if (gb >= 1.0) "${(gb * 100).roundToInt() / 100.0} GB" else "${(bytes / 1_048_576.0).roundToInt()} MB"
    }

    /**
     * Búsqueda por título en un buscador propio: consultas con el nombre en inglés y el capítulo (o el año), y con el
     * título en español si pides castellano. Se queda con lo que es de este título. Los packs de temporada solo valen
     * con Real-Debrid, que sabe elegir el capítulo dentro.
     */
    private suspend fun scraper(provider: String, section: String, r: SearchRequest): List<StreamOption> = coroutineScope {
        val cfg = r.config
        val info = ReleaseTitles.of(r.poster, cfg.tmdbKey)
        if (provider == "nyaa" && info.animeSeasons == null) error("Solo se usa con anime")
        val season = r.season
        val episode = r.episode
        val tag = if (season != null && episode != null) "S${pad2(season)}E${pad2(episode)}" else null
        val seasonTag = season?.let { "S${pad2(it)}" }
        val title = info.releaseTitle
        val words = deaccent(title).split(Regex("[^A-Za-z0-9]+")).filter { it.isNotBlank() }
        if (words.isEmpty()) error("El título no tiene nombre en alfabeto latino")
        val wanted = nameKey(title)
        val year = r.poster.year.toIntOrNull()
        val pickFile = cfg.debrid == Debrid.REAL_DEBRID

        val absolute = if (season != null && episode != null) {
            ReleaseTitles.absoluteEpisode(r.poster, info, season, episode, cfg.tmdbKey)
        } else {
            null
        }
        val queries = buildList {
            if (tag != null) {
                add("$title $tag")
                add("$title $seasonTag")
            } else {
                add("$title ${r.poster.year}".trim())
            }
            if (absolute != null) add("$title ${pad2(absolute)}")
        }
        val wantSpanish = (cfg.spanishFirst || cfg.spanishOnly) && provider != "nyaa"
        val matcher = if (wantSpanish) CastellanoMatcher(listOf(r.poster.title) + info.names, season, episode, year) else null
        val spanishQueries = matcher?.queries.orEmpty().take(4)

        val joined = words.joinToString("[\\W_]+") { Regex.escape(it) }
        val titleRx = Regex(
            "^(?:\\[[^\\]]*\\]\\s*)*" + joined +
                "[\\W_]+(?:\\(?(?:19|20)\\d{2}|s\\d|season|temporada|complete|\\d{3,4}p|\\d+x\\d)",
            RegexOption.IGNORE_CASE,
        )
        val absoluteRx = absolute?.let {
            Regex(
                "^(?:\\[[^\\]]*\\]\\s*)*" + joined + "[\\W_]+(?:e|ep|episode|episodio)?\\s*0*$it(?:v\\d)?(?!\\d|\\s*[-~]\\s*\\d)",
                RegexOption.IGNORE_CASE,
            )
        }
        val packRx = season?.let {
            Regex(
                "(?:\\bS0*$it\\b(?!\\s*E\\d)|season\\s*0*$it\\b|temporada\\s*0*$it\\b|complete)",
                RegexOption.IGNORE_CASE,
            )
        }

        fun classify(name: String): Match? {
            if (nameKey(name).contains(wanted)) {
                if (absoluteRx?.containsMatchIn(name) == true) return Match.SINGLE
                if (titleRx.containsMatchIn(name)) {
                    if (tag == null) {
                        return if (year == null || name.contains(year.toString())) Match.SINGLE else null
                    }
                    if (name.contains(tag, ignoreCase = true)) return Match.SINGLE
                    if (pickFile && packRx?.containsMatchIn(name) == true) return Match.PACK
                }
            }
            if (matcher != null && matcher.accepts(name)) {
                return when {
                    tag == null || matcher.isSingle(name) -> Match.SINGLE
                    pickFile -> Match.PACK
                    else -> null
                }
            }
            return null
        }

        val categories: List<Int>? = if (provider == "knaben") {
            listOf(if (tag != null) 2000000 else 3000000) + if (info.animeSeasons != null) listOf(6000000) else emptyList()
        } else {
            null
        }

        suspend fun hits(query: String, spanish: Boolean): List<IndexerHit> = when (provider) {
            "piratebay" -> pirateBay(query)
            "knaben" -> knaben(query, if (spanish) null else categories)
            else -> nyaa(query)
        }

        val all = (queries.map { it to false } + spanishQueries.map { it to true })
            .map { (q, spanish) -> async { soft(emptyList<IndexerHit>()) { hits(q, spanish) } } }
            .awaitAll()
            .flatten()
        // Si todas las consultas fallaron o el buscador no contesta, que se note en la sección.
        val reachable = if (all.isEmpty()) hits(queries.first(), false) else all

        reachable.distinctBy { it.hash.lowercase() }.mapNotNull { hit ->
            val match = classify(hit.name) ?: return@mapNotNull null
            val hash = hit.hash.lowercase()
            val extra = sizeText(hit.size)
            val detail = "\uD83D\uDC64 ${hit.seeders}" + (if (extra.isNotEmpty()) " \uD83D\uDCBE $extra" else "") +
                " \u2699\uFE0F $section"
            val base = Repo.parseStream("Bambi\n${hit.name}", hit.name + "\n" + detail, "")
            val common = base.copy(section = section, hash = hash, magnet = magnetFor(hash, hit.name))
            if (match == Match.PACK) {
                common.copy(packSeason = season, packEpisode = episode)
            } else {
                common.copy(url = torrentioResolve(cfg, hash, null, null))
            }
        }.sortedByDescending { it.seeds ?: 0 }
    }
}
