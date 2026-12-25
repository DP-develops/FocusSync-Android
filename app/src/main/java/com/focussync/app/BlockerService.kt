package com.focussync.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat

class BlockerService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var overlayView: LinearLayout? = null
    private lateinit var wm: WindowManager

    private val checkLoop = object : Runnable {
        override fun run() {
            val prefs = getSharedPreferences("focussync", Context.MODE_PRIVATE)
            val active = prefs.getBoolean("block_active", false)
            val blocked = prefs.getStringSet("blocked_pkgs", emptySet()) ?: emptySet()
            val task = prefs.getString("active_task", "Focus Session") ?: "Focus Session"

            if (active && blocked.isNotEmpty()) {
                val fg = getForegroundPackage()
                if (fg != null && blocked.contains(fg)) {
                    showOverlay(task)
                } else if (fg != packageName) {
                    hideOverlay()
                }
            } else {
                hideOverlay()
            }
            handler.postDelayed(this, 800)
        }
    }

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        startForegroundNotif()
        handler.post(checkLoop)
    }

    private fun startForegroundNotif() {
        val chId = "focussync_blocker"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(chId, "FocusSync Blocker", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
        val notif = NotificationCompat.Builder(this, chId)
            .setContentTitle("FocusSync Active")
            .setContentText("App blocking is running during your focus session.")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .build()
        startForeground(101, notif)
    }

    private fun getForegroundPackage(): String? {
        val usm = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val end = System.currentTimeMillis()
        val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, end - 5000, end)
        return stats?.maxByOrNull { it.lastTimeUsed }?.packageName
    }

    private fun showOverlay(task: String) {
        if (overlayView != null) return
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#F50F1014"))
            setPadding(64, 64, 64, 64)
        }
        val title = TextView(this).apply {
            text = "Stay Focused"
            setTextColor(Color.WHITE)
            textSize = 32f
            gravity = Gravity.CENTER
        }
        val sub = TextView(this).apply {
            text = task
            setTextColor(Color.parseColor("#EF7C6D"))
            textSize = 18f
            setPadding(0, 16, 0, 48)
        }
        val btnBack = Button(this).apply {
            text = "Back to Home"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#EF7C6D"))
            setOnClickListener {
                hideOverlay()
                val home = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                startActivity(home)
            }
        }
        layout.addView(title)
        layout.addView(sub)
        layout.addView(btnBack)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        overlayView = layout
        try { wm.addView(layout, params) } catch (_: Exception) {}
    }

    private fun hideOverlay() {
        overlayView?.let {
            try { wm.removeView(it) } catch (_: Exception) {}
            overlayView = null
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(checkLoop)
        hideOverlay()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}