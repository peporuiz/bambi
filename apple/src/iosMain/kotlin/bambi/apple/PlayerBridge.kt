package bambi.apple

/**
 * Puente con la parte Swift de la app.
 * - [openVlc]: Swift guarda aquí la función que abre el reproductor VLC. Recibe (enlace, título, opciones en JSON:
 *   por dónde empezar, los tiempos de "Saltar resumen" / "Saltar introducción", idioma de audio…).
 * - [updatePlan]: Swift guarda aquí cómo recibir opciones nuevas mientras el vídeo ya se está viendo.
 * - [reportProgress] y [reportDuration]: el reproductor avisa a Kotlin de por dónde va el vídeo y cuánto dura.
 * - [requestNext]: el reproductor pide el siguiente episodio. [notice]: Kotlin enseña un aviso en el reproductor.
 */
object PlayerBridge {
    var openVlc: ((String, String, String) -> Unit)? = null
    var updatePlan: ((String) -> Unit)? = null
    var notice: ((String) -> Unit)? = null

    init {
        PlaybackHub.sendPlan = { json -> updatePlan?.invoke(json) }
        PlaybackHub.sendNotice = { text -> notice?.invoke(text) }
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
