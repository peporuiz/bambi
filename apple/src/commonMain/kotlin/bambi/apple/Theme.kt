package bambi.apple

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Colores de la app original: fondo casi negro, el foco (aquí, el ratón encima) invierte a blanco y el rojo marca lo activo. */
object AppColors {
    val Background = Color(0xFF0E0E10)
    val BackgroundRaised = Color(0xFF151622)
    val Surface = Color(0xFF1A1C27)
    val SurfaceFocused = Color(0xFF2A2D3D)
    val Field = Color(0xFF101012)
    val Placeholder = Color(0xFF232327)
    val Accent = Color(0xFFE50914)
    val Success = Color(0xFF46D369)
    val SuccessOnWhite = Color(0xFF0A8F3C)
    val Warning = Color(0xFFF5B83D)
    val Grey = Color(0xFFB3B3B3)
    val Gold = Color(0xFFFFC94A)
    val Orange = Color(0xFFFF8A00)
}

/** Logos y tipografía de pantallas, cargados de los recursos que vienen dentro de la app. */
object Assets {
    fun bitmap(name: String): ImageBitmap? = runCatching { readAsset(name)?.let { decodeImage(it) } }.getOrNull()

    val logo: ImageBitmap? by lazy { bitmap("bambi_logo.png") }
    val wordmark: ImageBitmap? by lazy { bitmap("bambi_wordmark.png") }

    /** Bebas Neue, la tipografía de títulos de la app. Si no carga, se usa la del sistema. */
    val display: FontFamily by lazy {
        runCatching { readAsset("bebas_neue.ttf")?.let { fontFamilyFromBytes("bebas-neue", it) } }.getOrNull()
            ?: FontFamily.Default
    }
}

@Composable
fun BambiTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = AppColors.Accent,
            onPrimary = Color.White,
            secondary = Color(0xFF8C0610),
            background = AppColors.Background,
            onBackground = Color.White,
            surface = AppColors.Surface,
            onSurface = Color.White,
        ),
        content = content,
    )
}

/**
 * Estado "pulsado" y modificador de toque para cualquier elemento pulsable. En la pantalla táctil no hay ratón encima:
 * mientras el dedo está sobre el elemento se ve como con el foco del mando (blanco con texto negro), igual que la app original.
 * Se mantiene el nombre `hovered` para que todas las pantallas usen el mismo código que la versión de Mac.
 */
class Hover(val modifier: Modifier, val hovered: Boolean)

@Composable
fun rememberHover(enabled: Boolean = true, onClick: (() -> Unit)? = null): Hover {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    var m: Modifier = Modifier
    if (onClick != null && enabled) {
        m = m.clickable(interactionSource = source, indication = null, onClick = onClick)
    }
    return Hover(m, pressed && enabled)
}

@Composable
fun hoverScale(hovered: Boolean, target: Float): Float =
    animateFloatAsState(
        targetValue = if (hovered) target else 1f,
        // Un muelle suave: se agranda al pulsar y vuelve con un pequeño rebote, sin saltos secos.
        animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow),
        label = "hoverScale",
    ).value

enum class Glyph { Play, List, Search, Bolt, Settings, Trending, Star, Close, Plus, Check, Home, Tv, Film, Download }

