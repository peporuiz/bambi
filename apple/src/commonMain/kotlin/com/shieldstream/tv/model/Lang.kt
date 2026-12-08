package com.shieldstream.tv.model

enum class AppLanguage(val code: String, val tmdb: String, val region: String, val label: String) {
    ES("es", "es-ES", "ES", "Español"),
    EN("en", "en-US", "US", "English"),
}

/** Idioma de los datos de TMDB. En iPhone y iPad la app va en español. */
object Lang {
    var current: AppLanguage = AppLanguage.ES

    val isEnglish: Boolean get() = current == AppLanguage.EN
}
