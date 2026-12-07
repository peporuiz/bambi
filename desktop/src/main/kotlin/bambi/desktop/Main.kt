package bambi.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

sealed interface Screen {
    data object Home : Screen
    data object Movies : Screen
    data object Series : Screen
    data object Search : Screen
    data object Settings : Screen
    data object MyList : Screen
    data class Category(val spec: Repo.CategorySpec) : Screen
    data class Detail(val poster: Poster) : Screen
    data class PersonPage(val person: Person) : Screen
}

/** Todo lo que la ventana recuerda: ajustes, pantalla actual (con historial) y datos ya cargados. */
class AppState {
    var config by mutableStateOf(ConfigStore.load())
    val stack = mutableStateListOf<Screen>()
    val home = SectionCache()
    val movies = SectionCache()
    val series = SectionCache()
    val search = SearchCache()
    val hub = BackHub()
    val library = Library()

    init {
        stack.add(if (config.tmdbKey.isBlank()) Screen.Settings else Screen.Home)
    }

    fun go(screen: Screen) {
        stack.clear()
        stack.add(screen)
    }

    fun push(screen: Screen) {
        stack.add(screen)
    }

    /** Atrás: primero lo que haya abierto en la ficha (panel de fuentes) y, si no, la pantalla anterior. */
    fun back(): Boolean {
        if (hub.handler?.invoke() == true) return true
        if (stack.size > 1) {
            stack.removeAt(stack.lastIndex)
            return true
        }
        return false
    }

    fun surprise() {
        home.rows.orEmpty().flatMap { it.items }.randomOrNull()?.let { push(Screen.Detail(it)) }
    }

    /** Guarda los ajustes al momento. Al poner por primera vez la clave de TMDB se pasa al Inicio. */
    fun update(newConfig: AppConfig) {
        val firstKey = config.tmdbKey.isBlank() && newConfig.tmdbKey.isNotBlank()
        config = newConfig
        ConfigStore.save(newConfig)
        if (firstKey) go(Screen.Home)
    }
}

fun main() = application {
    val state = remember { AppState() }
    Window(
        onCloseRequest = ::exitApplication,
        title = "Bambi",
        state = rememberWindowState(width = 1280.dp, height = 820.dp),
        icon = Assets.logo?.let { BitmapPainter(it) },
        onPreviewKeyEvent = { event ->
            val skip = IntroGate.skip
            if (skip != null) {
                // Con la animación de entrada en marcha, cualquier tecla la salta.
                if (event.type == KeyEventType.KeyDown) skip()
                true
            } else {
                event.type == KeyEventType.KeyDown && event.key == Key.Escape && state.back()
            }
        },
    ) {
        BambiApp(state)
    }
}

@Composable
fun BambiApp(state: AppState) {
    BambiTheme {
        // La app se compone desde el principio, debajo de la animación de entrada, para que ya esté cargando.
        var introDone by remember { mutableStateOf(!state.config.intro) }
        var reveal by remember { mutableFloatStateOf(if (introDone) 1f else 0f) }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        if (!introDone) {
                            val s = IntroReveal.scale(reveal)
                            scaleX = s
                            scaleY = s
                            translationY = IntroReveal.appOffset(reveal) * size.height
                        }
                    },
            ) {
                AppContent(state)
            }
            if (!introDone) {
                IntroScreen(
                    awaitReady = { timeoutMs ->
                        withTimeoutOrNull(timeoutMs) {
                            snapshotFlow { state.config.tmdbKey.isBlank() || state.home.rows != null }.first { it }
                        } != null
                    },
                    onReveal = { reveal = it },
                    onFinished = { introDone = true },
                )
            }
        }
    }
}

