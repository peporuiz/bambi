# Bambi para Mac (Apple Silicon)

Versión mínima de escritorio: catálogo, búsqueda, ficha (con temporadas y episodios), lista de fuentes y reproducción en **IINA** o **VLC**.

## Cómo se obtiene el .dmg
1. En GitHub: pestaña **Actions** → workflow **Mac app** → **Run workflow**.
2. Espera unos 10–15 minutos. Al terminar, entra en la ejecución y baja el artefacto **Bambi-mac** (zip). Dentro está `Bambi-mac.dmg`.

## Instalación
1. Abre `Bambi-mac.dmg` y arrastra **Bambi** a **Applications**.
2. La app no está firmada con un certificado de Apple, así que el primer arranque la bloqueará:
   - Intenta abrirla una vez (aviso de que no se puede verificar).
   - **Ajustes del Sistema → Privacidad y seguridad** → baja hasta el aviso de Bambi → **Abrir igualmente**.
   - Alternativa en Terminal: `xattr -cr /Applications/Bambi.app`
3. Instala VLC (videolan.org) o IINA (iina.io).

## Primer uso
En **Ajustes** pega tu clave de TMDB y tu clave de tu servicio debrid (Real-Debrid o AllDebrid), y pulsa **Guardar**. Se guardan en `~/Library/Application Support/Bambi/config.json`.

## Límites de esta versión
- Sin perfiles, Trakt, listas ni progreso de visionado.
- Reproduce con un programa externo, no dentro de la app.
- Fuentes "no en caché" pueden tardar o no arrancar.
- Sin compilar localmente: si el workflow falla, copia las líneas que empiezan por `e:` del log.

## Aspecto
La interfaz imita la app original: menú superior (Buscar, Inicio, Series, Películas, Mi lista, Ajustes), portada con destacados, botones de categoría (Sorpréndeme, Aclamadas, Películas Clásicas…), filas de pósteres y ficha con botones **Reproducir** y **Fuentes**, temporadas y episodios. Con el ratón encima, los elementos se vuelven blancos como el foco de la versión de TV. La tecla **Esc** vuelve atrás.

## Novedades de la versión 3
- **Animación de entrada**: el gatito de Bambi cae, salta la palomita y aparecen las letras; después la pantalla se convierte en un fotograma de película y entra la app. Un clic o cualquier tecla la saltan, y se puede desactivar en Ajustes → Portada y entrada.
- **Reparto y relacionadas**: en cada ficha hay fila de *Reparto* (con quien dirige o crea la obra marcado), la *Colección* si es una saga y *Películas/Series relacionadas*. Pulsar un actor abre su página con foto, biografía y sus películas y series; pulsar un título abre su ficha.
- **Tráiler** (se abre en el navegador) y **Mi lista**, que además aparece como fila en el Inicio junto a **Seguir viendo**.
- **Ajustes completos**: las seis opciones debrid (Real-Debrid, AllDebrid, TorBox, Premiumize, Debrid-Link, Offcloud), reproductor, calidad preferida, castellano primero / solo castellano, solo en caché, tamaño máximo, exclusión de calidades, HDR y códecs de audio, categorías del Inicio a tu gusto, rotación de la portada. Se guardan al momento.
- El panel de fuentes muestra ahora calidad, HDR y audio de cada fuente, y un botón **Ver todas** para saltarse tus exclusiones.
