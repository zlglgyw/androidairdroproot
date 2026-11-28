package com.getgua.virtscreen

import android.util.Log
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Server HTTP lokal Automation API (8-in-1) di atas
 * java.net.ServerSocket — tanpa dependensi tambahan.
 *
 * Satu server per layar: port dari ScreensConfig (8781 layar 1, ...
 * 8788 layar 8). Bind 0.0.0.0 agar terjangkau via Tailscale dari VM.
 * Satu proses, 8 server — tiap server bicara ke satu layar saja.
 *
 * TANPA token — model kepercayaan sama seperti getgua client 8789:
 * server hanya terjangkau dari tailnet privat.
 *
 * Hidup saat layarnya ON; dimatikan saat layar OFF (bersama display-nya).
 * Satu thread accept + pool tetap untuk koneksi. Setiap respons
 * menutup koneksi (Connection: close).
 *
 * Logging: hanya method + path + panjang body. Isi body TIDAK
 * PERNAH di-log (bisa memuat data sensitif).
 */
class AutomationServer(
    private val control: HttpApi.VirtControl,
    private val def: ScreensConfig.ScreenDef,
    private val port: Int = def.port,
) {
    companion object {
        const val DEFAULT_PORT = 8781
        private const val TAG = "AutomationServer"
        private const val POOL_SIZE = 4
        private const val SOCKET_TIMEOUT_MS = 30_000
    }

    private val router = ApiRouter(control, def)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var pool: ExecutorService? = null
    private val running = AtomicBoolean(false)

    @Volatile
    var actualPort: Int = -1
        private set

    @Synchronized
    fun start() {
        if (running.get()) return
        val ss = ServerSocket(port, 16, InetAddress.getByName("0.0.0.0"))
        serverSocket = ss
        actualPort = ss.localPort
        pool = Executors.newFixedThreadPool(POOL_SIZE)
        running.set(true)
        acceptThread = Thread({
            while (running.get()) {
                try {
                    val socket = ss.accept()
                    pool?.execute { handleConnection(socket) }
                } catch (e: Exception) {
                    if (running.get()) Log.w(TAG, "accept gagal: ${e.message}")
                }
            }
        }, "automation-accept").apply {
            isDaemon = true
            start()
        }
        Log.i(TAG, "Automation API aktif di :$actualPort")
    }

    @Synchronized
    fun stop() {
        if (!running.getAndSet(false)) return
        try {
            serverSocket?.close()
        } catch (e: Exception) {
            // abaikan — sudah dimatikan
        }
        pool?.shutdownNow()
        serverSocket = null
        pool = null
        acceptThread = null
        actualPort = -1
        Log.i(TAG, "Automation API dimatikan")
    }

    fun isRunning(): Boolean = running.get()

    private fun handleConnection(socket: Socket) {
        try {
            socket.soTimeout = SOCKET_TIMEOUT_MS
            socket.getInputStream().use { input ->
                socket.getOutputStream().use { output ->
                    val req = try {
                        HttpApi.parseRequest(input, output)
                    } catch (e: HttpApi.HttpException) {
                        HttpApi.writeResponse(
                            output,
                            HttpApi.HttpResponse.error(e.status, e.message ?: "error")
                        )
                        return
                    } catch (e: Exception) {
                        HttpApi.writeResponse(
                            output,
                            HttpApi.HttpResponse.error(400, "request tidak valid")
                        )
                        return
                    }
                    Log.i(TAG, "API ${req.method} ${req.path} body=${req.body.length}B")
                    val resp = router.handle(req)
                    if (resp.stream != null) {
                        // v2.0.0: GET /stream — aliran MJPEG (tahan lama,
                        // ditutup saat sesi berakhir / klien putus).
                        HttpApi.writeStreamResponse(output, resp)
                    } else {
                        HttpApi.writeResponse(output, resp)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "koneksi API gagal: ${e.message}")
        } finally {
            try {
                socket.close()
            } catch (e: Exception) {
                // abaikan
            }
        }
    }
}
