package com.mywave.player

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

class WaveWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) updateWidget(context, appWidgetManager, id)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val p = PlayerHolder.player
        when (intent.action) {
            "com.mywave.player.ACTION_PLAY_PAUSE" -> {
                if (p != null) { if (p.isPlaying) p.pause() else p.play() }
            }
            "com.mywave.player.ACTION_NEXT" -> {
                if (PlayerHolder.playlist.isNotEmpty()) {
                    PlayerHolder.currentIndex = (PlayerHolder.currentIndex + 1) % PlayerHolder.playlist.size
                    PlayerHolder.onTrackChanged?.invoke()
                }
            }
            "com.mywave.player.ACTION_PREV" -> {
                if (PlayerHolder.playlist.isNotEmpty()) {
                    PlayerHolder.currentIndex = if (PlayerHolder.currentIndex - 1 < 0) PlayerHolder.playlist.size - 1 else PlayerHolder.currentIndex - 1
                    PlayerHolder.onTrackChanged?.invoke()
                }
            }
            "com.mywave.player.ACTION_DOWNLOAD" -> PlayerHolder.onDownloadRequested?.invoke()
        }
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, WaveWidgetProvider::class.java))
        for (id in ids) updateWidget(context, manager, id)
    }

    companion object {
        fun updateWidget(context: Context, manager: AppWidgetManager, widgetId: Int) {
            val views = RemoteViews(context.packageName, R.layout.widget_wave)
            val track = PlayerHolder.currentTrack()
            views.setTextViewText(R.id.widget_title, track?.title ?: "Моя Волна AI")
            views.setTextViewText(R.id.widget_artist, track?.artist ?: "Откройте плеер")
            val isPlaying = PlayerHolder.player?.isPlaying == true
            views.setTextViewText(R.id.widget_play, if (isPlaying) "⏸" else "▶")

            views.setOnClickPendingIntent(R.id.widget_play, getPending(context, "com.mywave.player.ACTION_PLAY_PAUSE", 1))
            views.setOnClickPendingIntent(R.id.widget_next, getPending(context, "com.mywave.player.ACTION_NEXT", 2))
            views.setOnClickPendingIntent(R.id.widget_prev, getPending(context, "com.mywave.player.ACTION_PREV", 3))
            views.setOnClickPendingIntent(R.id.widget_dl, getPending(context, "com.mywave.player.ACTION_DOWNLOAD", 4))

            val openIntent = Intent(context, MainActivity::class.java)
            val openPending = PendingIntent.getActivity(context, 0, openIntent, PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(R.id.widget_title, openPending)

            manager.updateAppWidget(widgetId, views)
        }

        private fun getPending(context: Context, actionStr: String, reqCode: Int): PendingIntent {
            val intent = Intent(context, WaveWidgetProvider::class.java).apply { action = actionStr }
            return PendingIntent.getBroadcast(context, reqCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
    }
}
