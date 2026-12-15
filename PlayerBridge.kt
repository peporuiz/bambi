package bambi.apple

/**
 * Puente con la parte Swift de la app.
 * - [openVlc]: Swift guarda aquí la función que abre el reproductor VLC. Recibe (enlace, título, opciones en JSON:
 *   por dónde empezar, los tiempos de "Saltar resumen" / "Saltar introducción", idioma de audio…).
 * - [updatePlan]: Swift guarda aquí cómo recibir opciones nuevas mientras el vídeo ya se está viendo.
 * - [reportProgress] y [reportDuration]: el reproductor avisa a Kotlin de por dónde va el vídeo y cuánto dura.
 */
object PlayerBridge {
    var openVlc: ((String, String, String) -> Unit)? = null
    var updatePlan: ((String) -> Unit)? = null

    init {
        PlaybackHub.sendPlan = { json -> updatePlan?.invoke(json) }
    }

    fun reportProgress(positionMs: Long, durationMs: Long) {
        PlaybackHub.report(positionMs, durationMs)
    }

    fun reportDuration(durationMs: Long) {
        PlaybackHub.duration(durationMs)
    }
}
