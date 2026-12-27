package com.vybe.player

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.widget.RemoteViews
import kotlin.math.max

/** Widget com o visualizador de audio normal (barras). */
class VybeVisualWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        WidgetRender.update(context, 0L, false, null, "")
    }
}

/** Widget com os quatro quadros das faixas separadas (medem a energia de cada faixa). */
class VybeStemsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        WidgetRender.update(context, 0L, false, null, "")
    }
}

/** Desenha os widgets de visualizador como imagens (widget nao roda Compose). */
object WidgetRender {
    private var stemsPath: String? = null
    private var stems: StemData? = null
    private val stemColors = intArrayOf(0xFF1ED760.toInt(), 0xFFFF9100.toInt(), 0xFF2979FF.toInt(), 0xFFE040FB.toInt())

    private fun ids(context: Context, cls: Class<*>): IntArray =
        AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, cls))

    fun hasWidgets(context: Context): Boolean =
        ids(context, VybeVisualWidget::class.java).isNotEmpty() || ids(context, VybeStemsWidget::class.java).isNotEmpty()

    fun update(context: Context, positionMs: Long, playing: Boolean, path: String?, title: String) {
        val manager = AppWidgetManager.getInstance(context)
        val accent = Prefs.color(context, "accent", MainViewModel.DEFAULT_ACCENT)
        val open = PendingIntent.getActivity(
            context, 5, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val shownTitle = title.ifBlank { "VYBE Player" }

        val visualIds = ids(context, VybeVisualWidget::class.java)
        if (visualIds.isNotEmpty()) {
            val views = RemoteViews(context.packageName, R.layout.widget_visual)
            views.setTextViewText(R.id.v_title, shownTitle)
            views.setImageViewBitmap(R.id.v_image, drawBars(accent, playing))
            views.setOnClickPendingIntent(R.id.v_root, open)
            visualIds.forEach { manager.updateAppWidget(it, views) }
        }

        val stemIds = ids(context, VybeStemsWidget::class.java)
        if (stemIds.isNotEmpty()) {
            if (path != stemsPath) {
                stemsPath = path
                stems = if (path == null) null else StemAnalyzer.load(context, path)
            }
            val views = RemoteViews(context.packageName, R.layout.widget_visual)
            views.setTextViewText(R.id.v_title, "Faixas · $shownTitle")
            views.setImageViewBitmap(R.id.v_image, drawStems(stems, positionMs, playing))
            views.setOnClickPendingIntent(R.id.v_root, open)
            stemIds.forEach { manager.updateAppWidget(it, views) }
        }
    }

    private fun live(): Boolean = System.nanoTime() - Spectrum.lastNanos < 400_000_000L

    private fun drawBars(accent: Int, playing: Boolean): Bitmap {
        val width = 360
        val height = 120
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        val levels = Spectrum.bands
        val active = playing && live()
        val slot = width.toFloat() / levels.size
        val gap = slot * 0.25f
        for (i in levels.indices) {
            val level = if (active) levels[i] else 0.04f
            val barHeight = max(4f, level * height)
            paint.alpha = (140 + 115 * level).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(RectF(i * slot + gap / 2, height - barHeight, (i + 1) * slot - gap / 2, height.toFloat()), 6f, 6f, paint)
        }
        return bitmap
    }

    private fun drawStems(data: StemData?, positionMs: Long, playing: Boolean): Bitmap {
        val width = 360
        val height = 150
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        if (data == null) {
            paint.color = 0xFFB3B3B3.toInt()
            paint.textSize = 22f
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText("Separe as faixas no player (menu ⋮)", width / 2f, height / 2f, paint)
            return bitmap
        }
        val cellWidth = (width - 6) / 2f
        val cellHeight = (height - 6) / 2f
        val index = (positionMs / data.hopMs).toInt()
        for (stem in 0 until 4) {
            val left = (stem % 2) * (cellWidth + 6)
            val top = (stem / 2) * (cellHeight + 6)
            paint.color = 0xFF262626.toInt()
            paint.alpha = 255
            canvas.drawRoundRect(RectF(left, top, left + cellWidth, top + cellHeight), 10f, 10f, paint)
            paint.color = stemColors[stem]
            val slot = (cellWidth - 12) / StemData.BANDS
            for (band in 0 until StemData.BANDS) {
                val level = if (playing) data.level(stem, index, band) else 0.04f
                val barHeight = max(3f, level * (cellHeight - 10))
                val x = left + 6 + band * slot
                canvas.drawRoundRect(RectF(x + 1, top + cellHeight - 5 - barHeight, x + slot - 1, top + cellHeight - 5), 3f, 3f, paint)
            }
        }
        return bitmap
    }
}
