package com.getgua.screensharing

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

/**
 * Layar utama penonton "screen sharing" (mockup Pak 28 Nov 2026):
 * - Screen sharing (tombol on/off) — saklar penonton ini sendiri.
 * - Lihat layar 1–8: tombol (bisa diklik) + status on/off (TIDAK bisa
 *   diklik — status dikirim dari Getgua virtual).
 * - Lihat semua layar — grid 8 layar sekaligus.
 * - Lihat layar fisik — CCTV layar fisik HP kerja via :8789/screenshot
 *   (v1.1.0, Pak 29 Nov 2026).
 *
 * Status layar dibaca dari Getgua virtual (:8789 /virt/power) tiap 3 dtk.
 * Status layar fisik dibaca dari :8789 /health (screen_on).
 * HANYA LIHAT — aplikasi ini tidak pernah mengirim sentuhan/klik ke layar.
 * Resolusi tampilan 4x (v1.1.0).
 */
class MainActivity : Activity() {

    private lateinit var swSharing: Switch
    private lateinit var tvServerSharing: TextView
    private lateinit var etIp: EditText
    private lateinit var llScreens: LinearLayout
    private lateinit var tvPhysicalStatus: TextView
    private lateinit var btnPhysical: Button

    /** Satu baris per layar: tombol "Lihat layar N" + status (read-only). */
    private data class ScreenRow(val btnView: Button, val tvStatus: TextView)

    private val rows = ArrayList<ScreenRow>()
    private var viewerOn = true

    private val handler = Handler(Looper.getMainLooper())
    private val refreshRunnable = object : Runnable {
        override fun run() {
            refreshStatus()
            handler.postDelayed(this, 3000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        val tvTitle = TextView(this).apply {
            text = "screen sharing"
            textSize = 24f
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        swSharing = Switch(this).apply {
            text = "Screen sharing (on / off)"
            isChecked = true
            setOnCheckedChangeListener { _, checked ->
                viewerOn = checked
                updateRowsEnabled()
                refreshStatus()
            }
        }
        tvServerSharing = TextView(this).apply {
            text = "Sharing di Getgua virtual: …"
        }
        val ipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        etIp = EditText(this).apply {
            setText(ApiClient.serverIp(this@MainActivity))
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
            )
        }
        val btnSaveIp = Button(this).apply {
            text = "Simpan"
            setOnClickListener {
                val ip = etIp.text.toString().trim()
                if (ip.isEmpty()) {
                    Toast.makeText(this@MainActivity, "IP server kosong", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                ApiClient.saveServerIp(this@MainActivity, ip)
                Toast.makeText(this@MainActivity, "Server: $ip", Toast.LENGTH_SHORT).show()
                refreshStatus()
            }
        }
        ipRow.addView(etIp)
        ipRow.addView(btnSaveIp)

        llScreens = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        for (n in 1..8) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
            val btnView = Button(this).apply {
                text = "Lihat layar $n"
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
                )
                setOnClickListener {
                    if (!viewerOn) {
                        Toast.makeText(
                            this@MainActivity,
                            "Screen sharing mati — nyalakan dulu",
                            Toast.LENGTH_SHORT,
                        ).show()
                        return@setOnClickListener
                    }
                    startActivity(
                        Intent(this@MainActivity, DetailActivity::class.java)
                            .putExtra(DetailActivity.EXTRA_SCREEN, n),
                    )
                }
            }
            val tvStatus = TextView(this).apply {
                text = "status: …"
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
            row.addView(btnView)
            row.addView(tvStatus)
            llScreens.addView(row)
            rows.add(ScreenRow(btnView, tvStatus))
        }
        val btnAll = Button(this).apply {
            text = "Lihat semua layar"
            setOnClickListener {
                if (!viewerOn) {
                    Toast.makeText(
                        this@MainActivity,
                        "Screen sharing mati — nyalakan dulu",
                        Toast.LENGTH_SHORT,
                    ).show()
                    return@setOnClickListener
                }
                startActivity(Intent(this@MainActivity, GridActivity::class.java))
            }
        }

        // v1.1.0 — LIHAT LAYAR FISIK (CCTV, via :8789/screenshot).
        val physicalRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        btnPhysical = Button(this).apply {
            text = "Lihat layar fisik"
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
            )
            setOnClickListener {
                if (!viewerOn) {
                    Toast.makeText(
                        this@MainActivity,
                        "Screen sharing mati — nyalakan dulu",
                        Toast.LENGTH_SHORT,
                    ).show()
                    return@setOnClickListener
                }
                startActivity(
                    Intent(this@MainActivity, DetailActivity::class.java)
                        .putExtra(DetailActivity.EXTRA_SCREEN, ApiClient.PHYSICAL_SCREEN),
                )
            }
        }
        tvPhysicalStatus = TextView(this).apply {
            text = "status: …"
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        physicalRow.addView(btnPhysical)
        physicalRow.addView(tvPhysicalStatus)

        root.addView(tvTitle)
        root.addView(swSharing)
        root.addView(tvServerSharing)
        root.addView(ipRow)
        root.addView(llScreens)
        root.addView(btnAll)
        root.addView(physicalRow)
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        handler.postDelayed(refreshRunnable, 3000)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refreshRunnable)
    }

    private fun updateRowsEnabled() {
        for (row in rows) row.btnView.isEnabled = viewerOn
        btnPhysical.isEnabled = viewerOn
    }

    /** Baca status 8 layar + sharing + layar fisik dari Getgua virtual (thread latar). */
    private fun refreshStatus() {
        thread(isDaemon = true) {
            val ip = ApiClient.serverIp(this)
            val power = ApiClient.getJson(
                "http://$ip:${ApiClient.CLIENT_PORT}/virt/power",
            )
            val sharing = ApiClient.getJson(
                "http://$ip:${ApiClient.CLIENT_PORT}/sharing",
            )
            val health = ApiClient.getJson(
                "http://$ip:${ApiClient.CLIENT_PORT}/health",
            )
            runOnUiThread {
                tvServerSharing.text = "Sharing di Getgua virtual: " +
                    when (sharing?.optBoolean("sharing")) {
                        true -> "HIDUP"
                        false -> "MATI"
                        null -> "tidak terjangkau"
                    }
                val screens = power?.optJSONArray("screens")
                for (n in 1..8) {
                    val row = rows.getOrNull(n - 1) ?: continue
                    var on: Boolean? = null
                    if (screens != null) {
                        for (i in 0 until screens.length()) {
                            val s = screens.optJSONObject(i) ?: continue
                            if (s.optInt("screen") == n) {
                                on = s.optBoolean("on")
                                break
                            }
                        }
                    }
                    row.tvStatus.text = "status: " + when (on) {
                        true -> "on"
                        false -> "off"
                        null -> "?"
                    }
                }
                // Layar fisik: screen_on dari /health (:8789).
                val physicalOn: Boolean? = health?.let {
                    if (it.has("screen_on")) it.optBoolean("screen_on") else null
                }
                tvPhysicalStatus.text = "status: " + when (physicalOn) {
                    true -> "on"
                    false -> "off"
                    null -> "?"
                }
            }
        }
    }
}
