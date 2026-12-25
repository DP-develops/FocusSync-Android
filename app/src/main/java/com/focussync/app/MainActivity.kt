package com.focussync.app

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import okhttp3.*
import org.json.JSONObject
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
    private var elapsedSec = 0
    private var currentRound = 1
    private var totalRounds = 4
    private var isFullscreen = false

    private lateinit var tvStatus: TextView
    private lateinit var tvTask: TextView
    private lateinit var tvTimer: TextView
    private lateinit var tvPhase: TextView
    private lateinit var btnPlay: Button
    private lateinit var controlsBar: LinearLayout
    private lateinit var topBar: LinearLayout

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

        buildUi()
        connectWs()
        handler.post(tickRunnable)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F1014"))
            setPadding(40, 48, 40, 48)
            gravity = Gravity.CENTER_HORIZONTAL
            setOnClickListener {
                if (isFullscreen) toggleFullscreen()
            }
        }

        // Top Bar
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        tvStatus = TextView(this).apply {
            text = "● Connecting..."
            setTextColor(Color.parseColor("#A1A1AA"))
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnFull = Button(this).apply {
            text = "Fullscreen"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#23252F"))
            setOnClickListener { toggleFullscreen() }
        }

        topBar.addView(tvStatus)
        topBar.addView(btnFull)
        root.addView(topBar)

        // Spacer
        root.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        })

        // Task Pill
        tvTask = TextView(this).apply {
            text = task
            setTextColor(Color.WHITE)
            textSize = 16f
            setPadding(36, 16, 36, 16)
            setBackgroundColor(Color.parseColor("#1D1F28"))
        }
        root.addView(tvTask)

        // Big Timer
        tvTimer = TextView(this).apply {
            text = "25:00"
            setTextColor(Color.WHITE)
            textSize = 76f
            gravity = Gravity.CENTER
            setPadding(0, 32, 0, 8)
            fontFeatureSettings = "tnum"
        }
        root.addView(tvTimer)

        tvPhase = TextView(this).apply {
            text = "Focus · 1/4"
            setTextColor(Color.parseColor("#A1A1AA"))
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 40)
        }
        root.addView(tvPhase)

        // Controls
        controlsBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val btnReset = Button(this).apply {
            text = "Reset"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#23252F"))
            setOnClickListener { sendAction("reset") }
        }

        btnPlay = Button(this).apply {
            text = "Start"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#EF7C6D"))
            setPadding(48, 24, 48, 24)
            setOnClickListener {
                sendAction(if (status == "running") "pause" else "start")
            }
        }

        val btnSkip = Button(this).apply {
            text = "Skip"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#23252F"))
            setOnClickListener { sendAction("skip") }
        }

        controlsBar.addView(btnReset)
        controlsBar.addView(btnPlay)
        controlsBar.addView(btnSkip)
        root.addView(controlsBar)

        // Bottom Utility Buttons
        root.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        })

        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val btnBlockList = Button(this).apply {
            text = "Blocked Apps"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1D1F28"))
            setOnClickListener { openBlockedAppsDialog() }
        }

        val btnIp = Button(this).apply {
            text = "PC IP"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1D1F28"))
            setOnClickListener { openIpDialog() }
        }

        bottomRow.addView(btnBlockList)
        bottomRow.addView(btnIp)
        root.addView(bottomRow)

        setContentView(root)
    }

    private fun toggleFullscreen() {
        isFullscreen = !isFullscreen
        topBar.visibility = if (isFullscreen) View.GONE else View.VISIBLE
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
                    tvStatus.text = "● Synced · $serverIp"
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
                        elapsedSec = obj.optInt("elapsed_sec", 0)
                        endTimeSec = obj.optDouble("end_time", 0.0)
                        startTimeSec = obj.optDouble("start_time", 0.0)
                        currentRound = obj.optInt("current_round", 1)
                        totalRounds = obj.optInt("rounds", 4)

                        runOnUiThread {
                            tvTask.text = task
                            btnPlay.text = if (status == "running") "Pause" else "Start"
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
                } catch (_: Exception) {}
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = scheduleReconnect()
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = scheduleReconnect()
        })
    }

    private fun scheduleReconnect() {
        runOnUiThread {
            tvStatus.text = "● Offline — retrying..."
            tvStatus.setTextColor(Color.parseColor("#F87171"))
        }
        handler.postDelayed({ connectWs() }, 2000)
    }

    private fun sendAction(action: String) {
        val obj = JSONObject().put("action", action)
        ws?.send(obj.toString())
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

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(tickRunnable)
        ws?.cancel()
    }
}