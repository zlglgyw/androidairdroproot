package com.getgua.screensharing

import android.content.Context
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
 * Client :8789 (status layar + sharing), layar :8781–:8788 (stream).
 */
object ApiClient {
    private const val TAG = "ApiClient"
    private const val PREFS = "screensharing"
    private const val KEY_IP = "server_ip"
    const val DEFAULT_IP = "100.112.198.112"
    const val CLIENT_PORT = 8789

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
