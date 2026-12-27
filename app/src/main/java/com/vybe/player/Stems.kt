package com.vybe.player

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Energia de cada faixa (0 vocal, 1 percussao, 2 baixo, 3 outros) por quadro de tempo e banda de frequencia. */
class StemData(val frames: Int, val hopMs: Float, val data: Array<ByteArray>) {
    fun level(stem: Int, frame: Int, band: Int): Float {
        val f = frame.coerceIn(0, frames - 1)
        return (data[stem][f * BANDS + band].toInt() and 0xFF) / 255f
    }

    companion object { const val BANDS = 16 }
}

private class FloatBuf {
    private var items = FloatArray(1 shl 16)
    var size = 0
        private set

    fun add(value: Float) {
        if (size == items.size) items = items.copyOf(items.size * 2)
        items[size++] = value
    }

    fun toArray(): FloatArray = items.copyOf(size)
}

private class Decoded(val mid: FloatArray, val side: FloatArray, val rate: Int)

/**
 * Separacao APROXIMADA, sem IA: separa o que e percussivo do que e harmonico (filtros de mediana no espectro),
 * usa o que esta no centro do estereo como "vocal" e as frequencias graves como "baixo".
 * Nao gera audio separado: mede a energia de cada faixa para animar os quadros do visualizador.
 */
object StemAnalyzer {
    private const val MAGIC = 0x56594253

    private fun cacheFile(ctx: Context, path: String): File =
        File(File(ctx.filesDir, "stems").also { it.mkdirs() }, "${path.hashCode()}_${File(path).length()}.bin")

