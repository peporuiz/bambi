package bambi.apple

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** Una película o un capítulo descargado (o descargándose) en el propio dispositivo para verlo sin conexión. */
@Serializable
data class DownloadItem(
    val id: String,
    val poster: Poster,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeName: String = "",
    val release: String = "",
    /** Nombre del archivo dentro de la carpeta de descargas de la app. */
    val fileName: String,
    val receivedBytes: Long = 0,
    val totalBytes: Long = 0,
    /** downloading, done o error */
    val status: String = "downloading",
    val error: String = "",
    /** Archivo de subtítulos en español guardado con esta descarga (vacío = no hay). */
    val subtitleFile: String = "",
) {
    val isDone: Boolean get() = status == "done"
    val isError: Boolean get() = status == "error"
    val fraction: Float get() = if (totalBytes > 0) (receivedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f

    /** "T2 · E5 · Nombre" para series, vacío para películas. */
    val episodeLabel: String
        get() = if (season != null && episode != null) {
            "T$season · E$episode" + (if (episodeName.isNotBlank()) " · $episodeName" else "")
        } else {
            ""
        }
}

/** Puente con el gestor de descargas de la parte Swift (descarga en segundo plano, aunque cierres la app). */
object DownloadHub {
    /** (identificador, enlace, nombre del archivo) */
    var start: ((String, String, String) -> Unit)? = null
    var cancel: ((String) -> Unit)? = null
    var delete: ((String) -> Unit)? = null
}

/** La lista de descargas de la app (la misma para todos los perfiles: son archivos del dispositivo). */
object Downloads {
    private const val FILE = "downloads.json"
    private val listSerializer = ListSerializer(DownloadItem.serializer())

    val items = mutableStateListOf<DownloadItem>()

    init {
        items.addAll(load())
    }

    private fun load(): List<DownloadItem> {
        val text = Storage.read(FILE) ?: return emptyList()
        return try {
            Net.parser.decodeFromString(listSerializer, text)
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun save() {
        try {
            Storage.write(FILE, Net.parser.encodeToString(listSerializer, items.toList()))
        } catch (e: Exception) {
            // Si no se puede guardar, la lista sigue valiendo hasta cerrar la app.
        }
    }

    fun idFor(poster: Poster, season: Int?, episode: Int?): String =
        "d" + poster.id + (if (poster.isTv) "t" else "m") + (season?.let { "s$it" } ?: "") + (episode?.let { "e$it" } ?: "")

    fun find(poster: Poster, season: Int?, episode: Int?): DownloadItem? {
        val id = idFor(poster, season, episode)
        return items.firstOrNull { it.id == id }
    }

    /** Ruta del archivo en el dispositivo. */
    fun localPath(item: DownloadItem): String = Storage.location + "/Downloads/" + item.fileName

    /** Enlace local para el reproductor (los espacios de la carpeta de la app van codificados). */
    fun localUrl(item: DownloadItem): String = "file://" + localPath(item).replace(" ", "%20")

    private fun extensionOf(url: String): String {
        val ext = url.substringBefore('?').substringBefore('#').substringAfterLast('.', "").lowercase()
        return if (ext in setOf("mkv", "mp4", "avi", "m4v", "mov", "ts", "webm")) ext else "mkv"
    }

    /** Empieza a descargar [url] (el enlace directo de una fuente) y apunta la descarga en la lista. */
    fun begin(poster: Poster, season: Int?, episode: Int?, episodeName: String, option: StreamOption, url: String): String {
        val id = idFor(poster, season, episode)
        items.firstOrNull { it.id == id }?.let { old ->
            DownloadHub.cancel?.invoke(id)
            DownloadHub.delete?.invoke(old.fileName)
            items.remove(old)
        }
        val fileName = id + "." + extensionOf(url)
        val total = ((option.sizeGb ?: 0.0) * 1_073_741_824.0).toLong()
        items.add(
            0,
            DownloadItem(
                id = id,
                poster = poster,
                season = season,
                episode = episode,
                episodeName = episodeName,
                release = option.release.ifBlank { option.name },
                fileName = fileName,
                totalBytes = total,
            ),
        )
        save()
        val start = DownloadHub.start
        if (start == null) {
            failed(id, "Las descargas no están disponibles en este dispositivo.")
        } else {
            start(id, url, fileName)
        }
        return id
    }

    private fun update(id: String, change: (DownloadItem) -> DownloadItem) {
        val index = items.indexOfFirst { it.id == id }
        if (index >= 0) items[index] = change(items[index])
    }

    fun setSubtitle(id: String, file: String) {
        update(id) { it.copy(subtitleFile = file) }
        save()
    }

    fun progress(id: String, received: Long, total: Long) {
        update(id) {
            if (it.isDone) it else it.copy(
                receivedBytes = received,
                totalBytes = if (total > 0) total else it.totalBytes,
                status = "downloading",
                error = "",
            )
        }
    }

    fun finished(id: String, bytes: Long) {
        update(id) {
            val size = if (bytes > 0) bytes else maxOf(it.totalBytes, it.receivedBytes)
            it.copy(status = "done", receivedBytes = size, totalBytes = size, error = "")
        }
        save()
    }

    fun failed(id: String, message: String) {
        update(id) { it.copy(status = "error", error = message) }
        save()
    }

    /** Swift cuenta qué descargas siguen en marcha al abrir la app: las demás se dan por interrumpidas. */
    fun reconcile(activeIds: Set<String>) {
        var changed = false
        for (item in items.toList()) {
            if (item.status == "downloading" && item.id !in activeIds) {
                update(item.id) { it.copy(status = "error", error = "Se interrumpió la descarga (se cerró la app). Vuelve a descargarla.") }
                changed = true
            }
        }
        if (changed) save()
    }

    /** Cancela (si seguía en marcha) y borra el archivo y su apunte. */
    fun remove(item: DownloadItem) {
        DownloadHub.cancel?.invoke(item.id)
        DownloadHub.delete?.invoke(item.fileName)
        if (item.subtitleFile.isNotBlank()) {
            try {
                Storage.write(item.subtitleFile, "")
            } catch (e: Exception) {
                // Es un archivo pequeño: si no se vacía, no pasa nada.
            }
        }
        items.removeAll { it.id == item.id }
        save()
    }

    /** El siguiente capítulo ya descargado de la misma serie. */
    fun nextOf(item: DownloadItem): DownloadItem? {
        val s = item.season ?: return null
        val e = item.episode ?: return null
        return items
            .filter { it.isDone && it.poster.id == item.poster.id && it.poster.isTv && it.season != null && it.episode != null }
            .filter { (it.season ?: 0) > s || ((it.season ?: 0) == s && (it.episode ?: 0) > e) }
            .minWithOrNull(compareBy<DownloadItem>({ it.season ?: 0 }, { it.episode ?: 0 }))
    }
}

/** 1 610 612 736 → «1,5 GB»; menos de 1 GB → «640 MB». */
fun formatSize(bytes: Long): String {
    if (bytes < 1_073_741_824L) return "${bytes / 1_048_576} MB"
    val tenths = bytes * 10 / 1_073_741_824L
    return "${tenths / 10},${tenths % 10} GB"
}

/** Pantalla «Descargas»: lo que has bajado al dispositivo para ver sin conexión. */
@Composable
fun DownloadsScreen(config: AppConfig, library: Library, onOpen: (Poster) -> Unit) {
    val list = Downloads.items
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf<String?>(null) }
    val layout = appLayout()

    fun play(item: DownloadItem) {
        scope.launch {
            val poster = item.poster
            library.played(poster)
            val saved = library.resumeFor(poster)?.takeIf { !it.isNext && it.season == item.season && it.episode == item.episode }
            var options = PlayOptions(
                startMs = (saved?.positionMs ?: 0L).toInt(),
                subtitle = item.episodeLabel,
                audioLang = config.audioLang,
                subsFallback = config.subsFallback,
                redButtons = config.redButtons,
            )
            val next = Downloads.nextOf(item)
            if (next != null) options = options.copy(nextLabel = "T${next.season} · E${next.episode}")
            val season = item.season
            val episode = item.episode
            if (poster.isTv && season != null && episode != null) {
                // Los tiempos de saltar resumen e introducción solo se piden si hay internet (si no, se sigue sin ellos).
                val markers = SkipMarkers.fetch(poster.id, season, episode, timeoutMs = 3_000)
                options = options.copy(
                    recapStartMs = markers.recapStartMs,
                    recapEndMs = markers.recapEndMs,
                    introStartMs = markers.introStartMs,
                    introEndMs = markers.introEndMs,
                    creditsStartMs = markers.creditsStartMs,
                )
            }
            PlaybackHub.listener = { position, duration ->
                library.saveProgress(poster, item.season, item.episode, item.episodeName, position, duration)
            }
            PlaybackHub.onDuration = null
            PlaybackHub.onNext = {
                if (next != null) {
                    play(next)
                } else {
                    PlaybackHub.notice("No hay más episodios descargados.")
                }
            }
            PlaybackHub.onSubtitles = {
                if (item.subtitleFile.isNotBlank() && Storage.read(item.subtitleFile) != null) {
                    PlaybackHub.sendSubtitle?.invoke(Storage.location + "/" + item.subtitleFile)
                } else {
                    PlaybackHub.notice("Esta descarga no tiene subtítulos guardados.")
                }
            }
            // Un archivo del propio dispositivo solo lo abre el reproductor integrado.
            val result = ExternalPlayer.open(Downloads.localUrl(item), "embedded", poster.title, options)
            notice = if (result.startsWith("Reproduciendo")) null else result
        }
    }

    if (list.isEmpty()) {
        FillBox(Modifier.padding(32.dp)) {
            Text(
                "Aún no has descargado nada. Entra en una película o serie y pulsa «Descargar» para verla sin conexión.",
                color = AppColors.Grey,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(start = layout.pad, end = layout.pad, top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text("DESCARGAS", fontFamily = Assets.display, fontSize = if (layout.compact) 34.sp else 44.sp, modifier = Modifier.padding(bottom = 2.dp))
            notice?.let { Text(it, color = AppColors.Grey, style = MaterialTheme.typography.bodyMedium) }
        }
        items(list.toList(), key = { it.id }) { item ->
            DownloadRow(item, onPlay = { play(item) }, onOpen = { onOpen(item.poster) }, onRemove = { Downloads.remove(item) })
        }
    }
}

@Composable
private fun DownloadRow(item: DownloadItem, onPlay: () -> Unit, onOpen: () -> Unit, onRemove: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(AppColors.Surface).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(64.dp).height(96.dp).clip(RoundedCornerShape(6.dp)).background(AppColors.Placeholder)) {
            if (item.poster.poster != null) {
                RemoteImage(TmdbImages.poster(item.poster.poster), Modifier.fillMaxHeight().fillMaxWidth())
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.poster.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold, color = Color.White)
            if (item.episodeLabel.isNotBlank()) {
                Text(item.episodeLabel, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = AppColors.Grey)
            }
            Spacer(Modifier.height(6.dp))
            when {
                item.isDone -> Text("Descargado · " + formatSize(item.totalBytes), style = MaterialTheme.typography.bodySmall, color = AppColors.Success)
                item.isError -> Text(item.error.ifBlank { "No se pudo descargar." }, style = MaterialTheme.typography.bodySmall, color = AppColors.Warning)
                else -> {
                    val percent = (item.fraction * 100).toInt()
                    val sizes = if (item.totalBytes > 0) " · ${formatSize(item.receivedBytes)} de ${formatSize(item.totalBytes)}" else ""
                    Text("Descargando $percent %$sizes", style = MaterialTheme.typography.bodySmall, color = AppColors.Grey)
                    Spacer(Modifier.height(5.dp))
                    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.15f))) {
                        Box(Modifier.fillMaxWidth(item.fraction.coerceAtLeast(0.02f)).fillMaxHeight().background(AppColors.Accent))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (item.isDone) BambiChip("Ver", onPlay)
                BambiChip("Ficha", onOpen)
                BambiChip(if (item.isDone || item.isError) "Borrar" else "Cancelar", onRemove)
            }
        }
    }
}

/** Botón pequeño en forma de pastilla. */
@Composable
private fun BambiChip(text: String, onClick: () -> Unit) {
    val hover = rememberHover(true, onClick)
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (hover.hovered) Color.White else Color.White.copy(alpha = 0.16f))
            .then(hover.modifier)
            .padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Text(text, color = if (hover.hovered) Color.Black else Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}
