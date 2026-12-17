package bambi.apple

/**
 * Puente con la parte Swift de la app.
 * - [openVlc]: Swift guarda aquí la función que abre el reproductor VLC. Recibe (enlace, título, opciones en JSON:
 *   por dónde empezar, los tiempos de "Saltar resumen" / "Saltar introducción", idioma de audio…).
 * - [updatePlan]: Swift guarda aquí cómo recibir opciones nuevas mientras el vídeo ya se está viendo.
 * - [reportProgress] y [reportDuration]: el reproductor avisa a Kotlin de por dónde va el vídeo y cuánto dura.
 * - [requestNext]: el reproductor pide el siguiente episodio. [notice]: Kotlin enseña un aviso en el reproductor.
 * - [requestSubtitles] / [attachSubtitle]: el reproductor pide subtítulos en español y Kotlin le manda el archivo .srt.
 */
object PlayerBridge {
    var openVlc: ((String, String, String) -> Unit)? = null
    var updatePlan: ((String) -> Unit)? = null
    var notice: ((String) -> Unit)? = null
    var attachSubtitle: ((String) -> Unit)? = null

    /** Descargas al dispositivo: Swift guarda aquí cómo empezar (id, enlace, nombre del archivo), cancelar y borrar. */
    var startDownload: ((String, String, String) -> Unit)? = null
    var cancelDownload: ((String) -> Unit)? = null
    var deleteDownload: ((String) -> Unit)? = null

    init {
        PlaybackHub.sendPlan = { json -> updatePlan?.invoke(json) }
        PlaybackHub.sendNotice = { text -> notice?.invoke(text) }
        PlaybackHub.sendSubtitle = { path -> attachSubtitle?.invoke(path) }
        DownloadHub.start = { id, url, file -> startDownload?.invoke(id, url, file) }
        DownloadHub.cancel = { id -> cancelDownload?.invoke(id) }
        DownloadHub.delete = { file -> deleteDownload?.invoke(file) }
    }

    /** Swift avisa de cuántos bytes lleva una descarga. */
    fun downloadProgress(id: String, received: Long, total: Long) {
        Downloads.progress(id, received, total)
    }

    fun downloadFinished(id: String, bytes: Long) {
        Downloads.finished(id, bytes)
    }

    fun downloadFailed(id: String, message: String) {
        Downloads.failed(id, message)
    }

    /** Al abrir la app, Swift dice qué descargas siguen en marcha (identificadores separados por comas). */
    fun downloadsActive(ids: String) {
        Downloads.reconcile(ids.split(",").filter { it.isNotBlank() }.toSet())
    }

    fun requestSubtitles() {
        PlaybackHub.requestSubtitles()
    }

    fun requestNext() {
        PlaybackHub.requestNext()
    }

    fun reportProgress(positionMs: Long, durationMs: Long) {
        PlaybackHub.report(positionMs, durationMs)
    }

    fun reportDuration(durationMs: Long) {
        PlaybackHub.duration(durationMs)
    }
}
