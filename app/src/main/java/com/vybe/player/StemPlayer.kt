package com.vybe.player

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.min

/** Toca as faixas separadas (WAV) juntas, cada uma com o seu volume de 0 a 200%. */
class StemPlayer(files: List<File?>, private val onEnd: () -> Unit) {
    @Volatile var gains = floatArrayOf(1f, 1f, 1f, 1f)
    @Volatile var playing = false
        private set

    private val readers: List<RandomAccessFile?> = files.map { file -> file?.takeIf { it.isFile }?.let { RandomAccessFile(it, "r") } }
    private val lock = Any()
    private val core = SpectrumCore()
    private val rate: Int
    private val frames: Long
    private val track: AudioTrack
    private val thread: Thread
    @Volatile private var cursor = 0L
    @Volatile private var base = 0L
    @Volatile private var headAtSeek = 0
    @Volatile private var running = true

    init {
        val first = readers.firstOrNull { it != null } ?: throw IllegalStateException("sem faixas")
        first.seek(24)
        val header = ByteArray(4)
        first.readFully(header)
        rate = (header[0].toInt() and 0xFF) or ((header[1].toInt() and 0xFF) shl 8) or
            ((header[2].toInt() and 0xFF) shl 16) or ((header[3].toInt() and 0xFF) shl 24)
        frames = (first.length() - 44) / 2
        core.rate = rate
        val minBuffer = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
            )
            .setAudioFormat(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
            )
            .setBufferSizeInBytes(maxOf(minBuffer * 2, 16384))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        thread = Thread { loop() }.also {
            it.isDaemon = true
            it.start()
        }
    }

    fun play() { playing = true; track.play() }
    fun pause() { playing = false; track.pause() }
    fun toggle() { if (playing) pause() else play() }

    fun durationMs(): Long = frames * 1000L / rate

    fun positionMs(): Long {
        val played = (track.playbackHeadPosition - headAtSeek).coerceAtLeast(0)
        return min(base + played, frames) * 1000L / rate
    }

    fun seekToMs(ms: Long) {
        val target = (ms * rate / 1000L).coerceIn(0L, frames)
        synchronized(lock) {
            cursor = target
            base = target
            try {
                track.pause()
                track.flush()
                headAtSeek = track.playbackHeadPosition
                if (playing) track.play()
            } catch (_: Exception) {
            }
        }
    }

    fun release() {
        running = false
        playing = false
        try {
            track.pause()
            track.flush()
            track.release()
        } catch (_: Exception) {
        }
        thread.interrupt()
        readers.forEach { try { it?.close() } catch (_: Exception) {} }
    }

    private fun loop() {
        val chunk = 2048
        val buffers = Array(4) { ByteArray(chunk * 2) }
        val out = ShortArray(chunk)
        try {
            while (running) {
                if (!playing) {
                    Thread.sleep(25)
                    continue
                }
                val start = cursor
                if (start >= frames) {
                    playing = false
                    onEnd()
                    continue
                }
                val n = min(chunk.toLong(), frames - start).toInt()
                for (s in 0 until 4) {
                    val reader = readers.getOrNull(s) ?: continue
                    reader.seek(44 + start * 2)
                    reader.readFully(buffers[s], 0, n * 2)
                }
                val g = gains
                val master = AudioBoost.percent / 100f
                for (i in 0 until n) {
                    var sum = 0f
                    for (s in 0 until 4) {
                        if (readers.getOrNull(s) == null) continue
                        val sample = (buffers[s][2 * i + 1].toInt() shl 8) or (buffers[s][2 * i].toInt() and 0xFF)
                        sum += sample * g[s]
                    }
                    val mixed = (sum * master).coerceIn(-32768f, 32767f)
                    out[i] = mixed.toInt().toShort()
                    core.push(mixed / 32768f)
                }
                track.write(out, 0, n)
                synchronized(lock) { if (cursor == start) cursor = start + n }
            }
        } catch (_: Exception) {
            playing = false
        }
    }
}
