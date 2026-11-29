package com.getgua.screensharing

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Pembaca aliran MJPEG (multipart/x-mixed-replace) dari GET /stream
 * satu layar virtual — satu thread per stream, frame dikirim ke UI.
 *
 * Format aliran (dari Getgua virtual):
 *   --frame\r\n
 *   Content-Type: image/jpeg\r\n
 *   Content-Length: N\r\n
 *   \r\n
 *   <N byte JPEG>\r\n
 *   --frame\r\n ...
 *
 * Stream berakhir (onEnd) bila: sesi kedaluwarsa (server menutup
 * koneksi sesudah batas menit), sharing dimatikan, atau klien putus.
 * HANYA LIHAT — reader ini tidak pernah mengirim sentuhan/klik.
 *
 * v1.1.0: tiap frame di-upscale 4x (ApiClient.upscale4x) sebelum
 * dikirim ke UI — virtual 480x854 -> 1920x3416.
 */
class MjpegReader(private val url: String) {

    /** Dipanggil di thread UI untuk tiap frame JPEG yang berhasil di-decode. */
    var onFrame: ((Bitmap) -> Unit)? = null

    /** Dipanggil di thread UI saat stream berakhir (apa pun penyebabnya). */
    var onEnd: (() -> Unit)? = null

    @Volatile
    var running = false
        private set

    private var thread: Thread? = null
    private var conn: HttpURLConnection? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    fun start() {
        if (running) return
        running = true
        thread = Thread({
            var input: BufferedInputStream? = null
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                conn = c
                c.requestMethod = "GET"
                c.connectTimeout = 10_000
                c.readTimeout = 0 // stream panjang — tanpa timeout baca
                c.connect()
                if (c.responseCode != 200) {
                    Log.w(TAG, "stream $url balas ${c.responseCode}")
                    return@Thread
                }
                input = BufferedInputStream(c.inputStream)
                while (running) {
                    // Cari boundary "--frame".
                    var found = false
                    while (running) {
                        val line = readLine(input) ?: break
                        if (line.startsWith("--frame")) {
                            found = true
                            break
                        }
                    }
                    if (!found) break
                    // Baca header sampai baris kosong; cari Content-Length.
                    var length = -1
                    while (running) {
                        val line = readLine(input) ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Content-Length:", ignoreCase = true)) {
                            length = line.substringAfter(":").trim().toIntOrNull() ?: -1
                        }
                    }
                    if (length <= 0) continue
                    // Baca tepat `length` byte JPEG.
                    val jpeg = ByteArray(length)
                    var read = 0
                    while (read < length) {
                        val n = input.read(jpeg, read, length - read)
                        if (n == -1) break
                        read += n
                    }
                    if (read != length) break
                    val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                    if (bmp != null) {
                        // Resolusi 4x (v1.1.0).
                        val big = ApiClient.upscale4x(bmp)
                        if (big !== bmp) bmp.recycle()
                        mainHandler.post { onFrame?.invoke(big) }
                    }
                }
            } catch (e: Exception) {
                if (running) Log.w(TAG, "stream $url putus: ${e.message}")
            } finally {
                running = false
                try {
                    input?.close()
                } catch (_: Exception) {
                }
                try {
                    conn?.disconnect()
                } catch (_: Exception) {
                }
                mainHandler.post { onEnd?.invoke() }
            }
        }, "mjpeg-$url").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
        try {
            conn?.disconnect()
        } catch (_: Exception) {
        }
        thread?.interrupt()
    }

    /** Baca satu baris ASCII (tanpa \r / \n). null bila stream habis. */
    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString()
    }

    companion object {
        private const val TAG = "MjpegReader"
    }
}
