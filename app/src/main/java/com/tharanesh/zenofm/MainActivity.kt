package com.tharanesh.zenofm

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.CountDownTimer
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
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
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private data class RadioStation(
    val id: String,
    val name: String,
    val streamUrl: String,
    val tags: String = "",
    val language: String = "",
    val state: String = ""
) {
    fun toJson() = JSONObject().apply {
        put("id", id); put("name", name); put("url", streamUrl)
        put("tags", tags); put("language", language); put("state", state)
    }
    companion object {
        fun fromJson(o: JSONObject) = RadioStation(
            o.optString("id"), o.optString("name", "Unknown station"),
            o.optString("url"), o.optString("tags"), o.optString("language"), o.optString("state")
        )
    }
}

class MainActivity : AppCompatActivity() {
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private val httpClient = OkHttpClient.Builder()
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var statusText: TextView
    private lateinit var miniTitle: TextView
    private lateinit var miniPlay: Button
    private lateinit var timerText: TextView
    private var allStations: List<RadioStation> = emptyList()
    private var currentTab = "Discover"
    private var currentStation: RadioStation? = null
    private var sleepTimer: CountDownTimer? = null
    private var sleepDeadline = 0L

    private val bg = Color.rgb(10, 15, 28)
    private val panel = Color.rgb(20, 29, 47)
    private val panel2 = Color.rgb(29, 41, 63)
    private val text = Color.rgb(244, 247, 252)
    private val muted = Color.rgb(148, 163, 184)
    private val accent = Color.rgb(56, 189, 248)
    private val pink = Color.rgb(251, 113, 133)

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            statusText.text = when (state) {
                Player.STATE_BUFFERING -> "Connecting to live station…"
                Player.STATE_READY -> if (controller?.isPlaying == true) "LIVE  •  Playing" else "Ready"
                Player.STATE_ENDED -> "Stream ended"
                else -> "Ready to play"
            }
            updateMiniPlayer()
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            statusText.text = if (isPlaying) "LIVE  •  Playing" else "Paused"
            updateMiniPlayer()
        }
        override fun onPlayerError(error: PlaybackException) {
            statusText.text = "Playback error: ${error.errorCodeName}"
            updateMiniPlayer()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildShell()
        showDiscover()
        connectPlayback()
        loadIndianStations()
    }

    private fun buildShell() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(dp(18), dp(14), dp(18), dp(8))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = column().apply {
            addView(label("THARA FM", 25, text, true))
            addView(label("RADIO, WITHOUT BORDERS", 9, muted, true))
        }
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(makeButton("◷", panel2) { showSleepTimer() })
        root.addView(header)

        searchInput = EditText(this).apply {
            hint = "Search stations, languages, genres…"
            setHintTextColor(muted)
            setTextColor(this@MainActivity.text)
            textSize = 14f
            setSingleLine(true)
            setPadding(dp(15), 0, dp(15), 0)
            background = rounded(panel, 16)
        }
        val searchLp = LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(18); bottomMargin = dp(12) }
        root.addView(searchInput, searchLp)
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (::content.isInitialized) renderCurrentTab()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        val scroll = ScrollView(this).apply { clipToPadding = false; isFillViewport = false }
        content = column()
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val mini = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(8), dp(8))
            background = rounded(panel2, 16)
        }
        val info = column()
        miniTitle = label("Choose a station to start", 13, text, true)
        statusText = label("India radio directory", 10, muted)
        info.addView(miniTitle); info.addView(statusText)
        timerText = label("", 9, muted)
        info.addView(timerText)
        mini.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        miniPlay = makeButton("▶", accent) { togglePlayback() }
        mini.addView(miniPlay)
        val miniLp = LinearLayout.LayoutParams(-1, dp(58)).apply { topMargin = dp(8); bottomMargin = dp(6) }
        root.addView(mini, miniLp)

        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        listOf("Discover", "Favorites", "Recent", "Settings").forEach { tab ->
            val b = TextView(this).apply {
                this.text = tab
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(if (tab == currentTab) accent else muted)
                setPadding(dp(7), dp(12), dp(7), dp(10))
                setOnClickListener { currentTab = tab; renderCurrentTab() }
            }
            nav.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(nav)
        setContentView(root)
    }

    private fun connectPlayback() {
        val token = SessionToken(this, android.content.ComponentName(this, RadioPlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync()
        controllerFuture?.addListener({
            try {
                controller = controllerFuture?.get()
                controller?.addListener(listener)
                updateMiniPlayer()
            } catch (_: Exception) {
                statusText.text = "Playback service unavailable"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun loadIndianStations() {
        statusText.text = "Loading Indian stations…"
        Thread {
            try {
                val request = Request.Builder()
                    .url("https://de1.api.radio-browser.info/json/stations/bycountrycodeexact/IN?hidebroken=true&order=clickcount&reverse=true&limit=100")
                    .header("User-Agent", "TharaFM/1.1 (Android)")
                    .build()
                val stations = httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IllegalStateException("Directory HTTP ${response.code}")
                    val array = JSONArray(response.body?.string().orEmpty())
                    (0 until array.length()).mapNotNull { i ->
                        val o = array.optJSONObject(i) ?: return@mapNotNull null
                        val stream = o.optString("url_resolved").ifBlank { o.optString("url") }
                        val name = o.optString("name").trim()
                        if (stream.isBlank() || name.isBlank()) null else RadioStation(
                            o.optString("stationuuid", stream), name, stream,
                            o.optString("tags"), o.optString("language"), o.optString("state")
                        )
                    }
                }
                runOnUiThread {
                    allStations = stations
                    statusText.text = "${stations.size} Indian stations available"
                    renderCurrentTab()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.text = "Couldn't load stations. Check your internet and tap Retry."
                    renderCurrentTab()
                }
            }
        }.start()
    }

    private fun showDiscover() {
        currentTab = "Discover"
        renderCurrentTab()
    }

    private fun renderCurrentTab() {
        if (!::content.isInitialized) return
        content.removeAllViews()
        searchInput.visibility = if (currentTab == "Settings") View.GONE else View.VISIBLE
        if (currentTab == "Settings") {
            renderSettings()
            return
        }
        val query = searchInput.text?.toString()?.trim().orEmpty()
        val source = when (currentTab) {
            "Favorites" -> readList("favorites")
            "Recent" -> readList("recent")
            else -> allStations
        }
        val filtered = source.filter {
            query.isBlank() || listOf(it.name, it.tags, it.language, it.state).any { s -> s.contains(query, true) }
        }
        content.addView(label(when (currentTab) {
            "Discover" -> "Discover Indian radio"
            "Favorites" -> "Your favorites"
            "Recent" -> "Recently played"
            else -> "Settings"
        }, 22, text, true))
        content.addView(label(when (currentTab) {
            "Discover" -> "Find your next favourite station."
            "Favorites" -> "Stations you saved with the heart."
            "Recent" -> "Pick up where you left off."
            else -> "Manage your radio stream."
        }, 12, muted))
        if (currentTab == "Discover") {
            val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            listOf("All India", "Tamil", "Hindi", "English", "Telugu", "Malayalam").forEach { tag ->
                val chip = makeButton(tag, panel2) {
                    searchInput.setText(if (tag == "All India") "" else tag)
                    searchInput.setSelection(searchInput.text.length)
                }
                chips.addView(chip, LinearLayout.LayoutParams(-2, dp(38)).apply { rightMargin = dp(6); topMargin = dp(14); bottomMargin = dp(12) })
            }
            val horizontal = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) }
            content.addView(horizontal)
            content.addView(label("POPULAR IN INDIA", 10, accent, true))
        }
        if (filtered.isEmpty()) {
            val message = if (allStations.isEmpty() && currentTab == "Discover") "Radio directory is loading or temporarily unavailable." else "No stations found here yet."
            content.addView(label(message, 13, muted).apply { setPadding(0, dp(22), 0, dp(22)) })
            if (currentTab == "Discover") content.addView(makeButton("Retry station search", accent) { loadIndianStations() })
            return
        }
        filtered.take(100).forEach { addStationRow(it) }
        if (currentTab == "Discover") {
            content.addView(makeButton("Refresh station directory", panel2) { loadIndianStations() })
        }
    }

    private fun addStationRow(station: RadioStation) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(9), dp(8), dp(9))
            background = rounded(panel, 14)
        }
        val art = TextView(this).apply {
            text = "♫"
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(accent)
            background = rounded(panel2, 12)
        }
        row.addView(art, LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(11) })
        val details = column()
        details.addView(label(station.name, 14, text, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        val meta = listOf(station.language, station.state, station.tags.split(",").firstOrNull().orEmpty())
            .filter { it.isNotBlank() }.distinct().take(2).joinToString(" • ")
        details.addView(label(meta.ifBlank { "India • Radio" }, 10, muted).apply { maxLines = 1 })
        row.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
        val heart = makeButton(if (readList("favorites").any { it.id == station.id }) "♥" else "♡", panel) {
            toggleFavorite(station)
        }.apply { setTextColor(pink) }
        row.addView(heart)
        row.addView(makeButton("▶", accent) { playStation(station) })
        val lp = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        content.addView(row, lp)
    }

    private fun playStation(station: RadioStation) {
        val player = controller ?: run {
            Toast.makeText(this, "Player is starting. Try again shortly.", Toast.LENGTH_SHORT).show()
            return
        }
        currentStation = station
        miniTitle.text = station.name
        statusText.text = "Connecting…"
        addToList("recent", station, 12)
        renderCurrentTab()
        updateMiniPlayer()
        Thread {
            try {
                val rawUrl = station.streamUrl.trim()
                val playableUrl = if (rawUrl.substringBefore('?').endsWith(".m3u", true) &&
                    !rawUrl.substringBefore('?').endsWith(".m3u8", true)) {
                    val request = Request.Builder().url(rawUrl).header("Icy-MetaData", "1").build()
                    httpClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) throw IllegalStateException("Playlist HTTP ${response.code}")
                        response.body?.string().orEmpty().lineSequence().map { it.trim() }
                            .firstOrNull { it.startsWith("http://", true) || it.startsWith("https://", true) }
                            ?: throw IllegalStateException("No stream URL found in playlist")
                    }
                } else rawUrl
                runOnUiThread {
                    val item = MediaItem.Builder()
                        .setUri(playableUrl)
                        .setMediaMetadata(MediaMetadata.Builder().setTitle(station.name).setArtist("Thara FM • India").build())
                        .build()
                    player.setMediaItem(item)
                    player.prepare()
                    player.play()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.text = "Couldn't start ${station.name}: ${e.message ?: "stream unavailable"}"
                }
            }
        }.start()
    }

    private fun toggleFavorite(station: RadioStation) {
        val list = readList("favorites").toMutableList()
        if (list.any { it.id == station.id }) list.removeAll { it.id == station.id }
        else list.add(0, station)
        writeList("favorites", list)
        renderCurrentTab()
    }

    private fun addToList(key: String, station: RadioStation, limit: Int) {
        val list = readList(key).filterNot { it.id == station.id }.toMutableList()
        list.add(0, station)
        writeList(key, list.take(limit))
    }

    private fun readList(key: String): List<RadioStation> {
        val raw = getSharedPreferences("thara_fm_v2", MODE_PRIVATE).getString(key, "[]") ?: "[]"
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { RadioStation.fromJson(it) } }
        } catch (_: Exception) { emptyList() }
    }

    private fun writeList(key: String, list: List<RadioStation>) {
        val a = JSONArray()
        list.forEach { a.put(it.toJson()) }
        getSharedPreferences("thara_fm_v2", MODE_PRIVATE).edit().putString(key, a.toString()).apply()
    }

    private fun renderSettings() {
        content.addView(label("Settings", 22, text, true))
        content.addView(label("Add a radio station using its direct stream URL.", 12, muted))
        val card = column().apply {
            setPadding(dp(14), dp(16), dp(14), dp(16))
            background = rounded(panel, 16)
        }
        card.addView(label("CUSTOM RADIO URL", 10, accent, true))
        val stationName = EditText(this).apply {
            hint = "Station name (optional)"
            setHintTextColor(muted)
            setTextColor(this@MainActivity.text)
            textSize = 14f
            setSingleLine(true)
            setPadding(dp(12), 0, dp(12), 0)
            background = rounded(panel2, 12)
        }
        card.addView(stationName, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(12) })
        val streamUrl = EditText(this).apply {
            hint = "https://example.com/radio.mp3"
            setHintTextColor(muted)
            setTextColor(this@MainActivity.text)
            textSize = 14f
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setPadding(dp(12), 0, dp(12), 0)
            background = rounded(panel2, 12)
        }
        card.addView(streamUrl, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        val playButton = makeButton("Play custom station", accent) {
            val url = streamUrl.text.toString().trim()
            val parsed = android.net.Uri.parse(url)
            if ((!url.startsWith("http://", true) && !url.startsWith("https://", true)) || parsed.host.isNullOrBlank()) {
                streamUrl.error = "Enter a valid HTTP or HTTPS stream URL"
            } else {
                val name = stationName.text.toString().trim().ifBlank { parsed.host ?: "Custom station" }
                playStation(RadioStation(url, name, url))
            }
        }
        card.addView(playButton, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(14) })
        content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        content.addView(label("Tip: use a direct MP3/AAC stream URL or a supported radio playlist URL. Some station webpages are not playable stream links.", 11, muted).apply {
            setPadding(dp(2), dp(12), dp(2), 0)
        })
    }

    private fun showSleepTimer() {
        val choices = arrayOf("Off", "15 minutes", "30 minutes", "45 minutes", "60 minutes", "90 minutes")
        AlertDialog.Builder(this).setTitle("Sleep timer")
            .setItems(choices) { _, which ->
                sleepTimer?.cancel()
                if (which == 0) {
                    sleepDeadline = 0L
                    timerText.text = ""
                    Toast.makeText(this, "Sleep timer cancelled", Toast.LENGTH_SHORT).show()
                } else {
                    val minutes = listOf(15, 30, 45, 60, 90)[which - 1]
                    sleepDeadline = System.currentTimeMillis() + minutes * 60_000L
                    sleepTimer = object : CountDownTimer(minutes * 60_000L, 1000L) {
                        override fun onTick(millisUntilFinished: Long) {
                            val m = millisUntilFinished / 60_000
                            val s = (millisUntilFinished / 1000) % 60
                            timerText.text = String.format("Sleep timer %02d:%02d", m, s)
                        }
                        override fun onFinish() {
                            controller?.pause()
                            timerText.text = "Sleep timer finished"
                            Toast.makeText(this@MainActivity, "Playback paused by sleep timer", Toast.LENGTH_LONG).show()
                        }
                    }.start()
                    Toast.makeText(this, "Playback will stop in $minutes minutes", Toast.LENGTH_SHORT).show()
                }
            }.show()
    }

    private fun updateMiniPlayer() {
        if (!::miniTitle.isInitialized) return
        currentStation?.let { miniTitle.text = it.name }
        miniPlay.text = if (controller?.isPlaying == true) "Ⅱ" else "▶"
    }

    private fun togglePlayback() {
        val player = controller ?: return
        if (player.isPlaying) player.pause()
        else if (player.mediaItemCount > 0) player.play()
        else currentStation?.let { playStation(it) }
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun label(value: String, size: Int, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = value; textSize = size.toFloat(); setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }
    private fun makeButton(value: String, color: Int, action: () -> Unit) =
        Button(this).apply {
            text = value; textSize = 12f; isAllCaps = false
            setTextColor(if (color == accent) Color.rgb(5, 20, 35) else this@MainActivity.text)
            background = rounded(color, 12)
            setPadding(dp(10), 0, dp(10), 0)
            minHeight = dp(38); minimumHeight = dp(38)
            setOnClickListener { action() }
        }
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        controller?.removeListener(listener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controller = null
        sleepTimer?.cancel()
        super.onDestroy()
    }
}
