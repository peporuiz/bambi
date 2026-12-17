@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package bambi.apple

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.shieldstream.tv.model.HdrType
import com.shieldstream.tv.network.dto.TmdbEpisodeDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue
import kotlin.math.roundToInt

/** Un decimal con coma, como en español: 7,8. */
fun oneDecimal(value: Double): String {
    val tenths = (value * 10).roundToInt()
    return "${tenths / 10},${tenths % 10}"
}

/** Datos que se conservan al ir a una ficha y volver (para no recargar ni perder el scroll). */
class SectionCache {
    var rows by mutableStateOf<List<PosterRow>?>(null)
    var loadedKey by mutableStateOf("")
    val listState = LazyListState()
}

class SearchCache {
    var query by mutableStateOf("")
    var results by mutableStateOf<List<Poster>>(emptyList())
}

/** Deja que una pantalla (la ficha) gestione la tecla Esc antes que la navegación general. */
class BackHub {
    var handler: (() -> Boolean)? = null
}

@Composable
private fun Loading() {
    FillBox { CircularProgressIndicator(color = Color.White) }
}

@Composable
private fun Message(text: String) {
    FillBox(Modifier.padding(32.dp)) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = AppColors.Grey, textAlign = TextAlign.Center)
    }
}

// ───────────────────────── Pósteres y filas ─────────────────────────

@Composable
fun PosterCard(
    p: Poster,
    onOpen: (Poster) -> Unit,
    width: Dp? = LocalAppLayout.current.posterWidth,
    caption: Boolean = false,
) {
    val hover = rememberHover(true) { onOpen(p) }
    val scale = hoverScale(hover.hovered, 1.08f)
    val shape = RoundedCornerShape(6.dp)
    Column((if (width != null) Modifier.width(width) else Modifier.fillMaxWidth()).zIndex(if (hover.hovered) 1f else 0f)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .then(hover.modifier)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(shape)
                .background(AppColors.Placeholder)
                .then(if (hover.hovered) Modifier.border(2.dp, Color.White, shape) else Modifier),
        ) {
            if (p.poster != null) {
                RemoteImage(TmdbImages.poster(p.poster), Modifier.fillMaxSize())
            } else {
                Text(
                    p.title,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).padding(8.dp),
                )
            }
        }
        if (caption) {
            Spacer(Modifier.height(6.dp))
            Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            val meta = listOfNotNull(
                p.year.ifBlank { null },
                if (p.rating > 0) "★ " + oneDecimal(p.rating) else null,
            ).joinToString("   ")
            Text(meta, style = MaterialTheme.typography.bodySmall, color = AppColors.Grey)
        }
    }
}

@Composable
private fun PosterRowView(row: PosterRow, onOpen: (Poster) -> Unit) {
    val pad = appLayout().pad
    Column {
        Text(
            row.title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier.padding(start = pad, top = 10.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = pad, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(row.items) { poster -> PosterCard(poster, onOpen) }
        }
    }
}

// ───────────────────────── Portada del Inicio ─────────────────────────

@Composable
private fun FeaturedCarousel(items: List<Poster>, auto: Boolean, onOpen: (Poster) -> Unit) {
    if (items.isEmpty()) return
    val layout = appLayout()
    val shape = RoundedCornerShape(if (layout.compact) 12.dp else 18.dp)
    val n = items.size
    val loop = n > 1
    // Carrusel de verdad: el dedo arrastra la imagen, se ve un trozo de la siguiente y al soltar encaja con un muelle.
    // Para que dé la vuelta sin fin hay muchas páginas virtuales y se empieza por la del medio.
    val total = if (loop) n * 1000 else 1
    val pagerState = rememberPagerState(initialPage = if (loop) n * 500 else 0) { total }
    val scope = rememberCoroutineScope()

    // Pasa sola cada 10 s desde que el carrusel se queda quieto; si lo tocas, la cuenta vuelve a empezar.
    LaunchedEffect(auto, loop, pagerState) {
        if (!auto || !loop) return@LaunchedEffect
        snapshotFlow { pagerState.settledPage to pagerState.isScrollInProgress }.collectLatest { (page, moving) ->
            if (!moving) {
                delay(10_000)
                pagerState.animateScrollToPage(page + 1, animationSpec = tween(750, easing = FastOutSlowInEasing))
            }
        }
    }

    Box(Modifier.fillMaxWidth()) {
        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(horizontal = layout.pad),
            pageSpacing = 10.dp,
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxWidth().height(layout.heroHeight),
        ) { page ->
            val item = items[page % n]
            val hover = rememberHover(true) { onOpen(item) }
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        // Las páginas de al lado se ven un poco más pequeñas y apagadas, y se acercan al deslizar.
                        val away = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)
                            .absoluteValue.coerceIn(0f, 1f)
                        alpha = 1f - 0.4f * away
                        val s = 1f - 0.05f * away
                        scaleX = s
                        scaleY = s
                    }
                    .clip(shape)
                    .then(if (hover.hovered) Modifier.border(3.dp, Color.White, shape) else Modifier)
                    .then(hover.modifier),
            ) {
                FeaturedSlide(item, layout.compact)
            }
        }
        if (loop) {
            val current = pagerState.currentPage % n
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp),
            ) {
                items.indices.forEach { i ->
                    val dot = rememberHover(true) {
                        scope.launch {
                            pagerState.animateScrollToPage(
                                pagerState.currentPage + (i - current),
                                animationSpec = tween(600, easing = FastOutSlowInEasing),
                            )
                        }
                    }
                    val dotWidth by animateDpAsState(if (i == current) 18.dp else 6.dp, tween(250), label = "dotWidth")
                    val dotColor by animateColorAsState(
                        if (i == current) Color.White else Color.White.copy(alpha = 0.4f),
                        tween(250),
                        label = "dotColor",
                    )
                    Box(dot.modifier.padding(horizontal = 2.dp, vertical = 6.dp)) {
                        Box(Modifier.size(width = dotWidth, height = 6.dp).background(dotColor, CircleShape))
                    }
                }
            }
        }
    }
}

