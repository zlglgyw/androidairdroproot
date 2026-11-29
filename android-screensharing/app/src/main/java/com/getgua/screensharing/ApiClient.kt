package com.getgua.screensharing

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Klien HTTP kecil ke Getgua virtual (com.getgua.layarvirtual).
 * TANPA token — hanya terjangkau dari tailnet privat (Tailscale).
 *
 * Server = HP Infinix (IP Tailscale, default 100.112.198.112).
 * Client :8789 (status layar + sharing + screenshot layar fisik),
 * layar :8781–:8788 (stream).
 *
 * v1.1.0 (29 Nov 2026, perintah Pak):
 * - RESOLUTION_SCALE = 4 — semua frame/screenshot ditampilkan 4x
 *   resolusi aslinya (virtual 480x854 -> 1920x3416).
 *   Jujur: ini upscale bilinear, bukan detail baru — sumbernya
 *   tetap 480x854 (virtual) / 720x1640 (fisik). Gambar jadi
 *   lebih halus saat diperbesar, bukan lebih detail.
 * - getBytes() — untuk GET /screenshot layar fisik (:8789) yang
 *   mengembalikan JPEG mentah, bukan JSON.
 */
object ApiClient {
    private const val TAG = "ApiClient"
    private const val PREFS = "screensharing"
    private const val KEY_IP = "server_ip"
    const val DEFAULT_IP = "100.112.198.112"
    const val CLIENT_PORT = 8789

    /** Layar fisik = screen 0 di DetailActivity (bukan 1..8). */
    const val PHYSICAL_SCREEN = 0

    /** Faktor resolusi 4x (Pak 29 Nov 2026 22:23 WIB). */
    const val RESOLUTION_SCALE = 4

    fun serverIp(context: Context): String {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_IP, DEFAULT_IP) ?: DEFAULT_IP
    }

    fun saveServerIp(context: Context, ip: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_IP, ip.trim()).apply()
    }

    /** Port API satu layar: layar 1 = 8781, ..., layar 8 = 8788. */
    fun screenPort(screen: Int): Int = 8780 + screen

    /**
     * Perbesar bitmap 4x (bilinear, filter=true). Bila memori tidak
     * cukup, kembalikan bitmap aslinya — jangan crash.
     */
    fun upscale4x(bmp: Bitmap): Bitmap {
        if (bmp.width <= 0 || bmp.height <= 0) return bmp
        return try {
            Bitmap.createScaledBitmap(
                bmp,
                bmp.width * RESOLUTION_SCALE,
                bmp.height * RESOLUTION_SCALE,
                true,
            )
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "upscale 4x kehabisan memori, pakai aslinya")
            bmp
        } catch (e: Exception) {
            Log.w(TAG, "upscale 4x gagal: ${e.message}")
            bmp
        }
    }

    /** GET JSON (null bila gagal / bukan 200). */
    fun getJson(url: String, timeoutMs: Int = 5000): JSONObject? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.connect()
            if (conn.responseCode != 200) return null
            val text = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8))
                .use { it.readText() }
            JSONObject(text)
        } catch (e: Exception) {
            Log.w(TAG, "GET $url gagal: ${e.message}")
            null
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    /** GET byte mentah (untuk JPEG /screenshot). Null bila gagal / bukan 200. */
    fun getBytes(url: String, timeoutMs: Int = 8000): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.connect()
            if (conn.responseCode != 200) return null
            conn.inputStream.use { it.readBytes() }
        } catch (e: Exception) {
            Log.w(TAG, "GET bytes $url gagal: ${e.message}")
            null
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    /** POST JSON (null bila gagal / bukan 200). Body boleh kosong. */
    fun postJson(url: String, body: JSONObject? = null, timeoutMs: Int = 8000): JSONObject? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.doOutput = true
            val bytes = (body?.toString() ?: "{}").toByteArray(Charsets.UTF_8)
            conn.outputStream.use { it.write(bytes) }
            if (conn.responseCode != 200) return null
            val text = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8))
                .use { it.readText() }
            JSONObject(text)
        } catch (e: Exception) {
            Log.w(TAG, "POST $url gagal: ${e.message}")
            null
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }
}
