package com.vybe.player

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class LyricLine(val timeMs: Long, val text: String)

/** Letra: sincronizada (cada linha com seu tempo) ou so texto. */
data class Lyrics(val lines: List<LyricLine>, val synced: Boolean)

object LyricsRepo {
    private fun lrcFile(path: String): File = File(File(path).parentFile, File(path).nameWithoutExtension + ".lrc")

    private fun fallbackFile(ctx: Context, path: String): File =
        File(File(ctx.filesDir, "lyrics").also { it.mkdirs() }, "${path.hashCode()}.lrc")

    /** Letra ja salva: arquivo .lrc com o mesmo nome da musica (voce pode colocar o seu) ou o cache do app. */
    fun loadLocal(ctx: Context, path: String): Lyrics? {
        for (file in listOf(lrcFile(path), fallbackFile(ctx, path))) {
            if (file.isFile) {
                try { parse(file.readText())?.let { return it } } catch (_: Exception) {}
            }
        }
        return null
    }

    /** Busca no LRCLIB (letras gratuitas, com tempos) e salva ao lado da musica. */
    fun fetchAndSave(ctx: Context, track: Track, durationMs: Long): Lyrics? {
        var artist = track.artist.split(",", "&", ";").firstOrNull()?.trim().orEmpty()
        var title = track.title.replace(Regex("""\s*[\(\[].*?[\)\]]"""), "").trim()
        if (artist.isBlank() && title.contains(" - ")) {
            artist = title.substringBefore(" - ").trim()
            title = title.substringAfter(" - ").trim()
        }
        val raw = fetchOnline(title, artist, durationMs) ?: return null
        val parsed = parse(raw) ?: return null
        try {
            lrcFile(track.path).writeText(raw)
        } catch (_: Exception) {
            try { fallbackFile(ctx, track.path).writeText(raw) } catch (_: Exception) {}
        }
        return parsed
    }

    private fun fetchOnline(title: String, artist: String, durationMs: Long): String? {
        if (artist.isNotBlank()) {
            val duration = if (durationMs > 0) "&duration=${durationMs / 1000}" else ""
            http("https://lrclib.net/api/get?artist_name=${enc(artist)}&track_name=${enc(title)}$duration")?.let { body ->
                try { pick(JSONObject(body))?.let { return it } } catch (_: Exception) {}
            }
        }
        val body = http("https://lrclib.net/api/search?q=${enc("$artist $title".trim())}") ?: return null
        return try {
            val array = JSONArray(body)
            var plain: String? = null
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val synced = item.text("syncedLyrics")
                if (synced.isNotBlank()) return synced
                if (plain == null) plain = item.text("plainLyrics").ifBlank { null }
            }
            plain
        } catch (_: Exception) {
            null
        }
    }

    private fun pick(json: JSONObject): String? =
        json.text("syncedLyrics").ifBlank { json.text("plainLyrics") }.ifBlank { null }

    private fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key)

    private fun enc(text: String) = URLEncoder.encode(text, "UTF-8")

    private fun http(url: String): String? {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 8000
            connection.readTimeout = 8000
            connection.setRequestProperty("User-Agent", "VYBE Player (Android)")
            if (connection.responseCode == 200) connection.inputStream.bufferedReader().use { it.readText() } else null
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    /** Le formato .lrc ("[01:23.45] texto") ou texto puro. */
    fun parse(text: String): Lyrics? {
        val stamp = Regex("""\[(\d+):(\d+)(?:[.:](\d+))?]""")
        val timed = mutableListOf<LyricLine>()
        val plain = mutableListOf<LyricLine>()
        for (raw in text.lines()) {
            val matches = stamp.findAll(raw).toList()
            if (matches.isEmpty()) {
                val line = raw.trim()
                if (line.isNotEmpty() && !line.startsWith("[")) plain += LyricLine(-1, line)
                continue
            }
            val content = raw.substring(matches.last().range.last + 1).trim()
            for (m in matches) {
                val minutes = m.groupValues[1].toLong()
                val seconds = m.groupValues[2].toLong()
                val fraction = m.groupValues[3].padEnd(3, '0').take(3).toLong()
                timed += LyricLine((minutes * 60 + seconds) * 1000 + fraction, content)
            }
        }
        return when {
            timed.isNotEmpty() -> Lyrics(timed.sortedBy { it.timeMs }, true)
            plain.isNotEmpty() -> Lyrics(plain, false)
            else -> null
        }
    }
}

/** Tela da letra: a linha atual fica em destaque e a lista acompanha a musica. */
@Composable
fun LyricsScreen(vm: MainViewModel, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val track = vm.current
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val lyrics = vm.lyrics
    val listState = rememberLazyListState()
    val currentIndex = if (lyrics != null && lyrics.synced) lyrics.lines.indexOfLast { it.timeMs <= vm.position } else -1
    LaunchedEffect(currentIndex) {
        if (currentIndex >= 0) listState.animateScrollToItem((currentIndex - 2).coerceAtLeast(0))
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onClose) {
                    Icon(VIcons.ChevronDown, null, tint = MaterialTheme.colorScheme.onSurface)
                    Text("Fechar", color = MaterialTheme.colorScheme.onSurface)
                }
                Text(track?.title ?: "", Modifier.weight(1f), maxLines = 1, textAlign = TextAlign.End, color = dim)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { track?.let { vm.loadLyrics(it, online = true) } }) { Text("Buscar letra") }
                OutlinedButton(onClick = { vm.showTranscribeInfo = true }) { Text("Transcrever (IA)") }
            }
            if (vm.lyricsStatus.isNotBlank()) Text(vm.lyricsStatus, Modifier.padding(16.dp), color = dim)
            if (lyrics == null) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(
                        "Sem letra para esta música.\nToque em \"Buscar letra\" ou coloque um arquivo .lrc com o mesmo nome da música na pasta.",
                        textAlign = TextAlign.Center, color = dim,
                    )
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 24.dp)) {
                    itemsIndexed(lyrics.lines) { index, line ->
                        val active = index == currentIndex
                        Text(
                            line.text.ifBlank { "♪" },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                                .clickable(enabled = lyrics.synced) { vm.seekToMs(line.timeMs) },
                            textAlign = TextAlign.Center,
                            fontSize = if (active) 24.sp else 19.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = if (active) MaterialTheme.colorScheme.primary else dim,
                        )
                    }
                }
            }
        }
    }
}
