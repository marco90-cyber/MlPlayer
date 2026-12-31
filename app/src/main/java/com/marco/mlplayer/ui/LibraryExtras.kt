package com.marco.mlplayer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.marco.mlplayer.data.LibraryIndex
import com.marco.mlplayer.data.Track
import com.marco.mlplayer.data.rememberCover
import com.marco.mlplayer.util.longDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// ---------------------------------------------------------------- testata di album, artista e genere

/** In cima a una lista di brani: copertina, titolo, quanti brani e quanto durano, Riproduci e Mescola. */
class CollectionHeader(val title: String, val subtitle: String, val albumKey: String?, val tracks: List<Track>)

@Composable
internal fun CollectionHeaderView(env: AppEnv, h: CollectionHeader) {
    val cs = MaterialTheme.colorScheme
    val file = remember(h.albumKey, env.library.revision) {
        env.library.coverFile(h.albumKey) ?: h.tracks.firstOrNull()?.let { env.library.trackCoverFile(it) }
    }
    val cover = rememberCover(file, 360)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(120.dp).clip(RoundedCornerShape(20.dp)).background(cs.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                if (cover != null) Image(cover, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Icon(Icons.Filled.MusicNote, null, tint = cs.onPrimaryContainer, modifier = Modifier.size(40.dp))
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(h.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (h.subtitle.isNotBlank()) {
                    Text(h.subtitle, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    (if (h.tracks.size == 1) "1 brano" else "${h.tracks.size} brani") + " · " + longDuration(h.tracks.sumOf { it.durationMs }),
                    style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { env.feedback.tapScreen(); env.playFrom(h.tracks, 0) }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.PlayArrow, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Riproduci", maxLines = 1)
            }
            FilledTonalButton(onClick = { env.feedback.tapScreen(); env.shufflePlay(h.tracks) }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.Shuffle, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Mescola", maxLines = 1)
            }
        }
    }
}

// ---------------------------------------------------------------- ordinamento

@Composable
internal fun SortButton(env: AppEnv, labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { env.feedback.tapScreen(); open = true }) {
            Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "Ordina")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            labels.forEachIndexed { i, l ->
                DropdownMenuItem(
                    text = { Text(l) },
                    trailingIcon = if (i == selected) ({ Icon(Icons.Filled.Check, contentDescription = "Scelto") }) else null,
                    onClick = { env.feedback.tapScreen(); open = false; onSelect(i) },
                )
            }
        }
    }
}

// ---------------------------------------------------------------- scorrimento veloce

/**
 * Maniglia a destra delle liste lunghe: compare mentre si scorre e si trascina per arrivare subito
 * in fondo; accanto mostra la lettera ([letter] riceve la posizione nella lista, null = niente lettera).
 */
