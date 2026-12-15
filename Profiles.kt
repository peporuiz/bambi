package bambi.apple

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.random.Random

/** Un perfil, como los de Netflix: nombre y cara. Cada perfil tiene su propia "Mi lista" y su propio "Continuar viendo". */
@Serializable
data class Profile(val id: String, val name: String, val avatar: Int = 0)

@Serializable
data class ProfilesData(val profiles: List<Profile> = emptyList(), val lastId: String = "")

object ProfileStore {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private const val FILE = "profiles.json"

    /** El primer perfil usa el archivo de siempre (library.json), así no se pierde nada de lo que ya había guardado. */
    const val FIRST_ID = "p1"
    const val MAX_PROFILES = 5
    const val MAX_NAME = 14

    fun load(): ProfilesData {
        val stored = Storage.read(FILE)
            ?.let { text -> runCatching { json.decodeFromString(ProfilesData.serializer(), text) }.getOrNull() }
        if (stored != null && stored.profiles.isNotEmpty()) {
            return if (stored.profiles.any { it.id == stored.lastId }) stored else stored.copy(lastId = stored.profiles.first().id)
        }
        return ProfilesData(listOf(Profile(FIRST_ID, "Jose", 0)), FIRST_ID)
    }

    fun save(data: ProfilesData) {
        runCatching { Storage.write(FILE, json.encodeToString(ProfilesData.serializer(), data)) }
    }

    fun libraryFile(profile: Profile): String =
        if (profile.id == FIRST_ID) "library.json" else "library_${profile.id}.json"

    fun newId(existing: List<Profile>): String {
        while (true) {
            val id = "p" + Random.nextInt(1_000_000, Int.MAX_VALUE).toString(36)
            if (existing.none { it.id == id }) return id
        }
    }

    /** Vacía los datos de un perfil que se borra. */
    fun wipe(profile: Profile) {
        runCatching { Storage.write(libraryFile(profile), "{}") }
    }
}

// ───────────────────────── Caras ─────────────────────────

object Avatars {
    val colors = listOf(
        Color(0xFF1E88E5), // azul
        Color(0xFFE50914), // rojo
        Color(0xFFF2B01E), // amarillo
        Color(0xFF2FB36D), // verde
        Color(0xFF8E44AD), // morado
        Color(0xFFFF7A1A), // naranja
        Color(0xFF16A8B8), // turquesa
        Color(0xFFE84393), // rosa
    )
    val count: Int get() = colors.size
}

/** Cara cuadrada con esquinas redondeadas, dibujada a mano (sin imágenes): color y gesto según el número. */
@Composable
fun AvatarFace(index: Int, modifier: Modifier = Modifier, corner: Dp = 10.dp) {
    val i = ((index % Avatars.count) + Avatars.count) % Avatars.count
    val background = Avatars.colors[i]
    Canvas(modifier.clip(RoundedCornerShape(corner))) {
        val w = size.width
        val h = size.height
        val ink = Color.Black.copy(alpha = 0.78f)
        drawRect(background)
        drawRect(
            brush = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.Transparent)),
            size = Size(w, h * 0.6f),
        )
        val eye = w * 0.058f
        val line = w * 0.055f
        val leftEye = Offset(w * 0.33f, h * 0.40f)
        val rightEye = Offset(w * 0.67f, h * 0.40f)
        when (i % 4) {
            0 -> { // sonrisa tranquila
                drawCircle(ink, eye, leftEye)
                drawCircle(ink, eye, rightEye)
                drawArc(
                    color = ink, startAngle = 20f, sweepAngle = 140f, useCenter = false,
                    topLeft = Offset(w * 0.27f, h * 0.45f), size = Size(w * 0.46f, h * 0.30f),
                    style = Stroke(width = line, cap = StrokeCap.Round),
                )
            }
            1 -> { // sonrisa grande
                drawCircle(ink, eye, leftEye)
                drawCircle(ink, eye, rightEye)
                drawArc(
                    color = ink, startAngle = 0f, sweepAngle = 180f, useCenter = true,
                    topLeft = Offset(w * 0.28f, h * 0.52f), size = Size(w * 0.44f, h * 0.26f),
                )
            }
            2 -> { // guiño
                drawCircle(ink, eye, leftEye)
                drawLine(ink, Offset(w * 0.60f, h * 0.40f), Offset(w * 0.74f, h * 0.40f), strokeWidth = line, cap = StrokeCap.Round)
                drawArc(
                    color = ink, startAngle = 20f, sweepAngle = 140f, useCenter = false,
                    topLeft = Offset(w * 0.27f, h * 0.45f), size = Size(w * 0.46f, h * 0.30f),
                    style = Stroke(width = line, cap = StrokeCap.Round),
                )
            }
            else -> { // sorpresa
                drawCircle(ink, eye, leftEye)
                drawCircle(ink, eye, rightEye)
                drawOval(ink, topLeft = Offset(w * 0.43f, h * 0.60f), size = Size(w * 0.14f, h * 0.19f))
            }
        }
    }
}

