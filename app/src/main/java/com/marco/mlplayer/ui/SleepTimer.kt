package com.marco.mlplayer.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private val MINUTES = listOf(15, 30, 45, 60, 90)

/** "Si ferma tra 12 min", oppure null se il timer è spento. Si aggiorna da solo. */
@Composable
fun sleepLabel(env: AppEnv): String? {
    val e = env.engine
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(e.sleepAt) {
        while (e.sleepAt > 0L) {
            now = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }
    if (e.sleepAtTrackEnd) return "Si ferma a fine brano"
    if (e.sleepAt == 0L) return null
    val s = ((e.sleepAt - now) / 1000).coerceAtLeast(0)
    return if (s >= 60) "Si ferma tra ${(s + 59) / 60} min" else "Si ferma tra $s s"
}

/** Timer di spegnimento: la musica sfuma e si ferma dopo i minuti scelti o a fine brano. */
@Composable
fun SleepTimerDialog(env: AppEnv) {
    val e = env.engine
    val label = sleepLabel(env)
    fun close() { env.showSleepTimer = false }
    AlertDialog(
        onDismissRequest = ::close,
        title = { Text("Timer di spegnimento") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    label ?: "Il volume scende negli ultimi 20 secondi, poi la musica si ferma",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (label != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Choice("Spento", !e.sleepActive) { e.cancelSleepTimer(); close() }
                for (m in MINUTES) Choice("$m minuti", false) { e.startSleepTimer(m); close() }
                Choice("Alla fine del brano", e.sleepAtTrackEnd) { e.sleepAtEndOfTrack(); close() }
            }
        },
        confirmButton = { TextButton(onClick = ::close) { Text("Chiudi") } },
    )
}

@Composable
private fun Choice(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(48.dp).selectable(selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(16.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}
