package com.habib.musical

import android.app.Activity
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.VideoView

class MainActivity : Activity() {
    private var player: MediaPlayer? = null
    private lateinit var root: LinearLayout
    private val songs = listOf(
        Song("نمونه آهنگ اول", "خواننده نمونه", "song_one"),
        Song("نمونه آهنگ دوم", "خواننده نمونه", "song_two")
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_FULLSCREEN,
            WindowManager.LayoutParams.FLAG_FULLSCREEN
        )
        showIntro()
    }

    private fun showIntro() {
        val videoId = resources.getIdentifier("intro", "raw", packageName)
        if (videoId == 0) {
            showMusicHome()
            return
        }
        val video = VideoView(this)
        video.setVideoURI(Uri.parse("android.resource://$packageName/$videoId"))
        setContentView(video)
        video.setOnCompletionListener { showMusicHome() }
        video.setOnErrorListener { _, _, _ -> showMusicHome(); true }
        video.start()
    }

    private fun showMusicHome() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(24, 32, 24, 24)
            setBackgroundColor(0xFFF7F7F7.toInt())
        }
        root.addView(TextView(this).apply {
            text = "موزیکال"
            textSize = 28f
            gravity = Gravity.CENTER
            setTextColor(0xFF202020.toInt())
        }, matchWrap())
        root.addView(TextView(this).apply {
            text = "موسیقی‌های آفلاین"
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 24)
        }, matchWrap())

        songs.forEachIndexed { index, song ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(12, 12, 12, 12)
                setBackgroundColor(0xFFFFFFFF.toInt())
            }
            item.addView(TextView(this).apply {
                text = "${song.title}\n${song.artist}"
                textSize = 16f
                setTextColor(0xFF222222.toInt())
            }, LinearLayout.LayoutParams(0, -2, 1f))
            item.addView(Button(this).apply {
                text = "پخش"
                setOnClickListener { playSong(index) }
            }, wrapWrap())
            root.addView(item, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = 12
            })
        }
        root.addView(Button(this).apply {
            text = "توقف"
            setOnClickListener {
                player?.pause()
                root.findViewWithTag<TextView>("now_playing")?.text = "پخش متوقف شد"
            }
        }, wrapWrap())
        root.addView(TextView(this).apply {
            tag = "now_playing"
            text = "آهنگی انتخاب نشده است"
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 20, 0, 0)
        }, matchWrap())
        setContentView(root)
    }

    private fun playSong(index: Int) {
        val id = resources.getIdentifier(songs[index].resourceName, "raw", packageName)
        if (id == 0) {
            root.findViewWithTag<TextView>("now_playing")?.text =
                "فایل ${songs[index].resourceName}.mp3 پیدا نشد"
            return
        }
        player?.release()
        player = MediaPlayer.create(this, id)
        player?.start()
        root.findViewWithTag<TextView>("now_playing")?.text =
            "در حال پخش: ${songs[index].title}"
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }

    private fun matchWrap() = LinearLayout.LayoutParams(-1, -2)
    private fun wrapWrap() = LinearLayout.LayoutParams(-2, -2)
    data class Song(val title: String, val artist: String, val resourceName: String)
}
