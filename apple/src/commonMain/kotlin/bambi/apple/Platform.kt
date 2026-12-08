package bambi.apple

/** Abre un enlace en otra app (Infuse, VLC, Safari…). Devuelve false si el sistema no puede abrirlo. */
expect fun openExternal(url: String): Boolean

/** Codifica un texto para meterlo dentro de un enlace (todo salvo letras, números y -._~ se convierte en %XX). */
fun encodeUrl(value: String): String = buildString {
    val hex = "0123456789ABCDEF"
    for (byte in value.encodeToByteArray()) {
        val code = byte.toInt() and 0xFF
        val ch = code.toChar()
        if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '.' || ch == '_' || ch == '~') {
            append(ch)
        } else {
            append('%')
            append(hex[code shr 4])
            append(hex[code and 15])
        }
    }
}
