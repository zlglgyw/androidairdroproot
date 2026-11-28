package com.getgua.client

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.getgua.virtscreen.ScreensService
import kotlin.concurrent.thread

/**
 * UI Getgua virtual v2.0.0 (mockup Pak 28 Nov 2026):
 * - Client: status SAJA (hidup/mati), BUKAN tombol.
 * - Screen sharing: saklar hidup/mati + status sedang bagi layar/tidak.
 * - Virtual aplikasi: 8 kartu layar (port, tombol on/off, display id,
 *   status: idle / lagi kerjain apa / kosong).
 * Pemakaian sehari-hari lewat HTTP, bukan lewat UI ini.
 */
class MainActivity : Activity() {

    private lateinit var tvClient: TextView
    private lateinit var swSharing: Switch
    private lateinit var tvSharingStatus: TextView
    private lateinit var llScreens: LinearLayout
    private lateinit var tvRoot: TextView
    private lateinit var tvA11y: TextView
    private lateinit var tvBattery: TextView

    /** Satu baris kartu per layar (dibangun sekali, diperbarui tiap refresh). */
    private data class ScreenCard(
        val btnPower: Button,
        val tvDisplay: TextView,
        val tvStatus: TextView,
    )

    private val cards = ArrayList<ScreenCard>()

    private val handler = Handler(Looper.getMainLooper())
    private val refreshRunnable = object : Runnable {
        override fun run() {
            refreshStatus()
            handler.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        AppLog.init(this)
        Automation.init(this)

        tvClient = findViewById(R.id.tvClient)
        swSharing = findViewById(R.id.swSharing)
        tvSharingStatus = findViewById(R.id.tvSharingStatus)
        llScreens = findViewById(R.id.llScreens)
        tvRoot = findViewById(R.id.tvRoot)
        tvA11y = findViewById(R.id.tvA11y)
        tvBattery = findViewById(R.id.tvBattery)

        buildScreenCards()

        swSharing.setOnCheckedChangeListener { _, checked ->
            val svc = ScreensService.instance
            if (svc == null) {
                Toast.makeText(this, "Service layar belum jalan", Toast.LENGTH_SHORT).show()
                swSharing.isChecked = false
                return@setOnCheckedChangeListener
            }
            if (svc.sharingEnabled != checked) svc.setSharingEnabled(checked)
            refreshStatus()
        }

        findViewById<Button>(R.id.btnStart).setOnClickListener {
            startForegroundService(Intent(this, ClientService::class.java))
            startForegroundService(ScreensService.startIntent(this))
            refreshStatus()
        }
        findViewById<Button>(R.id.btnStop).setOnClickListener {
            startService(Intent(this, ClientService::class.java).setAction(ClientService.ACTION_STOP))
            startService(Intent(this, ScreensService::class.java).setAction(ScreensService.ACTION_STOP))
            refreshStatus()
        }
        findViewById<Button>(R.id.btnA11y).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<Button>(R.id.btnBattery).setOnClickListener {
            try {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:$packageName")
                    },
                )
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
        findViewById<Button>(R.id.btnRefresh).setOnClickListener { refreshStatus() }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        handler.postDelayed(refreshRunnable, 2000)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refreshRunnable)
    }

    /** Bangun 8 kartu layar sekali (judul + tombol on/off + 2 baris status). */
    private fun buildScreenCards() {
        for (n in 1..8) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 12, 0, 12)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
            val tvTitle = TextView(this).apply {
                text = "Layar $n  port ${8780 + n}"
                textSize = 16f
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
                )
            }
            val btnPower = Button(this).apply {
                text = "NYALAKAN"
                setOnClickListener {
                    val svc = ScreensService.instance
                    if (svc == null) {
                        Toast.makeText(this@MainActivity, "Service layar belum jalan", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    val info = svc.screensInfo().firstOrNull { it.id == n }
                    val turnOn = info?.on != true
                    svc.powerScreen(n, turnOn)
                    refreshStatus()
                }
            }
            row.addView(tvTitle)
            row.addView(btnPower)
            val tvDisplay = TextView(this).apply { text = "Display id: …" }
            val tvStatus = TextView(this).apply { text = "Status layar: …" }
            card.addView(row)
            card.addView(tvDisplay)
            card.addView(tvStatus)
            llScreens.addView(card)
            cards.add(ScreenCard(btnPower, tvDisplay, tvStatus))
        }
    }

    private fun refreshStatus() {
        tvClient.text = "Getgua client: " + if (ClientService.running) "HIDUP (port 8789)" else "MATI"
        tvA11y.text = "Aksesibilitas: " +
            if (GetguaAccessibilityService.isActive()) "AKTIF" else "tidak aktif — aktifkan di Pengaturan > Aksesibilitas"
        tvBattery.text = "Baterai: " + (DeviceInfo.batteryLevel(this)?.let { "$it%" } ?: "…")
        val svc = ScreensService.instance
        swSharing.isChecked = svc?.sharingEnabled ?: true
        tvSharingStatus.text = "Screen sharing: " +
            if (svc?.anyStreaming() == true) "SEDANG BAGI LAYAR" else "tidak bagi layar"
        // Kartu layar.
        val infos = svc?.screensInfo()
        for (n in 1..8) {
            val card = cards.getOrNull(n - 1) ?: continue
            val info = infos?.firstOrNull { it.id == n }
            if (info == null) {
                card.btnPower.text = "NYALAKAN"
                card.tvDisplay.text = "Display id: —"
                card.tvStatus.text = "Status layar: service belum jalan"
                continue
            }
            card.btnPower.text = if (info.on) "MATIKAN" else "NYALAKAN"
            card.tvDisplay.text = "Display id: " + if (info.displayId >= 0) info.displayId.toString() else "—"
            card.tvStatus.text = "Status layar: " + when {
                !info.on -> "OFF"
                info.currentPackage != null -> "${info.screenStatus} — ${info.currentPackage}"
                else -> "idle (kosong)"
            }
        }
        // Root (bisa memanggil `su`) — cek di thread latar.
        tvRoot.text = "Root: memeriksa…"
        thread(isDaemon = true) {
            val rootOk = RootShell.isRootAvailable()
            runOnUiThread {
                tvRoot.text = "Root: " + if (rootOk) "tersedia (uid=0)" else "TIDAK TERSEDIA — izinkan root saat prompt muncul"
            }
        }
    }
}
