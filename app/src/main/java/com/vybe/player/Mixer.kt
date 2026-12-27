package com.vybe.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Escolhe quais faixas separar e salvar em Faixas separadas/<musica>/. */
@Composable
fun SeparateDialog(vm: MainViewModel, track: Track) {
    var selected by remember { mutableStateOf(setOf(0, 1, 2, 3)) }
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    AlertDialog(
        onDismissRequest = { vm.showSeparate = false },
        title = { Text("Separar faixas") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Salva as faixas escolhidas em Faixas separadas/${Storage.safeName(track.title)}/ " +
                        "(ao lado das pastas MP3 e MP4), com o nome da música e da faixa.",
                    style = MaterialTheme.typography.bodySmall, color = dim,
                )
                STEM_NAMES.forEachIndexed { index, name ->
                    val toggle = { selected = if (index in selected) selected - index else selected + index }
                    Row(Modifier.fillMaxWidth().clickable { toggle() }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = index in selected, onCheckedChange = { toggle() })
                        Text(name)
                    }
                }
                Text(
                    "Separação aproximada, sem IA: o áudio sai mono e em 22 kHz, com qualidade menor que a da música original, " +
                        "e pode misturar um pouco as faixas. Leva de 1 a 3 minutos e só usa os primeiros 4 minutos.",
                    style = MaterialTheme.typography.bodySmall, color = dim,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = selected.isNotEmpty() && vm.stemsProgress == null,
                onClick = { vm.showSeparate = false; vm.runStems(track, render = true, selected = selected) },
            ) { Text("Separar e salvar") }
        },
        dismissButton = { TextButton(onClick = { vm.showSeparate = false }) { Text("Cancelar") } },
    )
}

/** Volume de cada faixa (0 a 200%). Funciona tocando com o mixer. */
@Composable
fun MixerDialog(vm: MainViewModel) {
    val files = vm.stemFiles
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    AlertDialog(
        onDismissRequest = { vm.showMixer = false },
        title = { Text("Mixer de faixas") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (files == null) {
                    Text("Ainda não há faixas separadas desta música. Use ⋮ > Separar e salvar faixas.", color = dim)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = vm.stemMix, onCheckedChange = { if (it) vm.enterStemMix() else vm.exitStemMix() })
                        Text("  Tocar com o mixer")
                    }
                    STEM_NAMES.forEachIndexed { index, name ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(name, Modifier.width(88.dp))
                            Slider(
                                value = vm.stemGains[index] / 2f,
                                onValueChange = { vm.changeStemGain(index, it * 2f) },
                                enabled = files[index] != null,
                                modifier = Modifier.weight(1f),
                            )
                            Text("${(vm.stemGains[index] * 100).toInt()}%", Modifier.width(48.dp), textAlign = TextAlign.End)
                        }
                    }
                    Text(
                        "0% silencia a faixa e 200% dobra o volume dela. O mixer toca as faixas separadas (mono, 22 kHz) no lugar da música original.",
                        style = MaterialTheme.typography.bodySmall, color = dim,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.showMixer = false }) { Text("Fechar") } },
    )
}