@Composable
private fun FeaturedSlide(item: Poster, compact: Boolean) {
    Box(Modifier.fillMaxSize().background(Color(0xFF111114))) {
        RemoteImage(TmdbImages.backdrop(item.backdrop ?: item.poster), Modifier.fillMaxSize())
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(
                    0f to Color.Black.copy(alpha = 0.85f),
                    0.45f to Color.Black.copy(alpha = 0.35f),
                    0.75f to Color.Transparent,
                ),
            ),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.85f)),
            ),
        )
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(if (compact) 0.92f else 0.6f)
                .padding(start = if (compact) 16.dp else 32.dp, bottom = if (compact) 22.dp else 32.dp),
        ) {
            Text(
                text = item.title.uppercase(),
                fontFamily = Assets.display,
                fontSize = if (compact) 30.sp else 54.sp,
                lineHeight = if (compact) 30.sp else 52.sp,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = listOfNotNull(
                        if (item.isTv) "Serie" else "Película",
                        Repo.genreName(item),
                        item.year.ifBlank { null },
                    ).joinToString("  •  "),
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                )
                if (item.rating > 0) {
                    Spacer(Modifier.width(14.dp))
                    Text("★", color = AppColors.Gold, style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        oneDecimal(item.rating),
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    )
                }
            }
        }
        val acclaimed = item.rating >= 8.0
        if (!compact) Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 28.dp, bottom = 32.dp)
                .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                .border(1.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 7.dp),
        ) {
            GlyphIcon(
                if (acclaimed) Glyph.Star else Glyph.Trending,
                if (acclaimed) AppColors.Gold else AppColors.Orange,
                size = 18.dp,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (acclaimed) "Aclamada" else "Tendencia",
                color = Color.White,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            )
        }
    }
}

// ───────────────────────── Botones de categoría ─────────────────────────

@Composable
private fun CategoryChip(label: String, icon: Glyph?, onClick: () -> Unit) {
    val hover = rememberHover(true, onClick)
    val scale = hoverScale(hover.hovered, 1.05f)
    val shape = RoundedCornerShape(10.dp)
    val fg = if (hover.hovered) Color.Black else Color.White
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .height(44.dp)
            .widthIn(min = 110.dp)
            .background(
                brush = if (hover.hovered) {
                    Brush.verticalGradient(listOf(Color.White, Color.White))
                } else {
                    Brush.verticalGradient(listOf(Color(0xFF2A2C3C), Color(0xFF17181F)))
                },
                shape = shape,
            )
            .border(1.dp, Color.White.copy(alpha = if (hover.hovered) 0f else 0.12f), shape)
            .then(hover.modifier)
            .padding(horizontal = 18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                GlyphIcon(icon, fg, size = 22.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = label.uppercase(),
                fontFamily = Assets.display,
                fontSize = 23.sp,
                letterSpacing = 0.6.sp,
                color = fg,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CategoryChips(ids: List<String>, onCategory: (Repo.CategorySpec) -> Unit, onSurprise: () -> Unit) {
    val visible = remember(ids) { ids.mapNotNull { id -> Repo.categories.firstOrNull { it.id == id } } }
    LazyRow(
        contentPadding = PaddingValues(horizontal = appLayout().pad, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { CategoryChip("Sorpréndeme", Glyph.Bolt, onSurprise) }
        items(visible) { spec -> CategoryChip(spec.title, null) { onCategory(spec) } }
    }
}

// ───────────────────────── Inicio, Películas y Series ─────────────────────────

@Composable
fun SectionScreen(
    section: Repo.Section,
    config: AppConfig,
    cache: SectionCache,
    library: Library,
    onOpen: (Poster) -> Unit,
    onCategory: (Repo.CategorySpec) -> Unit,
    onSurprise: () -> Unit,
    onResume: (ResumeEntry) -> Unit = {},
) {
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(config.tmdbKey) {
        if (cache.rows == null || cache.loadedKey != config.tmdbKey) {
            error = null
            cache.rows = null
            try {
                cache.rows = Repo.section(config.tmdbKey, section)
                cache.loadedKey = config.tmdbKey
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = Repo.explain(e)
            }
        }
    }
    val err = error
    val rows = cache.rows
    when {
        err != null -> Message(err)
        rows == null -> Loading()
        rows.isEmpty() -> Message("No se han podido cargar títulos.")
        else -> {
            val featured = remember(rows) { rows.first().items.filter { it.backdrop != null }.take(6) }
            LazyColumn(
                state = cache.listState,
                contentPadding = PaddingValues(top = 4.dp, bottom = 48.dp),
            ) {
                if (featured.isNotEmpty()) {
                    item { FeaturedCarousel(featured, config.featuredRotation, onOpen) }
                }
                if (section == Repo.Section.HOME) {
                    item { CategoryChips(config.homeCategories, onCategory, onSurprise) }
                    if (library.data.resume.isNotEmpty()) {
                        item { ContinueRow(library.data.resume, onResume) }
                    }
                }
                val mine = if (section == Repo.Section.HOME) {
                    listOfNotNull(
                        library.data.recent.takeIf { it.isNotEmpty() }?.let { PosterRow("Seguir viendo", it) },
                        library.data.myList.takeIf { it.isNotEmpty() }?.let { PosterRow("Mi lista", it) },
                    )
                } else {
                    emptyList()
                }
                items(mine + rows) { row -> PosterRowView(row, onOpen) }
            }
        }
    }
}

/** "Continuar viendo": tarjetas anchas con la imagen, por dónde ibas y una barra de progreso. */
@Composable
private fun ContinueRow(entries: List<ResumeEntry>, onResume: (ResumeEntry) -> Unit) {
    val layout = appLayout()
    val pad = layout.pad
    Column {
        Text(
            "Continuar viendo",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier.padding(start = pad, top = 10.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = pad, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(entries) { entry -> ContinueCard(entry, if (layout.compact) 240.dp else 300.dp, onResume) }
        }
    }
}

@Composable
private fun ContinueCard(entry: ResumeEntry, width: Dp, onResume: (ResumeEntry) -> Unit) {
    val hover = rememberHover(true) { onResume(entry) }
    val shape = RoundedCornerShape(8.dp)
    val p = entry.poster
    Column(Modifier.width(width)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .then(hover.modifier)
                .clip(shape)
                .background(AppColors.Placeholder)
                .then(if (hover.hovered) Modifier.border(2.dp, Color.White, shape) else Modifier),
        ) {
            val image = p.backdrop ?: p.poster
            if (image != null) {
                RemoteImage(if (p.backdrop != null) TmdbImages.backdrop(image) else TmdbImages.poster(image), Modifier.fillMaxSize())
            }
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.75f)),
                ),
            )
            Box(
                Modifier.align(Alignment.Center).size(46.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f))
                    .border(2.dp, Color.White, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                GlyphIcon(Glyph.Play, Color.White, size = 22.dp)
            }
            if (entry.fraction > 0f) {
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.3f))) {
                    Box(Modifier.fillMaxWidth(entry.fraction).fillMaxHeight().background(AppColors.Accent))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
        val detail = when {
            entry.isNext -> listOf("Siguiente", entry.episodeCode).filter { it.isNotBlank() }.joinToString(" · ")
            entry.positionMs > 0 -> listOf(entry.episodeCode, formatClock(entry.positionMs)).filter { it.isNotBlank() }.joinToString(" · ")
            else -> entry.episodeCode
        }
        if (detail.isNotBlank()) {
            Text(detail, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = AppColors.Grey)
        }
    }
}

