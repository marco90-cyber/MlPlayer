package com.marco.mlplayer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.marco.mlplayer.util.longDuration

/**
 * Coda nell'ordine in cui suonano i brani (anche con «Casuale»): tocca un brano per saltarci,
 * trascina la maniglia per spostarlo, la croce lo toglie.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueSheet(env: AppEnv) {
    val e = env.engine
    val cs = MaterialTheme.colorScheme
    val tracks = e.queueTracks
    // copia locale: durante il trascinamento cambia solo questa, il lettore si aggiorna al rilascio
    val order = remember(tracks, e.orderVersion) { e.playOrder().toList().toMutableStateList() }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (e.playPosition - 2).coerceAtLeast(0))
    var dragged by remember { mutableStateOf<Int?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var dragFrom by remember { mutableStateOf(0) }
    val current by rememberUpdatedState(order)

    fun endDrag(commit: Boolean) {
        val id = dragged ?: return
        val to = current.indexOf(id)
        dragged = null
        dragY = 0f
        if (commit && to >= 0) e.moveInOrder(dragFrom, to)
    }

    LaunchedEffect(tracks.isEmpty()) { if (tracks.isEmpty()) env.showQueue = false }

    ModalBottomSheet(onDismissRequest = { env.showQueue = false }, sheetState = state, containerColor = cs.surfaceContainerLow) {
        val left = remember(tracks, e.orderVersion, e.playPosition) {
            order.drop(e.playPosition).sumOf { tracks.getOrNull(it)?.durationMs ?: 0L }
        }
        Text("Coda", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 24.dp))
        Text(
            (if (tracks.size == 1) "1 brano" else "${tracks.size} brani") + if (left > 0) " · ancora ${longDuration(left)}" else "",
            style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
            modifier = Modifier.padding(start = 24.dp, bottom = 8.dp)
        )
        LazyColumn(state = list, modifier = Modifier.fillMaxWidth()) {
            itemsIndexed(order, key = { _, q -> q }) { i, q ->
                val tr = tracks.getOrNull(q) ?: return@itemsIndexed
                val now = q == e.queueIndex
                val moving = dragged == q
                ListItem(
                    headlineContent = {
                        Text(
                            tr.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (now) cs.primary else cs.onSurface,
                            fontWeight = if (now) FontWeight.SemiBold else FontWeight.Normal
                        )
                    },
                    supportingContent = if (tr.artist.isNotBlank()) ({ Text(tr.artist, maxLines = 1, overflow = TextOverflow.Ellipsis) }) else null,
                    leadingContent = {
                        Box(Modifier.width(32.dp), contentAlignment = Alignment.Center) {
                            if (now) Icon(Icons.Filled.GraphicEq, contentDescription = "In riproduzione", tint = cs.primary)
                            else Text("${i + 1}", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant, maxLines = 1)
                        }
                    },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { env.feedback.tapScreen(); e.removeFromQueue(q) }) {
                                Icon(Icons.Filled.Close, contentDescription = "Togli dalla coda", tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
                            }
                            Box(
                                Modifier.size(44.dp).pointerInput(q, tracks, e.orderVersion) {
                                    detectVerticalDragGestures(
                                        onDragStart = {
                                            dragged = q
                                            dragY = 0f
                                            dragFrom = current.indexOf(q)
                                            env.feedback.tapScreen()
                                        },
                                        onDragEnd = { endDrag(true) },
                                        onDragCancel = { endDrag(true) },
                                    ) { change, d ->
                                        change.consume()
                                        dragY += d
                                        val items = list.layoutInfo.visibleItemsInfo
                                        val me = items.firstOrNull { it.key == q } ?: return@detectVerticalDragGestures
                                        val center = me.offset + dragY + me.size / 2f
                                        val over = items.firstOrNull { it.key != q && center >= it.offset && center < it.offset + it.size }
                                        val from = current.indexOf(q)
                                        val to = over?.let { current.indexOf(it.key as Int) } ?: -1
                                        if (over != null && from >= 0 && to >= 0) {
                                            // se si muove la prima riga la lista non deve seguirla
                                            val top = list.firstVisibleItemIndex
                                            if (from == top || to == top) list.requestScrollToItem(top, list.firstVisibleItemScrollOffset)
                                            current.add(to, current.removeAt(from))
                                            // la riga ha cambiato posto: resta sotto il dito
                                            val newTop = if (to > from) over.offset + over.size - me.size else over.offset
                                            dragY += me.offset - newTop
                                            env.feedback.softTick()
                                        }
                                    }
                                },
                                contentAlignment = Alignment.Center
                            ) { Icon(Icons.Filled.DragHandle, contentDescription = "Sposta", tint = cs.onSurfaceVariant) }
                        }
                    },
                    colors = ListItemDefaults.colors(containerColor = if (moving) cs.surfaceContainerHighest else cs.surfaceContainerLow),
                    modifier = Modifier
                        .zIndex(if (moving) 1f else 0f)
                        .graphicsLayer { translationY = if (dragged == q) dragY else 0f }
                        .clickable { env.feedback.tapScreen(); e.playAt(q) }
                )
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
