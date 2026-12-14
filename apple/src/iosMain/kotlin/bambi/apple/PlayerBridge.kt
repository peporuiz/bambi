package bambi.apple

/**
 * Puente con la parte Swift de la app.
 * - [openVlc]: Swift guarda aquí la función que abre el reproductor VLC. Recibe (enlace, título, opciones en JSON:
 *   por dónde empezar y los tiempos de "Saltar resumen" / "Saltar introducción").
 * - [reportProgress]: el reproductor avisa a Kotlin de por dónde va el vídeo para poder reanudarlo luego.
 */
object PlayerBridge {
    var openVlc: ((String, String, String) -> Unit)? = null

    fun reportProgress(positionMs: Long, durationMs: Long) {
        PlaybackHub.report(positionMs, durationMs)
    }
}
