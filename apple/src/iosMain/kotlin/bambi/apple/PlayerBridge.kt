package bambi.apple

/**
 * Puente con la parte Swift de la app. Al arrancar, Swift guarda aquí la función que abre el reproductor VLC
 * (enlace, título). Kotlin la llama cuando hay que reproducir dentro de la app.
 */
object PlayerBridge {
    var openVlc: ((String, String) -> Unit)? = null
}
