package com.focussync.app

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    private var ws: WebSocket? = null
    private val handler = Handler(Looper.getMainLooper())

    private var serverIp = "192.168.1.200:8000"
    private var status = "idle"
    private var appMode = "pomodoro"
    private var phase = "focus"
    private var task = "Focus Session"
    private var endTimeSec = 0.0
    private var startTimeSec = 0.0
    private var remainingSec = 1500
    private var durationSec = 1500
    private var elapsedSec = 0
    private var currentRound = 1
    private var totalRounds = 4
    private var isFullscreen = false
    private var activeTab = "Focus"
    private var accentColor = Color.parseColor("#EF7C6D")

    private var mediaPlayer: MediaPlayer? = null
    private var isMusicPlaying = false

    private lateinit var ivWallpaper: ImageView
    private lateinit var topBar: LinearLayout
    private lateinit var centerSection: LinearLayout
    private lateinit var bottomNavBar: LinearLayout
    private lateinit var tvStatus: TextView
    private lateinit var tvTimer: TextView
    private lateinit var tvPhase: TextView
    private lateinit var ringView: RingProgressView
    private lateinit var btnPlay: FrameLayout
    private lateinit var playIcon: TextView
    private lateinit var navButtons: MutableMap<String, LinearLayout>

    private val pickWallpaperLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            uri ?: return@registerForActivityResult
            saveLocalMedia(uri, "local_bg.jpg")
            applySavedWallpaper()
        }

    private val pickAudioLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            uri ?: return@registerForActivityResult
            val outFile = saveLocalMedia(uri, "local_music.mp3")
            if (outFile != null) {
                playLocalAudio(outFile)
            }
        }

    private val tickRunnable = object : Runnable {
        override fun run() {
            updateTimerText()
            handler.postDelayed(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("focussync", Context.MODE_PRIVATE)
        serverIp = prefs.getString("server_ip", "192.168.1.200:8000") ?: "192.168.1.200:8000"
        accentColor = prefs.getInt("accent_color", Color.parseColor("#EF7C6D"))

        enableEdgeToEdge()
        buildUi()
        applySavedWallpaper()
        connectWs()
        handler.post(tickRunnable)
    }

    private fun enableEdgeToEdge() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        }
    }

    private fun buildUi() {
        navButtons = mutableMapOf()

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#14100E"))
            setOnClickListener {
                if (isFullscreen) toggleFullscreen()
            }
        }

        // Full-bleed wallpaper layer
        ivWallpaper = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        root.addView(ivWallpaper)

        // Subtle warm-dark vignette so glass pills and white digits stay crisp
        val scrim = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#7A1A120E"),
                    Color.parseColor("#5914100E"),
                    Color.parseColor("#B80D0B0A")
                )
            )
        }
        root.addView(scrim)

        // Content stack
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(18), dp(48), dp(18), dp(22))
        }

        // Top floating pill clusters (Settings + Theme on left, Music + Volume on right)
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val leftCluster = makeClusterPill().apply {
            addView(makeClusterIconButton("⚙") { openSettingsSheet() })
            addView(makeClusterDivider())
            addView(makeClusterIconButton("✎") { openThemeSheet() })
        }

        tvStatus = TextView(this).apply {
            text = "● Connecting"
            setTextColor(Color.parseColor("#D4D4D8"))
            textSize = 11f
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(8)
            }
            setOnClickListener { openIpDialog() }
        }

        val rightCluster = makeClusterPill().apply {
            addView(makeClusterIconButton("♪") { toggleAudioPlaybackOrPick() })
            addView(makeClusterDivider())
            addView(makeClusterIconButton("🔊") { openVolumeDialog() })
        }

        topBar.addView(leftCluster)
        topBar.addView(tvStatus)
        topBar.addView(rightCluster)
        content.addView(topBar)

        // Center section
        centerSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        // Row 1: Chores | + Add task | + Add habit
        val chipRow1 = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(24) }
        }
        val chipRow1Inner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        chipRow1Inner.addView(makeActionChip("⌂  Chores") { showComingSoon("Chores") })
        chipRow1Inner.addView(makeActionChip("+  Add task") { openTaskDialog() })
        chipRow1Inner.addView(makeActionChip("+  Add habit") { showComingSoon("Habits") })
        chipRow1.addView(chipRow1Inner)
        centerSection.addView(chipRow1)

        // Row 2: Block apps
        val blockChip = makeActionChip("✋  Block apps") { openBlockedAppsDialog() }.apply {
            (layoutParams as LinearLayout.MarginLayoutParams).topMargin = dp(10)
        }
        centerSection.addView(blockChip)

        // Ring Timer
        val ringContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(240), dp(240)).apply {
                topMargin = dp(26)
                bottomMargin = dp(22)
            }
        }
        ringView = RingProgressView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setAccentColor(accentColor)
        }
        ringContainer.addView(ringView)

        val ringTextStack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }
        tvTimer = TextView(this).apply {
            text = "25:00"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 52f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            fontFeatureSettings = "tnum"
            gravity = Gravity.CENTER
        }
        tvPhase = TextView(this).apply {
            text = "Focus · 1/4"
            setTextColor(Color.parseColor("#E4E4E7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        }
        ringTextStack.addView(tvTimer)
        ringTextStack.addView(tvPhase)
        ringContainer.addView(ringTextStack)
        centerSection.addView(ringContainer)

        // Transport pill: Reset | Coral Play/Pause | Skip
        val transportPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(40).toFloat()
                setColor(Color.parseColor("#B32B2421"))
                setStroke(dp(1), Color.parseColor("#2EFFFFFF"))
            }
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }

        val btnReset = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(58), dp(58))
            isClickable = true
            isFocusable = true
            background = circleRippleBg(Color.TRANSPARENT)
            addView(TextView(this@MainActivity).apply {
                text = "↺"
                setTextColor(Color.parseColor("#E4E4E7"))
                textSize = 22f
                gravity = Gravity.CENTER
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            })
            setOnClickListener { sendAction("reset") }
        }

        btnPlay = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(116), dp(66)).apply {
                marginStart = dp(10)
                marginEnd = dp(10)
            }
            isClickable = true
            isFocusable = true
            background = GradientDrawable().apply {
                cornerRadius = dp(36).toFloat()
                setColor(accentColor)
            }
            playIcon = TextView(this@MainActivity).apply {
                text = "▶"
                setTextColor(Color.WHITE)
                textSize = 22f
                gravity = Gravity.CENTER
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            addView(playIcon)
            setOnClickListener {
                sendAction(if (status == "running") "pause" else "start")
            }
        }

        val btnSkip = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(58), dp(58))
            isClickable = true
            isFocusable = true
            background = circleRippleBg(Color.TRANSPARENT)
            addView(TextView(this@MainActivity).apply {
                text = "⏭"
                setTextColor(Color.parseColor("#E4E4E7"))
                textSize = 20f
                gravity = Gravity.CENTER
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            })
            setOnClickListener { sendAction("skip") }
        }

        transportPill.addView(btnReset)
        transportPill.addView(btnPlay)
        transportPill.addView(btnSkip)
        centerSection.addView(transportPill)

        // Reset All pill
        val resetAllChip = makeActionChip("↺  Reset All") { sendAction("reset_all") }.apply {
            (layoutParams as LinearLayout.MarginLayoutParams).topMargin = dp(16)
        }
        centerSection.addView(resetAllChip)

        content.addView(centerSection)

        // Bottom 5-item navigation bar
        bottomNavBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(70)
            )
            background = GradientDrawable().apply {
                cornerRadius = dp(38).toFloat()
                setColor(Color.parseColor("#CC262220"))
                setStroke(dp(1), Color.parseColor("#24FFFFFF"))
            }
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }

        val tabs = listOf(
            "All" to "❖",
            "Today" to "◫",
            "Focus" to "⏱",
            "Together" to "👥",
            "Profile" to "◔"
        )
        tabs.forEach { (label, icon) ->
            val tabView = makeNavTab(label, icon)
            navButtons[label] = tabView
            bottomNavBar.addView(tabView)
        }
        updateNavSelection()
        content.addView(bottomNavBar)

        root.addView(content)
        setContentView(root)
    }

    private fun makeClusterPill(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(Color.parseColor("#992B2421"))
            setStroke(dp(1), Color.parseColor("#26FFFFFF"))
        }
        setPadding(dp(4), dp(2), dp(4), dp(2))
    }

    private fun makeClusterDivider(): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(1), dp(20))
        setBackgroundColor(Color.parseColor("#2BFFFFFF"))
    }

    private fun makeClusterIconButton(symbol: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = symbol
            setTextColor(Color.parseColor("#F4F4F5"))
            textSize = 15f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(38))
            setOnClickListener { onClick() }
        }

    private fun makeActionChip(label: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            setTextColor(Color.parseColor("#F4F4F5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(Color.parseColor("#9E2B2421"))
                setStroke(dp(1), Color.parseColor("#24FFFFFF"))
            }
            setPadding(dp(18), dp(11), dp(18), dp(11))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
            setOnClickListener { onClick() }
        }

    private fun makeNavTab(label: String, icon: String): LinearLayout {
        val isActive = label == activeTab
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            background = if (isActive) {
                GradientDrawable().apply {
                    cornerRadius = dp(32).toFloat()
                    setColor(Color.parseColor("#38FFFFFF"))
                }
            } else null

            val tvIcon = TextView(this@MainActivity).apply {
                text = icon
                setTextColor(if (isActive) Color.WHITE else Color.parseColor("#C7C2BE"))
                textSize = 18f
                gravity = Gravity.CENTER
            }
            val tvLabel = TextView(this@MainActivity).apply {
                text = label
                setTextColor(if (isActive) Color.WHITE else Color.parseColor("#C7C2BE"))
                textSize = 11f
                gravity = Gravity.CENTER
                if (isActive) typeface = Typeface.DEFAULT_BOLD
            }
            addView(tvIcon)
            addView(tvLabel)
            setOnClickListener {
                activeTab = label
                updateNavSelection()
                if (label != "Focus") {
                    showComingSoon("$label tab")
                }
            }
        }
    }

    private fun updateNavSelection() {
        navButtons.forEach { (label, view) ->
            val isActive = label == activeTab
            view.background = if (isActive) {
                GradientDrawable().apply {
                    cornerRadius = dp(32).toFloat()
                    setColor(Color.parseColor("#38FFFFFF"))
                }
            } else null
            for (i in 0 until view.childCount) {
                val child = view.getChildAt(i)
                if (child is TextView) {
                    child.setTextColor(if (isActive) Color.WHITE else Color.parseColor("#C7C2BE"))
                }
            }
        }
    }

    private fun circleRippleBg(colorInt: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(colorInt)
    }

    private fun openSettingsSheet() {
        val options = arrayOf(
            "Windows Hub IP ($serverIp)",
            if (isFullscreen) "Exit Fullscreen" else "Enter Fullscreen",
            "Mode: ${if (appMode == "pomodoro") "Switch to Stopwatch" else "Switch to Pomodoro"}"
        )
        AlertDialog.Builder(this)
            .setTitle("FocusSync Settings")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> openIpDialog()
                    1 -> toggleFullscreen()
                    2 -> sendAction(
                        if (appMode == "pomodoro") """{"action":"set_mode","app_mode":"stopwatch"}"""
                        else """{"action":"set_mode","app_mode":"pomodoro"}"""
                    )
                }
            }
            .show()
    }

    private fun openThemeSheet() {
        val options = arrayOf(
            "Pick Wallpaper from Phone",
            "Use Default Sunset Gradient",
            "Coral Accent (#EF7C6D)",
            "Amber Accent (#E59A59)",
            "Sky Accent (#6EA8FE)"
        )
        AlertDialog.Builder(this)
            .setTitle("Wallpaper & Accent")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> pickWallpaperLauncher.launch("image/*")
                    1 -> {
                        File(filesDir, "local_bg.jpg").delete()
                        applySavedWallpaper()
                    }
                    2 -> saveAccent(Color.parseColor("#EF7C6D"))
                    3 -> saveAccent(Color.parseColor("#E59A59"))
                    4 -> saveAccent(Color.parseColor("#6EA8FE"))
                }
            }
            .show()
    }

    private fun saveAccent(colorInt: Int) {
        accentColor = colorInt
        getSharedPreferences("focussync", Context.MODE_PRIVATE)
            .edit().putInt("accent_color", colorInt).apply()
        ringView.setAccentColor(colorInt)
        btnPlay.background = GradientDrawable().apply {
            cornerRadius = dp(36).toFloat()
            setColor(colorInt)
        }
    }

    private fun toggleAudioPlaybackOrPick() {
        val localFile = File(filesDir, "local_music.mp3")
        if (localFile.exists()) {
            if (isMusicPlaying) {
                mediaPlayer?.pause()
                isMusicPlaying = false
                Toast.makeText(this, "Paused local audio", Toast.LENGTH_SHORT).show()
            } else {
                playLocalAudio(localFile)
            }
        } else {
            pickAudioLauncher.launch("audio/*")
        }
    }

    private fun playLocalAudio(file: File) {
        try {
            mediaPlayer?.release()
            mediaPlayer = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                isLooping = true
                prepare()
                start()
            }
            isMusicPlaying = true
            Toast.makeText(this, "Playing focus audio", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(this, "Unable to play audio file", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openVolumeDialog() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val levels = (0..max).map { "$it / $max" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Media Volume")
            .setItems(levels) { _, idx ->
                am.setStreamVolume(AudioManager.STREAM_MUSIC, idx, 0)
            }
            .setNeutralButton("Choose Audio File") { _, _ ->
                pickAudioLauncher.launch("audio/*")
            }
            .show()
    }

    private fun saveLocalMedia(uri: Uri, filename: String): File? {
        return try {
            val dest = File(filesDir, filename)
            contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
            dest
        } catch (_: Exception) {
            null
        }
    }

    private fun applySavedWallpaper() {
        val localBg = File(filesDir, "local_bg.jpg")
        if (localBg.exists()) {
            val bmp = BitmapFactory.decodeFile(localBg.absolutePath)
            if (bmp != null) {
                ivWallpaper.setImageBitmap(bmp)
                return
            }
        }
        val fallback = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Color.parseColor("#5C3A28"),
                Color.parseColor("#3B241A"),
                Color.parseColor("#181311")
            )
        )
        ivWallpaper.setImageDrawable(fallback)
    }

    private fun openTaskDialog() {
        val input = EditText(this).apply { setText(task) }
        AlertDialog.Builder(this)
            .setTitle("Focus Task")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val newTask = input.text.toString().trim().ifEmpty { "Focus Session" }
                task = newTask
                ws?.send(JSONObject().put("action", "set_task").put("task", newTask).toString())
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showComingSoon(feature: String) {
        Toast.makeText(this, "$feature UI ready — connect backend next", Toast.LENGTH_SHORT).show()
    }

    private fun toggleFullscreen() {
        isFullscreen = !isFullscreen
        val vis = if (isFullscreen) View.GONE else View.VISIBLE
        topBar.visibility = vis
        bottomNavBar.visibility = vis
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let {
                if (isFullscreen) {
                    it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                    it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                } else {
                    it.show(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                }
            }
        }
    }

    private fun connectWs() {
        ws?.cancel()
        val req = Request.Builder().url("ws://$serverIp/ws").build()
        ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                runOnUiThread {
                    tvStatus.text = "● Synced"
                    tvStatus.setTextColor(Color.parseColor("#4ADE80"))
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val obj = JSONObject(text)
                    if (obj.optString("type") == "state") {
                        status = obj.optString("status", "idle")
                        appMode = obj.optString("app_mode", "pomodoro")
                        phase = obj.optString("phase", "focus")
                        task = obj.optString("task", "Focus Session")
                        remainingSec = obj.optInt("remaining_sec", 1500)
                        durationSec = obj.optInt("duration_sec", 1500).coerceAtLeast(1)
                        elapsedSec = obj.optInt("elapsed_sec", 0)
                        endTimeSec = obj.optDouble("end_time", 0.0)
                        startTimeSec = obj.optDouble("start_time", 0.0)
                        currentRound = obj.optInt("current_round", 1)
                        totalRounds = obj.optInt("rounds", 4)

                        runOnUiThread {
                            playIcon.text = if (status == "running") "⏸" else "▶"
                            tvPhase.text = if (appMode == "stopwatch") "Stopwatch" else {
                                val p = when (phase) {
                                    "short_break" -> "Short Break"
                                    "long_break" -> "Long Break"
                                    else -> "Focus"
                                }
                                "$p · $currentRound/$totalRounds"
                            }
                            syncBlockerService()
                        }
                    }
                } catch (_: Exception) {
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = scheduleReconnect()
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = scheduleReconnect()
        })
    }

    private fun scheduleReconnect() {
        runOnUiThread {
            tvStatus.text = "● Offline"
            tvStatus.setTextColor(Color.parseColor("#F87171"))
        }
        handler.postDelayed({ connectWs() }, 2000)
    }

    private fun sendAction(rawOrAction: String) {
        if (rawOrAction.trim().startsWith("{")) {
            ws?.send(rawOrAction)
        } else {
            ws?.send(JSONObject().put("action", rawOrAction).toString())
        }
    }

    private fun updateTimerText() {
        val now = System.currentTimeMillis() / 1000.0
        val sec = if (appMode == "pomodoro") {
            if (status == "running" && endTimeSec > 0) (endTimeSec - now).toInt().coerceAtLeast(0) else remainingSec
        } else {
            if (status == "running" && startTimeSec > 0) (now - startTimeSec).toInt().coerceAtLeast(0) else elapsedSec
        }
        val m = sec / 60
        val s = sec % 60
        tvTimer.text = String.format("%02d:%02d", m, s)

        val progress = if (appMode == "pomodoro") {
            1f - (sec.toFloat() / durationSec.toFloat())
        } else {
            (sec % 60) / 60f
        }
        ringView.setProgress(progress)
    }

    private fun syncBlockerService() {
        val shouldBlock = status == "running" && (phase == "focus" || appMode == "stopwatch")
        val prefs = getSharedPreferences("focussync", Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean("block_active", shouldBlock)
            .putString("active_task", task)
            .apply()

        val intent = Intent(this, BlockerService::class.java)
        if (shouldBlock && hasUsagePermission() && Settings.canDrawOverlays(this)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
        } else {
            stopService(intent)
        }
    }

    private fun hasUsagePermission(): Boolean {
        val appOps = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun openBlockedAppsDialog() {
        if (!hasUsagePermission()) {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            Toast.makeText(this, "Enable Usage Access for FocusSync", Toast.LENGTH_LONG).show()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            Toast.makeText(this, "Enable Display Over Other Apps for FocusSync", Toast.LENGTH_LONG).show()
            return
        }

        val pm = packageManager
        val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter { pm.getLaunchIntentForPackage(it.packageName) != null && it.packageName != packageName }
            .sortedBy { pm.getApplicationLabel(it).toString() }

        val prefs = getSharedPreferences("focussync", Context.MODE_PRIVATE)
        val saved = prefs.getStringSet("blocked_pkgs", emptySet())?.toMutableSet() ?: mutableSetOf()
        val names = apps.map { pm.getApplicationLabel(it).toString() }.toTypedArray()
        val checked = apps.map { saved.contains(it.packageName) }.toBooleanArray()

        AlertDialog.Builder(this)
            .setTitle("Select Apps to Block")
            .setMultiChoiceItems(names, checked) { _, idx, isChecked ->
                val pkg = apps[idx].packageName
                if (isChecked) saved.add(pkg) else saved.remove(pkg)
            }
            .setPositiveButton("Save") { _, _ ->
                prefs.edit().putStringSet("blocked_pkgs", saved).apply()
                Toast.makeText(this, "Saved ${saved.size} blocked apps", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openIpDialog() {
        val input = EditText(this).apply { setText(serverIp) }
        AlertDialog.Builder(this)
            .setTitle("Windows Hub IP:Port")
            .setView(input)
            .setPositiveButton("Connect") { _, _ ->
                serverIp = input.text.toString().trim()
                getSharedPreferences("focussync", Context.MODE_PRIVATE)
                    .edit().putString("server_ip", serverIp).apply()
                connectWs()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(tickRunnable)
        ws?.cancel()
        mediaPlayer?.release()
        mediaPlayer = null
    }
}