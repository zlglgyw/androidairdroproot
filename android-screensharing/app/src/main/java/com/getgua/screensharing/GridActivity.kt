package com.getgua.screensharing

import android.app.Activity
import android.graphics.Bitmap
import android.os.Bundle
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * "Lihat semua layar" — grid 8 layar sekaligus (hanya LIHAT).
 *
 * Tiap layar yang ON dibuka sesinya (default 5 menit) + aliran MJPEG-nya
 * sendiri. Menutup halaman ini menghentikan semua sesi. Sesi berhenti
 * sendiri sesudah batas menit walau masih ditonton (aturan Pak 20:15 WIB).
 */
class GridActivity : Activity() {

    /** Satu sel grid: label + gambar + reader-nya. */
    private data class Cell(
        val label: TextView,
        val image: ImageView,
        var reader: MjpegReader? = null,
        var started: Boolean = false,
    )

    private val cells = ArrayList<Cell>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 16)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        val tvTitle = TextView(this).apply {
            text = "Lihat semua layar"
            textSize = 24f
        }
        root.addView(tvTitle)

        // 4 baris x 2 kolom.
        for (row in 0 until 4) {
            val rowLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
            for (col in 0 until 2) {
                val n = row * 2 + col + 1
                val cellLayout = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
                    )
                    setPadding(8, 8, 8, 8)
                }
                val label = TextView(this).apply {
                    text = "Layar $n — …"
                }
                val image = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    adjustViewBounds = true
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        300,
                    )
                }
                cellLayout.addView(label)
                cellLayout.addView(image)
                rowLayout.addView(cellLayout)
                cells.add(Cell(label, image))
            }
            root.addView(rowLayout)
        }
        setContentView(root)
        startAll()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopAll()
    }

    /** Mulai sesi + aliran untuk tiap layar yang ON. */
    private fun startAll() {
        thread(isDaemon = true) {
            val ip = ApiClient.serverIp(this)
            val power = ApiClient.getJson(
                "http://$ip:${ApiClient.CLIENT_PORT}/virt/power",
            )
            val onScreens = HashSet<Int>()
            val screens = power?.optJSONArray("screens")
            if (screens != null) {
                for (i in 0 until screens.length()) {
                    val s = screens.optJSONObject(i) ?: continue
                    if (s.optBoolean("on")) onScreens.add(s.optInt("screen"))
                }
            }
            for (n in 1..8) {
                val cell = cells.getOrNull(n - 1) ?: continue
                if (!onScreens.contains(n)) {
                    runOnUiThread { cell.label.text = "Layar $n — OFF" }
                    continue
                }
                val port = ApiClient.screenPort(n)
                val started = ApiClient.postJson(
                    "http://$ip:$port/stream/start",
                    JSONObject().put("minutes", DetailActivity.DEFAULT_MINUTES),
                )
                val ok = started?.optBoolean("ok") == true &&
                    started.optBoolean("streaming") &&
                    started.optString("error").isEmpty()
                if (!ok) {
                    runOnUiThread { cell.label.text = "Layar $n — gagal" }
                    continue
                }
                cell.started = true
                runOnUiThread { cell.label.text = "Layar $n — menonton" }
                val r = MjpegReader("http://$ip:$port/stream")
                r.onFrame = { bmp: Bitmap -> cell.image.setImageBitmap(bmp) }
                r.onEnd = {
                    runOnUiThread { cell.label.text = "Layar $n — sesi berakhir" }
                }
                cell.reader = r
                r.start()
            }
        }
    }

    /** Hentikan semua aliran + akhiri semua sesi yang dibuka halaman ini. */
    private fun stopAll() {
        val ip = ApiClient.serverIp(this)
        for ((i, cell) in cells.withIndex()) {
            val n = i + 1
            cell.reader?.stop()
            cell.reader = null
            if (cell.started) {
                cell.started = false
                thread(isDaemon = true) {
                    ApiClient.postJson(
                        "http://$ip:${ApiClient.screenPort(n)}/stream/stop",
                    )
                }
            }
        }
    }
}
