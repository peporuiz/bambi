// Proyecto aparte de la app de Mac y del APK de Android: la versión de iPhone/iPad se compila por separado.
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        google()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        google()
    }
}

rootProject.name = "bambi-apple"