    fun load(ctx: Context, path: String): StemData? {
        val file = cacheFile(ctx, path)
        if (!file.isFile) return null
        return try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                if (input.readInt() != MAGIC) return null
                val frames = input.readInt()
                val hop = input.readFloat()
                val arrays = Array(4) { ByteArray(frames * StemData.BANDS).also { a -> input.readFully(a) } }
                StemData(frames, hop, arrays)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun save(ctx: Context, path: String, data: StemData) {
        try {
            DataOutputStream(cacheFile(ctx, path).outputStream().buffered()).use { out ->
                out.writeInt(MAGIC)
                out.writeInt(data.frames)
                out.writeFloat(data.hopMs)
                data.data.forEach { out.write(it) }
            }
        } catch (_: Exception) {
        }
    }

    private fun decode(path: String, onProgress: (Float) -> Unit): Decoded? {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(path)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(i)
                if (candidate.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { trackIndex = i; format = candidate; break }
            }
            if (trackIndex < 0 || format == null) return null
            extractor.selectTrack(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var factor = max(1, (rate / 22050f).roundToInt())
            val codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()
            val mid = FloatBuf()
            val side = FloatBuf()
            var accMid = 0f
            var accSide = 0f
            var count = 0
            val maxSamples = 22050 * 240 // so os primeiros 4 minutos
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            while (!outputDone && mid.size < maxSamples) {
                if (!inputDone) {
                    val index = codec.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val buffer = codec.getInputBuffer(index)!!
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val out = codec.dequeueOutputBuffer(info, 10_000)
                if (out >= 0) {
                    val buffer = codec.getOutputBuffer(out)!!
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    val shorts = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
                    while (shorts.remaining() >= channels) {
                        val left = shorts.get() / 32768f
                        var right = left
                        if (channels >= 2) {
                            right = shorts.get() / 32768f
                            for (extra in 2 until channels) shorts.get()
                        }
                        accMid += (left + right) / 2f
                        accSide += (left - right) / 2f
                        if (++count == factor) {
                            mid.add(accMid / factor)
                            side.add(accSide / factor)
                            accMid = 0f
                            accSide = 0f
                            count = 0
                        }
                    }
                    codec.releaseOutputBuffer(out, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                    if (durationUs > 0) onProgress((extractor.sampleTime.coerceAtLeast(0L).toFloat() / durationUs).coerceIn(0f, 1f))
                } else if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val changed = codec.outputFormat
                    rate = changed.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = changed.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    factor = max(1, (rate / 22050f).roundToInt())
                }
            }
            codec.stop()
            codec.release()
            return Decoded(mid.toArray(), side.toArray(), rate / factor)
        } catch (_: Exception) {
            return null
        } finally {
            extractor.release()
        }
    }

    private fun bandIndex(freq: Float, low: Float, high: Float, count: Int): Int {
        if (freq < low || freq >= high) return -1
        return (ln(freq / low) / ln(high / low) * count).toInt().coerceIn(0, count - 1)
    }

    private fun median(values: FloatArray): Float {
        for (i in 1 until values.size) {
            val v = values[i]
            var j = i - 1
            while (j >= 0 && values[j] > v) { values[j + 1] = values[j]; j-- }
            values[j + 1] = v
        }
        return values[values.size / 2]
    }

    /**
     * Analisa a musica e, se outDir != null, grava tambem as faixas escolhidas (selected) como WAV mono.
     * Devolve a energia de cada faixa por quadro (alimenta os quadros do visualizador).
     */
    fun process(
        ctx: Context, path: String, outDir: File?, baseName: String, selected: Set<Int>, onProgress: (Float) -> Unit,
    ): StemData? {
        val decoded = decode(path) { onProgress(it * 0.2f) } ?: return null
        val rate = decoded.rate
        val n = 2048
        val hop = 1024
        val h = n / 2 + 1
        val frames = (decoded.mid.size - n) / hop
        if (frames < 16) return null
        val render = outDir != null && selected.isNotEmpty()
        val binHz = rate.toFloat() / n
        val k = min(h, (8000f / binHz).toInt())
        // janela raiz-de-Hann: analise + sintese com 50% de sobreposicao reconstroem o sinal
        val window = FloatArray(n) { sqrt(0.5 - 0.5 * cos(2.0 * PI * it / n)).toFloat() }
        val magMid = FloatArray(frames * k)
        val magSide = FloatArray(frames * k)
        val stRe = FloatArray(if (render) frames * h else 0)
        val stIm = FloatArray(if (render) frames * h else 0)
        val re = FloatArray(n)
        val im = FloatArray(n)
        for (t in 0 until frames) {
            val offset = t * hop
            for (i in 0 until n) { re[i] = decoded.mid[offset + i] * window[i]; im[i] = 0f }
            fft(re, im)
            if (render) for (b in 0 until h) { stRe[t * h + b] = re[b]; stIm[t * h + b] = im[b] }
            for (b in 0 until k) magMid[t * k + b] = sqrt(re[b] * re[b] + im[b] * im[b])
            for (i in 0 until n) { re[i] = decoded.side[offset + i] * window[i]; im[i] = 0f }
            fft(re, im)
            for (b in 0 until k) magSide[t * k + b] = sqrt(re[b] * re[b] + im[b] * im[b])
            if (t % 64 == 0) onProgress(0.2f + 0.15f * t / frames)
        }

        // mask[...] = quanto de cada ponto e "harmonico" (1) ou "percussivo" (0)
        val width = 17
        val half = width / 2
        val tmp = FloatArray(width)
        val mask = FloatArray(frames * k)
        for (b in 0 until k) {
            for (t in 0 until frames) {
                for (j in 0 until width) tmp[j] = magMid[(t - half + j).coerceIn(0, frames - 1) * k + b]
                mask[t * k + b] = median(tmp)
            }
            if (b % 32 == 0) onProgress(0.35f + 0.2f * b / k)
        }
        for (t in 0 until frames) {
            for (b in 0 until k) {
                for (j in 0 until width) tmp[j] = magMid[t * k + (b - half + j).coerceIn(0, k - 1)]
                val p = median(tmp)
                val hv = mask[t * k + b]
                mask[t * k + b] = (hv * hv) / (hv * hv + p * p + 1e-9f)
            }
            if (t % 64 == 0) onProgress(0.55f + 0.1f * t / frames)
        }

        // energia por faixa (para os quadros do visualizador)
        val bands = StemData.BANDS
        val vocalBand = IntArray(k) { bandIndex(it * binHz, 200f, 4500f, bands) }
        val drumBand = IntArray(k) { bandIndex(it * binHz, 40f, 8000f, bands) }
        val bassBand = IntArray(k) { bandIndex(it * binHz, 30f, 300f, bands) }
        val otherBand = IntArray(k) { bandIndex(it * binHz, 300f, 8000f, bands) }
        val counts = Array(4) { IntArray(bands) }
        for (b in 1 until k) {
            if (vocalBand[b] >= 0) counts[0][vocalBand[b]]++
            if (drumBand[b] >= 0) counts[1][drumBand[b]]++
            if (bassBand[b] >= 0) counts[2][bassBand[b]]++
            if (otherBand[b] >= 0) counts[3][otherBand[b]]++
        }
        val raw = Array(4) { FloatArray(frames * bands) }
        for (t in 0 until frames) {
            for (b in 1 until k) {
                val m = magMid[t * k + b]
                val s = magSide[t * k + b]
                val maskHarmonic = mask[t * k + b]
                val harmonic = maskHarmonic * m
                val percussive = (1f - maskHarmonic) * m
                val centered = ((m / (m + s + 1e-6f) - 0.5f) * 2f).coerceIn(0f, 1f)
                val row = t * bands
                if (vocalBand[b] >= 0) { val v = harmonic * centered; raw[0][row + vocalBand[b]] += v * v }
                if (drumBand[b] >= 0) raw[1][row + drumBand[b]] += percussive * percussive
                if (bassBand[b] >= 0) raw[2][row + bassBand[b]] += harmonic * harmonic
                if (otherBand[b] >= 0) { val v = harmonic * (1f - centered) + s * maskHarmonic; raw[3][row + otherBand[b]] += v * v }
            }
            if (t % 64 == 0) onProgress(0.65f + 0.1f * t / frames)
        }
        val result = Array(4) { stem ->
            val levels = FloatArray(frames * bands)
            var peak = 1e-9f
            for (i in levels.indices) {
                levels[i] = sqrt(raw[stem][i] / max(1, counts[stem][i % bands]))
                if (levels[i] > peak) peak = levels[i]
            }
            val reference = peak * 0.6f
            ByteArray(levels.size) { i -> ((levels[i] / reference).coerceIn(0f, 1f).pow(0.7f) * 255f).toInt().toByte() }
        }

        // audio das faixas: aplica as mascaras no espectro e volta ao tempo (STFT inversa)
        if (render && outDir != null) {
            outDir.mkdirs()
            val writers = Array(4) { s ->
                if (s in selected) WavOut(File(outDir, "$baseName - ${STEM_NAMES[s]}.wav"), rate) else null
            }
            val acc = Array(4) { FloatArray(n) }
            val xr = FloatArray(n)
            val xi = FloatArray(n)
            val w = Array(4) { FloatArray(h) }
            for (t in 0 until frames) {
                for (b in 0 until h) {
                    val kb = min(b, k - 1)
                    val mh = mask[t * k + kb]
                    val m = magMid[t * k + kb]
                    val s = magSide[t * k + kb]
                    val centered = ((m / (m + s + 1e-6f) - 0.5f) * 2f).coerceIn(0f, 1f)
                    val f = b * binHz
                    val bassWeight = when { f <= 200f -> 1f; f >= 300f -> 0f; else -> (300f - f) / 100f }
                    val voiceBand = when {
                        f < 150f -> 0f
                        f < 250f -> (f - 150f) / 100f
                        f <= 4500f -> 1f
                        f < 6000f -> (6000f - f) / 1500f
                        else -> 0f
                    }
                    val voice = centered * voiceBand
                    // os quatro pesos somam 1: as faixas juntas reconstroem a musica
                    w[0][b] = mh * (1f - bassWeight) * voice
                    w[1][b] = 1f - mh
                    w[2][b] = mh * bassWeight
                    w[3][b] = mh * (1f - bassWeight) * (1f - voice)
                }
                for (stem in 0 until 4) {
                    val out = writers[stem] ?: continue
                    // STFT inversa pelo truque do conjugado: ifft(X) = conj(fft(conj(X))) / n
                    for (b in 0 until h) {
                        xr[b] = stRe[t * h + b] * w[stem][b]
                        xi[b] = -(stIm[t * h + b] * w[stem][b])
                    }
                    for (b in 1 until n / 2) {
                        xr[n - b] = xr[b]
                        xi[n - b] = -xi[b]
                    }
                    fft(xr, xi)
                    val a = acc[stem]
                    for (i in 0 until n) a[i] += xr[i] / n * window[i]
                    out.write(a, hop)
                    System.arraycopy(a, hop, a, 0, n - hop)
                    java.util.Arrays.fill(a, n - hop, n, 0f)
                }
                if (t % 32 == 0) onProgress(0.75f + 0.24f * t / frames)
            }
            for (stem in 0 until 4) {
                writers[stem]?.write(acc[stem], n - hop)
                writers[stem]?.close()
            }
        }
        val data = StemData(frames, hop * 1000f / rate, result)
        save(ctx, path, data)
        onProgress(1f)
        return data
    }
}

val STEM_NAMES = listOf("Vocal", "Percussão", "Baixo", "Outros")

/** Escreve um WAV mono de 16 bits aos poucos (sem guardar tudo na memoria). */
private class WavOut(file: File, private val rate: Int) {
    private val raf = RandomAccessFile(file, "rw")
    private val buffer = ByteArray(8192)
    private var bytes = 0L

    init {
        raf.setLength(0)
        raf.write(ByteArray(44))
    }

    fun write(samples: FloatArray, count: Int) {
        var done = 0
        while (done < count) {
            val chunk = min(count - done, buffer.size / 2)
            for (j in 0 until chunk) {
                val v = (samples[done + j] * 32767f).coerceIn(-32768f, 32767f).toInt()
                buffer[2 * j] = v.toByte()
                buffer[2 * j + 1] = (v shr 8).toByte()
            }
            raf.write(buffer, 0, chunk * 2)
            bytes += chunk * 2
            done += chunk
        }
    }

    fun close() {
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray())
        header.putInt((36 + bytes).toInt())
        header.put("WAVE".toByteArray())
        header.put("fmt ".toByteArray())
        header.putInt(16)
        header.putShort(1.toShort())
        header.putShort(1.toShort())
        header.putInt(rate)
        header.putInt(rate * 2)
        header.putShort(2.toShort())
        header.putShort(16.toShort())
        header.put("data".toByteArray())
        header.putInt(bytes.toInt())
        raf.seek(0)
        raf.write(header.array())
        raf.close()
    }
}

/** Os quatro quadros (vocal, percussao, baixo, outros) com o mesmo estilo do visualizador (toque para trocar). */
@Composable
fun StemPanels(vm: MainViewModel, data: StemData, modifier: Modifier) {
    val frame by rememberFrameState()
    val colors = listOf(MaterialTheme.colorScheme.primary, Color(0xFFFF9100), Color(0xFF2979FF), Color(0xFFE040FB))
    val background = panel()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (row in 0 until 2) {
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (col in 0 until 2) {
                    val stem = row * 2 + col
                    Box(
                        Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(10.dp)).background(background)
                            .clickable { vm.cycleVisualizer() },
                    ) {
                        Canvas(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp)) {
                            val tick = frame
                            if (tick < 0L) return@Canvas
                            val mode = vm.visualizerMode
                            if (mode == "off") return@Canvas
                            val index = (vm.livePosition() / data.hopMs).toInt()
                            val levels = FloatArray(StemData.BANDS) { data.level(stem, index, it) }
                            when (mode) {
                                "wave" -> drawLevelsLine(levels, colors[stem])
                                "circle" -> drawRadial(levels, levels.average().toFloat(), colors[stem])
                                else -> drawBars(levels, colors[stem])
                            }
                        }
                        Text(STEM_NAMES[stem], Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 2.dp), style = MaterialTheme.typography.labelSmall, color = colors[stem])
                    }
                }
            }
        }
    }
}