/** Iconos dibujados a mano (así no hace falta ninguna librería de iconos). */
@Composable
fun GlyphIcon(glyph: Glyph, tint: Color, modifier: Modifier = Modifier, size: Dp = 22.dp) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w * 0.11f, cap = StrokeCap.Round)
        when (glyph) {
            Glyph.Play -> drawPath(
                Path().apply {
                    moveTo(w * 0.26f, h * 0.14f)
                    lineTo(w * 0.26f, h * 0.86f)
                    lineTo(w * 0.88f, h * 0.5f)
                    close()
                },
                tint,
            )
            Glyph.List -> {
                for (i in 0..2) {
                    val y = h * (0.22f + 0.28f * i)
                    drawCircle(tint, radius = w * 0.06f, center = Offset(w * 0.12f, y))
                    drawLine(tint, Offset(w * 0.28f, y), Offset(w * 0.92f, y), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
                }
            }
            Glyph.Search -> {
                drawCircle(tint, radius = w * 0.28f, center = Offset(w * 0.42f, h * 0.42f), style = stroke)
                drawLine(tint, Offset(w * 0.64f, h * 0.64f), Offset(w * 0.9f, h * 0.9f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
            }
            Glyph.Bolt -> drawPath(
                Path().apply {
                    moveTo(w * 0.58f, h * 0.04f)
                    lineTo(w * 0.2f, h * 0.56f)
                    lineTo(w * 0.47f, h * 0.56f)
                    lineTo(w * 0.38f, h * 0.96f)
                    lineTo(w * 0.8f, h * 0.4f)
                    lineTo(w * 0.52f, h * 0.4f)
                    close()
                },
                tint,
            )
            Glyph.Settings -> {
                val c = Offset(w / 2, h / 2)
                drawCircle(tint, radius = w * 0.2f, center = c, style = stroke)
                for (i in 0 until 8) {
                    val a = i * PI / 4
                    val from = Offset(c.x + (w * 0.31f * cos(a)).toFloat(), c.y + (w * 0.31f * sin(a)).toFloat())
                    val to = Offset(c.x + (w * 0.44f * cos(a)).toFloat(), c.y + (w * 0.44f * sin(a)).toFloat())
                    drawLine(tint, from, to, strokeWidth = w * 0.14f, cap = StrokeCap.Round)
                }
            }
            Glyph.Trending -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.08f, h * 0.76f)
                        lineTo(w * 0.38f, h * 0.46f)
                        lineTo(w * 0.56f, h * 0.62f)
                        lineTo(w * 0.9f, h * 0.24f)
                    },
                    tint,
                    style = stroke,
                )
                drawPath(
                    Path().apply {
                        moveTo(w * 0.66f, h * 0.2f)
                        lineTo(w * 0.92f, h * 0.2f)
                        lineTo(w * 0.92f, h * 0.46f)
                    },
                    tint,
                    style = stroke,
                )
            }
            Glyph.Star -> {
                val path = Path()
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) w * 0.48f else w * 0.2f
                    val a = -PI / 2 + i * PI / 5
                    val x = w / 2 + (r * cos(a)).toFloat()
                    val y = h / 2 + (r * sin(a)).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                drawPath(path, tint)
            }
            Glyph.Plus -> {
                drawLine(tint, Offset(w * 0.5f, h * 0.15f), Offset(w * 0.5f, h * 0.85f), strokeWidth = w * 0.12f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.15f, h * 0.5f), Offset(w * 0.85f, h * 0.5f), strokeWidth = w * 0.12f, cap = StrokeCap.Round)
            }
            Glyph.Check -> drawPath(
                Path().apply {
                    moveTo(w * 0.14f, h * 0.54f)
                    lineTo(w * 0.4f, h * 0.78f)
                    lineTo(w * 0.86f, h * 0.24f)
                },
                tint,
                style = stroke,
            )
            Glyph.Home -> drawPath(
                Path().apply {
                    moveTo(w * 0.5f, h * 0.12f)
                    lineTo(w * 0.94f, h * 0.52f)
                    lineTo(w * 0.8f, h * 0.52f)
                    lineTo(w * 0.8f, h * 0.88f)
                    lineTo(w * 0.6f, h * 0.88f)
                    lineTo(w * 0.6f, h * 0.62f)
                    lineTo(w * 0.4f, h * 0.62f)
                    lineTo(w * 0.4f, h * 0.88f)
                    lineTo(w * 0.2f, h * 0.88f)
                    lineTo(w * 0.2f, h * 0.52f)
                    lineTo(w * 0.06f, h * 0.52f)
                    close()
                },
                tint,
            )
            Glyph.Tv -> {
                drawRoundRect(
                    tint,
                    topLeft = Offset(w * 0.08f, h * 0.2f),
                    size = Size(w * 0.84f, h * 0.55f),
                    cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.3f, h * 0.9f), Offset(w * 0.7f, h * 0.9f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
            }
            Glyph.Film -> {
                drawRoundRect(
                    tint,
                    topLeft = Offset(w * 0.14f, h * 0.1f),
                    size = Size(w * 0.72f, h * 0.8f),
                    cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.34f, h * 0.12f), Offset(w * 0.34f, h * 0.88f), strokeWidth = w * 0.08f)
                drawLine(tint, Offset(w * 0.66f, h * 0.12f), Offset(w * 0.66f, h * 0.88f), strokeWidth = w * 0.08f)
            }
            Glyph.Download -> {
                // Flecha hacia abajo sobre una bandeja.
                drawLine(tint, Offset(w * 0.5f, h * 0.12f), Offset(w * 0.5f, h * 0.62f), strokeWidth = w * 0.12f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.3f, h * 0.44f), Offset(w * 0.5f, h * 0.64f), strokeWidth = w * 0.12f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.7f, h * 0.44f), Offset(w * 0.5f, h * 0.64f), strokeWidth = w * 0.12f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.18f, h * 0.88f), Offset(w * 0.82f, h * 0.88f), strokeWidth = w * 0.12f, cap = StrokeCap.Round)
            }
            Glyph.Close -> {
                drawLine(tint, Offset(w * 0.2f, h * 0.2f), Offset(w * 0.8f, h * 0.8f), strokeWidth = w * 0.12f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.8f, h * 0.2f), Offset(w * 0.2f, h * 0.8f), strokeWidth = w * 0.12f, cap = StrokeCap.Round)
            }
        }
    }
}