@Composable
internal fun FastScroller(env: AppEnv, state: LazyListState, count: Int, letter: (Int) -> String?, modifier: Modifier = Modifier) {
    if (count < 40) return
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var dragging by remember { mutableStateOf(false) }
    var dragFrac by remember { mutableFloatStateOf(0f) }
    var recent by remember { mutableStateOf(false) }
    LaunchedEffect(state.isScrollInProgress, dragging) {
        if (state.isScrollInProgress || dragging) recent = true
        else {
            delay(1500)
            recent = false
        }
    }
    val listFrac by remember(state, count) {
        derivedStateOf {
            val last = (count - state.layoutInfo.visibleItemsInfo.size).coerceAtLeast(1)
            (state.firstVisibleItemIndex.toFloat() / last).coerceIn(0f, 1f)
        }
    }
    AnimatedVisibility(visible = recent, enter = fadeIn(), exit = fadeOut(), modifier = modifier.fillMaxHeight()) {
        BoxWithConstraints(Modifier.fillMaxHeight().width(120.dp)) {
            val thumb = 56.dp
            val range = with(density) { (maxHeight - thumb).toPx() }.coerceAtLeast(1f)
            val frac = if (dragging) dragFrac else listFrac
            Row(
                Modifier.align(Alignment.TopEnd).offset { IntOffset(0, (frac * range).roundToInt()) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (dragging) {
                    val l = letter((dragFrac * (count - 1)).roundToInt())
                    if (l != null) {
                        Box(Modifier.size(56.dp).clip(CircleShape).background(cs.primary), contentAlignment = Alignment.Center) {
                            Text(l, style = MaterialTheme.typography.headlineSmall, color = cs.onPrimary)
                        }
                        Spacer(Modifier.width(12.dp))
                    }
                }
                Box(
                    Modifier.size(width = 28.dp, height = thumb).draggable(
                        orientation = Orientation.Vertical,
                        startDragImmediately = true,
                        state = rememberDraggableState { d ->
                            val before = letter((dragFrac * (count - 1)).roundToInt())
                            dragFrac = (dragFrac + d / range).coerceIn(0f, 1f)
                            val i = (dragFrac * (count - 1)).roundToInt()
                            if (letter(i) != before) env.feedback.softTick()
                            scope.launch { state.scrollToItem(i) }
                        },
                        onDragStarted = { dragFrac = listFrac; dragging = true },
                        onDragStopped = { dragging = false },
                    ),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Box(
                        Modifier.padding(end = 6.dp).size(width = 6.dp, height = thumb).clip(CircleShape)
                            .background(if (dragging) cs.primary else cs.outline)
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------- pressione lunga: coda

/** Brani scelti tenendo premuta una voce della libreria. */
class QueueTarget(val title: String, val tracks: List<Track>)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueActionsSheet(env: AppEnv, target: QueueTarget) {
    val cs = MaterialTheme.colorScheme
    val n = target.tracks.size
    val done = if (n == 1) "«${target.title}»" else "$n brani"
    fun close() { env.queueTarget = null }
    ModalBottomSheet(onDismissRequest = ::close, containerColor = cs.surfaceContainerLow) {
        Text(
            target.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 24.dp)
        )
        Text(
            if (n == 1) target.tracks.first().artist else "$n brani",
            style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp)
        )
        HorizontalDivider(Modifier.padding(top = 16.dp, bottom = 4.dp), color = cs.outlineVariant)
        Action(Icons.Filled.PlayArrow, "Riproduci ora") { close(); env.playFrom(target.tracks, 0) }
        if (n > 1) Action(Icons.Filled.Shuffle, "Mescola") { close(); env.shufflePlay(target.tracks) }
        Action(Icons.AutoMirrored.Filled.PlaylistPlay, "Riproduci dopo questo brano") {
            close(); env.engine.enqueue(target.tracks, next = true); env.message = "$done dopo il brano attuale"
        }
        Action(Icons.AutoMirrored.Filled.PlaylistAdd, "Aggiungi in fondo alla coda") {
            close(); env.engine.enqueue(target.tracks, next = false); env.message = "$done in fondo alla coda"
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Action(icon: ImageVector, title: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        leadingContent = { Icon(icon, null) },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 8.dp)
    )
}

// ---------------------------------------------------------------- ricerca

/** Ricerca in tutta la libreria: artisti, album e brani mentre si scrive, senza badare agli accenti. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchPage(env: AppEnv, entry: Entry, onBack: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val lib = env.library
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var index by remember { mutableStateOf<LibraryIndex?>(null) }
    var results by remember { mutableStateOf<LibraryIndex.Results?>(null) }
    LaunchedEffect(lib.revision) {
        val t = lib.tracks
        val al = lib.albums
        val ar = lib.artists
        index = withContext(Dispatchers.Default) { LibraryIndex(t, al, ar) }
    }
    LaunchedEffect(env.searchQuery, index) {
        val ix = index ?: return@LaunchedEffect
        delay(80)
        val q = env.searchQuery
        results = if (q.isBlank()) null else withContext(Dispatchers.Default) { ix.search(q) }
    }
    // la tastiera si apre entrando, non tornando indietro da un album trovato
    LaunchedEffect(Unit) { if (env.searchQuery.isEmpty()) runCatching { focus.requestFocus() } }

    Column(Modifier.fillMaxSize().imePadding()) {
        TopAppBar(
            title = {
                TextField(
                    value = env.searchQuery,
                    onValueChange = { env.searchQuery = it },
                    placeholder = { Text("Cerca nella libreria", maxLines = 1) },
                    singleLine = true,
                    trailingIcon = if (env.searchQuery.isNotEmpty()) ({
                        IconButton(onClick = { env.searchQuery = ""; focus.requestFocus() }) { Icon(Icons.Filled.Close, contentDescription = "Cancella") }
                    }) else null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            },
            navigationIcon = {
                IconButton(onClick = { focusManager.clearFocus(); onBack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro")
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = cs.surface),
        )
        HorizontalDivider(color = cs.outlineVariant)
        val r = results
        when {
            env.searchQuery.isBlank() -> Hint("Scrivi un titolo, un artista o un album")
            r == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            r.isEmpty -> Hint("Nessun risultato per «${env.searchQuery.trim()}»")
            else -> LazyColumn(state = entry.listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp)) {
                if (r.artists.isNotEmpty()) {
                    item { Section("Artisti") }
                    items(r.artists) { a -> LibraryRow(env, env.artistItem(a)) }
                }
                if (r.albums.isNotEmpty()) {
                    item { Section("Album") }
                    items(r.albums) { a -> LibraryRow(env, env.albumItem(a)) }
                }
                if (r.tracks.isNotEmpty()) {
                    item { Section("Brani") }
                    items(r.tracks) { t -> LibraryRow(env, env.trackItem(t, r.tracks)) }
                }
            }
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp)
    )
}

@Composable
private fun Hint(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.TopCenter) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