/** 83 000 ms → "1:23"; con horas, "1:02:03". */
fun formatClock(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val sec = total % 60
    val mm = m.toString().padStart(2, '0')
    val ss = sec.toString().padStart(2, '0')
    return if (h > 0) "$h:$mm:$ss" else "$m:$ss"
}

@Composable
fun CategoryScreen(spec: Repo.CategorySpec, config: AppConfig, onOpen: (Poster) -> Unit) {
    var posters by remember(spec.id) { mutableStateOf<List<Poster>?>(null) }
    var error by remember(spec.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(spec.id, config.tmdbKey) {
        try {
            posters = Repo.category(config.tmdbKey, spec.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = Repo.explain(e)
        }
    }
    val err = error
    val list = posters
    when {
        err != null -> Message(err)
        list == null -> Loading()
        else -> LazyVerticalGrid(
            columns = GridCells.Adaptive(appLayout().gridMin),
            contentPadding = PaddingValues(start = appLayout().pad, end = appLayout().pad, top = 8.dp, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    spec.title.uppercase(),
                    fontFamily = Assets.display,
                    fontSize = if (appLayout().compact) 34.sp else 44.sp,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }
            gridItems(list) { poster -> PosterCard(poster, onOpen, width = null) }
        }
    }
}

// ───────────────────────── Buscar ─────────────────────────

@Composable
fun SearchScreen(config: AppConfig, cache: SearchCache, onOpen: (Poster) -> Unit) {
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    LaunchedEffect(cache.query) {
        val q = cache.query.trim()
        if (q.length < 2) {
            cache.results = emptyList()
            error = null
            loading = false
        } else {
            delay(450)
            loading = true
            error = null
            try {
                cache.results = Repo.search(config.tmdbKey, q)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = Repo.explain(e)
            }
            loading = false
        }
    }
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = cache.query,
            onValueChange = { cache.query = it },
            placeholder = { Text("Buscar películas y series") },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = appLayout().pad, vertical = 12.dp),
        )
        val err = error
        when {
            err != null -> Message(err)
            loading -> Loading()
            cache.query.trim().length >= 2 && cache.results.isEmpty() -> Message("Sin resultados.")
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(appLayout().gridMin),
                contentPadding = PaddingValues(start = appLayout().pad, end = appLayout().pad, bottom = 40.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                gridItems(cache.results) { poster -> PosterCard(poster, onOpen, width = null, caption = true) }
            }
        }
    }
}

// ───────────────────────── Ficha ─────────────────────────

private data class Req(val season: Int?, val episode: Int?)

private fun formatRuntime(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h == 0 -> "$m min"
        m == 0 -> "$h h"
        else -> "$h h $m min"
    }
}

private val MONTHS = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")

/** Fecha de un episodio que aún no se ha estrenado (los ya emitidos no la enseñan, como en la app original). */
private fun upcomingDate(airDate: String?): String? {
    if (airDate.isNullOrBlank()) return null
    val parts = airDate.split("-")
    if (parts.size != 3) return null
    val year = parts[0].toIntOrNull() ?: return null
    val month = parts[1].toIntOrNull() ?: return null
    val day = parts[2].toIntOrNull() ?: return null
    val today = currentDateParts()
    val future = year > today[0] || (year == today[0] && (month > today[1] || (month == today[1] && day > today[2])))
    return if (future && month in 1..12) "$day ${MONTHS[month - 1]} $year" else null
}

