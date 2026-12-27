package com.vybe.player

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/** Toca em segundo plano, com notificacao e controles na tela de bloqueio. */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this, spectrumRenderers())
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        AudioBoost.attach(player, this)
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) = pushWidget(player)
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = pushWidget(player)
        })
        session = MediaSession.Builder(this, player).build()
    }

    /** Mesmo player de sempre, mas com o analisador de espectro no caminho do audio (para o visualizador). */
    private fun spectrumRenderers() = object : DefaultRenderersFactory(this@PlaybackService) {
        override fun buildAudioSink(
            context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean,
        ): AudioSink? = DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .setAudioProcessors(arrayOf<AudioProcessor>(SpectrumProcessor()))
            .build()
    }

    /** Atualiza o widget da tela inicial com a musica atual. */
    private val handler = Handler(Looper.getMainLooper())
    private var ticker: Runnable? = null

    private fun pushWidget(player: Player) {
        val metadata = player.mediaMetadata
        val cover = player.currentMediaItem?.mediaId?.let { Library.coverBitmap(it, 160) }
        VybeWidget.push(this, metadata.title?.toString() ?: "VYBE Player", metadata.artist?.toString() ?: "", player.isPlaying, cover)
        renderVisualWidgets(player)
        if (player.isPlaying) startTicker(player)
    }

    private fun renderVisualWidgets(player: Player) {
        WidgetRender.update(
            this, player.currentPosition, player.isPlaying, player.currentMediaItem?.mediaId,
            player.mediaMetadata.title?.toString().orEmpty(),
        )
    }

    /** Enquanto toca, redesenha os widgets de visualizador umas 4 vezes por segundo. */
    private fun startTicker(player: Player) {
        if (ticker != null) return
        val tick = object : Runnable {
            override fun run() {
                if (!WidgetRender.hasWidgets(this@PlaybackService)) {
                    ticker = null
                    return
                }
                renderVisualWidgets(player)
                if (player.isPlaying) handler.postDelayed(this, 250) else ticker = null
            }
        }
        ticker = tick
        handler.post(tick)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        AudioBoost.detach()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
