package bambi.apple

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Medidas que cambian según la pantalla. Menos de 600 dp de ancho = móvil (iPhone en vertical): barra de pestañas abajo,
 * márgenes pequeños y la ficha apilada. 600 dp o más = tableta (iPad, o iPhone grande en horizontal): menú arriba como en el Mac.
 */
class AppLayout(val widthDp: Dp) {
    val compact: Boolean get() = widthDp < 600.dp

    /** Margen lateral de las pantallas. */
    val pad: Dp get() = if (compact) 16.dp else 40.dp

    /** Ancho de un póster en las filas. */
    val posterWidth: Dp get() = if (compact) 112.dp else 150.dp

    /** Ancho mínimo de columna en las cuadrículas. */
    val gridMin: Dp get() = if (compact) 104.dp else 150.dp

    val heroHeight: Dp get() = if (compact) 250.dp else if (widthDp >= 900.dp) 440.dp else 360.dp
    val episodeWidth: Dp get() = if (compact) 180.dp else 220.dp
    val personWidth: Dp get() = if (compact) 98.dp else 118.dp
    val personHeight: Dp get() = if (compact) 132.dp else 160.dp
}

val LocalAppLayout = compositionLocalOf { AppLayout(390.dp) }

@Composable
fun appLayout(): AppLayout = LocalAppLayout.current

/** Alto de la barra de estado (hora, batería, isla dinámica): lo que hay que dejar libre arriba. */
@Composable
fun topInset(): Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

/** Alto de la franja de gestos de abajo en los iPhone sin botón. */
@Composable
fun bottomInset(): Dp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
