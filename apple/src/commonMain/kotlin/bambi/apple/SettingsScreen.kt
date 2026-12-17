@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package bambi.apple

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shieldstream.tv.model.AudioCodec
import com.shieldstream.tv.model.HdrType
import com.shieldstream.tv.model.Quality
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 30.dp)) {
        Text(title.uppercase(), fontFamily = Assets.display, fontSize = 28.sp, letterSpacing = 0.8.sp, color = Color.White)
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.12f)))
        Spacer(Modifier.height(14.dp))
        content()
    }
}

@Composable
private fun Caption(text: String) {
    Text(text, color = AppColors.Grey, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Label(text: String) {
    Text(
        text,
        color = Color.White,
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        modifier = Modifier.padding(top = 14.dp, bottom = 6.dp),
    )
}

/** Fila con interruptor: toda la fila se puede pulsar. */
@Composable
private fun ToggleRow(title: String, description: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    val hover = rememberHover(true) { onChange(!checked) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (hover.hovered) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.05f))
            .then(hover.modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
            if (description != null) Caption(description)
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = AppColors.Accent,
                checkedThumbColor = Color.White,
                uncheckedTrackColor = Color.White.copy(alpha = 0.2f),
                uncheckedThumbColor = Color.White,
                uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

/** Varias pastillas en varias líneas; la elegida se ve más clara. */
@Composable
private fun <T> Choice(options: List<Pair<String, T>>, selected: T, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (label, value) -> PillChip(label, selected = value == selected, onClick = { onSelect(value) }) }
    }
}

@Composable
private fun KeyField(value: String, onValue: (String) -> Unit, label: String) {
    var visible by remember { mutableStateOf(false) }
    Column {
        OutlinedTextField(
            value = value,
            onValueChange = onValue,
            label = { Text(label) },
            singleLine = true,
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        // En iPhone el menú de pegar no siempre aparece al mantener pulsado: estos botones lo hacen directamente.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillChip("Pegar", selected = false, onClick = { readClipboard()?.trim()?.takeIf { it.isNotEmpty() }?.let(onValue) })
            PillChip(if (visible) "Ocultar" else "Mostrar", selected = visible, onClick = { visible = !visible })
            if (value.isNotEmpty()) PillChip("Borrar", selected = false, onClick = { onValue("") })
        }
    }
}

private val qualityOptions = listOf(Quality.SD, Quality.HD_720, Quality.FHD_1080, Quality.QHD_1440, Quality.UHD_2160)
private val hdrOptions = listOf(HdrType.HLG, HdrType.HDR10, HdrType.HDR10_PLUS, HdrType.DOLBY_VISION)

private fun <T> Set<T>.toggled(item: T): Set<T> = if (item in this) this - item else this + item

/** Ajustes como en la app original: servicio debrid, reproducción, fuentes (calidad, HDR, audio), categorías y portada. Todo se guarda al momento. */
@Composable
fun SettingsScreen(config: AppConfig, onChange: (AppConfig) -> Unit) {
    val scope = rememberCoroutineScope()
    var tmdbDraft by remember { mutableStateOf(config.tmdbKey) }
    var tokenDraft by remember(config.debridService) { mutableStateOf(config.debridToken) }
    var status by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var exclusionsOpen by remember { mutableStateOf(config.hasExclusions) }
    var addonDraft by remember { mutableStateOf(config.addonUrls) }
    val debrid = config.debrid

    Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
        val compact = appLayout().compact
        Column(Modifier.widthIn(max = 860.dp).fillMaxWidth().padding(horizontal = appLayout().pad).padding(top = 12.dp, bottom = 64.dp)) {
            Text("AJUSTES", fontFamily = Assets.display, fontSize = if (compact) 38.sp else 52.sp, color = Color.White)
            if (config.tmdbKey.isBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Para empezar, pega tu clave gratuita de TMDB (themoviedb.org → Ajustes → API) en «Otros servicios».",
                    color = AppColors.Gold,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            // ── Servicio debrid ──
            SettingsSection("Servicio debrid") {
                Caption("Es el servicio que convierte los torrents en enlaces de vídeo directos. Elige el tuyo y pega su clave.")
                Spacer(Modifier.height(10.dp))
                Choice(
                    options = Debrid.entries.map { it.title to it.id },
                    selected = config.debridService,
                    onSelect = { id ->
                        if (id != config.debridService) {
                            val saved = config.debridTokens + (config.debridService to config.debridToken)
                            status = null
                            onChange(config.copy(debridService = id, debridToken = saved[id].orEmpty(), debridTokens = saved))
                        }
                    },
                )
                Spacer(Modifier.height(12.dp))
                KeyField(tokenDraft, { tokenDraft = it }, debrid.keyLabel)
                Caption(debrid.keyHelp)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    BambiButton("Guardar clave", onClick = {
                        val token = tokenDraft.trim()
                        onChange(config.copy(debridToken = token, debridTokens = config.debridTokens + (config.debridService to token)))
                        status = "Clave guardada"
                    })
                    BambiButton(if (testing) "Probando…" else "Probar", enabled = !testing, onClick = {
                        testing = true
                        status = null
                        scope.launch {
                            status = try {
                                Repo.testDebrid(config.debridService, tokenDraft.trim())
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Repo.explain(e)
                            }
                            testing = false
                        }
                    })
                }
                status?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = AppColors.Grey, style = MaterialTheme.typography.bodyMedium)
                }
            }

            // ── Otros servicios ──
            SettingsSection("Otros servicios") {
                Caption("TMDB aporta carátulas, sinopsis, reparto y recomendaciones. La clave (API Key, v3) es gratuita.")
                Spacer(Modifier.height(10.dp))
                KeyField(tmdbDraft, { tmdbDraft = it }, "Clave de TMDB")
                Spacer(Modifier.height(10.dp))
                BambiButton("Guardar clave de TMDB", onClick = { onChange(config.copy(tmdbKey = tmdbDraft.trim())) })
            }

            // ── Reproducción ──
            SettingsSection("Reproducción") {
                Label("Reproductor")
                Choice(
                    options = listOf("Automático" to "auto", "Integrado" to "embedded", "Infuse" to "infuse", "VLC" to "vlc"),
                    selected = config.player,
                    onSelect = { onChange(config.copy(player = it)) },
                )
                Caption("Integrado: el vídeo se reproduce dentro de Bambi con VLC (MKV, subtítulos y varias pistas de audio). Automático usa el integrado siempre que puede. Infuse y VLC abren el vídeo en esas apps, si las tienes instaladas.")
                Spacer(Modifier.height(10.dp))
                Label("Botones «Saltar resumen» y «Saltar introducción» (series)")
                Caption("Al ver una serie aparecen, solo unos segundos, los botones flotantes para saltar el resumen del capítulo anterior y la introducción. Los tiempos exactos de cada episodio se descargan de TheIntroDB (base de datos comunitaria y gratuita), así que se ajustan solos a cada serie.")
                Spacer(Modifier.height(10.dp))
                ToggleRow(
                    "Salto fijo si no hay datos del episodio",
                    "Si TheIntroDB no tiene los tiempos de un episodio, ofrece un botón «Saltar introducción» que salta los segundos de abajo. Desactivado: no aparece ningún botón.",
                    config.skipFallback,
                ) { onChange(config.copy(skipFallback = it)) }
                Spacer(Modifier.height(10.dp))
                Label("Segundos del salto fijo")
                Choice(
                    options = listOf("60 s" to 60, "85 s" to 85, "90 s" to 90, "120 s" to 120),
                    selected = config.skipIntroSeconds,
                    onSelect = { onChange(config.copy(skipIntroSeconds = it)) },
                )
                Spacer(Modifier.height(10.dp))
                Label("Audio al empezar")
                Choice(
                    options = listOf("Castellano" to "es", "El del vídeo" to "orig"),
                    selected = config.audioLang,
                    onSelect = { onChange(config.copy(audioLang = it)) },
                )
                Caption("Con «Castellano», el reproductor busca solo la pista de audio en castellano nada más empezar. Muchas fuentes se anuncian en español pero traen el audio original: así se corrige.")
                Spacer(Modifier.height(10.dp))
                ToggleRow(
                    "Subtítulos si no hay castellano",
                    "Si el vídeo no trae audio en castellano, activa los subtítulos en español.",
                    config.subsFallback,
                ) { onChange(config.copy(subsFallback = it)) }
                Spacer(Modifier.height(10.dp))
                Label("Botones del reproductor")
                Choice(
                    options = listOf("Rojos" to true, "Blancos" to false),
                    selected = config.redButtons,
                    onSelect = { onChange(config.copy(redButtons = it)) },
                )
                Spacer(Modifier.height(10.dp))
                ToggleRow(
                    "Reproducir al pulsar un episodio",
                    "Si lo desactivas, pulsar un episodio solo lo selecciona y reproduces con el botón.",
                    config.autoPlayEpisode,
                ) { onChange(config.copy(autoPlayEpisode = it)) }
            }

            // ── Fuentes ──
            SettingsSection("Fuentes") {
                Label("Calidad preferida")
                Choice(
                    options = listOf("Automática" to "auto", "4K" to "4k", "1080p" to "1080p", "720p" to "720p"),
                    selected = config.preferredQuality,
                    onSelect = { onChange(config.copy(preferredQuality = it)) },
                )
                Caption("Es la que elige el botón Reproducir cuando hay varias; las fuentes en caché siempre van primero.")
                Spacer(Modifier.height(10.dp))
                ToggleRow("Castellano primero", "Pone antes las fuentes con audio en castellano.", config.spanishFirst) {
                    onChange(config.copy(spanishFirst = it))
                }
                ToggleRow("Solo castellano", "Oculta las fuentes cuyo audio no esté en castellano (las que solo traen subtítulos en español también se ocultan).", config.spanishOnly) {
                    onChange(config.copy(spanishOnly = it))
                }
                ToggleRow("Solo fuentes en caché", "Enseña solo las que tu servicio ya tiene listas (⚡), para empezar al instante.", config.onlyCached) {
                    onChange(config.copy(onlyCached = it))
                }
                ToggleRow("Descargar las que no están en caché", "Si ninguna fuente está lista, Reproducir descarga la mejor en tu servicio y espera (hasta unos 4 minutos).", config.downloadUncached) {
                    onChange(config.copy(downloadUncached = it))
                }
                Label("Tamaño máximo")
                Choice(
                    options = listOf("Sin límite" to 0, "5 GB" to 5, "10 GB" to 10, "20 GB" to 20, "40 GB" to 40),
                    selected = config.maxSizeGb,
                    onSelect = { onChange(config.copy(maxSizeGb = it)) },
                )
                Label("Tamaño máximo de las descargas al dispositivo")
                Choice(
                    options = listOf("Sin límite" to 0, "2 GB" to 2, "4 GB" to 4, "8 GB" to 8, "15 GB" to 15),
                    selected = config.downloadMaxGb,
                    onSelect = { onChange(config.copy(downloadMaxGb = it)) },
                )
            }

            // ── Buscadores ──
            SettingsSection("Buscadores de fuentes") {
                Caption("Bambi busca a la vez en todos los buscadores activos y enseña cada uno en su sección; cada sección aparece en cuanto responde. Apaga los que no te interesen.")
                Spacer(Modifier.height(10.dp))
                Sources.providers.forEach { (id, title, text) ->
                    ToggleRow(title, text, id in config.providers) { on ->
                        onChange(config.copy(providers = if (on) config.providers + id else config.providers - id))
                    }
                }
                Label("Addons de Stremio (AIOStreams u otros)")
                Caption("Pega la dirección del manifiesto del addon (acaba en manifest.json), una por línea. Cada addon sale en su propia sección.")
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = addonDraft,
                    onValueChange = { addonDraft = it },
                    label = { Text("Direcciones de addons") },
                    minLines = 2,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Uri,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillChip("Pegar", selected = false, onClick = {
                        readClipboard()?.trim()?.takeIf { it.isNotEmpty() }?.let { pasted ->
                            addonDraft = if (addonDraft.isBlank()) pasted else addonDraft.trim() + "\n" + pasted
                        }
                    })
                    PillChip("Guardar addons", selected = false, onClick = { onChange(config.copy(addonUrls = addonDraft.trim())) })
                    if (addonDraft.isNotEmpty()) PillChip("Borrar", selected = false, onClick = {
                        addonDraft = ""
                        onChange(config.copy(addonUrls = ""))
                    })
                }
                Spacer(Modifier.height(18.dp))
                Label("Fuentes descartadas")
                val brokenCount = BrokenSources.keys.size
                Caption(
                    if (brokenCount == 0) {
                        "No has descartado ninguna. En la lista de fuentes, «Descartar» esconde una fuente que no funciona."
                    } else {
                        "Has descartado $brokenCount fuente(s) que no funcionaban: ya no salen en las listas."
                    },
                )
                if (brokenCount > 0) {
                    Spacer(Modifier.height(8.dp))
                    PillChip("Restaurar todas", selected = false, onClick = { BrokenSources.clear() })
                }
            }

            // ── Exclusiones ──
            SettingsSection("Exclusiones de fuentes") {
                Caption("Marca lo que NO quieres ver. Esas fuentes se ocultan (en el panel de fuentes puedes pulsar «Ver todas»).")
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillChip(if (exclusionsOpen) "Ocultar opciones" else "Mostrar opciones", selected = exclusionsOpen, onClick = { exclusionsOpen = !exclusionsOpen })
                    if (config.excludedQualities.isNotEmpty() || config.excludedHdr.isNotEmpty() || config.excludedAudio.isNotEmpty()) {
                        PillChip("Quitar todas", selected = false, onClick = {
                            onChange(config.copy(excludedQualities = emptySet(), excludedHdr = emptySet(), excludedAudio = emptySet()))
                        })
                    }
                }
                if (exclusionsOpen) {
                    Label("Calidad")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        qualityOptions.forEach { q ->
                            val on = q.name in config.excludedQualities
                            PillChip((if (on) "✕ " else "") + q.label, selected = on, onClick = {
                                onChange(config.copy(excludedQualities = config.excludedQualities.toggled(q.name)))
                            })
                        }
                    }
                    Label("HDR")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        hdrOptions.forEach { h ->
                            val on = h.name in config.excludedHdr
                            PillChip((if (on) "✕ " else "") + h.label, selected = on, onClick = {
                                onChange(config.copy(excludedHdr = config.excludedHdr.toggled(h.name)))
                            })
                        }
                    }
                    Caption("Si tu pantalla no es HDR, excluir Dolby Vision y HDR10+ evita colores apagados.")
                    Label("Audio")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AudioCodec.entries.forEach { a ->
                            val on = a.name in config.excludedAudio
                            PillChip((if (on) "✕ " else "") + a.label, selected = on, onClick = {
                                onChange(config.copy(excludedAudio = config.excludedAudio.toggled(a.name)))
                            })
                        }
                    }
                }
            }

            // ── Categorías ──
            SettingsSection("Categorías del Inicio") {
                Caption("Los botones que aparecen bajo la portada. Elige los que quieras.")
                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Repo.categories.forEach { spec ->
                        val on = spec.id in config.homeCategories
                        PillChip(spec.title, selected = on, onClick = {
                            val ids = if (on) config.homeCategories - spec.id else config.homeCategories + spec.id
                            // Siempre en el orden de la lista completa.
                            onChange(config.copy(homeCategories = Repo.categories.map { it.id }.filter { it in ids }))
                        })
                    }
                }
            }

            // ── Portada ──
            SettingsSection("Portada y entrada") {
                ToggleRow("Cambiar la portada sola", "Rota los destacados del Inicio cada 10 segundos.", config.featuredRotation) {
                    onChange(config.copy(featuredRotation = it))
                }
                ToggleRow("Animación de entrada", "El gatito de Bambi al abrir la aplicación (un toque la salta).", config.intro) {
                    onChange(config.copy(intro = it))
                }
                ToggleRow("Preguntar quién ve al abrir", "Enseña los perfiles al abrir la app. Si lo apagas, entra directo con el último perfil (siempre puedes cambiar con el icono de arriba a la derecha).", config.askProfile) {
                    onChange(config.copy(askProfile = it))
                }
            }

            // ── Acerca de ──
            SettingsSection("Acerca de") {
                Text("Bambi para iPhone y iPad", color = Color.White, style = MaterialTheme.typography.bodyLarge)
                Caption("Basada en la aplicación Bambi para Android TV. Tus claves y ajustes se guardan solo en este dispositivo:")
                Caption(ConfigStore.path)
            }
        }
    }
}
