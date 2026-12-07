package com.tharanesh.zenofm

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray

class MainActivity : AppCompatActivity() {
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private lateinit var urlInput: EditText
    private lateinit var statusText: TextView
    private lateinit var playButton: Button
    private lateinit var savedStations: LinearLayout
    private val httpClient = OkHttpClient()

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            statusText.text = when (state) {
                Player.STATE_BUFFERING -> "Connecting…"
                Player.STATE_READY -> if (controller?.isPlaying == true) "LIVE • Playing" else "Ready"
                Player.STATE_ENDED -> "Stream ended"
                else -> "Ready to play"
            }
            updatePlayButton()
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            statusText.text = if (isPlaying) "LIVE • Playing" else "Paused"
            updatePlayButton()
        }
        override fun onPlayerError(error: PlaybackException) {
            statusText.text = "Playback error: ${error.errorCodeName}"
            updatePlayButton()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        urlInput = findViewById(R.id.urlInput)
        statusText = findViewById(R.id.statusText)
        playButton = findViewById(R.id.playButton)
        savedStations = findViewById(R.id.savedStations)
        urlInput.setText(RadioPlaybackService.STREAM_URL)
        findViewById<Button>(R.id.saveButton).setOnClickListener { saveStation() }
        playButton.setOnClickListener { togglePlayback() }
        renderSavedStations()

        val token = SessionToken(this, android.content.ComponentName(this, RadioPlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync()
        controllerFuture?.addListener({
            try {
                controller = controllerFuture?.get()
                controller?.addListener(listener)
                statusText.text = "Ready — paste a station link and press Play"
                updatePlayButton()
            } catch (_: Exception) {
                statusText.text = "Could not connect to radio service"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun togglePlayback() {
        val player = controller ?: run {
            statusText.text = "Radio is starting. Try again in a moment."
            return
        }
        if (player.isPlaying) {
            player.pause()
        } else if (player.mediaItemCount > 0 && player.playbackState != Player.STATE_IDLE) {
            player.play()
        } else {
            playStation(urlInput.text.toString().trim())
        }
    }

    private fun playStation(rawUrl: String) {
        val player = controller ?: run {
            statusText.text = "Radio service is not ready yet"
            return
        }
        if (!rawUrl.startsWith("https://", true) && !rawUrl.startsWith("http://", true)) {
            statusText.text = "Enter a valid http:// or https:// radio link"
            return
        }
        statusText.text = "Loading station…"
        playButton.isEnabled = false
        Thread {
            try {
                val playableUrl = if (rawUrl.substringBefore('?').endsWith(".m3u", true) &&
                    !rawUrl.substringBefore('?').endsWith(".m3u8", true)) {
                    val request = Request.Builder().url(rawUrl).header("Icy-MetaData", "1").build()
                    httpClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) throw IllegalStateException("Playlist returned HTTP ${response.code}")
                        val body = response.body?.string().orEmpty()
                        body.lineSequence().map { it.trim() }
                            .firstOrNull { it.startsWith("http://") || it.startsWith("https://") }
                            ?: throw IllegalStateException("No playable stream URL found in this playlist")
                    }
                } else rawUrl
                runOnUiThread {
                    val item = MediaItem.Builder()
                        .setUri(playableUrl)
                        .setMediaMetadata(MediaMetadata.Builder().setTitle(stationTitle(rawUrl)).setArtist("Thara FM").build())
                        .build()
                    player.setMediaItem(item)
                    player.prepare()
                    player.play()
                    statusText.text = "Connecting…"
                    playButton.isEnabled = true
                    updatePlayButton()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.text = "Couldn't load station: ${e.message ?: "Check the link"}"
                    playButton.isEnabled = true
                }
            }
        }.start()
    }

    private fun saveStation() {
        val url = urlInput.text.toString().trim()
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
            statusText.text = "Paste a valid station URL before saving"
            return
        }
        val prefs = getSharedPreferences("thara_fm", MODE_PRIVATE)
        val stations = readStations().toMutableList()
        if (url !in stations) stations.add(url)
        prefs.edit().putString("stations", JSONArray(stations).toString()).apply()
        renderSavedStations()
        statusText.text = "Station saved"
    }

    private fun readStations(): List<String> {
        val raw = getSharedPreferences("thara_fm", MODE_PRIVATE).getString("stations", "[]") ?: "[]"
        return try {
            val json = JSONArray(raw)
            (0 until json.length()).map { json.getString(it) }
        } catch (_: Exception) { emptyList() }
    }

    private fun renderSavedStations() {
        if (!::savedStations.isInitialized) return
        savedStations.removeAllViews()
        readStations().forEach { url ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 8, 0, 8) }
            val station = Button(this).apply {
                text = stationTitle(url)
                isAllCaps = false
                setOnClickListener { urlInput.setText(url); playStation(url) }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val remove = Button(this).apply {
                text = "✕"
                contentDescription = "Remove saved station"
                setOnClickListener {
                    val updated = readStations().filterNot { it == url }
                    getSharedPreferences("thara_fm", MODE_PRIVATE).edit()
                        .putString("stations", JSONArray(updated).toString()).apply()
                    renderSavedStations()
                }
            }
            row.addView(station)
            row.addView(remove)
            savedStations.addView(row)
        }
        if (savedStations.childCount == 0) {
            savedStations.addView(TextView(this).apply { text = "No saved stations yet"; setTextColor(0xFF94A3B8.toInt()) })
        }
    }

    private fun stationTitle(url: String): String {
        val host = android.net.Uri.parse(url).host ?: "Radio station"
        return host.removePrefix("www.")
    }

    private fun updatePlayButton() {
        playButton.text = if (controller?.isPlaying == true) "Pause" else "Play"
    }

    override fun onDestroy() {
        controller?.removeListener(listener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controller = null
        super.onDestroy()
    }
}
