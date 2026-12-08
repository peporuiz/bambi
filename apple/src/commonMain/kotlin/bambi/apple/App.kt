package bambi.apple

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Muestra de vídeo pública, solo para probar qué reproductor externo funciona en tu iPhone. */
private const val SAMPLE = "https://download.blender.org/peach/bigbuckbunny_movies/BigBuckBunny_320x180.mp4"

/**
 * Pantalla de prueba (Etapa 0): comprueba que la app se compila, se instala y se adapta al tamaño de pantalla,
 * y que se pueden abrir enlaces en Infuse, VLC o Safari. La app de verdad se porta después.
 */
@Composable
fun App() {
    MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFE50914))) {
        val density = LocalDensity.current
        val widthDp = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
        val heightDp = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
        // Mismo criterio que usará la app: menos de 600 dp de ancho = diseño de móvil; más = diseño de tableta.
        val tablet = widthDp >= 600.dp
        var result by remember { mutableStateOf("") }

        Column(
            Modifier
                .fillMaxSize()
                .background(Color(0xFF0E0E10))
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("BAMBI", color = Color(0xFFE50914), fontSize = 56.sp, letterSpacing = 4.sp)
            Text("Prueba de la versión para iPhone y iPad", color = Color.White)
            Spacer(Modifier.height(8.dp))
            Text("Ancho de pantalla: ${widthDp.value.toInt()} dp", color = Color.White)
            Text("Alto de pantalla: ${heightDp.value.toInt()} dp", color = Color.White)
            Text(
                if (tablet) "Diseño elegido: TABLETA (iPad o iPhone en horizontal)" else "Diseño elegido: MÓVIL (iPhone en vertical)",
                color = Color(0xFF46D369),
            )
            Text("Gira el dispositivo y mira cómo cambia.", color = Color(0xFFB3B3B3))
            Spacer(Modifier.height(8.dp))
            Text("Probar reproductores externos:", color = Color.White)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TestButton("Infuse") {
                    result = openExternal("infuse://x-callback-url/play?url=" + encodeUrl(SAMPLE)).label("Infuse")
                }
                TestButton("VLC") {
                    result = openExternal("vlc-x-callback://x-callback-url/stream?url=" + encodeUrl(SAMPLE)).label("VLC")
                }
                TestButton("Safari") {
                    result = openExternal(SAMPLE).label("Safari")
                }
            }
            if (result.isNotEmpty()) Text(result, color = Color(0xFFFFC94A))
        }
    }
}

private fun Boolean.label(name: String) = if (this) "Se ha pedido abrir $name" else "No se pudo abrir $name (¿está instalado?)"

@Composable
private fun TestButton(text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF232327), contentColor = Color.White),
    ) { Text(text) }
}
