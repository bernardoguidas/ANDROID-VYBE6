package com.vybe.player

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Foto do artista (escolhida por voce) ou, se nao houver, a capa de uma musica dele. */
@Composable
fun ArtistAvatar(vm: MainViewModel, name: String, size: Dp) {
    val version = vm.artistPhotoVersion
    val first = vm.tracks.firstOrNull { vm.artistOf(it) == name }
    val bitmap by produceState<ImageBitmap?>(null, name, version, first?.path) {
        value = withContext(Dispatchers.IO) {
            val photo = vm.artistPhotoFile(name)
            if (photo.isFile) {
                BitmapFactory.decodeFile(photo.path, BitmapFactory.Options().apply { inSampleSize = 4 })?.asImageBitmap()
            } else {
                first?.let { Library.cover(it.path, 400) }
            }
        }
    }
    Box(
        Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (image != null) Image(image, null, Modifier.size(size), contentScale = ContentScale.Crop)
        else Icon(VIcons.Person, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Pagina do artista: playlists e musicas instaladas, para tocar agora, em seguida ou em sequencia. */
@Composable
fun ArtistScreen(vm: MainViewModel, artist: String, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val tracks = vm.tracks.filter { vm.artistOf(it) == artist }
    val grouped = tracks.groupBy { it.playlist }
    var order by remember(artist, grouped.keys.joinToString("|")) { mutableStateOf(grouped.keys.toList()) }
    val ordered = order.filter { it in grouped } + grouped.keys.filter { it !in order }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.importArtistPhoto(artist, uri)
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onClose) {
                        Icon(VIcons.Back, null, tint = MaterialTheme.colorScheme.onSurface)
                        Text("  Voltar", color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    ArtistAvatar(vm, artist, 160.dp)
                    Text(artist, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Text("${grouped.size} playlists · ${tracks.size} músicas", style = MaterialTheme.typography.bodySmall, color = dim)
                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.play(tracks, 0, false) }) { Text("Tocar tudo") }
                        OutlinedButton(onClick = { if (tracks.isNotEmpty()) vm.play(tracks, tracks.indices.random(), true) }) { Text("Aleatório") }
                    }
                    TextButton(onClick = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                        Text("Trocar foto do artista")
                    }
                }
            }
            item {
                Text("Playlists", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    "Use as setas para mudar a ordem; \"Tocar em sequência\" toca uma playlist depois da outra, sem pausar.",
                    Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = dim,
                )
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.play(ordered.flatMap { grouped[it].orEmpty() }, 0, false) }) { Text("Tocar em sequência") }
                    OutlinedButton(onClick = { vm.enqueueTracks(ordered.flatMap { grouped[it].orEmpty() }, false) }) { Text("Adicionar todas à fila") }
                }
            }
            items(ordered, key = { "pl-$it" }) { name ->
                val list = grouped[name].orEmpty()
                val position = ordered.indexOf(name)
                Card(
                    colors = CardDefaults.cardColors(containerColor = panel()),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            list.firstOrNull()?.let { Cover(it.path, 52.dp) }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                                Text("${list.size} músicas", style = MaterialTheme.typography.bodySmall, color = dim)
                            }
                            IconButton(onClick = { vm.play(list, 0, false) }) { Icon(VIcons.Play, "Tocar playlist", tint = MaterialTheme.colorScheme.primary) }
                            IconButton(
                                enabled = position > 0,
                                onClick = { order = ordered.toMutableList().also { java.util.Collections.swap(it, position, position - 1) } },
                            ) { Icon(VIcons.ArrowUp, "Subir", tint = dim) }
                            IconButton(
                                enabled = position < ordered.size - 1,
                                onClick = { order = ordered.toMutableList().also { java.util.Collections.swap(it, position, position + 1) } },
                            ) { Icon(VIcons.ArrowDown, "Descer", tint = dim) }
                        }
                        Row {
                            TextButton(onClick = { vm.enqueueTracks(list, true) }) { Text("Tocar em seguida") }
                            TextButton(onClick = { vm.enqueueTracks(list, false) }) { Text("Adicionar à fila") }
                        }
                    }
                }
            }
            item {
                Text("Músicas", Modifier.padding(horizontal = 16.dp, vertical = 12.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            items(tracks, key = { "tr-" + it.path }) { track ->
                var menu by remember { mutableStateOf(false) }
                Row(
                    Modifier.fillMaxWidth().clickable { vm.play(tracks, tracks.indexOf(track), false) }.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Cover(track.path, 46.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                        Text(track.playlist, maxLines = 1, style = MaterialTheme.typography.bodySmall, color = dim)
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Opções", tint = dim) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Tocar") }, onClick = { menu = false; vm.play(tracks, tracks.indexOf(track), false) })
                            DropdownMenuItem(text = { Text("Tocar em seguida") }, onClick = { menu = false; vm.enqueueTracks(listOf(track), true) })
                            DropdownMenuItem(text = { Text("Adicionar à fila") }, onClick = { menu = false; vm.enqueueTracks(listOf(track), false) })
                        }
                    }
                }
            }
        }
    }
}
