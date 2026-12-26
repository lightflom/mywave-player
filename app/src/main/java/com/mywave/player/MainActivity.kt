package com.mywave.player

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val localTracks = mutableListOf<TrackItem>()
    private val onlineTracks = mutableListOf<TrackItem>()
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private val handler = Handler(Looper.getMainLooper())
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            setContentView(R.layout.activity_main)

            requestAudioPermissions()
            initPlayer()
            setupTabs()
            setupControls()
            setupAiSettings()
            scanLocalMusic()
            startProgressUpdater()
        } catch (e: Throwable) {
            val errorView = TextView(this).apply {
                text = "ОШИБКА ЗАПУСКА:\n${e.javaClass.simpleName}: ${e.message}\n\n${e.stackTraceToString().take(800)}"
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#8B0000"))
                setPadding(32, 64, 32, 32)
                textSize = 13f
            }
            setContentView(errorView)
        }
    }

    private fun requestAudioPermissions() {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.READ_MEDIA_AUDIO)
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            perms.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        val missing = perms.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 101)
        }
    }

    private fun initPlayer() {
        if (PlayerHolder.player == null) {
            PlayerHolder.player = ExoPlayer.Builder(this).build()
        }
        val player = PlayerHolder.player!!

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) playNext()
                updateUiState()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updateUiState()
            }
        })

        PlayerHolder.onTrackChanged = {
            val track = PlayerHolder.currentTrack()
            if (track != null) playTrackItem(track)
        }
        PlayerHolder.onDownloadRequested = { downloadCurrentTrack() }

        setupAudioEffects(player.audioSessionId)
    }

    private fun setupAudioEffects(sessionId: Int) {
        try {
            equalizer?.release()
            bassBoost?.release()
            equalizer = Equalizer(0, sessionId).apply { enabled = true }
            bassBoost = BassBoost(0, sessionId).apply { enabled = true }

            val container = findViewById<LinearLayout>(R.id.eqBandsContainer) ?: return
            container.removeAllViews()
            val eq = equalizer ?: return
            val bands = eq.numberOfBands
            val minLvl = eq.bandLevelRange[0]
            val maxLvl = eq.bandLevelRange[1]

            for (i in 0 until bands) {
                val band = i.toShort()
                val freq = eq.getCenterFreq(band) / 1000
                val tv = TextView(this).apply {
                    text = "${freq} Hz"
                    setTextColor(0xFFCCCCCC.toInt())
                }
                val sb = SeekBar(this).apply {
                    max = maxLvl - minLvl
                    progress = eq.getBandLevel(band) - minLvl
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                            if (fromUser) eq.setBandLevel(band, (p + minLvl).toShort())
                        }
                        override fun onStartTrackingTouch(s: SeekBar?) {}
                        override fun onStopTrackingTouch(s: SeekBar?) {}
                    })
                }
                container.addView(tv)
                container.addView(sb)
            }

            findViewById<SeekBar>(R.id.sbBass)?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) bassBoost?.setStrength(p.toShort())
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        } catch (_: Exception) {}
    }

    private fun setupTabs() {
        val tabWave = findViewById<View>(R.id.tabWave)
        val tabLocal = findViewById<View>(R.id.tabLocal)
        val tabSettings = findViewById<View>(R.id.tabSettings)

        val btnWave = findViewById<Button>(R.id.btnTabWave)
        val btnLocal = findViewById<Button>(R.id.btnTabLocal)
        val btnSet = findViewById<Button>(R.id.btnTabSettings)

        fun select(active: View, activeBtn: Button) {
            tabWave.visibility = View.GONE
            tabLocal.visibility = View.GONE
            tabSettings.visibility = View.GONE

            btnWave.setBackgroundColor(0xFF1E1E2A.toInt())
            btnWave.setTextColor(0xFFFFFFFF.toInt())
            btnLocal.setBackgroundColor(0xFF1E1E2A.toInt())
            btnLocal.setTextColor(0xFFFFFFFF.toInt())
            btnSet.setBackgroundColor(0xFF1E1E2A.toInt())
            btnSet.setTextColor(0xFFFFFFFF.toInt())

            active.visibility = View.VISIBLE
            activeBtn.setBackgroundColor(0xFFFFCC00.toInt())
            activeBtn.setTextColor(0xFF0D0D12.toInt())
        }

        btnWave.setOnClickListener { select(tabWave, btnWave) }
        btnLocal.setOnClickListener { select(tabLocal, btnLocal); scanLocalMusic() }
        btnSet.setOnClickListener { select(tabSettings, btnSet) }
    }

    private fun setupControls() {
        findViewById<Button>(R.id.btnSearch).setOnClickListener {
            val q = findViewById<EditText>(R.id.etSearch).text.toString().trim()
            if (q.isNotEmpty()) searchOnline(q)
        }

        findViewById<Button>(R.id.btnStartWave).setOnClickListener {
            val customMood = findViewById<EditText>(R.id.etSearch).text.toString().trim()
            generateAiWave(customMood)
        }

        findViewById<Button>(R.id.btnRescan).setOnClickListener { scanLocalMusic() }

        findViewById<Button>(R.id.btnPlayPause).setOnClickListener {
            val p = PlayerHolder.player ?: return@setOnClickListener
            if (p.isPlaying) p.pause() else p.play()
        }

        findViewById<Button>(R.id.btnNext).setOnClickListener { playNext() }
        findViewById<Button>(R.id.btnPrev).setOnClickListener { playPrev() }
        findViewById<Button>(R.id.btnDownload).setOnClickListener { downloadCurrentTrack() }

        findViewById<SeekBar>(R.id.sbProgress).setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) PlayerHolder.player?.seekTo(p.toLong())
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
    }

    private fun setupAiSettings() {
        val prefs = getSharedPreferences("mywave_prefs", Context.MODE_PRIVATE)
        val provider = prefs.getString("ai_provider", "free")
        val key = prefs.getString("ai_key", "")
        val customUrl = prefs.getString("custom_url", "")

        findViewById<EditText>(R.id.etApiKey).setText(key)
        findViewById<EditText>(R.id.etCustomUrl).setText(customUrl)

        when (provider) {
            "github" -> findViewById<RadioButton>(R.id.rbGithub).isChecked = true
            "custom" -> findViewById<RadioButton>(R.id.rbCustom).isChecked = true
            else -> findViewById<RadioButton>(R.id.rbFreeAi).isChecked = true
        }

        findViewById<Button>(R.id.btnSaveAi).setOnClickListener {
            val selected = when {
                findViewById<RadioButton>(R.id.rbGithub).isChecked -> "github"
                findViewById<RadioButton>(R.id.rbCustom).isChecked -> "custom"
                else -> "free"
            }
            val newKey = findViewById<EditText>(R.id.etApiKey).text.toString().trim()
            val newUrl = findViewById<EditText>(R.id.etCustomUrl).text.toString().trim()
            prefs.edit()
                .putString("ai_provider", selected)
                .putString("ai_key", newKey)
                .putString("custom_url", newUrl)
                .apply()
            Toast.makeText(this, "Настройки ИИ сохранены", Toast.LENGTH_SHORT).show()
        }
    }

    private fun scanLocalMusic() {
        localTracks.clear()
        val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST
        )
        try {
            contentResolver.query(uri, projection, null, null, "${MediaStore.Audio.Media.TITLE} ASC")?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val title = cursor.getString(titleCol) ?: "Без названия"
                    val artist = cursor.getString(artistCol) ?: "Неизвестен"
                    val contentUri = android.content.ContentUris.withAppendedId(uri, id).toString()
                    localTracks.add(TrackItem(title, artist, contentUri, isLocal = true))
                }
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Ошибка чтения: ${e.message}", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnRescan).text = "Обновить (найдено: ${localTracks.size})"
        val lv = findViewById<ListView>(R.id.lvLocalTracks)
        lv.adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, localTracks.map { "${it.artist} - ${it.title}" }) {
            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                v.setTextColor(Color.WHITE)
                v.textSize = 14f
                return v
            }
        }
        lv.setOnItemClickListener { _, _, pos, _ ->
            PlayerHolder.playlist = localTracks.toMutableList()
            PlayerHolder.currentIndex = pos
            playTrackItem(localTracks[pos])
        }
    }

    private fun searchOnline(query: String) {
        val tvStatus = findViewById<TextView>(R.id.tvStatus)
        tvStatus.text = "Ищу: $query..."
        scope.launch {
            val results = withContext(Dispatchers.IO) { fetchRuMp3Search(query) }
            onlineTracks.clear()
            onlineTracks.addAll(results)
            val lv = findViewById<ListView>(R.id.lvOnlineTracks)
            lv.adapter = object : ArrayAdapter<String>(this@MainActivity, android.R.layout.simple_list_item_1, onlineTracks.map { "${it.artist} - ${it.title}" }) {
                override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                    val v = super.getView(position, convertView, parent) as TextView
                    v.setTextColor(Color.WHITE)
                    v.textSize = 14f
                    return v
                }
            }
            lv.setOnItemClickListener { _, _, pos, _ ->
                PlayerHolder.playlist = onlineTracks.toMutableList()
                PlayerHolder.currentIndex = pos
                playTrackItem(onlineTracks[pos])
            }
            tvStatus.text = if (results.isEmpty()) "Ничего не найдено, попробуйте другой запрос" else "Найдено треков: ${results.size}"
        }
    }

       private fun generateAiWave(mood: String) {
        val tvStatus = findViewById<TextView>(R.id.tvStatus)
        tvStatus.text = "ИИ анализирует ваши треки и собирает волну..."

        val prefs = getSharedPreferences("mywave_prefs", Context.MODE_PRIVATE)
        val provider = prefs.getString("ai_provider", "free") ?: "free"
        val apiKey = prefs.getString("ai_key", "") ?: ""
        val customUrl = prefs.getString("custom_url", "") ?: ""

        val sampleSeed = if (localTracks.isNotEmpty()) {
            localTracks.shuffled().take(12).joinToString(", ") { "${it.artist} - ${it.title}" }
        } else {
            "Король и Шут - Лесник, Ария - Беспечный ангел, Кино - Группа крови"
        }

        val prompt = "Составь список из 12 песен в похожем стиле. Мои треки: $sampleSeed. Пожелание: ${mood.ifEmpty { "русский рок и хиты в дорогу" }}. Верни ТОЛЬКО список строк в формате Исполнитель - Название песни, без нумерации и лишнего текста."

        scope.launch {
            val rawList = withContext(Dispatchers.IO) {
                try {
                    val ghUrl = "https://" + "models." + "inference." + "ai." + "azure." + "com/chat/completions"
                    when (provider) {
                        "github" -> callOpenAiCompatible(ghUrl, apiKey, "gpt-4o-mini", prompt)
                        "custom" -> callOpenAiCompatible(customUrl.ifEmpty { ghUrl }, apiKey, "gpt-4o-mini", prompt)
                        else -> callPollinations(prompt)
                    }
                } catch (_: Exception) {
                    "Король и Шут - Кукла колдуна\nАрия - Штиль\nКино - Звезда по имени Солнце\nСектор Газа - Лирика\nНаутилус Помпилиус - Прогулки по воде"
                }
            }

            val lines = rawList.lines().map { it.replace(Regex("^[0-9.\\-•*]+\\s*"), "").trim() }.filter { it.contains("-") }.take(12)
            tvStatus.text = "Подгружаю аудио для ${lines.size} треков волны..."

            val resolved = withContext(Dispatchers.IO) {
                val list = mutableListOf<TrackItem>()
                for (line in lines) {
                    val found = fetchRuMp3Search(line).firstOrNull()
                    if (found != null) list.add(found)
                }
                list
            }

            if (resolved.isNotEmpty()) {
                onlineTracks.clear()
                onlineTracks.addAll(resolved)
                val lv = findViewById<ListView>(R.id.lvOnlineTracks)
                lv.adapter = object : ArrayAdapter<String>(this@MainActivity, android.R.layout.simple_list_item_1, onlineTracks.map { "${it.artist} - ${it.title}" }) {
                    override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                        val v = super.getView(position, convertView, parent) as TextView
                        v.setTextColor(Color.WHITE)
                        v.textSize = 14f
                        return v
                    }
                }
                lv.setOnItemClickListener { _, _, pos, _ ->
                    PlayerHolder.playlist = onlineTracks.toMutableList()
                    PlayerHolder.currentIndex = pos
                    playTrackItem(onlineTracks[pos])
                }
                PlayerHolder.playlist = onlineTracks.toMutableList()
                PlayerHolder.currentIndex = 0
                playTrackItem(onlineTracks[0])
                tvStatus.text = "Волна запущена (${resolved.size} треков)"
            } else {
                tvStatus.text = "Не удалось загрузить поток, проверьте интернет"
            }
        }
    }

    private fun callPollinations(prompt: String): String {
        val url = "https://" + "text." + "pollinations.ai/" + URLEncoder.encode(prompt, "UTF-8") + "?model=openai"
        val req = Request.Builder().url(url).get().build()
        client.newCall(req).execute().use { resp ->
            return resp.body?.string() ?: ""
        }
    }

    private fun callOpenAiCompatible(endpoint: String, key: String, model: String, prompt: String): String {
        val json = JSONObject().apply {
            put("model", model)
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("content", prompt)
            }))
        }
        val reqBuilder = Request.Builder()
            .url(endpoint)
            .post(json.toString().toRequestBody("application/json".toMediaType()))
        if (key.isNotEmpty()) {
            reqBuilder.addHeader("Authorization", "Bearer $key")
        }
        client.newCall(reqBuilder.build()).execute().use { resp ->
            val body = resp.body?.string() ?: return ""
            return JSONObject(body).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
        }
    }

       private fun fetchRuMp3Search(query: String): List<TrackItem> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val nodes = listOf(
            "https://" + "discoveryprovider." + "audius.co",
            "https://" + "discoveryprovider2." + "audius.co",
            "https://" + "discoveryprovider3." + "audius.co"
        )
        for (node in nodes) {
            try {
                val url = "$node/v1/tracks/search?query=$encoded&app_name=MyWavePlayer"
                val req = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .get().build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val root = JSONObject(resp.body?.string() ?: return@use)
                    val data = root.optJSONArray("data") ?: return@use
                    val list = mutableListOf<TrackItem>()
                    for (i in 0 until minOf(data.length(), 15)) {
                        val item = data.getJSONObject(i)
                        val id = item.optString("id", "")
                        val title = item.optString("title", "Без названия")
                        val user = item.optJSONObject("user")
                        val artist = user?.optString("name", "Исполнитель") ?: "Исполнитель"
                        if (id.isNotEmpty()) {
                            val streamUrl = "$node/v1/tracks/$id/stream?app_name=MyWavePlayer"
                            list.add(TrackItem(title, artist, streamUrl, isLocal = false))
                        }
                    }
                    if (list.isNotEmpty()) return list
                }
            } catch (_: Exception) {}
        }
        return emptyList()
    }


    private fun playTrackItem(track: TrackItem) {
        val player = PlayerHolder.player ?: return
        findViewById<TextView>(R.id.tvNowPlaying).text = "${track.artist} - ${track.title}"
        PlayerHolder.notifyWidget(this)
        try {
            player.setMediaItem(MediaItem.fromUri(track.streamUrl))
            player.prepare()
            player.play()
            PlayerHolder.notifyWidget(this)
        } catch (e: Exception) {
            Toast.makeText(this, "Ошибка воспроизведения, переключаю...", Toast.LENGTH_SHORT).show()
            playNext()
        }
    }

    private fun downloadCurrentTrack() {
        val track = PlayerHolder.currentTrack() ?: return
        if (track.isLocal || !track.streamUrl.startsWith("http")) {
            Toast.makeText(this, "Трек уже сохранён на телефоне", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "Скачиваю: ${track.title}...", Toast.LENGTH_SHORT).show()
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val safeName = "${track.artist} - ${track.title}".replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".mp3"
                    val req = Request.Builder().url(track.streamUrl).get().build()
                    client.newCall(req).execute().use { resp ->
                        val bytes = resp.body?.bytes() ?: return@use false
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            val values = ContentValues().apply {
                                put(MediaStore.Audio.Media.DISPLAY_NAME, safeName)
                                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
                                put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/MyWave")
                            }
                            val uri = contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return@use false
                            contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        } else {
                            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "MyWave")
                            dir.mkdirs()
                            File(dir, safeName).writeBytes(bytes)
                        }
                        true
                    }
                } catch (_: Exception) { false }
            }
            Toast.makeText(this@MainActivity, if (ok) "Сохранено в Music/MyWave!" else "Ошибка скачивания", Toast.LENGTH_SHORT).show()
            if (ok) scanLocalMusic()
        }
    }

    private fun playNext() {
        if (PlayerHolder.playlist.isEmpty()) return
        PlayerHolder.currentIndex = (PlayerHolder.currentIndex + 1) % PlayerHolder.playlist.size
        playTrackItem(PlayerHolder.playlist[PlayerHolder.currentIndex])
    }

    private fun playPrev() {
        if (PlayerHolder.playlist.isEmpty()) return
        PlayerHolder.currentIndex = if (PlayerHolder.currentIndex - 1 < 0) PlayerHolder.playlist.size - 1 else PlayerHolder.currentIndex - 1
        playTrackItem(PlayerHolder.playlist[PlayerHolder.currentIndex])
    }

    private fun updateUiState() {
        val isPlaying = PlayerHolder.player?.isPlaying == true
        findViewById<Button>(R.id.btnPlayPause).text = if (isPlaying) "⏸" else "▶"
        PlayerHolder.notifyWidget(this)
    }

    private fun startProgressUpdater() {
        handler.post(object : Runnable {
            override fun run() {
                val p = PlayerHolder.player
                if (p != null && p.duration > 0) {
                    val sb = findViewById<SeekBar>(R.id.sbProgress)
                    sb.max = p.duration.toInt()
                    sb.progress = p.currentPosition.toInt()
                }
                handler.postDelayed(this, 1000)
            }
        })
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
        handler.removeCallbacksAndMessages(null)
    }
}
