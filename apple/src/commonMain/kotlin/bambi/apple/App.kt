package bambi.apple

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    data class Detail(val poster: Poster, val resume: ResumeEntry? = null) : Screen
    data class PersonPage(val person: Person) : Screen
}

/** Todo lo que la app recuerda: ajustes, pantalla actual (con historial) y datos ya cargados. */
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

/** Punto de entrada de la interfaz (lo llama `MainViewController`). */
@Composable
fun App() {
    val state = remember { AppState() }
    val density = LocalDensity.current
    val widthDp = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val layout = remember(widthDp) { AppLayout(widthDp) }
    CompositionLocalProvider(LocalAppLayout provides layout) {
        BambiTheme {
            BambiApp(state)
        }
    }
}

@Composable
fun BambiApp(state: AppState) {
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

/**
 * Deslizar desde el borde izquierdo hacia la derecha para volver, como en el resto de apps del iPhone.
 * Se mira antes que las listas de dentro (así una fila de pósteres no se "come" el gesto).
 */
private fun Modifier.edgeSwipeBack(enabled: Boolean, onBack: () -> Unit): Modifier =
    if (!enabled) {
        this
    } else {
        pointerInput(onBack) {
            val edge = 28.dp.toPx()
            val trigger = 80.dp.toPx()
            val grab = 10.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (down.position.x > edge) return@awaitEachGesture
                var total = 0f
                var fired = false
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    total += change.positionChange().x
                    if (total > grab) change.consume()
                    if (!fired && total > trigger) {
                        fired = true
                        onBack()
                    }
                }
            }
        }
    }

@Composable
private fun AppContent(state: AppState) {
    val layout = appLayout()
    Surface(
        // En horizontal los iPhone tienen muesca a los lados: se deja libre.
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .edgeSwipeBack(state.stack.size > 1) { state.back() },
        color = AppColors.Background,
    ) {
        val top = state.stack.last()
        val base = state.stack.first()
        val full = top is Screen.Detail || top is Screen.PersonPage
        Column(Modifier.fillMaxSize()) {
            if (!full) {
                if (layout.compact) {
                    PhoneTopBar(
                        onBack = if (state.stack.size > 1) ({ state.back() }) else null,
                        settingsSelected = base == Screen.Settings,
                        onSettings = { state.go(Screen.Settings) },
                    )
                } else {
                    TabletTopBar(
                        selected = base,
                        onSelect = { state.go(it) },
                        onBack = if (state.stack.size > 1) ({ state.back() }) else null,
                    )
                }
            }
            // Con el teclado abierto (buscar, pegar claves) el contenido se sube para que no lo tape.
            Box(Modifier.weight(1f).fillMaxWidth().imePadding()) {
                when (top) {
                    Screen.Home -> SectionScreen(
                        Repo.Section.HOME, state.config, state.home, state.library,
                        onOpen = { state.push(Screen.Detail(it)) },
                        onResume = { state.push(Screen.Detail(it.poster, it)) },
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
                        resume = top.resume,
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
            if (layout.compact && !full) {
                PhoneTabBar(selected = base, onSelect = { state.go(it) })
            }
        }
    }
}

// ───────────────────────── iPhone: barra superior fina y pestañas abajo ─────────────────────────

@Composable
private fun PhoneTopBar(onBack: (() -> Unit)?, settingsSelected: Boolean, onSettings: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = topInset()).height(52.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            TopBarItem(label = "‹", icon = null, selected = false, onClick = onBack)
            Spacer(Modifier.width(8.dp))
        }
        BrandMark(compact = true)
        Spacer(Modifier.weight(1f))
        TopBarItem(null, Glyph.Settings, settingsSelected, onSettings)
    }
}

@Composable
private fun PhoneTabBar(selected: Screen, onSelect: (Screen) -> Unit) {
    Column(Modifier.fillMaxWidth().background(AppColors.BackgroundRaised)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
        Row(
            Modifier.fillMaxWidth().padding(bottom = bottomInset()).height(56.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TabItem("Inicio", Glyph.Home, selected == Screen.Home) { onSelect(Screen.Home) }
            TabItem("Series", Glyph.Tv, selected == Screen.Series) { onSelect(Screen.Series) }
            TabItem("Películas", Glyph.Film, selected == Screen.Movies) { onSelect(Screen.Movies) }
            TabItem("Buscar", Glyph.Search, selected == Screen.Search) { onSelect(Screen.Search) }
            TabItem("Mi lista", Glyph.List, selected == Screen.MyList) { onSelect(Screen.MyList) }
        }
    }
}

@Composable
private fun TabItem(label: String, icon: Glyph, selected: Boolean, onClick: () -> Unit) {
    val hover = rememberHover(true, onClick)
    val color = when {
        hover.hovered -> Color.White
        selected -> Color.White
        else -> Color.White.copy(alpha = 0.5f)
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.height(56.dp).width(68.dp).then(hover.modifier),
    ) {
        GlyphIcon(icon, if (selected) AppColors.Accent else color, size = 24.dp)
        Spacer(Modifier.height(3.dp))
        Text(
            label,
            color = color,
            fontSize = 10.sp,
            maxLines = 1,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

// ───────────────────────── iPad: menú superior como en el Mac ─────────────────────────

/** Menú superior como en la app original: marca a la izquierda, pestañas en pastilla al centro y ajustes a la derecha. */
@Composable
private fun TabletTopBar(selected: Screen, onSelect: (Screen) -> Unit, onBack: (() -> Unit)?) {
    Box(Modifier.fillMaxWidth().padding(top = topInset()).height(64.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 24.dp),
        ) {
            if (onBack != null) {
                TopBarItem(label = "‹", icon = null, selected = false, onClick = onBack)
                Spacer(Modifier.width(14.dp))
            }
            BrandMark()
        }
        Row(
            modifier = Modifier.align(Alignment.Center),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TopBarItem(null, Glyph.Search, selected == Screen.Search) { onSelect(Screen.Search) }
            TopBarItem("Inicio", null, selected == Screen.Home) { onSelect(Screen.Home) }
            TopBarItem("Series", null, selected == Screen.Series) { onSelect(Screen.Series) }
            TopBarItem("Películas", null, selected == Screen.Movies) { onSelect(Screen.Movies) }
            TopBarItem("Mi lista", null, selected == Screen.MyList) { onSelect(Screen.MyList) }
        }
        Row(
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 24.dp),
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
            .padding(horizontal = if (label != null) 18.dp else 12.dp, vertical = 9.dp),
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
