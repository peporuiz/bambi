package bambi.apple

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CancellationException

/** Iniciales para cuando un actor no tiene foto. */
private fun initials(name: String): String =
    name.split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }

/** Foto de un actor o de quien dirige: con degradado y nombre encima, como la fila de reparto de la app original. */
@Composable
private fun PersonCard(person: Person, onOpen: (Person) -> Unit) {
    val hover = rememberHover(true) { onOpen(person) }
    val scale = hoverScale(hover.hovered, 1.06f)
    val shape = RoundedCornerShape(8.dp)
    val layout = appLayout()
    Column(Modifier.width(layout.personWidth).zIndex(if (hover.hovered) 1f else 0f)) {
        Box(
            Modifier
                .size(width = layout.personWidth, height = layout.personHeight)
                .then(hover.modifier)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(shape)
                .background(AppColors.Placeholder)
                .then(if (hover.hovered) Modifier.border(2.dp, Color.White, shape) else Modifier),
        ) {
            if (person.photo != null) {
                RemoteImage(person.photo, Modifier.fillMaxSize())
            } else {
                Text(
                    initials(person.name),
                    color = Color.White.copy(alpha = 0.7f),
                    fontFamily = Assets.display,
                    fontSize = 40.sp,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.9f))),
            )
            Text(
                person.name,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
            )
            if (person.crew) {
                Text(
                    person.role.orEmpty().uppercase(),
                    color = Color.Black,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .background(Color.White, RoundedCornerShape(3.dp))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                )
            }
        }
        if (!person.crew && !person.role.isNullOrBlank()) {
            Text(
                person.role,
                color = AppColors.Grey,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
fun PeopleStrip(title: String, people: List<Person>, onOpen: (Person) -> Unit) {
    Column {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White,
            modifier = Modifier.padding(start = appLayout().pad),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = appLayout().pad, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(people) { person -> PersonCard(person, onOpen) }
        }
    }
}

/** Fila de pósteres (saga o relacionadas). [highlight] marca el título en el que estás. */
@Composable
fun TitleStrip(title: String, items: List<Poster>, highlight: Poster?, onOpen: (Poster) -> Unit) {
    Column {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White,
            modifier = Modifier.padding(start = appLayout().pad),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = appLayout().pad, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(items) { p ->
                val current = highlight != null && p.id == highlight.id && p.isTv == highlight.isTv
                Box(
                    Modifier.then(
                        if (current) Modifier.border(2.dp, AppColors.Accent, RoundedCornerShape(8.dp)).padding(2.dp) else Modifier,
                    ),
                ) {
                    PosterCard(p, onOpen = { if (!current) onOpen(it) }, width = if (appLayout().compact) 108.dp else 130.dp, caption = true)
                }
            }
        }
    }
}

/** Página de una persona: foto, datos, biografía y sus películas y series, de lo más popular a lo menos. */
@Composable
fun PersonScreen(person: Person, config: AppConfig, onOpen: (Poster) -> Unit, onBack: () -> Unit) {
    var info by remember(person.id) { mutableStateOf<PersonInfo?>(null) }
    var error by remember(person.id) { mutableStateOf<String?>(null) }
    var expanded by remember(person.id) { mutableStateOf(false) }
    LaunchedEffect(person.id) {
        try {
            info = Repo.person(person.id, config.tmdbKey)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = Repo.explain(e)
        }
    }
    val data = info
    val layout = appLayout()
    val pad = layout.pad
    Box(Modifier.fillMaxSize().background(AppColors.Background)) {
        val pageScroll = rememberScrollState()
        Column(Modifier.fillMaxSize().verticalScroll(pageScroll).padding(top = (if (layout.compact) 64.dp else 84.dp) + topInset(), bottom = 64.dp + bottomInset())) {
            val photoBox: @Composable () -> Unit = {
                Box(
                    Modifier
                        .size(if (layout.compact) 120.dp else 150.dp)
                        .clip(CircleShape)
                        .background(AppColors.Placeholder),
                ) {
                    val photo = data?.photo ?: person.photo
                    if (photo != null) {
                        RemoteImage(photo.replace("/w185/", "/h632/"), Modifier.fillMaxSize())
                    } else {
                        Text(
                            initials(person.name),
                            color = Color.White.copy(alpha = 0.7f),
                            fontFamily = Assets.display,
                            fontSize = 54.sp,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                }
            }
            val textBlock: @Composable (Modifier) -> Unit = { mod ->
                Column(mod) {
                    Text(
                        (data?.name ?: person.name).uppercase(),
                        fontFamily = Assets.display,
                        fontSize = if (layout.compact) 36.sp else 52.sp,
                        color = Color.White,
                    )
                    val facts = listOfNotNull(
                        data?.department?.let { departmentEs(it) },
                        data?.birthday?.takeIf { it.isNotBlank() }?.let { "Nacimiento: $it" },
                        data?.place?.takeIf { it.isNotBlank() },
                    ).joinToString("  ·  ")
                    if (facts.isNotBlank()) {
                        Text(facts, color = AppColors.Grey, style = MaterialTheme.typography.bodyMedium)
                    }
                    val bio = data?.biography.orEmpty().trim()
                    if (bio.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        val hover = rememberHover(true) { expanded = !expanded }
                        Text(
                            bio,
                            color = Color.White.copy(alpha = 0.88f),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = if (expanded) Int.MAX_VALUE else 5,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.then(hover.modifier).fillMaxWidth(if (layout.compact) 1f else 0.85f),
                        )
                        Text(
                            if (expanded) "Ver menos" else "Ver más",
                            color = AppColors.Grey,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
            if (layout.compact) {
                Column(Modifier.padding(horizontal = pad)) {
                    photoBox()
                    Spacer(Modifier.height(14.dp))
                    textBlock(Modifier.fillMaxWidth())
                }
            } else {
                Row(Modifier.padding(horizontal = pad), verticalAlignment = Alignment.Top) {
                    photoBox()
                    Spacer(Modifier.width(28.dp))
                    textBlock(Modifier.weight(1f))
                }
            }
            when {
                error != null -> Text(error.orEmpty(), color = AppColors.Grey, modifier = Modifier.padding(pad))
                data == null -> Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color.White)
                }
                else -> {
                    if (data.movies.isNotEmpty()) {
                        Spacer(Modifier.height(32.dp))
                        TitleStrip("Películas", data.movies, null, onOpen)
                    }
                    if (data.shows.isNotEmpty()) {
                        Spacer(Modifier.height(16.dp))
                        TitleStrip("Series", data.shows, null, onOpen)
                    }
                    if (data.movies.isEmpty() && data.shows.isEmpty()) {
                        Text("No hay títulos para mostrar.", color = AppColors.Grey, modifier = Modifier.padding(pad))
                    }
                }
            }
        }
        // Solo se ve arriba del todo: al bajar se desvanece (también se puede volver deslizando desde el borde izquierdo).
        val backAlpha = (1f - pageScroll.value / 140f).coerceIn(0f, 1f)
        if (backAlpha > 0.03f) {
            BambiButton(
                text = "‹  Atrás",
                onClick = onBack,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 12.dp, top = 8.dp + topInset())
                    .graphicsLayer { alpha = backAlpha },
            )
        }
    }
}

private fun departmentEs(value: String): String = when (value) {
    "Acting" -> "Interpretación"
    "Directing" -> "Dirección"
    "Writing" -> "Guion"
    "Production" -> "Producción"
    "Camera" -> "Fotografía"
    "Sound" -> "Sonido"
    "Editing" -> "Montaje"
    else -> value
}
