package bambi.apple

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Los títulos que has guardado con el botón "Mi lista" de la ficha. */
@Composable
fun MyListScreen(library: Library, onOpen: (Poster) -> Unit) {
    val list = library.data.myList
    if (list.isEmpty()) {
        FillBox(Modifier.padding(32.dp)) {
            Text(
                "Tu lista está vacía. Entra en una película o serie y pulsa «Mi lista».",
                color = AppColors.Grey,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(appLayout().gridMin),
        contentPadding = PaddingValues(start = appLayout().pad, end = appLayout().pad, top = 8.dp, bottom = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text("MI LISTA", fontFamily = Assets.display, fontSize = if (appLayout().compact) 34.sp else 44.sp, modifier = Modifier.padding(bottom = 6.dp))
        }
        items(list) { poster -> PosterCard(poster, onOpen, width = null) }
    }
}