@Composable
fun DetailScreen(
    base: Poster,
    resume: ResumeEntry? = null,
    config: AppConfig,
    hub: BackHub,
    library: Library,
    onOpenTitle: (Poster) -> Unit,
    onOpenPerson: (Person) -> Unit,
    onBack: () -> Unit,
) {
    var detail by remember(base) { mutableStateOf<Detail?>(null) }
    var error by remember(base) { mutableStateOf<String?>(null) }
    var season by remember(base) { mutableIntStateOf(1) }
    var episodes by remember(base) { mutableStateOf<List<TmdbEpisodeDto>?>(null) }
    var episodesError by remember(base) { mutableStateOf<String?>(null) }
    var selected by remember(base) { mutableStateOf<TmdbEpisodeDto?>(null) }
    // Episodio que hay que dejar elegido al cargar una temporada nueva (al pasar al siguiente desde el reproductor).
    var pendingEpisode by remember(base) { mutableStateOf<Int?>(null) }
    var panelOpen by remember(base) { mutableStateOf(false) }
    var message by remember(base) { mutableStateOf<String?>(null) }
    var busy by remember(base) { mutableStateOf(false) }
    var playing by remember(base) { mutableStateOf(false) }
    // Mientras se abre el reproductor (tiempos de saltar, etc.) los botones de reproducir quedan bloqueados.
    var launching by remember(base) { mutableStateOf(false) }
    var sourcesError by remember(base) { mutableStateOf<String?>(null) }
    var panelReq by remember(base) { mutableStateOf<Req?>(null) }
    val loaded = remember(base) { mutableStateMapOf<Req, List<StreamOption>>() }
    var related by remember(base) { mutableStateOf<List<Poster>>(emptyList()) }
    var saga by remember(base) { mutableStateOf<List<Poster>>(emptyList()) }
    val scope = rememberCoroutineScope()
    // Por dónde se quedó (se mira al abrir la pantalla, para que no cambie la selección mientras se reproduce).
    val saved = remember(base) { resume ?: library.resumeFor(base) }

    LaunchedEffect(base) {
        related = Repo.quiet { Repo.related(base, config.tmdbKey) }.orEmpty()
    }
    val collectionId = detail?.collectionId
    LaunchedEffect(collectionId) {
        saga = if (collectionId == null) emptyList() else Repo.quiet { Repo.collection(collectionId, config.tmdbKey) }.orEmpty()
    }

    LaunchedEffect(base) {
        try {
            val d = Repo.detail(base, config.tmdbKey)
            detail = d
            if (base.isTv) season = saved?.season ?: d.seasons.firstOrNull() ?: 1
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = Repo.explain(e)
        }
    }
    val hasDetail = detail != null
    LaunchedEffect(base, hasDetail, season) {
        if (base.isTv && hasDetail) {
            episodes = null
            episodesError = null
            try {
                val list = Repo.episodes(base.id, season, config.tmdbKey)
                episodes = list
                val wanted = pendingEpisode ?: saved?.takeIf { it.season == season }?.episode
                pendingEpisode = null
                selected = list.firstOrNull { it.episode_number == wanted } ?: list.firstOrNull()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                episodesError = Repo.explain(e)
            }
        }
    }
    // Descarga por adelantado los tiempos de resumen e introducción del episodio elegido y del siguiente,
    // para que al pulsar Reproducir ya estén (la primera conexión a veces tarda).
    val selectedEpisode = selected?.episode_number
    LaunchedEffect(base, season, selectedEpisode) {
        if (base.isTv && selectedEpisode != null) {
            SkipMarkers.fetch(base.id, season, selectedEpisode, timeoutMs = 8_000)
            SkipMarkers.fetch(base.id, season, selectedEpisode + 1, timeoutMs = 8_000)
        }
    }
    DisposableEffect(panelOpen) {
        val mine: (() -> Boolean)? = if (panelOpen) ({ panelOpen = false; true }) else null
        hub.handler = mine
        // Con las transiciones, la ficha que se va puede cerrarse después de que llegue la nueva: solo se quita lo propio.
        onDispose { if (hub.handler === mine) hub.handler = null }
    }

    fun reqFor(episode: TmdbEpisodeDto?): Req? =
        if (!base.isTv) Req(null, null) else episode?.let { Req(season, it.episode_number) }

    fun fetch(req: Req, then: (List<StreamOption>) -> Unit = {}) {
        val imdb = detail?.imdbId
        if (imdb == null) {
            sourcesError = "No encuentro el identificador IMDb de este título."
            playing = false
            return
        }
        if (config.debridToken.isBlank()) {
            sourcesError = "Falta la clave de tu servicio debrid. Añádela en Ajustes."
            playing = false
            return
        }
        val cached = loaded[req]
        if (cached != null) {
            sourcesError = null
            then(cached)
            playing = false
            return
        }
        scope.launch {
            busy = true
            sourcesError = null
            try {
                val list = Repo.streams(imdb, req.season, req.episode, config.debridService, config.debridToken, config.spanishFirst || config.spanishOnly)
                loaded[req] = list
                then(list)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                sourcesError = Repo.explain(e)
            }
            busy = false
            playing = false
        }
    }

    /** Por dónde reanudar este episodio o película (0 si no hay nada guardado o se pide empezar de cero). */
    fun startFor(req: Req): Int {
        val entry = library.resumeFor(base) ?: return 0
        if (entry.isNext || entry.season != req.season || entry.episode != req.episode) return 0
        return if (entry.positionMs > 30_000) (entry.positionMs - 3_000).toInt() else 0
    }

    var fromStart by remember(base) { mutableStateOf(false) }

    // Quién abre el reproductor con una fuente: se rellena justo debajo, porque "siguiente episodio" y "reproducir" se llaman entre sí.
    var playOptionLater: (StreamOption) -> Unit = {}

    /** El episodio que viene después de [episode] (el siguiente de la temporada o el primero de la temporada siguiente). */
    suspend fun nextAfter(seasonNumber: Int, episode: Int): Pair<Int, TmdbEpisodeDto>? {
        val sameSeason = if (seasonNumber == season) episodes else Repo.quiet { Repo.episodes(base.id, seasonNumber, config.tmdbKey) }
        sameSeason?.firstOrNull { it.episode_number > episode }?.let { return seasonNumber to it }
        val nextSeason = detail?.seasons?.filter { it > seasonNumber }?.minOrNull() ?: return null
        val list = Repo.quiet { Repo.episodes(base.id, nextSeason, config.tmdbKey) } ?: return null
        return list.firstOrNull()?.let { nextSeason to it }
    }

    /** "T2 · E6" si hay un episodio después de este (sin esperar a internet: la temporada siguiente se da por empezar en E1). */
    fun nextLabelFor(seasonNumber: Int, episode: Int): String {
        val inSeason = (if (seasonNumber == season) episodes else null)?.firstOrNull { it.episode_number > episode }
        if (inSeason != null) return "T$seasonNumber · E${inSeason.episode_number}"
        val nextSeason = detail?.seasons?.filter { it > seasonNumber }?.minOrNull()
        return if (nextSeason != null) "T$nextSeason · E1" else ""
    }

    /** Se pulsó "Siguiente episodio" en el reproductor: busca sus fuentes y lo abre en el mismo reproductor. */
    fun playNext(from: Req) {
        val fromSeason = from.season
        val fromEpisode = from.episode
        if (fromSeason == null || fromEpisode == null) return
        scope.launch {
            val next = nextAfter(fromSeason, fromEpisode)
            if (next == null) {
                PlaybackHub.notice("No hay más episodios.")
                return@launch
            }
            val (nextSeason, nextEpisode) = next
            val nextReq = Req(nextSeason, nextEpisode.episode_number)
            val imdb = detail?.imdbId
            if (imdb == null || config.debridToken.isBlank()) {
                PlaybackHub.notice("Faltan datos para buscar fuentes del siguiente episodio.")
                return@launch
            }
            val list = try {
                loaded[nextReq] ?: Repo.streams(
                    imdb, nextReq.season, nextReq.episode, config.debridService, config.debridToken,
                    config.spanishFirst || config.spanishOnly,
                ).also { loaded[nextReq] = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PlaybackHub.notice(Repo.explain(e))
                return@launch
            }
            val best = Repo.sortSources(list, config).firstOrNull()
            if (best == null) {
                PlaybackHub.notice("No encuentro fuentes para T$nextSeason · E${nextEpisode.episode_number}.")
                return@launch
            }
            // La ficha también se queda en el episodio nuevo, para cuando vuelvas.
            if (nextSeason != season) {
                pendingEpisode = nextEpisode.episode_number
                season = nextSeason
            } else {
                selected = episodes?.firstOrNull { it.episode_number == nextEpisode.episode_number } ?: selected
            }
            panelReq = nextReq
            playOptionLater(best)
        }
    }

    fun playOption(option: StreamOption) {
        val req = panelReq ?: Req(null, null)
        val episodeInfo = episodes?.firstOrNull { it.episode_number == req.episode }?.takeIf { base.isTv }
        val startMs = if (fromStart) 0 else startFor(req)
        launching = true
        library.played(base)
        scope.launch {
            val label = if (base.isTv && req.season != null && req.episode != null) {
                "T${req.season} · E${req.episode}" + (episodeInfo?.name?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
            } else {
                ""
            }
            var options = PlayOptions(
                startMs = startMs,
                subtitle = label,
                audioLang = config.audioLang,
                subsFallback = config.subsFallback,
                redButtons = config.redButtons,
            )
            // Los tiempos de resumen e introducción de este episodio (si no responden pronto, se sigue sin ellos).
            if (base.isTv && req.season != null && req.episode != null) {
                val markers = SkipMarkers.fetch(base.id, req.season, req.episode)
                options = options.copy(
                    recapStartMs = markers.recapStartMs,
                    recapEndMs = markers.recapEndMs,
                    introStartMs = markers.introStartMs,
                    introEndMs = markers.introEndMs,
                    creditsStartMs = markers.creditsStartMs,
                    nextLabel = nextLabelFor(req.season, req.episode),
                )
                val none = markers.recapEndMs < 0 && markers.introEndMs < 0
                if (none && config.skipFallback) options = options.copy(fallbackSkipSec = config.skipIntroSeconds)
            }
            PlaybackHub.listener = { position, duration ->
                library.saveProgress(base, req.season, req.episode, episodeInfo?.name.orEmpty(), position, duration)
            }
            // Cuando el reproductor sabe cuánto dura el vídeo, se piden los tiempos ajustados a esa versión
            // (cada release dura un poco distinto) y se le mandan al reproductor.
            val sent = options
            PlaybackHub.onDuration = { duration ->
                if (base.isTv && req.season != null && req.episode != null) {
                    scope.launch {
                        val refined = SkipMarkers.fetch(base.id, req.season, req.episode, durationMs = duration, timeoutMs = 6_000)
                        val hasData = refined.recapEndMs >= 0 || refined.introEndMs >= 0 || refined.creditsStartMs >= 0
                        if (hasData) {
                            val updated = sent.copy(
                                recapStartMs = refined.recapStartMs,
                                recapEndMs = refined.recapEndMs,
                                introStartMs = refined.introStartMs,
                                introEndMs = refined.introEndMs,
                                creditsStartMs = refined.creditsStartMs,
                                fallbackSkipSec = 0,
                            )
                            PlaybackHub.sendPlan?.invoke(optionsToJson(updated))
                        }
                    }
                }
            }
            PlaybackHub.onNext = { playNext(req) }
            message = ExternalPlayer.open(option.url, config.player, base.title, options)
            launching = false
        }
    }
    playOptionLater = ::playOption

    fun playBest(req: Req) {
        playing = true
        message = null
        panelReq = req
        fetch(req) { list ->
            val best = Repo.sortSources(list, config).firstOrNull()
            if (best == null) {
                message = if (list.isNotEmpty()) "Tus exclusiones de Ajustes ocultan todas las fuentes." else "No hay fuentes para este título."
            } else {
                playOption(best)
            }
        }
    }

    fun openSources(req: Req) {
        panelReq = req
        message = null
        panelOpen = true
        fetch(req)
    }

    val poster = detail?.poster ?: base
    val d = detail
    val err = error
    val layout = appLayout()
    val pad = layout.pad

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        RemoteImage(TmdbImages.backdrop(poster.backdrop ?: poster.poster), Modifier.fillMaxSize())
        if (layout.compact) {
            // Móvil: la imagen se ve arriba y se funde con el negro donde empieza el texto.
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.25f), 0.32f to Color.Black.copy(alpha = 0.8f), 0.5f to Color.Black),
                ),
            )
        } else {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.horizontalGradient(
                        0f to Color.Black,
                        0.40f to Color.Black.copy(alpha = 0.85f),
                        0.75f to Color.Transparent,
                    ),
                ),
            )
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.40f to Color.Transparent, 1f to Color.Black)))
        }

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(top = (if (layout.compact) 120.dp else 84.dp) + topInset(), bottom = 72.dp + bottomInset()),
        ) {
            Column(Modifier.padding(horizontal = pad).widthIn(max = 640.dp)) {
                Text(
                    text = poster.title,
                    style = (if (layout.compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.displaySmall)
                        .copy(fontWeight = FontWeight.Bold),
                    color = Color.White,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (poster.rating > 0) {
                        Text(
                            "${(poster.rating * 10).roundToInt()}%",
                            color = AppColors.Success,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                        )
                        Spacer(Modifier.width(14.dp))
                    }
                    if (poster.year.isNotBlank()) {
                        Text(poster.year, color = Color.White, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.width(14.dp))
                    }
                    val duration = when {
                        d == null -> null
                        poster.isTv && d.seasons.isNotEmpty() ->
                            if (d.seasons.size == 1) "1 temporada" else "${d.seasons.size} temporadas"
                        !poster.isTv -> d.runtime?.let { formatRuntime(it) }
                        else -> null
                    }
                    if (duration != null) {
                        Text(duration, color = Color.White, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.width(14.dp))
                    }
                    if (poster.isTv) Badge("SERIE")
                }
                if (d != null && d.genres.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        d.genres.split(" · ").take(4).joinToString("  ·  "),
                        color = AppColors.Grey,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = poster.overview.ifBlank { d?.tagline.orEmpty() },
                    color = Color.White.copy(alpha = 0.9f),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = if (layout.compact) 6 else 4,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(20.dp))

                if (err != null) {
                    Text(err, color = MaterialTheme.colorScheme.error)
                } else {
                    val episodeCode = selected?.takeIf { poster.isTv }?.let { " T$season E${it.episode_number}" }.orEmpty()
                    val activeReq = reqFor(selected)
                    val ready = d != null && activeReq != null
                    val inList = library.contains(base)
                    val resumeEntry = activeReq?.let { r ->
                        library.resumeFor(base)?.takeIf { !it.isNext && it.season == r.season && it.episode == r.episode && it.positionMs > 30_000 }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        BambiButton(
                            text = when {
                                playing || launching -> "Preparando…"
                                resumeEntry != null -> "Reanudar$episodeCode · ${formatClock(resumeEntry.positionMs)}"
                                else -> "Reproducir$episodeCode"
                            },
                            icon = Glyph.Play,
                            enabled = ready && !playing && !launching,
                            onClick = {
                                fromStart = false
                                activeReq?.let { playBest(it) }
                            },
                        )
                        if (resumeEntry != null) {
                            BambiButton(
                                text = "Desde el inicio",
                                icon = Glyph.Play,
                                enabled = ready && !playing && !launching,
                                onClick = {
                                    fromStart = true
                                    activeReq?.let { playBest(it) }
                                },
                            )
                        }
                        BambiButton(
                            text = "Fuentes",
                            icon = Glyph.List,
                            enabled = ready,
                            onClick = { activeReq?.let { openSources(it) } },
                        )
                        BambiButton(
                            text = if (inList) "En mi lista" else "Mi lista",
                            icon = if (inList) Glyph.Check else Glyph.Plus,
                            onClick = { library.toggle(base) },
                        )
                        val trailer = d?.trailerKey
                        if (trailer != null) {
                            BambiButton(
                                text = "Tráiler",
                                icon = Glyph.Play,
                                onClick = {
                                    val ok = ExternalPlayer.openLink("https://www.youtube.com/watch?v=$trailer")
                                    message = if (ok) "Abriendo el tráiler…" else "No se pudo abrir el tráiler."
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    SourcesStatus(
                        message = message,
                        busy = busy,
                        error = sourcesError,
                        list = activeReq?.let { loaded[it] },
                    )
                }
            }

            if (poster.isTv && d != null) {
                Spacer(Modifier.height(28.dp))
                SeasonsAndEpisodes(
                    seasons = d.seasons,
                    season = season,
                    onSeason = { season = it },
                    episodes = episodes,
                    error = episodesError,
                    selected = selected,
                    playing = playing,
                    onEpisode = { episode ->
                        selected = episode
                        fromStart = false
                        if (config.autoPlayEpisode) playBest(Req(season, episode.episode_number))
                    },
                )
            }

            if (d != null) {
                if (saga.size > 1) {
                    Spacer(Modifier.height(28.dp))
                    TitleStrip(d.collectionName ?: "Colección", saga, highlight = base, onOpen = onOpenTitle)
                }
                val cast = d.people
                if (cast.isNotEmpty()) {
                    Spacer(Modifier.height(28.dp))
                    PeopleStrip("Reparto", cast, onOpenPerson)
                }
            }
            if (related.isNotEmpty()) {
                Spacer(Modifier.height(28.dp))
                TitleStrip(if (poster.isTv) "Series relacionadas" else "Películas relacionadas", related, highlight = null, onOpen = onOpenTitle)
            }
        }

        BambiButton(
            text = "‹  Atrás",
            onClick = onBack,
            modifier = Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 8.dp + topInset()),
        )

        // El panel sube desde abajo en el móvil (entra desde la derecha en la tableta) con un fundido, en vez de aparecer de golpe.
        val sheet = appLayout().compact
        AnimatedVisibility(
            visible = panelOpen,
            enter = fadeIn(tween(240)) + if (sheet) {
                slideInVertically(tween(340, easing = FastOutSlowInEasing)) { it / 4 }
            } else {
                slideInHorizontally(tween(340, easing = FastOutSlowInEasing)) { it / 5 }
            },
            exit = fadeOut(tween(200)) + if (sheet) {
                slideOutVertically(tween(280, easing = FastOutSlowInEasing)) { it / 4 }
            } else {
                slideOutHorizontally(tween(280, easing = FastOutSlowInEasing)) { it / 5 }
            },
        ) {
            val req = panelReq
            SourcesPanel(
                config = config,
                list = req?.let { loaded[it] },
                busy = busy,
                error = sourcesError,
                subtitle = selected?.takeIf { poster.isTv }?.let { "T$season E${it.episode_number} · ${it.name}" },
                onPick = { option ->
                    panelOpen = false
                    playOption(option)
                },
                onClose = { panelOpen = false },
            )
        }
    }
}

@Composable
private fun SourcesStatus(message: String?, busy: Boolean, error: String?, list: List<StreamOption>?) {
    val grey = AppColors.Grey
    when {
        message != null -> Text(message, color = grey, style = MaterialTheme.typography.bodyMedium)
        busy -> Text("Buscando fuentes…", color = grey, style = MaterialTheme.typography.bodyMedium)
        error != null -> Text(error, color = grey, style = MaterialTheme.typography.bodyMedium)
        list != null && list.isEmpty() ->
            Text("No hay fuentes para este título.", color = grey, style = MaterialTheme.typography.bodyMedium)
        list != null -> Row(verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(Glyph.List, grey, size = 18.dp)
            Spacer(Modifier.width(5.dp))
            Text(list.size.toString(), color = grey, style = MaterialTheme.typography.bodyMedium)
            val cached = list.count { it.cached }
            if (cached > 0) {
                Spacer(Modifier.width(14.dp))
                GlyphIcon(Glyph.Bolt, grey, size = 18.dp)
                Spacer(Modifier.width(4.dp))
                Text(cached.toString(), color = grey, style = MaterialTheme.typography.bodyMedium)
            }
        }
        else -> Spacer(Modifier.height(1.dp))
    }
}

// ───────────────────────── Temporadas y episodios ─────────────────────────

@Composable
private fun SeasonsAndEpisodes(
    seasons: List<Int>,
    season: Int,
    onSeason: (Int) -> Unit,
    episodes: List<TmdbEpisodeDto>?,
    error: String?,
    selected: TmdbEpisodeDto?,
    playing: Boolean,
    onEpisode: (TmdbEpisodeDto) -> Unit,
) {
    Column {
        if (seasons.size > 1) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = appLayout().pad),
            ) {
                seasons.forEach { s -> PillChip("Temporada $s", selected = s == season, onClick = { onSeason(s) }) }
            }
            Spacer(Modifier.height(10.dp))
        } else {
            Text(
                "Episodios",
                color = Color.White,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                modifier = Modifier.padding(start = appLayout().pad, bottom = 10.dp),
            )
        }
        when {
            error != null -> Text(error, color = AppColors.Grey, modifier = Modifier.padding(start = appLayout().pad))
            episodes == null -> Text("Cargando episodios…", color = AppColors.Grey, modifier = Modifier.padding(start = appLayout().pad))
            else -> LazyRow(
                contentPadding = PaddingValues(horizontal = appLayout().pad, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(episodes) { episode ->
                    EpisodeCard(
                        episode = episode,
                        selected = episode.episode_number == selected?.episode_number,
                        loading = playing && episode.episode_number == selected?.episode_number,
                        onClick = { onEpisode(episode) },
                    )
                }
            }
        }
    }
}

