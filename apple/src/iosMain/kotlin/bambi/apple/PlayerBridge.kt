package bambi.apple

/**
 * Puente con la parte Swift de la app. Al arrancar, Swift guarda aquí la función que abre el reproductor VLC:
 * (enlace, título, segundos que salta el botón "Saltar introducción" o "" si no hay que enseñarlo).
 */
object PlayerBridge {
    var openVlc: ((String, String, String) -> Unit)? = null
}