@Composable
private fun AppContent(state: AppState) {
    run {
        Surface(Modifier.fillMaxSize(), color = AppColors.Background) {
            val top = state.stack.last()
            val base = state.stack.first()
            Column(Modifier.fillMaxSize()) {
                if (top !is Screen.Detail && top !is Screen.PersonPage) {
                    TopBar(
                        selected = base,
                        onSelect = { state.go(it) },
                        onBack = if (state.stack.size > 1) ({ state.back() }) else null,
                    )
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (top) {
                        Screen.Home -> SectionScreen(
                            Repo.Section.HOME, state.config, state.home, state.library,
                            onOpen = { state.push(Screen.Detail(it)) },
                            onCategory = { state.push(Screen.Category(it)) },
                            onSurprise = { state.surprise() },
                        )
                        Screen.Movies -> SectionScreen(
                            Repo.Section.MOVIES, state.config, state.movies, state.library,
                            onOpen = { state.push(Screen.Detail(it)) },
                            onCategory = {},
                            onSurprise = {},
                        )
                        Screen.Series -> SectionScreen(
                            Repo.Section.SERIES, state.config, state.series, state.library,
                            onOpen = { state.push(Screen.Detail(it)) },
                            onCategory = {},
                            onSurprise = {},
                        )
                        Screen.Search -> SearchScreen(state.config, state.search) { state.push(Screen.Detail(it)) }
                        Screen.Settings -> SettingsScreen(state.config) { state.update(it) }
                        Screen.MyList -> MyListScreen(state.library) { state.push(Screen.Detail(it)) }
                        is Screen.Category -> CategoryScreen(top.spec, state.config) { state.push(Screen.Detail(it)) }
                        is Screen.Detail -> DetailScreen(
                            base = top.poster,
                            config = state.config,
                            hub = state.hub,
                            library = state.library,
                            onOpenTitle = { state.push(Screen.Detail(it)) },
                            onOpenPerson = { state.push(Screen.PersonPage(it)) },
                            onBack = { state.back() },
                        )
                        is Screen.PersonPage -> PersonScreen(
                            person = top.person,
                            config = state.config,
                            onOpen = { state.push(Screen.Detail(it)) },
                            onBack = { state.back() },
                        )
                    }
                }
            }
        }
    }
}

/** Menú superior como en la app original: marca a la izquierda, pestañas en pastilla al centro y ajustes a la derecha. */
@Composable
private fun TopBar(selected: Screen, onSelect: (Screen) -> Unit, onBack: (() -> Unit)?) {
    Box(Modifier.fillMaxWidth().height(64.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 32.dp),
        ) {
            if (onBack != null) {
                TopBarItem(label = "‹", icon = null, selected = false, onClick = onBack)
                Spacer(Modifier.width(14.dp))
            }
            BrandMark()
        }
        Row(
            modifier = Modifier.align(Alignment.Center),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TopBarItem(null, Glyph.Search, selected == Screen.Search) { onSelect(Screen.Search) }
            TopBarItem("Inicio", null, selected == Screen.Home) { onSelect(Screen.Home) }
            TopBarItem("Series", null, selected == Screen.Series) { onSelect(Screen.Series) }
            TopBarItem("Películas", null, selected == Screen.Movies) { onSelect(Screen.Movies) }
            TopBarItem("Mi lista", null, selected == Screen.MyList) { onSelect(Screen.MyList) }
        }
        Row(
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 32.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TopBarItem(null, Glyph.Settings, selected == Screen.Settings) { onSelect(Screen.Settings) }
        }
    }
}

@Composable
private fun TopBarItem(label: String?, icon: Glyph?, selected: Boolean, onClick: () -> Unit) {
    val hover = rememberHover(true, onClick)
    val scale = hoverScale(hover.hovered, 1.06f)
    val background by animateColorAsState(
        when {
            hover.hovered -> Color.White
            selected -> Color.White.copy(alpha = 0.18f)
            else -> Color.Transparent
        },
        label = "topBarBackground",
    )
    val foreground = when {
        hover.hovered -> Color.Black
        selected -> Color.White
        else -> Color.White.copy(alpha = 0.75f)
    }
    Box(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(background, RoundedCornerShape(50))
            .then(hover.modifier)
            .padding(horizontal = if (label != null) 18.dp else 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            GlyphIcon(icon, foreground, size = 22.dp)
        } else if (label != null) {
            Text(
                text = label,
                color = foreground,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = if (selected || hover.hovered) FontWeight.Bold else FontWeight.Medium,
                ),
            )
        }
    }
}