@Composable
private fun EpisodeCard(episode: TmdbEpisodeDto, selected: Boolean, loading: Boolean, onClick: () -> Unit) {
    val hover = rememberHover(true, onClick)
    val scale = hoverScale(hover.hovered, 1.05f)
    val shape = RoundedCornerShape(6.dp)
    Column(
        Modifier
            .width(appLayout().episodeWidth)
            .zIndex(if (hover.hovered) 1f else 0f)
            .then(hover.modifier)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(shape)
                .background(AppColors.Placeholder)
                .then(if (hover.hovered) Modifier.border(2.dp, Color.White, shape) else Modifier),
        ) {
            if (episode.still_path != null) {
                RemoteImage(TmdbImages.still(episode.still_path), Modifier.fillMaxSize())
            }
            if (hover.hovered || loading) {
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.6f)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (loading) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
                    } else {
                        GlyphIcon(Glyph.Play, Color.White, size = 22.dp)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "${episode.episode_number}. ${episode.name}",
            color = if (selected || hover.hovered) Color.White else Color.White.copy(alpha = 0.8f),
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val meta = listOfNotNull(
            episode.runtime?.takeIf { it > 0 }?.let { "$it min" },
            upcomingDate(episode.air_date),
        ).joinToString(" · ")
        if (meta.isNotEmpty()) {
            Text(meta, color = AppColors.Grey, style = MaterialTheme.typography.bodySmall)
        }
    }
}