/** Botón de la ficha: translúcido, y blanco con texto negro mientras lo pulsas. */
@Composable
fun BambiButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Glyph? = null,
    enabled: Boolean = true,
) {
    val hover = rememberHover(enabled, onClick)
    val background by animateColorAsState(
        if (hover.hovered) Color.White else Color.White.copy(alpha = 0.16f),
        label = "buttonBackground",
    )
    val content = if (hover.hovered) Color.Black else Color.White.copy(alpha = if (enabled) 1f else 0.5f)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(background)
            .then(hover.modifier)
            .padding(horizontal = 22.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            GlyphIcon(icon, content, size = 20.dp)
            Spacer(Modifier.width(10.dp))
        }
        Text(text, color = content, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
    }
}

/** Pastilla (temporadas, "Solo castellano"…): tenue, más clara si está elegida y blanca mientras la pulsas. */
@Composable
fun PillChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hover = rememberHover(true, onClick)
    val bg = when {
        hover.hovered -> Color.White
        selected -> Color.White.copy(alpha = 0.22f)
        else -> Color.White.copy(alpha = 0.08f)
    }
    val fg = when {
        hover.hovered -> Color.Black
        selected -> Color.White
        else -> Color.White.copy(alpha = 0.75f)
    }
    val shape = RoundedCornerShape(20.dp)
    Text(
        text = label,
        color = fg,
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium),
        modifier = modifier
            .clip(shape)
            .background(bg)
            .then(if (!hover.hovered && !selected) Modifier.border(1.dp, Color.White.copy(alpha = 0.3f), shape) else Modifier)
            .then(hover.modifier)
            .padding(horizontal = 16.dp, vertical = 7.dp),
    )
}

/** Etiqueta con borde (calidad de una fuente, formato…). */
@Composable
fun Badge(text: String, color: Color = Color.White) {
    Text(
        text = text,
        color = color,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
        modifier = Modifier
            .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(3.dp))
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/** Marca de Bambi (gatito + palabra) de la barra superior. */
@Composable
fun BrandMark(compact: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val logo = Assets.logo
        val wordmark = Assets.wordmark
        if (logo != null) {
            Image(logo, contentDescription = "Bambi", modifier = Modifier.size(if (compact) 32.dp else 40.dp))
            Spacer(Modifier.width(if (compact) 8.dp else 12.dp))
        }
        if (wordmark != null) {
            Image(wordmark, contentDescription = null, modifier = Modifier.height(if (compact) 17.dp else 22.dp))
        } else {
            Text("BAMBI", color = AppColors.Accent, fontFamily = Assets.display, style = MaterialTheme.typography.headlineSmall)
        }
    }
}

@Composable
fun FillBox(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
}
