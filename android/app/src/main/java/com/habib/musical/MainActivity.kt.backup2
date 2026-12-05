package com.habib.musical

import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.VideoView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MainActivity : AppCompatActivity() {
    private val io = Executors.newSingleThreadExecutor()
    private var player: MediaPlayer? = null
    private lateinit var page: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var songsBox: LinearLayout
    private lateinit var serverInput: EditText
    private lateinit var panelSwitch: Switch
    private lateinit var playPauseButton: Button
    private var currentSong = "هیچ آهنگی انتخاب نشده"
    private var this@MainActivity.isPlaying = false

    private val prefs by lazy { getSharedPreferences("musical_settings", MODE_PRIVATE) }
    private val musicDir by lazy { File(filesDir, "music").apply { mkdirs() } }
    private val songsFile by lazy { File(filesDir, "songs.json") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        showIntro()
    }

    private fun showIntro() {
        val frame = FrameLayout(this)
        frame.setBackgroundColor(0xFF090711.toInt())
        val video = VideoView(this)
        frame.addView(video, FrameLayout.LayoutParams(-1, -1))
        val skip = Button(this).apply {
            text = "ورود به برنامه"
            alpha = 0.88f
            setOnClickListener {
                video.stopPlayback()
                showHome()
            }
        }
        val skipParams = FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        skipParams.bottomMargin = dp(28)
        frame.addView(skip, skipParams)
        setContentView(frame)

        video.setOnCompletionListener { showHome() }
        video.setOnErrorListener { _, _, _ ->
            showHome()
            true
        }
        try {
            video.setVideoURI(Uri.parse("android.resource://$packageName/${R.raw.intro}"))
            video.start()
        } catch (_: Exception) {
            showHome()
        }
    }

    private fun showHome() {
        val scroll = ScrollView(this)
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(24))
            setBackgroundColor(0xFF15121F.toInt())
        }
        scroll.addView(page)
        setContentView(scroll)

        addText("MUSICAL", 28f, true, 0xFFFFFFFF.toInt())
        addText("پخش‌کننده موسیقی آفلاین", 14f, false, 0xFFBEB7CE.toInt())
        addDivider()

        addText("اتصال به پنل مدیریت", 18f, true, 0xFFFFFFFF.toInt())
        serverInput = EditText(this).apply {
            hint = "نشانی سرور، نمونه: https://example.com"
            setSingleLine(true)
            setText(prefs.getString("server_url", ""))
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFFAAA2B8.toInt())
            setBackgroundColor(0xFF282336.toInt())
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        page.addView(serverInput, matchWrap())
        panelSwitch = Switch(this).apply {
            text = "فعال‌بودن اتصال پنل"
            setTextColor(0xFFFFFFFF.toInt())
            isChecked = prefs.getBoolean("panel_enabled", false)
        }
        page.addView(panelSwitch)
        val saveRow = horizontal()
        saveRow.addView(makeButton("ذخیره تنظیمات") {
            saveSettings()
            toast("تنظیمات ذخیره شد")
        }, weightParams())
        saveRow.addView(makeButton("بررسی به‌روزرسانی") { syncSongs() }, weightParams())
        page.addView(saveRow)

        statusText = addText("وضعیت: آماده، آهنگ‌های ذخیره‌شده بدون اینترنت پخش می‌شوند.", 13f, false, 0xFFBEB7CE.toInt())
        addDivider()
        addText("آهنگ‌ها", 21f, true, 0xFFFFFFFF.toInt())
        songsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(songsBox, matchWrap())
        addDivider()

        addText("پخش‌کننده", 18f, true, 0xFFFFFFFF.toInt())
        addTextViewCurrent()
        val controls = horizontal()
        playPauseButton = makeButton("توقف") { togglePlayback() }
        controls.addView(playPauseButton, weightParams())
        controls.addView(makeButton("انتقال به گوشی دیگر") { exportTransferPackage() }, weightParams())
        page.addView(controls)

        loadLocalSongs()
        if (panelSwitch.isChecked && serverInput.text.toString().isNotBlank()) {
            statusText.text = "وضعیت: اتصال پنل فعال است. برای دریافت آهنگ‌های جدید، بررسی به‌روزرسانی را بزن."
        }
    }

    private var currentTitleView: TextView? = null

    private fun addTextViewCurrent() {
        currentTitleView = addText("در حال پخش: $currentSong", 14f, false, 0xFFE8E2F2.toInt())
    }

    private fun addText(text: String, size: Float, bold: Boolean, color: Int): TextView {
        val view = TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, dp(7), 0, dp(7))
        }
        page.addView(view, matchWrap())
        return view
    }

    private fun addDivider() {
        val v = View(this).apply { setBackgroundColor(0xFF393247.toInt()) }
        val p = LinearLayout.LayoutParams(-1, dp(1))
        p.topMargin = dp(12)
        p.bottomMargin = dp(12)
        page.addView(v, p)
    }

    private fun horizontal() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun makeButton(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            setOnClickListener { action() }
        }

    private fun matchWrap() = LinearLayout.LayoutParams(-1, -2).apply {
        bottomMargin = dp(7)
    }

    private fun weightParams() = LinearLayout.LayoutParams(0, -2, 1f).apply {
        marginEnd = dp(5)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun saveSettings() {
        prefs.edit()
            .putString("server_url", serverInput.text.toString().trim().trimEnd('/'))
            .putBoolean("panel_enabled", panelSwitch.isChecked)
            .apply()
    }

    private fun baseUrl(): String = prefs.getString("server_url", "")!!.trim().trimEnd('/')

    private fun syncSongs() {
        saveSettings()
        if (!panelSwitch.isChecked) {
            toast("ابتدا اتصال پنل را روشن کن")
            return
        }
        if (baseUrl().isBlank()) {
            toast("نشانی سرور را وارد کن")
            return
        }
        statusText.text = "وضعیت: در حال بررسی نسخه و دریافت آهنگ‌های جدید..."
        io.execute {
            try {
                val manifest = apiGet("/api/v1/manifest")
                val remoteVersion = manifest.optInt("version", 0)
                val remoteSongs = manifest.optJSONArray("songs") ?: JSONArray()
                val localSongs = JSONArray()
                var downloaded = 0

                for (i in 0 until remoteSongs.length()) {
                    val remote = remoteSongs.getJSONObject(i)
                    val id = remote.getString("id")
                    val audioName = "song_${safeName(id)}.${extensionFrom(remote.optString("audioUrl"))}"
                    val audioFile = File(musicDir, audioName)
                    val audioUrl = remote.optString("audioUrl")
                    if (!audioFile.exists() && audioUrl.isNotBlank()) {
                        downloadFile(audioUrl, audioFile)
                        downloaded++
                    }

                    var coverName = ""
                    val coverUrl = remote.optString("coverUrl")
                    if (coverUrl.isNotBlank()) {
                        coverName = "cover_${safeName(id)}.${extensionFrom(coverUrl)}"
                        val coverFile = File(musicDir, coverName)
                        if (!coverFile.exists()) downloadFile(coverUrl, coverFile)
                    }

                    val item = JSONObject(remote.toString())
                    item.put("audioFile", audioName)
                    item.put("coverFile", coverName)
                    localSongs.put(item)
                }

                songsFile.writeText(localSongs.toString(), Charsets.UTF_8)
                prefs.edit().putInt("local_version", remoteVersion).apply()
                runOnUiThread {
                    loadLocalSongs()
                    statusText.text = "وضعیت: نسخه $remoteVersion بررسی شد. $downloaded آهنگ جدید دریافت شد."
                    toast("به‌روزرسانی تمام شد")
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.text = "خطا در اتصال یا دریافت: ${e.message ?: "نامشخص"}"
                    toast("دریافت انجام نشد")
                }
            }
        }
    }

    private fun apiGet(path: String): JSONObject {
        val connection = URL(baseUrl() + path).openConnection() as HttpURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 30000
        connection.requestMethod = "GET"
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            return JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    private fun downloadFile(path: String, destination: File) {
        val full = if (path.startsWith("http://") || path.startsWith("https://")) path else baseUrl() + path
        val connection = URL(full).openConnection() as HttpURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 60000
        try {
            if (connection.responseCode !in 200..299) throw IllegalStateException("Download HTTP ${connection.responseCode}")
            val temp = File(destination.parentFile, destination.name + ".part")
            connection.inputStream.use { input ->
                FileOutputStream(temp).use { output -> input.copyTo(output) }
            }
            if (!temp.renameTo(destination)) {
                temp.copyTo(destination, overwrite = true)
                temp.delete()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun extensionFrom(path: String): String {
        val clean = path.substringBefore('?').substringAfterLast('/')
        val ext = clean.substringAfterLast('.', "mp3").lowercase()
        return if (ext.matches(Regex("[a-z0-9]{2,5}"))) ext else "mp3"
    }

    private fun safeName(value: String): String =
        value.replace(Regex("[^A-Za-z0-9_-]"), "").take(50).ifBlank { "track" }

    private fun loadLocalSongs() {
        if (!songsFile.exists()) {
            val seed = assets.open("songs.json").bufferedReader().use { it.readText() }
            songsFile.writeText(seed)
        }
        songsBox.removeAllViews()
        try {
            val songs = JSONArray(songsFile.readText())
            if (songs.length() == 0) {
                val empty = TextView(this).apply {
                    text = "هنوز آهنگی ذخیره نشده است. اتصال پنل را روشن کن و آهنگ‌ها را دریافت کن."
                    setTextColor(0xFFBEB7CE.toInt())
                    setPadding(0, dp(10), 0, dp(10))
                }
                songsBox.addView(empty)
            }
            for (i in 0 until songs.length()) {
                val song = songs.getJSONObject(i)
                val title = song.optString("title", "بدون عنوان")
                val artist = song.optString("artist", "ناشناس")
                val category = song.optString("category", "")
                val row = TextView(this).apply {
                    text = "$title\n$artist  •  $category"
                    textSize = 15f
                    setTextColor(0xFFFFFFFF.toInt())
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                    setBackgroundColor(0xFF282336.toInt())
                    setOnClickListener { playSong(song) }
                }
                val lp = matchWrap()
                lp.topMargin = dp(4)
                songsBox.addView(row, lp)
            }
        } catch (e: Exception) {
            statusText.text = "فهرست آهنگ‌ها خوانده نشد: ${e.message}"
        }
    }

    private fun playSong(song: JSONObject) {
        val filename = song.optString("audioFile")
        val file = File(musicDir, filename)
        if (!file.exists()) {
            toast("فایل این آهنگ روی گوشی نیست. اتصال پنل را بررسی کن.")
            return
        }
        try {
            player?.release()
            player = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnPreparedListener {
                    it.start()
                    this@MainActivity.isPlaying = true
                    playPauseButton.text = "توقف"
                    currentSong = song.optString("title", "آهنگ")
                    currentTitleView?.text = "در حال پخش: $currentSong"
                }
                setOnCompletionListener {
                    this@MainActivity.isPlaying = false
                    playPauseButton.text = "پخش"
                }
                setOnErrorListener { _, _, _ ->
                    runOnUiThread { toast("این قالب صوتی در دستگاه پشتیبانی نمی‌شود") }
                    true
                }
                prepareAsync()
            }
        } catch (e: Exception) {
            toast("پخش آهنگ انجام نشد: ${e.message}")
        }
    }

    private fun togglePlayback() {
        val p = player
        if (p == null) {
            toast("ابتدا یک آهنگ را از فهرست انتخاب کن")
            return
        }
        try {
            if (p.isPlaying) {
                p.pause()
                isPlaying = false
                playPauseButton.text = "ادامه پخش"
            } else {
                p.start()
                isPlaying = true
                playPauseButton.text = "توقف"
            }
        } catch (_: Exception) {
            toast("پخش‌کننده آماده نیست")
        }
    }

    private fun exportTransferPackage() {
        io.execute {
            try {
                val outFile = File(cacheDir, "Musical-transfer.zip")
                ZipOutputStream(FileOutputStream(outFile)).use { zip ->
                    val apk = File(applicationInfo.sourceDir)
                    addZipFile(zip, apk, "app/Musical.apk")
                    if (songsFile.exists()) addZipFile(zip, songsFile, "library/songs.json")
                    musicDir.listFiles()?.filter { it.isFile }?.forEach {
                        addZipFile(zip, it, "library/music/${it.name}")
                    }
                    val info = """{"app":"Musical","format":1,"note":"Install the APK, then import or keep the library files from this package."}"""
                    zip.putNextEntry(ZipEntry("transfer-info.json"))
                    zip.write(info.toByteArray())
                    zip.closeEntry()
                }
                runOnUiThread {
                    val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", outFile)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/zip"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(intent, "انتقال Musical"))
                }
            } catch (e: Exception) {
                runOnUiThread { toast("ساخت بسته انتقال ناموفق بود: ${e.message}") }
            }
        }
    }

    private fun addZipFile(zip: ZipOutputStream, file: File, name: String) {
        zip.putNextEntry(ZipEntry(name))
        file.inputStream().use { it.copyTo(zip) }
        zip.closeEntry()
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    override fun onDestroy() {
        player?.release()
        player = null
        io.shutdown()
        super.onDestroy()
    }
}
