package com.habib.musical

import android.content.Intent
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.VideoView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.zip.ZipInputStream

class MainActivity : AppCompatActivity() {
    private val io = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var currentIndex = -1
    private var activeCollectionField = ""
    private var activeCollectionValue = ""
    private var currentSong: JSONObject? = null
    private var songs = JSONArray()
    private lateinit var root: LinearLayout
    private lateinit var songsBox: LinearLayout
    private lateinit var miniTitle: TextView
    private lateinit var miniPlay: Button
    private lateinit var statusText: TextView
    private val prefs by lazy { getSharedPreferences("musical_settings", MODE_PRIVATE) }
    private val musicDir by lazy { File(filesDir, "music").apply { mkdirs() } }
    private val songsFile by lazy { File(filesDir, "songs.json") }
    private val baseUrl: String get() = prefs.getString("server_url", "http://127.0.0.1:5000")!!.trim().trimEnd('/')
    private val favorites by lazy { prefs.getStringSet("favorites", emptySet())!!.toMutableSet() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 700)
        }
        ContextCompat.registerReceiver(this, playbackReceiver,
            IntentFilter().apply {
                addAction(MusicPlaybackService.ACTION_COMPLETED)
                addAction(MusicPlaybackService.ACTION_ERROR)
                addAction(MusicPlaybackService.ACTION_STATE)
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
        // Intro starts immediately from the last cached configuration. Network updates are silent.
        if (prefs.getBoolean("intro_enabled", true)) showIntro() else showHome()
        io.execute { refreshFromServer(silent = true) }
    }

    private val playbackReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            when (intent?.action) {
                MusicPlaybackService.ACTION_COMPLETED -> playNext()
                MusicPlaybackService.ACTION_ERROR -> toast("پخش این فایل با خطا روبه‌رو شد.")
                MusicPlaybackService.ACTION_STATE -> {
                    if (::miniPlay.isInitialized) miniPlay.text =
                        if (MusicPlaybackService.isPlaying) "Ⅱ" else "▶"
                }
            }
        }
    }

    private fun showIntro() {
        window.decorView.systemUiVisibility =
            if (prefs.getBoolean("intro_fullscreen", true)) {
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            } else View.SYSTEM_UI_FLAG_VISIBLE
        val frame = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val video = VideoView(this)
        frame.addView(video, FrameLayout.LayoutParams(-1, -1))
        setContentView(frame)
        val remotePath = prefs.getString("intro_local_file", "") ?: ""
        val remoteFile = if (remotePath.isNotBlank()) File(remotePath) else null
        video.setOnCompletionListener { showHome() }
        video.setOnErrorListener { _, _, _ -> showHome(); true }
        try {
            if (remoteFile != null && remoteFile.exists() && remoteFile.length() > 0L) {
                video.setVideoPath(remoteFile.absolutePath)
            } else {
                video.setVideoURI(Uri.parse("android.resource://$packageName/${R.raw.intro}"))
            }
            video.setOnPreparedListener { mp ->
                val muted = prefs.getBoolean("intro_muted", false)
                val volume = (prefs.getInt("intro_volume", 75).coerceIn(0, 100) / 100f)
                val level = if (muted) 0f else volume
                mp.setVolume(level, level)
                mp.start()
            }
        } catch (_: Exception) {
            showHome()
        }
    }

    private fun showHome() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        window.statusBarColor = 0xFF10131D.toInt()
        window.navigationBarColor = 0xFF10131D.toInt()
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF10131D.toInt())
            setPadding(dp(16), dp(12), dp(16), dp(8))
        }
        setContentView(root)

        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; orientation = LinearLayout.HORIZONTAL }
        val brandBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        brandBox.addView(text("MUSICAL", 25f, true, 0xFF62E6B5.toInt()))
        brandBox.addView(text("موسیقی، همیشه همراه تو", 12f, false, 0xFF9BA7B8.toInt()))
        header.addView(brandBox, LinearLayout.LayoutParams(0, dp(68), 1f))
        header.addView(button("⟳") { syncSongs() }, LinearLayout.LayoutParams(dp(54), dp(54)))
        header.addView(button("⋮") { showMoreMenu() }, LinearLayout.LayoutParams(dp(50), dp(54)))
        root.addView(header)

        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = rounded(0xFF1B2934.toInt(), 22)
        }
        hero.addView(text("کتابخانه موسیقی تو", 21f, true, Color.WHITE))
        hero.addView(text("آهنگ‌های مورد علاقه‌ات را پیدا کن و گوش بده", 13f, false, 0xFFB5C4CC.toInt()))
        root.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(12), 0, dp(14)) })

        val search = EditText(this).apply {
            hint = "جست‌وجوی آهنگ یا خواننده"
            textSize = 16f
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF8794A5.toInt())
            background = rounded(0xFF1B2230.toInt(), 16)
            setPadding(dp(16), 0, dp(16), 0)
        }
        root.addView(search, LinearLayout.LayoutParams(-1, dp(56)))

        root.addView(text("کتابخانه", 19f, true, Color.WHITE).apply { setPadding(dp(2), dp(12), 0, dp(4)) })
        val tabs = horizontal().apply { setPadding(0, dp(4), 0, dp(8)) }
        listOf("همه آهنگ‌ها", "آلبوم‌ها", "هنرمندان", "سبک‌ها", "علاقه‌مندی‌ها").forEach { label ->
            tabs.addView(button(label) { filterSongs(label) }, LinearLayout.LayoutParams(-2, dp(44)).apply { setMargins(0, 0, dp(7), 0) })
        }
        root.addView(ScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(tabs) }, LinearLayout.LayoutParams(-1, dp(52)))

        songsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(songsBox) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        statusText = text("آهنگ‌های ذخیره‌شده بدون اینترنت پخش می‌شوند.", 12f, false, 0xFF8F9BAE.toInt())
        root.addView(statusText, LinearLayout.LayoutParams(-1, dp(30)))

        val mini = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(0xFF202C38.toInt(), 18)
            setPadding(dp(12), dp(5), dp(10), dp(5))
        }
        miniTitle = text("هنوز آهنگی پخش نشده", 15f, true, Color.WHITE)
        mini.addView(miniTitle, LinearLayout.LayoutParams(0, dp(58), 1f))
        miniPlay = button("▶") { togglePlayback() }
        mini.addView(miniPlay, LinearLayout.LayoutParams(dp(58), dp(52)))
        mini.setOnClickListener { currentSong?.let { showPlayerScreen() } }
        root.addView(mini, LinearLayout.LayoutParams(-1, dp(66)).apply { setMargins(0, 0, 0, dp(8)) })

        val nav = horizontal().apply { gravity = Gravity.CENTER }
        listOf("آهنگ‌ها", "پخش", "پوشه‌ها", "آلبوم‌ها", "هنرمندان", "تنظیمات").forEach { item ->
            nav.addView(button(item) {
                when (item) {
                    "پخش" -> if (currentSong != null) showPlayerScreen() else toast("ابتدا یک آهنگ انتخاب کن")
                    "تنظیمات" -> showAppInfo()
                    else -> filterSongs(item)
                }
            }, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        root.addView(ScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(nav) }, LinearLayout.LayoutParams(-1, dp(50)))
        search.addTextChangedListener(SimpleTextWatcher { query -> activeCollectionField = ""; activeCollectionValue = ""; renderSongs(query) })
        loadLocalSongs()
    }

    private fun filterSongs(label: String) {
        when (label) {
            "علاقه‌مندی‌ها" -> {
                activeCollectionField = "__favorites__"
                activeCollectionValue = ""
                renderSongs()
            }
            "آلبوم‌ها" -> renderCollection("album", "آلبوم‌ها")
            "هنرمندان" -> renderCollection("artist", "هنرمندان")
            "سبک‌ها" -> renderCollection("category", "سبک‌ها")
            "پوشه‌ها" -> renderCollection("extension", "نوع فایل‌ها")
            else -> {
                activeCollectionField = ""
                activeCollectionValue = ""
                renderSongs()
            }
        }
    }

    private fun renderCollection(field: String, heading: String) {
        if (!::songsBox.isInitialized) return
        activeCollectionField = ""
        activeCollectionValue = ""
        songsBox.removeAllViews()
        songsBox.addView(button("‹ بازگشت به همه آهنگ‌ها") { renderSongs() })
        songsBox.addView(text(heading, 18f, true, GREEN))
        val groups = linkedMapOf<String, Int>()
        for (i in 0 until songs.length()) {
            val song = songs.optJSONObject(i) ?: continue
            val value = when (field) {
                "album" -> song.optString("album").ifBlank { "بدون آلبوم" }
                "artist" -> song.optString("artist").ifBlank { "هنرمند ناشناس" }
                "category" -> song.optString("category").ifBlank { "بدون سبک" }
                else -> song.optString("audioFile").substringAfterLast('.', "نامشخص").uppercase()
            }
            groups[value] = (groups[value] ?: 0) + 1
        }
        if (groups.isEmpty()) {
            songsBox.addView(text("هنوز موردی برای نمایش وجود ندارد.", 14f, false, 0xFFAAAAAA.toInt()))
        }
        groups.toSortedMap().forEach { (name, count) ->
            songsBox.addView(button("$name  •  $count آهنگ") {
                activeCollectionField = field
                activeCollectionValue = name
                renderSongs()
            }, LinearLayout.LayoutParams(-1, dp(52)))
        }
    }

    private fun renderSongs(query: String = "") {
        if (!::songsBox.isInitialized) return
        songsBox.removeAllViews()
        val q = query.trim().lowercase()
        var shown = 0
        for (i in 0 until songs.length()) {
            val song = songs.optJSONObject(i) ?: continue
            val title = song.optString("title", "بدون عنوان")
            val artist = song.optString("artist", "ناشناس")
            val category = song.optString("category", "")
            val id = song.optString("id", title)
            val album = song.optString("album", "").ifBlank { "بدون آلبوم" }
            val matches = when {
                activeCollectionField == "__favorites__" -> favorites.contains(id)
                activeCollectionField == "album" -> album == activeCollectionValue
                activeCollectionField == "artist" -> artist.ifBlank { "هنرمند ناشناس" } == activeCollectionValue
                activeCollectionField == "category" -> category.ifBlank { "بدون سبک" } == activeCollectionValue
                activeCollectionField == "extension" -> song.optString("audioFile").substringAfterLast('.', "نامشخص").uppercase() == activeCollectionValue
                else -> q.isBlank() || title.lowercase().contains(q) || artist.lowercase().contains(q) ||
                    category.lowercase().contains(q) || album.lowercase().contains(q)
            }
            if (!matches) continue
            shown++
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(9), dp(8), dp(9)); background = rounded(0xFF19212D.toInt(), 18) }
            val cover = ImageView(this).apply { setBackgroundColor(0xFF202020.toInt()); scaleType = ImageView.ScaleType.CENTER_CROP }
            val coverFile = File(musicDir, song.optString("coverFile", ""))
            if (coverFile.exists()) cover.setImageURI(Uri.fromFile(coverFile)) else cover.setImageResource(android.R.drawable.ic_media_play)
            row.addView(cover, LinearLayout.LayoutParams(dp(70), dp(70)))
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0) }
            info.addView(text(title, 17f, true, Color.WHITE))
            info.addView(text(artist + if (category.isNotBlank()) "  •  $category" else "", 13f, false, 0xFF9BA8B8.toInt()))
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(button("♡") {
                if (favorites.contains(id)) favorites.remove(id) else favorites.add(id)
                prefs.edit().putStringSet("favorites", favorites).apply()
                renderSongs(query)
            })
            row.addView(button("⋮") { playSong(song, i) })
            row.setOnClickListener { playSong(song, i); showPlayerScreen() }
            songsBox.addView(row, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(5), 0, dp(5)) })
        }
        if (shown == 0) songsBox.addView(text("آهنگی در این بخش پیدا نشد.", 14f, false, 0xFFAAAAAA.toInt()))
    }

    private fun showPlayerScreen() {
        val song = currentSong ?: return
        window.statusBarColor = 0xFF10131D.toInt()
        window.navigationBarColor = 0xFF10131D.toInt()
        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(14), dp(22), dp(18))
            setBackgroundColor(0xFF10131D.toInt())
        }
        setContentView(screen)
        val top = horizontal()
        top.addView(button("‹") { showHome() }, LinearLayout.LayoutParams(dp(54), dp(52)))
        top.addView(text("در حال پخش", 19f, true, 0xFF62E6B5.toInt()).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0, dp(52), 1f))
        top.addView(button("♡") { toggleFavoriteCurrent() }, LinearLayout.LayoutParams(dp(54), dp(52)))
        screen.addView(top)

        val coverFrame = FrameLayout(this).apply { background = rounded(0xFF202C38.toInt(), 26) }
        val cover = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val coverFile = File(musicDir, song.optString("coverFile", ""))
        if (coverFile.exists()) cover.setImageURI(Uri.fromFile(coverFile)) else cover.setImageResource(android.R.drawable.ic_media_play)
        coverFrame.addView(cover, FrameLayout.LayoutParams(-1, -1))
        screen.addView(coverFrame, LinearLayout.LayoutParams(-1, 0, 1f).apply { setMargins(dp(8), dp(18), dp(8), dp(22)) })

        screen.addView(text(song.optString("title", "بدون عنوان"), 23f, true, Color.WHITE).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER })
        screen.addView(text(song.optString("artist", "ناشناس"), 16f, false, 0xFF9BA8B8.toInt()).apply { gravity = Gravity.CENTER })
        val seek = SeekBar(this).apply { max = MusicPlaybackService.duration.coerceAtLeast(1); progress = MusicPlaybackService.position }
        screen.addView(seek, LinearLayout.LayoutParams(-1, dp(58)).apply { setMargins(0, dp(10), 0, dp(8)) })
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) { if (fromUser) {
                val seekIntent = Intent(this@MainActivity, MusicPlaybackService::class.java).apply {
                    action = MusicPlaybackService.ACTION_SEEK
                    putExtra(MusicPlaybackService.EXTRA_POSITION, progress)
                }
                startService(seekIntent)
            } }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        val controls = horizontal().apply { gravity = Gravity.CENTER }
        controls.addView(button("|◀") { playPrevious() }, LinearLayout.LayoutParams(dp(76), dp(66)))
        controls.addView(button(if (MusicPlaybackService.isPlaying) "Ⅱ" else "▶") { togglePlayback(); showPlayerScreen() }, LinearLayout.LayoutParams(dp(88), dp(72)))
        controls.addView(button("▶|") { playNext() }, LinearLayout.LayoutParams(dp(76), dp(66)))
        screen.addView(controls)
        screen.addView(text("پخش موسیقی", 12f, false, 0xFF728196.toInt()).apply { gravity = Gravity.CENTER })
        handler.post(object : Runnable {
            override fun run() {
                if (seek.isAttachedToWindow) {
                    seek.max = MusicPlaybackService.duration.coerceAtLeast(1)
                    seek.progress = MusicPlaybackService.position
                    handler.postDelayed(this, 500)
                }
            }
        })
    }

    private fun toggleFavoriteCurrent() {
        val song = currentSong ?: return
        val id = song.optString("id", song.optString("title"))
        if (favorites.contains(id)) favorites.remove(id) else favorites.add(id)
        prefs.edit().putStringSet("favorites", favorites).apply()
        toast(if (favorites.contains(id)) "به علاقه‌مندی‌ها اضافه شد" else "از علاقه‌مندی‌ها حذف شد")
    }

    private fun playPrevious() { if (currentIndex > 0) { playSong(songs.getJSONObject(currentIndex - 1), currentIndex - 1); showPlayerScreen() } }
    private fun playNext() { if (currentIndex + 1 < songs.length()) { playSong(songs.getJSONObject(currentIndex + 1), currentIndex + 1); showPlayerScreen() } }

    private fun playSong(song: JSONObject, index: Int) {
        val filename = song.optString("audioFile")
        val file = File(musicDir, filename)
        if (!file.exists()) { toast("فایل این آهنگ روی گوشی نیست. سرور را بررسی کن."); return }
        currentSong = song
        currentIndex = index
        try {
            val intent = Intent(this, MusicPlaybackService::class.java).apply {
                action = MusicPlaybackService.ACTION_PLAY
                putExtra(MusicPlaybackService.EXTRA_PATH, file.absolutePath)
                putExtra(MusicPlaybackService.EXTRA_TITLE, song.optString("title", "آهنگ"))
                putExtra(MusicPlaybackService.EXTRA_ARTIST, song.optString("artist", ""))
            }
            ContextCompat.startForegroundService(this, intent)
            if (::miniTitle.isInitialized) miniTitle.text =
                song.optString("title", "آهنگ") + " • " + song.optString("artist", "")
            if (::miniPlay.isInitialized) miniPlay.text = "Ⅱ"
        } catch (e: Exception) {
            toast("شروع پخش ناموفق بود: ${e.message}")
        }
    }

    private fun togglePlayback() {
        if (currentSong == null) { toast("ابتدا یک آهنگ انتخاب کن"); return }
        val intent = Intent(this, MusicPlaybackService::class.java).setAction(MusicPlaybackService.ACTION_TOGGLE)
        try { startService(intent) } catch (_: Exception) { toast("کنترل پخش در دسترس نیست") }
    }

    private fun loadLocalSongs() {
        if (!songsFile.exists()) songsFile.writeText(assets.open("songs.json").bufferedReader().use { it.readText() })
        try { songs = JSONArray(songsFile.readText()); renderSongs() }
        catch (e: Exception) { statusText.text = "خطا در خواندن فهرست: ${e.message}" }
    }

    private fun syncSongs() {
        statusText.text = "در حال بررسی به‌روزرسانی..."
        io.execute {
            try { refreshFromServer(silent = false) }
            catch (e: Exception) { runOnUiThread { statusText.text = "سرور در دسترس نیست؛ آهنگ‌های آفلاین قابل پخش‌اند." } }
        }
    }

    private fun refreshFromServer(silent: Boolean) {
        try {
            val config = apiGet("/api/v1/config")
            val remoteIntroVersion = config.optInt("introVersion", 1)
            val localIntroVersion = prefs.getInt("intro_version", 0)
            val introUrl = config.optString("introUrl", "")
            if (introUrl.isNotBlank() && remoteIntroVersion != localIntroVersion) {
                val ext = extensionFrom(introUrl)
                val dest = File(filesDir, "intro_remote.$ext")
                downloadFile(introUrl, dest)
                prefs.edit().putString("intro_local_file", dest.absolutePath).putInt("intro_version", remoteIntroVersion).apply()
            }
            prefs.edit()
                .putBoolean("intro_enabled", config.optBoolean("introEnabled", true))
                .putBoolean("intro_muted", config.optBoolean("introMuted", false))
                .putInt("intro_volume", config.optInt("introVolume", 75).coerceIn(0, 100))
                .putBoolean("intro_fullscreen", config.optBoolean("introFullscreen", true))
                .apply()

            val manifest = apiGet("/api/v1/manifest")
            val remoteSongs = manifest.optJSONArray("songs") ?: JSONArray()
            // Keep previously downloaded entries even if the server temporarily omits them.
            val mergedSongs = linkedMapOf<String, JSONObject>()
            if (songsFile.exists()) {
                try {
                    val cached = JSONArray(songsFile.readText(Charsets.UTF_8))
                    for (i in 0 until cached.length()) {
                        val old = cached.optJSONObject(i) ?: continue
                        val oldId = old.optString("id")
                        if (oldId.isNotBlank()) mergedSongs[oldId] = JSONObject(old.toString())
                    }
                } catch (_: Exception) {}
            }
            var downloaded = 0
            var failed = 0
            for (i in 0 until remoteSongs.length()) {
                val remote = remoteSongs.getJSONObject(i)
                val id = remote.getString("id")
                try {
                    val audioName = "song_${safeName(id)}.${extensionFrom(remote.optString("audioUrl"))}"
                    val audioFile = File(musicDir, audioName)
                    val audioUrl = remote.optString("audioUrl")
                    if (!audioFile.exists() && audioUrl.isNotBlank()) {
                        downloadFile(audioUrl, audioFile)
                        if (audioFile.exists() && audioFile.length() > 0L) downloaded++
                    }
                    if (!audioFile.exists() || audioFile.length() == 0L) {
                        failed++
                        continue
                    }
                    var coverName = ""
                    val coverUrl = remote.optString("coverUrl")
                    if (coverUrl.isNotBlank()) {
                        coverName = "cover_${safeName(id)}.${extensionFrom(coverUrl)}"
                        val coverFile = File(musicDir, coverName)
                        if (!coverFile.exists()) downloadFile(coverUrl, coverFile)
                        if (!coverFile.exists() || coverFile.length() == 0L) coverName = ""
                    }
                    val item = JSONObject(remote.toString())
                    item.put("audioFile", audioName)
                    item.put("coverFile", coverName)
                    mergedSongs[id] = item
                } catch (_: Exception) {
                    failed++
                }
            }
            val localSongs = JSONArray()
            mergedSongs.values.forEach { localSongs.put(it) }
            val tempManifest = File(filesDir, "songs.json.part")
            tempManifest.writeText(localSongs.toString(), Charsets.UTF_8)
            if (!tempManifest.renameTo(songsFile)) {
                tempManifest.copyTo(songsFile, overwrite = true)
                tempManifest.delete()
            }
            prefs.edit().putInt("local_version", manifest.optInt("version", 0)).apply()
            runOnUiThread {
                if (::songsBox.isInitialized) loadLocalSongs()
                if (::statusText.isInitialized) statusText.text =
                    "همگام‌سازی انجام شد؛ $downloaded آهنگ تازه دریافت شد، $failed مورد ناموفق بود."
                if (!silent) toast("همگام‌سازی انجام شد؛ $downloaded آهنگ تازه دریافت شد.")
            }
        } catch (e: Exception) {
            if (!silent) runOnUiThread { if (::statusText.isInitialized) statusText.text = "سرور در دسترس نیست؛ آهنگ‌های آفلاین محفوظ‌اند." }
        }
    }

    private fun apiGet(path: String): JSONObject {
        val c = URL(baseUrl + path).openConnection() as HttpURLConnection
        c.connectTimeout = 5000; c.readTimeout = 30000; c.requestMethod = "GET"
        try { if (c.responseCode !in 200..299) throw IllegalStateException("HTTP ${c.responseCode}"); return JSONObject(c.inputStream.bufferedReader().use { it.readText() }) }
        finally { c.disconnect() }
    }

    private fun downloadFile(path: String, destination: File) {
        val full = if (path.startsWith("http://") || path.startsWith("https://")) path else baseUrl + path
        val c = URL(full).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 120000
        try {
            if (c.responseCode !in 200..299) throw IllegalStateException("Download HTTP ${c.responseCode}")
            val temp = File(destination.parentFile, destination.name + ".part")
            try {
                c.inputStream.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                if (temp.length() <= 0L) throw IllegalStateException("فایل دانلودشده خالی است")
                if (!temp.renameTo(destination)) { temp.copyTo(destination, overwrite = true); temp.delete() }
            } catch (e: Exception) {
                temp.delete()
                throw e
            }
        } finally { c.disconnect() }
    }

    private fun extensionFrom(path: String): String {
        val clean = path.substringBefore('?').substringAfterLast('/')
        val ext = clean.substringAfterLast('.', "mp3").lowercase()
        return if (ext.matches(Regex("[a-z0-9]{2,5}"))) ext else "mp3"
    }
    private fun safeName(value: String) = value.replace(Regex("[^A-Za-z0-9_-]"), "").take(50).ifBlank { "track" }

    private fun showMoreMenu() {
        val choices = arrayOf("بررسی به‌روزرسانی آهنگ‌ها", "ساخت بسته انتقال", "واردکردن بسته انتقال", "درباره Musical")
        androidx.appcompat.app.AlertDialog.Builder(this).setItems(choices) { _, which ->
            when (which) {
                0 -> syncSongs()
                1 -> exportTransferPackage()
                2 -> importTransferPackage()
                3 -> showAppInfo()
            }
        }.show()
    }
    private fun showAppInfo() { androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Musical").setMessage("پخش‌کننده موسیقی آفلاین\nسرور از Termux اجرا می‌شود و مدیریت آهنگ‌ها در پنل مرورگر است.").setPositiveButton("بستن", null).show() }

    private fun importTransferPackage() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
        }
        startActivityForResult(intent, REQUEST_IMPORT_PACKAGE)
    }

    @Deprecated("Deprecated in Android API; kept for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_IMPORT_PACKAGE || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        io.execute {
            try {
                var importedFiles = 0
                var totalBytes = 0L
                contentResolver.openInputStream(uri)?.use { raw ->
                    ZipInputStream(raw).use { zip ->
                        var entry = zip.nextEntry
                        var entries = 0
                        while (entry != null) {
                            entries++
                            if (entries > 5000) throw IllegalStateException("تعداد فایل‌های بسته بیش از حد مجاز است.")
                            if (!entry.isDirectory && entry.name == "library/songs.json") {
                                val bytes = zip.readBytes()
                                totalBytes += bytes.size
                                if (totalBytes > 1024L * 1024L * 1024L) throw IllegalStateException("حجم بسته بیش از حد مجاز است.")
                                JSONArray(String(bytes, Charsets.UTF_8)) // Validate before replacing the current library.
                                val temp = File(filesDir, "songs-import.part")
                                temp.writeBytes(bytes)
                                if (!temp.renameTo(songsFile)) {
                                    temp.copyTo(songsFile, overwrite = true)
                                    temp.delete()
                                }
                            } else if (!entry.isDirectory && entry.name.startsWith("library/music/")) {
                                val name = entry.name.substringAfterLast('/')
                                if (!name.matches(Regex("[A-Za-z0-9._-]{1,180}"))) {
                                    zip.closeEntry()
                                    entry = zip.nextEntry
                                    continue
                                }
                                val destination = File(musicDir, name)
                                val tempDestination = File(musicDir, "$name.importing")
                                var written = 0L
                                FileOutputStream(tempDestination).use { output ->
                                    val buffer = ByteArray(16 * 1024)
                                    while (true) {
                                        val count = zip.read(buffer)
                                        if (count <= 0) break
                                        written += count
                                        totalBytes += count
                                        if (totalBytes > 1024L * 1024L * 1024L) throw IllegalStateException("حجم بسته بیش از حد مجاز است.")
                                        output.write(buffer, 0, count)
                                    }
                                }
                                if (written > 0) {
                                    if (!tempDestination.renameTo(destination)) {
                                        tempDestination.copyTo(destination, overwrite = true)
                                        tempDestination.delete()
                                    }
                                    importedFiles++
                                } else tempDestination.delete()
                            }
                            zip.closeEntry()
                            entry = zip.nextEntry
                        }
                    }
                } ?: throw IllegalStateException("فایل بسته قابل خواندن نیست.")
                runOnUiThread {
                    loadLocalSongs()
                    toast("بسته انتقال وارد شد؛ $importedFiles فایل موسیقی بازیابی شد.")
                }
            } catch (e: Exception) {
                runOnUiThread { toast("واردکردن بسته ناموفق بود: ${e.message}") }
            }
        }
    }

    private fun exportTransferPackage() {
        io.execute {
            try {
                val outFile = File(cacheDir, "Musical-transfer.zip")
                ZipOutputStream(FileOutputStream(outFile)).use { zip ->
                    addZipFile(zip, File(applicationInfo.sourceDir), "app/Musical.apk")
                    if (songsFile.exists()) addZipFile(zip, songsFile, "library/songs.json")
                    musicDir.listFiles()?.filter { it.isFile }?.forEach { addZipFile(zip, it, "library/music/${it.name}") }
                    zip.putNextEntry(ZipEntry("transfer-info.json")); zip.write("{\"app\":\"Musical\",\"format\":1}".toByteArray()); zip.closeEntry()
                }
                runOnUiThread {
                    val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", outFile)
                    val intent = Intent(Intent.ACTION_SEND).apply { type = "application/zip"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                    startActivity(Intent.createChooser(intent, "انتقال Musical"))
                }
            } catch (e: Exception) { runOnUiThread { toast("ساخت بسته انتقال ناموفق بود: ${e.message}") } }
        }
    }
    private fun addZipFile(zip: ZipOutputStream, file: File, name: String) { zip.putNextEntry(ZipEntry(name)); file.inputStream().use { it.copyTo(zip) }; zip.closeEntry() }

    private fun horizontal() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun text(value: String, size: Float, bold: Boolean, color: Int) = TextView(this).apply { text = value; textSize = size; setTextColor(color); if (bold) setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(5), dp(5), dp(5), dp(5)) }
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    private fun button(value: String, action: () -> Unit) = Button(this).apply {
        text = value
        textSize = if (value.length < 4) 19f else 13f
        isAllCaps = false
        minHeight = dp(46)
        setTextColor(if (value.length < 4) 0xFF62E6B5.toInt() else Color.WHITE)
        background = rounded(if (value == "▶" || value == "Ⅱ") 0xFF245B50.toInt() else 0xFF202A37.toInt(), 15)
        setPadding(dp(9), dp(4), dp(9), dp(4))
        setOnClickListener { action() }
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    override fun onBackPressed() {
        if (::root.isInitialized && root.isAttachedToWindow) showHome() else super.onBackPressed()
    }
    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try { unregisterReceiver(playbackReceiver) } catch (_: Exception) {}
        io.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val GREEN = 0xFF62E6B5.toInt()
        private const val REQUEST_IMPORT_PACKAGE = 910
    }
}

private class SimpleTextWatcher(val changed: (String) -> Unit) : android.text.TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { changed(s?.toString() ?: "") }
    override fun afterTextChanged(s: android.text.Editable?) {}
}
