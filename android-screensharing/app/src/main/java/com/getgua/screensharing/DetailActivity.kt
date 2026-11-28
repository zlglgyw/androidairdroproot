package com.getgua.screensharing

import android.app.Activity
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * Detail satu layar (mockup Pak 28 Nov 2026):
 * - "Layar virtual N"
 * - STATUS: Hidupkan / matikan (untuk MELIHAT layar / mematikan layar)
 * - Custom: (masukan angka satuan menit) hidupkan / matikan
 * - Tampilan layar (screen sharing) — aliran MJPEG, hanya LIHAT.
 *
 * Satu sesi maks 5 menit (default, bisa dicustom 1..60) — berhenti
 * sendiri walau masih ditonton (aturan Pak 20:15 WIB). Menutup halaman
 * ini juga menghentikan sesi.
 */
class DetailActivity : Activity() {

    companion object {
        const val EXTRA_SCREEN = "screen"
        const val DEFAULT_MINUTES = 5
    }

    private var screen = 1
    private lateinit var tvTitle: TextView
    private lateinit var btnStatus: Button
    private lateinit var etMinutes: EditText
    private lateinit var btnCustom: Button
    private lateinit var tvState: TextView
    private lateinit var ivScreen: ImageView

    private var reader: MjpegReader? = null
    private var watching = false
    private var currentMinutes = DEFAULT_MINUTES

    private val handler = Handler(Looper.getMainLooper())
    private val statusRunnable = object : Runnable {
        override fun run() {
            refreshStreamStatus()
            handler.postDelayed(this, 5000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        screen = intent.getIntExtra(EXTRA_SCREEN, 1)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        tvTitle = TextView(this).apply {
            text = "Layar virtual $screen"
            textSize = 24f
        }
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        val tvStatusLabel = TextView(this).apply {
            text = "STATUS: "
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        btnStatus = Button(this).apply {
            text = "Hidupkan"
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
            )
            setOnClickListener {
                if (watching) stopWatching() else startWatching(DEFAULT_MINUTES)
            }
        }
        statusRow.addView(tvStatusLabel)
        statusRow.addView(btnStatus)

        val customRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        val tvCustomLabel = TextView(this).apply {
            text = "Custom (menit): "
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        etMinutes = EditText(this).apply {
            setText(DEFAULT_MINUTES.toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
            )
        }
        btnCustom = Button(this).apply {
            text = "Hidupkan"
            setOnClickListener {
                if (watching) {
                    stopWatching()
                    return@setOnClickListener
                }
                val mins = etMinutes.text.toString().toIntOrNull() ?: DEFAULT_MINUTES
                startWatching(mins)
            }
        }
        customRow.addView(tvCustomLabel)
        customRow.addView(etMinutes)
        customRow.addView(btnCustom)

        tvState = TextView(this).apply {
            text = "Tidak menonton"
        }
        ivScreen = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                640,
            )
        }
        val tvHint = TextView(this).apply {
            text = "Tampilan layar (screen sharing) — hanya lihat, tidak bisa disentuh."
        }

        root.addView(tvTitle)
        root.addView(statusRow)
        root.addView(customRow)
        root.addView(tvState)
        root.addView(ivScreen)
        root.addView(tvHint)
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        handler.postDelayed(statusRunnable, 5000)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(statusRunnable)
    }

    override fun onDestroy() {
        super.onDestroy()
        stopWatching()
    }

    /** Mulai sesi menonton (durasi menit) + aliran MJPEG. */
    private fun startWatching(minutes: Int) {
        val mins = minutes.coerceIn(1, 60)
        currentMinutes = mins
        tvState.text = "Memulai sesi ($mins mnt)…"
        thread(isDaemon = true) {
            val ip = ApiClient.serverIp(this)
            val port = ApiClient.screenPort(screen)
            val started = ApiClient.postJson(
                "http://$ip:$port/stream/start",
                JSONObject().put("minutes", mins),
            )
            val ok = started?.optBoolean("ok") == true &&
                started.optBoolean("streaming") &&
                started.optString("error").isEmpty()
            runOnUiThread {
                if (!ok) {
                    val err = started?.optString("error") ?: "tidak terjangkau"
                    tvState.text = "Tidak bisa menonton: $err"
                    Toast.makeText(this, "Gagal mulai sesi: $err", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                watching = true
                btnStatus.text = "Matikan"
                btnCustom.text = "Matikan"
                tvState.text = "Menonton — sisa ~$mins mnt"
                val r = MjpegReader("http://$ip:$port/stream")
                r.onFrame = { bmp: Bitmap -> ivScreen.setImageBitmap(bmp) }
                r.onEnd = {
                    if (watching) {
                        watching = false
                        btnStatus.text = "Hidupkan"
                        btnCustom.text = "Hidupkan"
                        tvState.text = "Sesi berakhir"
                        Toast.makeText(this, "Sesi menonton berakhir", Toast.LENGTH_SHORT).show()
                    }
                }
                reader = r
                r.start()
            }
        }
    }

    /** Hentikan aliran + akhiri sesi di server. */
    private fun stopWatching() {
        if (!watching && reader == null) return
        watching = false
        btnStatus.text = "Hidupkan"
        btnCustom.text = "Hidupkan"
        tvState.text = "Tidak menonton"
        reader?.stop()
        reader = null
        thread(isDaemon = true) {
            val ip = ApiClient.serverIp(this)
            ApiClient.postJson(
                "http://$ip:${ApiClient.screenPort(screen)}/stream/stop",
            )
        }
    }

    /** Perbarui sisa waktu sesi (tiap 5 dtk, selama menonton). */
    private fun refreshStreamStatus() {
        if (!watching) return
        thread(isDaemon = true) {
            val ip = ApiClient.serverIp(this)
            val st = ApiClient.getJson(
                "http://$ip:${ApiClient.screenPort(screen)}/stream/status",
            )
            runOnUiThread {
                if (st == null) return@runOnUiThread
                if (st.optBoolean("streaming")) {
                    val rem = st.optInt("remainingSeconds")
                    tvState.text = "Menonton — sisa ${rem / 60} mnt ${rem % 60} dtk"
                } else if (watching) {
                    watching = false
                    btnStatus.text = "Hidupkan"
                    btnCustom.text = "Hidupkan"
                    tvState.text = "Sesi berakhir"
                }
            }
        }
    }
}