// ───────────────────────── Pantalla de perfiles ─────────────────────────

/** Lo que se está editando: un perfil que ya existe, o uno nuevo (perfil = null). */
private class ProfileEdit(val profile: Profile?)

/**
 * "¿Quién está viendo ahora?", como en Netflix: una cara por perfil, "Añadir perfil" y "Administrar perfiles".
 * Cubre toda la pantalla y se enseña después de la animación del gatito y cada vez que se pulsa la carita de arriba.
 */
@Composable
fun ProfilesScreen(state: AppState) {
    var editing by remember { mutableStateOf<ProfileEdit?>(null) }
    var manage by remember { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxSize()
            .background(AppColors.Background)
            // Absorbe los toques para que no lleguen a la app que hay debajo.
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        AnimatedContent(
            targetState = editing,
            transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(160)) },
            label = "profilesEditor",
        ) { edit ->
            if (edit == null) {
                ProfilePicker(
                    state = state,
                    manage = manage,
                    onManage = { manage = it },
                    onEdit = { editing = ProfileEdit(it) },
                )
            } else {
                ProfileEditor(
                    state = state,
                    existing = edit.profile,
                    onClose = { editing = null },
                )
            }
        }
    }
}

@Composable
private fun ProfilePicker(
    state: AppState,
    manage: Boolean,
    onManage: (Boolean) -> Unit,
    onEdit: (Profile?) -> Unit,
) {
    val layout = appLayout()
    val profiles = state.profiles.profiles
    val tile = if (layout.compact) 116.dp else 140.dp
    val perRow = if (layout.compact) 2 else 3
    // Un elemento por perfil y, al final, "Añadir perfil" mientras quepan más.
    val entries: List<Profile?> = profiles + if (profiles.size < ProfileStore.MAX_PROFILES) listOf(null) else emptyList()

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = topInset() + 24.dp, bottom = bottomInset() + 28.dp, start = 20.dp, end = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(if (layout.compact) 36.dp else 72.dp))
        Text(
            text = if (manage) "Administrar perfiles" else "¿Quién está viendo ahora?",
            color = Color.White,
            fontSize = if (layout.compact) 28.sp else 38.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(if (layout.compact) 30.dp else 44.dp))
        entries.chunked(perRow).forEachIndexed { rowIndex, row ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(if (layout.compact) 22.dp else 34.dp, Alignment.CenterHorizontally),
                modifier = Modifier.fillMaxWidth().padding(bottom = if (layout.compact) 22.dp else 30.dp),
            ) {
                row.forEachIndexed { col, profile ->
                    val order = rowIndex * perRow + col
                    if (profile != null) {
                        ProfileTile(
                            name = profile.name,
                            size = tile,
                            order = order,
                            ready = state.ready,
                            manage = manage,
                            selected = !manage && profile.id == state.activeId,
                            onClick = { if (manage) onEdit(profile) else state.selectProfile(profile) },
                        ) { AvatarFace(profile.avatar, Modifier.fillMaxSize()) }
                    } else {
                        ProfileTile(
                            name = "Añadir perfil",
                            size = tile,
                            order = order,
                            ready = state.ready,
                            manage = false,
                            selected = false,
                            onClick = { onEdit(null) },
                        ) {
                            Box(Modifier.fillMaxSize().background(Color(0xFF2A2A30)), contentAlignment = Alignment.Center) {
                                GlyphIcon(Glyph.Plus, Color.White.copy(alpha = 0.85f), size = tile * 0.42f)
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        PillButton(
            text = if (manage) "Listo" else "Administrar perfiles",
            filled = manage,
            onClick = { onManage(!manage) },
        )
    }
}

/** Cara con su nombre debajo. Entra con un fundido y un pequeño zoom escalonado, y al pulsar se agranda con borde blanco. */
@Composable
private fun ProfileTile(
    name: String,
    size: Dp,
    order: Int,
    ready: Boolean,
    manage: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val hover = rememberHover(true, onClick)
    val scale = hoverScale(hover.hovered, 1.08f)
    val appear = remember { Animatable(0f) }
    // Las caras entran una tras otra cuando la animación del gatito ya deja ver la pantalla.
    LaunchedEffect(ready) {
        if (ready) {
            delay(order * 70L)
            appear.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
        }
    }
    val shape = RoundedCornerShape(12.dp)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(size)
            .graphicsLayer {
                alpha = appear.value
                val s = (0.88f + 0.12f * appear.value) * scale
                scaleX = s
                scaleY = s
            },
    ) {
        Box(
            Modifier
                .size(size)
                .clip(shape)
                .then(
                    when {
                        hover.hovered -> Modifier.border(3.dp, Color.White, shape)
                        selected -> Modifier.border(2.dp, Color.White.copy(alpha = 0.55f), shape)
                        else -> Modifier
                    },
                )
                .then(hover.modifier),
        ) {
            content()
            if (manage) {
                Box(
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Editar", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            name,
            color = if (hover.hovered || selected) Color.White else AppColors.Grey,
            fontSize = 16.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** Botón de forma de pastilla: con borde (normal) o blanco macizo (principal). */
@Composable
private fun PillButton(
    text: String,
    filled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    enabled: Boolean = true,
) {
    val hover = rememberHover(enabled, onClick)
    val scale = hoverScale(hover.hovered, 1.05f)
    val shape = RoundedCornerShape(50)
    val solid = filled || hover.hovered
    val textColor = when {
        solid -> Color.Black
        danger -> Color(0xFFFF5A5F)
        else -> Color.White
    }
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.4f
            }
            .clip(shape)
            .background(if (solid) Color.White else Color.Transparent)
            .border(1.5.dp, if (danger && !solid) Color(0xFFFF5A5F) else Color.White.copy(alpha = 0.7f), shape)
            .then(hover.modifier)
            .padding(horizontal = 30.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = textColor, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1)
    }
}

// ───────────────────────── Crear y editar ─────────────────────────

@Composable
private fun ProfileEditor(state: AppState, existing: Profile?, onClose: () -> Unit) {
    val layout = appLayout()
    val used = state.profiles.profiles.filter { it.id != existing?.id }.map { it.avatar }.toSet()
    // Para un perfil nuevo se propone la primera cara que nadie esté usando.
    var avatar by remember { mutableIntStateOf(existing?.avatar ?: (0 until Avatars.count).firstOrNull { it !in used } ?: 0) }
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var confirmDelete by remember { mutableStateOf(false) }
    val canDelete = existing != null && state.profiles.profiles.size > 1
    val valid = name.trim().isNotEmpty()

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = topInset() + 24.dp, bottom = bottomInset() + 28.dp, start = 24.dp, end = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 460.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(if (layout.compact) 20.dp else 48.dp))
            Text(
                if (existing == null) "Añadir perfil" else "Editar perfil",
                color = Color.White,
                fontSize = if (layout.compact) 28.sp else 36.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(24.dp))
            AvatarFace(avatar, Modifier.size(if (layout.compact) 120.dp else 148.dp), corner = 14.dp)
            Spacer(Modifier.height(22.dp))
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(ProfileStore.MAX_NAME) },
                placeholder = { Text("Nombre") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(22.dp))
            Text("Elige una cara", color = AppColors.Grey, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(12.dp))
            (0 until Avatars.count).chunked(4).forEach { group ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
                ) {
                    group.forEach { index -> AvatarChoice(index, selected = index == avatar) { avatar = index } }
                }
            }
            Spacer(Modifier.height(14.dp))
            PillButton(
                text = "Guardar",
                filled = true,
                enabled = valid,
                onClick = {
                    if (valid) {
                        state.saveProfile(existing, name.trim(), avatar)
                        onClose()
                    }
                },
            )
            Spacer(Modifier.height(12.dp))
            PillButton(text = "Cancelar", filled = false, onClick = onClose)
            if (canDelete) {
                Spacer(Modifier.height(12.dp))
                PillButton(
                    text = if (confirmDelete) "Pulsa otra vez para borrar su lista" else "Eliminar perfil",
                    filled = false,
                    danger = true,
                    onClick = {
                        if (!confirmDelete) {
                            confirmDelete = true
                        } else if (existing != null) {
                            state.deleteProfile(existing)
                            onClose()
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun AvatarChoice(index: Int, selected: Boolean, onClick: () -> Unit) {
    val hover = rememberHover(true, onClick)
    val scale = hoverScale(hover.hovered || selected, 1.1f)
    val shape = RoundedCornerShape(10.dp)
    AvatarFace(
        index,
        Modifier
            .size(58.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(if (selected) Modifier.border(3.dp, Color.White, shape) else Modifier)
            .then(hover.modifier),
        corner = 10.dp,
    )
}

// ───────────────────────── Carita de la barra superior ─────────────────────────

/** Carita del perfil activo (arriba a la derecha): al pulsarla vuelve la pantalla de perfiles. */
@Composable
fun ProfileButton(profile: Profile, onClick: () -> Unit) {
    val hover = rememberHover(true, onClick)
    val scale = hoverScale(hover.hovered, 1.12f)
    val shape = RoundedCornerShape(7.dp)
    Box(
        Modifier
            .padding(4.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    ) {
        AvatarFace(
            profile.avatar,
            Modifier
                .size(32.dp)
                .then(if (hover.hovered) Modifier.border(2.dp, Color.White, shape) else Modifier)
                .then(hover.modifier),
            corner = 7.dp,
        )
    }
}
