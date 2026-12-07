package com.tharanesh.zenofm

import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.google.common.util.concurrent.ListenableFuture

class MainActivity : AppCompatActivity() {
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var playerView: PlayerView? = null
    private var statusText: TextView? = null
    private var controller: MediaController? = null

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            statusText?.text = when (playbackState) {
                Player.STATE_BUFFERING -> "Connecting to radio…"
                Player.STATE_READY -> if (controller?.isPlaying == true) "LIVE • Playing" else "Ready"
                Player.STATE_ENDED -> "Stream ended"
                else -> "Ready to play"
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) statusText?.text = "LIVE • Playing"
            else if (controller?.playbackState == Player.STATE_READY) statusText?.text = "Paused"
        }

        override fun onPlayerError(error: PlaybackException) {
            statusText?.text = "Unable to play. Check your internet."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        playerView = findViewById(R.id.playerView)
        statusText = findViewById(R.id.statusText)

        val token = SessionToken(this, android.content.ComponentName(this, RadioPlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync()
        controllerFuture?.addListener({
            try {
                controller = controllerFuture?.get()
                playerView?.player = controller
                controller?.addListener(listener)
                statusText?.text = if (controller?.isPlaying == true) "LIVE • Playing" else "Ready to play"
            } catch (_: Exception) {
                statusText?.text = "Could not connect to radio service"
            }
        }, androidx.core.content.ContextCompat.getMainExecutor(this))
    }

    override fun onStart() {
        super.onStart()
        // The player is prepared by the service; the user starts playback with the player controls.
    }

    override fun onDestroy() {
        playerView?.player = null
        controller?.removeListener(listener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controller = null
        super.onDestroy()
    }
}
