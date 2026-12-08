package bambi.apple

import androidx.compose.ui.window.ComposeUIViewController

/** Punto de entrada que llama la parte de Swift para colocar la app de Compose en pantalla. */
fun MainViewController() = ComposeUIViewController { App() }
