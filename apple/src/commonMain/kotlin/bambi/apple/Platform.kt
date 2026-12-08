package bambi.apple

/** Abre un enlace en otra app (Infuse, VLC, Safari…). Devuelve false si el sistema no puede abrirlo. */
expect fun openExternal(url: String): Boolean

/** Codifica un texto para meterlo dentro de un enlace. */
expect fun encodeUrl(value: String): String
