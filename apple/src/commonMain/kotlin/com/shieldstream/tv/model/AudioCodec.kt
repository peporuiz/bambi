package com.shieldstream.tv.model

/** Dentro de [safe] cada patrón se compila sin riesgo: si el motor de regex del móvil no lo admite, ese patrón se ignora. */
private fun safe(vararg patterns: String): List<Regex> = patterns.mapNotNull { runCatching { Regex(it) }.getOrNull() }

enum class AudioCodec(val label: String, private val patterns: List<Regex>) {
    DOLBY_ATMOS("Dolby Atmos", safe("(?i)(?<![a-z0-9])atmos(?![a-z])")),
    DOLBY_TRUEHD("Dolby TrueHD", safe("(?i)(?<![a-z0-9])(?:dolby[ ._-]+)?true[ ._-]?hd(?![a-z])")),
    DOLBY_DIGITAL_PLUS(
        "Dolby Digital+",
        safe("(?i)(?<![a-z0-9])(?:e[ ._-]?ac[ ._-]?3|dd[ ._-]?p|dd\\+|dolby[ ._-]+digital[ ._-]+(?:plus|\\+))(?![a-z])"),
    ),
    DOLBY_DIGITAL(
        "Dolby Digital",
        safe("(?i)(?<![a-z0-9])(?:(?<!e[ ._-])ac[ ._-]?3|dd(?!\\+|[ ._-]?p)|dolby[ ._-]+digital(?![ ._-]*(?:plus|\\+)))(?![a-z])"),
    ),
    DTS_X("DTS:X", safe("(?i)(?<![a-z0-9])dts[ .:_-]*x(?![a-z])")),
    DTS_HD("DTS-HD", safe("(?i)(?<![a-z0-9])dts[ .:_-]*hd(?:[ .:_-]*ma)?(?![a-z])")),
    DTS_EXPRESS("DTS Express", safe("(?i)(?<![a-z0-9])dts[ .:_-]*express(?![a-z])")),
    DTS("DTS", safe("(?i)(?<![a-z0-9])dts")),
    AAC("AAC", safe("(?i)(?<![a-z0-9])aac(?![a-z])")),
    OPUS("Opus", safe("(?i)(?<![a-z0-9])opus(?![a-z])")),
    FLAC("FLAC", safe("(?i)(?<![a-z0-9])flac(?![a-z])")),
    MP3("MP3", safe("(?i)(?<![a-z0-9])mp[ ._-]?3(?![a-z])")),
    PCM("PCM", safe("(?i)(?<![a-z0-9])l?pcm(?![a-z])"));

    companion object {
        fun parse(text: String): Set<AudioCodec> = entries.filterTo(mutableSetOf()) { codec ->
            codec.patterns.any { it.containsMatchIn(text) }
        }
    }
}
