package com.shieldstream.tv.model

enum class Quality(val rank: Int, val label: String) {
    UNKNOWN(0, "?"),
    SD(1, "SD"),
    HD_720(2, "720p"),
    FHD_1080(3, "1080p"),
    QHD_1440(4, "1440p"),
    UHD_2160(5, "4K");

    companion object {
        // Si el motor de expresiones regulares del móvil no entendiera el patrón, la calidad SD simplemente no se detecta.
        private val SD_REGEX: Regex? =
            runCatching { Regex("(?<![a-z0-9])(sd|480p?|576p?|dvdrip|dvd5|dvd9|xvid)(?![a-z0-9])") }.getOrNull()

        fun fromName(name: String?): Quality {
            // "Wolfmax4k" es el nombre de una web, no la calidad: sus fuentes de 1080p salían como 4K.
            val n = name?.lowercase()?.replace("wolfmax4k", "") ?: return UNKNOWN
            return when {
                n.contains("2160") || n.contains("4k") || n.contains("uhd") -> UHD_2160
                n.contains("1440") -> QHD_1440
                n.contains("1080") -> FHD_1080
                n.contains("720") -> HD_720
                SD_REGEX?.containsMatchIn(n) == true -> SD
                else -> UNKNOWN
            }
        }
    }
}