// ───────────────────────── Panel de fuentes ─────────────────────────

@Composable
private fun SourcesPanel(
    config: AppConfig,
    list: List<StreamOption>?,
    busy: Boolean,
    error: String?,
    subtitle: String?,
    onPick: (StreamOption) -> Unit,
    onClose: () -> Unit,
) {
    var spanishOnly by remember { mutableStateOf(config.spanishOnly) }
    var showAll by remember { mutableStateOf(false) }
    val sorted = list?.let { Repo.sortSources(it, config, spanishOnly, showAll) }
    val autoPick = list?.let { Repo.sortSources(it, config).firstOrNull() }
    val hidden = if (list != null && sorted != null && !showAll) {
        Repo.sortSources(list, config, spanishOnly, showAll = true).size - sorted.size
    } else {
        0
    }
    val compact = appLayout().compact
    var notice by remember { mutableStateOf<String?>(null) }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
    ) {
        Column(
            (
                if (compact) {
                    // Móvil: hoja que sube desde abajo.
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .fillMaxHeight(0.88f)
                        .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                } else {
                    // Tableta: panel a la derecha, como en la app de TV.
                    Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(520.dp)
                }
                )
                .background(AppColors.BackgroundRaised.copy(alpha = 0.98f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
                .padding(top = if (compact) 18.dp else 32.dp, start = 20.dp, end = 20.dp),
        ) {
            Text(
                "Elige una fuente",
                color = Color.White,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PillChip("Solo castellano", selected = spanishOnly, onClick = { spanishOnly = !spanishOnly })
                PillChip("Cerrar", selected = false, onClick = onClose)
            }
            notice?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, color = AppColors.Gold, style = MaterialTheme.typography.bodySmall)
            }
            if (hidden > 0 || showAll) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (showAll) "Mostrando también las fuentes excluidas en Ajustes" else "$hidden fuentes ocultas por tus exclusiones",
                        color = AppColors.Grey,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    PillChip(if (showAll) "Aplicar exclusiones" else "Ver todas", selected = showAll, onClick = { showAll = !showAll })
                }
            }
            if (subtitle != null) {
                Text(subtitle, color = AppColors.Grey, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(14.dp))
            when {
                error != null -> Text(error, color = AppColors.Grey)
                sorted == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    if (busy) CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Buscando fuentes…", color = AppColors.Grey)
                }
                sorted.isEmpty() -> Text(
                    if (spanishOnly && !list.isNullOrEmpty()) "Ninguna fuente en castellano." else "No hay fuentes para este título.",
                    color = AppColors.Grey,
                )
                else -> {
                    Text(
                        "${sorted.size} de ${list?.size ?: sorted.size} fuentes",
                        color = AppColors.Grey,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(12.dp))
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(bottom = 32.dp),
                    ) {
                        items(sorted) { option ->
                            Column {
                                if (option === autoPick) {
                                    Text(
                                        "Se reproduce con Reproducir",
                                        color = AppColors.Accent,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        modifier = Modifier.padding(start = 4.dp, bottom = 4.dp, top = 2.dp),
                                    )
                                }
                                SourceRow(option, onCopy = {
                                    copyToClipboard(option.url)
                                    notice = "Enlace copiado: pégalo en tu reproductor"
                                }) { onPick(option) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceRow(option: StreamOption, onCopy: () -> Unit, onClick: () -> Unit) {
    val hover = rememberHover(true, onClick)
    val fg = if (hover.hovered) Color.Black else Color.White
    val sub = if (hover.hovered) Color.Black.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.55f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(if (hover.hovered) Color.White else Color.White.copy(alpha = 0.06f))
            .then(hover.modifier)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(26.dp)) {
            if (option.cached) {
                GlyphIcon(Glyph.Bolt, if (hover.hovered) AppColors.SuccessOnWhite else AppColors.Success, size = 18.dp)
            }
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (option.qualityLabel.isNotEmpty()) {
                    Badge(option.qualityLabel, fg)
                    Spacer(Modifier.width(8.dp))
                }
                if (option.hdr != HdrType.SDR) {
                    Badge(option.hdr.label, if (hover.hovered) Color(0xFF8A6A00) else AppColors.Gold)
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = listOfNotNull(
                        option.size.ifBlank { null },
                        option.lang.badge.ifBlank { null },
                        option.provider.ifBlank { null },
                    ).joinToString(" · "),
                    color = fg,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (option.audio.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = option.audio.joinToString(" · ") { it.label },
                    color = sub,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = option.seeds?.let { "$it seeds · ${option.release}" } ?: option.release.ifBlank { option.name },
                color = sub,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        PillChip("Copiar", selected = false, onClick = onCopy)
    }
}
