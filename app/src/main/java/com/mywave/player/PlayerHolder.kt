package com.mywave.player

import android.content.Context
import android.content.Intent
import androidx.media3.exoplayer.ExoPlayer

data class TrackItem(
    val title: String,
    val artist: String,
    val streamUrl: String,
    val isLocal: Boolean = false
)

object PlayerHolder {
    var player: ExoPlayer? = null
    var playlist: MutableList<TrackItem> = mutableListOf()
    var currentIndex: Int = -1
    var onTrackChanged: (() -> Unit)? = null
    var onDownloadRequested: (() -> Unit)? = null

    fun currentTrack(): TrackItem? = playlist.getOrNull(currentIndex)

    fun notifyWidget(context: Context) {
        val intent = Intent(context, WaveWidgetProvider::class.java).apply {
            action = "android.appwidget.action.APPWIDGET_UPDATE"
        }
        context.sendBroadcast(intent)
    }
}
