package com.getgua.virtscreen

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.URI

/**
 * Lapisan HTTP murni untuk Automation API VirtScreen — tanpa dependensi
 * Android, supaya bisa diuji di JVM.
 *
 * v0.2.0 — TANPA tampilan-web, TANPA JavaScript. Kendali lewat
 * AccessibilityService (VirtAccessibilityService): klik node by text,
 * isi teks, baca pohon accessibility. /eval DIHAPUS (v0.2.0).
 * Endpoint navigasi DIHAPUS TOTAL di v0.2.9 — navigasi dilakukan HOST
 * (lihat /screen/key di bawah), BUKAN aplikasi, BUKAN tampilan-web.
 *
 * Satu salinan = SATU port (InstanceConfig.PORT: 8770 virt1, 8771 virt2,
 * 8772 virt3, 8773 virt4). TIDAK ada multiplex /screen/{id} antar
 * salinan — tiap APK adalah proses terpisah dengan portnya sendiri.
 * Rute /screens tetap ada (mengembalikan array berisi 1 layar) supaya
 * perkakas yang bicara ke banyak salinan bisa memakai bentuk yang sama.
 *
 * v0.2.9 — "TANPA GOTO" (perintah Pak 26 Nov 2026 18:11–18:14 WIB):
 * endpoint navigasi DIHAPUS TOTAL (dulu: UI automation tap omnibox ->
 * bersihkan -> ketik URL -> GO; gagal 2x, URL mangled karena loop
 * bersih 60x keyevent dipotong timeout 15 dtk RootShell + `input -d
 * text` memotong ekor string panjang). Navigasi kini dilakukan HOST,
 * bukan aplikasi: host tap omnibox -> hapus per ketukan via
 * POST /screen/key {keycode} (SATU keyevent root per panggilan, tanpa
 * loop, tanpa risiko timeout) dengan verifikasi /screenshot sampai
 * omnibox bersih -> ketik URL 2 chunk via /screen/type -> verifikasi
 * /screenshot -> tap tombol GO via /screen/click. API_VERSION 5.
 * /screen/launch kini menolak (HTTP 409) bila package browser sudah
 * jalan di display lain (pengaman single-instance, best-effort via
 * dumpsys window, fail-open bila tidak bisa dicek).
 *
 * v0.2.10 — "SWIPE" (27 Nov 2026, import seed browser3 virt3): endpoint
 * baru POST /screen/swipe {x1,y1,x2,y2,durationMs?} — root
 * `input -d <display> swipe ...` (pola /screen/click v0.2.7).
 * Menggulir panel native di bawah lipatan: form impor 12 kolom kata
 * Wallet browser (di bawah daftar chain, tidak bisa digeser DPAD/TAB/
 * PageDown/ketuk/ketik-buta — panel native, /eval+bridge+HttpApi
 * browser tidak bisa sentuh) dan tombol mulai Sible (virt2).
 * API_VERSION 6.
 *
 * v0.2.10-lanjutan (27 Nov 2026 ~03:00 WIB, 6 item spec virt-v0210):
 * (1) + POST /screen/scroll {direction:up|down, durationMs?};
 * (2) /screenshot: perilaku hemat DIPERTAHANKAN (unchanged bila hash
 *     sama — layar statis itu fitur, bukan bug); ?force=1 refresh
 *     paksa lewat root screencap bila frame ImageReader tua; header
 *     X-Shot-AtMs + field frameAtMs membedakan "statis" dari "macet";
 * (3) /ui-dump: + array nodes {text,x,y,w,h,clickable,editable}
 *     (koordinat tengah bounds) — cadangan root dari event
 *     aksesibilitas bila getWindows() kosong (terbukti Android 11);
 * (4) + POST /screen/tap_text {text, exact?} dan
 *     POST /screen/tap_contains {text} — ketuk tengah bounds node
 *     lewat root `input -d tap` (bukan ACTION_CLICK); not_found bila
 *     pohon kosong / teks tidak ada;
 * (5) /health: + displayId, displayName, browser {ok, package, port,
 *     restarts, attempts, lastError, lastCheckMs} — pantauan browser
 *     layar itu (relaunch max 3x, hanya bila browser itu memang
 *     sedang jalan di layar ini);
 * (6) displayId TETAP tidak bisa dipaksa lewat API Android publik
 *     (createVirtualDisplay memakai counter sistem) — mitigasi:
 *     nama display "VirtScreen-N" tetap + displayId dibaca live dari
 *     /health + /state, JANGAN di-hardcode pekerja.
 * API_VERSION 7.
 *
 * v0.3.0 (28 Nov 2026): "5 LAYAR" — perintah Pak "Buat 5 layar".
 * (1) Salinan ke-5 (virt5, com.getgua.virt5, port 8777) khusus aplikasi
 *     dompet (Bitget, Phantom/Solana). Port 8777 karena 8774 sudah
 *     dipakai browser2.
 * (2) + POST /screen/kill {package} — force-stop satu package lewat
 *     root `am force-stop` (kill-after-task langsung dari host, tanpa
 *     placeholder + stop_app :8789). Menolak host virt (diri sendiri /
 *     virt lain). API_VERSION 8.
 * (3) Watchdog browser: /health localhost 127.0.0.1 gagal terus di
 *     virt4 padahal browser sehat — kini coba juga IP lokal perangkat
 *     (Tailscale/WiFi) bila localhost gagal.
 * Tap by teks + UI dump SUDAH ADA sejak v0.2.10 (lihat item 3-4 di atas).
 * API_VERSION 8.
 *
 * v1.0.0 — "8-in-1" (28 Nov 2026, perintah Pak: sistem baru yang
 * fresh + struktur DAFTAR 1-9). Satu aplikasi, 8 layar virtual kosong
 * (480x854 dpi 160), 8 server HTTP :8781–:8788 (satu per layar).
 * AKSESIBILITAS DIBUANG (Pak 17:12 WIB — tidak berfungsi di layar
 * virtual, 0 node): /ui-dump, /click (by text), /wait (by text),
 * /screen/tap_text, /screen/tap_contains, /screen/check-guard HILANG.
 * ANTREAN / LAPORAN / ALERT / SETTINGS DIBUANG (tidak ada mesin
 * airdrop): /queue*, /report, /alerts, /settings HILANG. /test
 * DIBUANG (pernah meluncurkan browser — berbahaya).
 * ON/OFF DIBUANG dari API layar (Pak 17:18–17:21 WIB — port layar MATI
 * saat OFF, dan sleep saja kurang bersih): /screen/sleep, /screen/wake,
 * /screen/resume HILANG. Satu-satunya jalan ON/OFF: getgua client
 * :8789 (POST /virt/power) → broadcast ke service 8-in-1.
 * API_VERSION 9.
 *
 * v2.0.0 — "Getgua virtual" (28 Nov 2026, perintah Pak):
 * (1) Nama paket jadi com.getgua.layarvirtual (RENAME dari
 *     com.getgua.screens8); token DIHAPUS total (tanpa token —
 *     hanya terjangkau dari tailnet privat).
 * (2) Screen sharing: POST /stream/start {minutes?} (default 5 mnt,
 *     maks 60 mnt, berhenti sendiri walau masih ditonton),
 *     POST /stream/stop, GET /stream/status, GET /stream (MJPEG 2 fps,
 *     hanya LIHAT — tanpa sentuhan). Saklar global sharing ada di
 *     ScreensService (diatur MainActivity + :8789 POST /sharing).
 * API_VERSION 10.
 *
 * Endpoint (semua JSON kecuali /screenshot):
 *   GET  /health              -> {ok, version, screen, port, display,
 *                                 displayId, displayName, on, tempC,
 *                                 screenStatus, url}
 *   GET  /state               -> {ok, url, title, displayId, width, height,
 *                                 screenStatus, tempC, ramMb, currentPackage,
 *                                 rootAvailable, systemApp, apkPath,
 *                                 rootStatus, displayActive, displayStatus,
 *                                 screenshotMode, screenshotAvailable,
 *                                 clickMethod, apiVersion, screen, port,
 *                                 display, on}
 *   GET  /screens             -> {ok, screens:[{...satu layar...}]}
 *   POST /wait      {ms}      -> {ok, waitedMs} (jeda saja, 0..30000)
 *   POST /screen/type {text}  -> {ok, typed} (root `input -d text`)
 *   POST /screen/key {keycode} -> {ok, pressed, keycode} (SATU root
 *                                 keyevent `input -d <display> keyevent`)
 *   GET  /screenshot          -> JPEG (image/jpeg) bila layar berubah
 *                                 (header X-Shot-Hash / X-Shot-Mode /
 *                                 X-Shot-Blank / X-Shot-AtMs); JSON {"unchanged":true}
 *                                 bila sama (?force=1 paksa refresh lewat root
 *                                 screencap); 501 bila screenshot tidak tersedia
 *   POST /screen/click {x,y}  -> {ok, clicked, method, detail, url}
 *                                 (klik-koordinat — root `input -d` saja)
 *   POST /screen/swipe {x1,y1,x2,y2,durationMs?} -> {ok, clicked, method, detail, url}
 *   POST /screen/scroll {direction:up|down, durationMs?} -> {ok, clicked, ...}
 *   POST /screen/launch {package} -> {ok, launched} (409 bila package
 *                                 sudah jalan di display lain)
 *   POST /screen/kill {package} -> {ok, killed, package} (force-stop
 *                                 via root; menolak host virt/client)
 * Semua error: {ok:false, error:"pesan"} + kode HTTP yang wajar.
 *
 * KEAMANAN: API ini TIDAK PERNAH mengirim transaksi dan TIDAK PERNAH
 * menyimpan kredensial apapun — host hanya menjalankan aplikasi lain
 * di display virtual. Tanpa token di Fase 1 — model kepercayaan sama
 * seperti layanan lokal lain: hanya terjangkau dari tailnet privat.
 */
object HttpApi {
    const val API_VERSION = 10
    const val OP_TIMEOUT_MS = 15_000L
    const val MAX_BODY_BYTES = 1_000_000
    const val MAX_WAIT_MS = 30_000L
    const val MAX_HEADER_BYTES = 8192

    /** Error HTTP yang statusnya sudah ditentukan (diteruskan apa adanya). */
    class HttpException(val status: Int, message: String) : Exception(message)

    /** Status satu layar virtual (8-in-1: satu server = satu layar). */
    data class ScreenState(
        val url: String,
        val title: String,
        val displayId: Int,
        val width: Int,
        val height: Int,
        /** IDLE | ACTIVE | OFF | DEAD */
        val screenStatus: String,
        val tempC: Double,
        val ramMb: Long,
        val currentPackage: String?,
        /** v0.2.3+root: hasil diagnosa RootShell (diisi service.state()). */
        val rootAvailable: Boolean = false,
        val systemApp: Boolean = false,
        val apkPath: String = "",
        /** v0.2.5: apakah layar virtual milik aplikasi sedang aktif (display dibuat, bukan DEAD). */
        val displayActive: Boolean = false,
        /** v0.2.6: mode screenshot ("imagereader" | "root-screencap" | "none"). */
        val screenshotMode: String = "none",
        /** v0.2.6: apakah /screenshot bisa mengembalikan gambar. */
        val screenshotAvailable: Boolean = false,
        /** v0.2.7: metode klik-koordinat terakhir (root-input / ""). */
        val clickMethod: String = "",
        /** v1.0.0 (8-in-1): id layar (1..8), port API, nama display, dan apakah layarnya ON. */
        val screenId: Int = 0,
        val port: Int = 0,
        val displayName: String = "",
        val on: Boolean = false,
    )

    /** Seam antara routing HTTP dan layar virtual nyata (8-in-1: satu layar per server). */
    interface VirtControl {
        fun version(): String
        fun state(): ScreenState

        /**
         * v0.2.9: kirim SATU root keyevent ke display virtual
         * (`input -d <display> keyevent <code>`) — satu ketukan, langsung
         * kembali, tanpa loop. Dipakai host untuk menghapus isi omnibox
         * per ketukan (DEL 67 / FORWARD_DEL 112) dengan verifikasi
         * /screenshot antar ketukan, dan untuk Enter (66).
         */
        fun pressKey(keycode: Int): Boolean

        /** Pesan konflik peluncuran terakhir (null bila tidak ada konflik). */
        fun launchConflict(): String?

        /** Isi teks ke field yang sedang fokus / editable pertama. */
        fun typeText(text: String): Boolean

        /**
         * v0.2.10 (item 1): gulir layar — direction up|down, durasi ms.
         * Implementasi = swipeAt dengan koordinat tetap tengah layar.
         */
        fun scrollScreen(direction: String, durationMs: Int): String

        /** Screenshot layar virtual (v0.2.6): JPEG, JSON unchanged, atau error. */
        fun screenshot(force: Boolean): HttpApi.HttpResponse

        /** Klik koordinat (x, y) di display virtual (v0.2.6) -> JSON hasil. */
        fun clickAt(x: Float, y: Float): String

        /**
         * Geser (swipe) dari (x1, y1) ke (x2, y2) di display virtual
         * (v0.2.10) -> JSON hasil. Root `input -d <display> swipe ...`
         * (pola clickAt): menggulir panel native di bawah lipatan
         * (form impor Wallet browser, tombol Sible) yang tidak bisa
         * digeser DPAD/TAB/PageDown. Koordinat piksel 480x854.
         */
        fun swipeAt(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Int): String

        /** Luncurkan aplikasi native (package apapun) ke layar virtual. */
        fun launchPackage(pkg: String): Boolean

        /**
         * v0.3.0: matikan (force-stop) satu package di layar ini
         * (kill-after-task langsung dari host). Mengembalikan JSON
         * {"killed":true/false,"package":...}. Menolak host virt.
         */
        fun killPackage(pkg: String): String

        // ---- Screen sharing (v2.0.0) ----

        /** Apakah layar ini sedang di-stream (sesi aktif + sharing HIDUP). */
        fun isStreaming(): Boolean

        /** Mulai sesi stream (durasi menit) — mengembalikan JSON status sesi. */
        fun startStream(minutes: Int): String

        /** Hentikan sesi stream layar ini — mengembalikan JSON. */
        fun stopStream(): String

        /** Status sesi stream layar ini — mengembalikan JSON. */
        fun streamStatusJson(): String

        /** Frame JPEG terbaru untuk stream (null bila belum ada frame). */
        fun streamFrame(): ByteArray?
    }

    data class HttpRequest(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
        val body: String,
    )

    data class HttpResponse(
        val status: Int,
        val contentType: String,
        val body: ByteArray,
        /** Header tambahan (mis. X-Shot-Hash untuk /screenshot). */
        val extraHeaders: Map<String, String> = emptyMap(),
        /** Sumber frame untuk respons streaming (MJPEG) — null = respons biasa. */
        val stream: StreamSource? = null,
    ) {
        companion object {
            fun json(status: Int, body: String): HttpResponse =
                HttpResponse(status, "application/json", body.toByteArray(Charsets.UTF_8))

            fun error(status: Int, message: String): HttpResponse =
                json(status, MiniJson.err(message))

            fun okJson(body: String): HttpResponse = json(200, body)

            /** Respons MJPEG (multipart/x-mixed-replace) untuk GET /stream. */
            fun streaming(source: StreamSource): HttpResponse =
                HttpResponse(
                    status = 200,
                    contentType = "multipart/x-mixed-replace; boundary=frame",
                    body = ByteArray(0),
                    stream = source,
                )
        }
    }

    /** Sumber frame untuk respons streaming (MJPEG, GET /stream). */
    interface StreamSource {
        /** Frame JPEG berikutnya, atau null bila belum ada frame. */
        fun nextFrame(): ByteArray?

        /** Apakah stream masih boleh jalan (sesi aktif + sharing HIDUP). */
        fun isActive(): Boolean
    }

    // ---- Parsing request (disalin dari getgua-browser, tidak diubah) ----

    fun parseRequest(input: InputStream, out: OutputStream): HttpRequest {
        val headerBytes = ByteArrayOutputStream()
        val one = ByteArray(1)
        val last4 = ByteArray(4)
        var foundEnd = false
        while (headerBytes.size() < MAX_HEADER_BYTES) {
            val n = input.read(one, 0, 1)
            if (n < 0) break
            headerBytes.write(one, 0, 1)
            last4[0] = last4[1]
            last4[1] = last4[2]
            last4[2] = last4[3]
            last4[3] = one[0]
            if (last4[0] == 13.toByte() && last4[1] == 10.toByte() &&
                last4[2] == 13.toByte() && last4[3] == 10.toByte()
            ) {
                foundEnd = true
                break
            }
            if (last4[2] == 10.toByte() && last4[3] == 10.toByte()) {
                foundEnd = true
                break
            }
        }
        if (!foundEnd) {
            throw HttpException(400, "header request tidak lengkap / terlalu besar")
        }
        val headerText = headerBytes.toByteArray().toString(Charsets.US_ASCII)
        val lines = headerText.split("\r\n", "\n").filter { it.isNotEmpty() }
        if (lines.isEmpty()) throw HttpException(400, "request kosong")
        val requestLine = lines[0].split(" ")
        if (requestLine.size < 2) throw HttpException(400, "request line tidak valid")
        val method = requestLine[0].uppercase()
        val target = requestLine[1]
        val headers = LinkedHashMap<String, String>()
        for (line in lines.drop(1)) {
            val idx = line.indexOf(':')
            if (idx > 0) {
                headers[line.substring(0, idx).trim().lowercase()] =
                    line.substring(idx + 1).trim()
            }
        }
        var pathAndQuery = target
        if (target.startsWith("http://") || target.startsWith("https://")) {
            val slash = target.indexOf('/', target.indexOf("://") + 3)
            pathAndQuery = if (slash >= 0) target.substring(slash) else "/"
        }
        val qIdx = pathAndQuery.indexOf('?')
        val path = if (qIdx >= 0) pathAndQuery.substring(0, qIdx) else pathAndQuery
        val query = if (qIdx >= 0) parseQuery(pathAndQuery.substring(qIdx + 1)) else emptyMap()

        val expect = headers["expect"]
        if (expect != null && expect.equals("100-continue", ignoreCase = true)) {
            out.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.US_ASCII))
            out.flush()
        }
        val contentLength = headers["content-length"]?.let {
            it.toIntOrNull() ?: throw HttpException(400, "Content-Length tidak valid")
        } ?: 0
        if (contentLength < 0) throw HttpException(400, "Content-Length negatif")
        if (contentLength > MAX_BODY_BYTES) {
            throw HttpException(413, "body melebihi batas $MAX_BODY_BYTES byte")
        }
        val bodyBytes = ByteArray(contentLength)
        var read = 0
        while (read < contentLength) {
            val n = input.read(bodyBytes, read, contentLength - read)
            if (n < 0) throw HttpException(400, "body terpotong")
            read += n
        }
        return HttpRequest(
            method = method,
            path = path,
            query = query,
            headers = headers,
            body = bodyBytes.toString(Charsets.UTF_8),
        )
    }

    private fun parseQuery(q: String): Map<String, String> {
        if (q.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (part in q.split('&')) {
            if (part.isEmpty()) continue
            val idx = part.indexOf('=')
            if (idx >= 0) {
                out[decodeComponent(part.substring(0, idx))] =
                    decodeComponent(part.substring(idx + 1))
            } else {
                out[decodeComponent(part)] = ""
            }
        }
        return out
    }

    fun decodeComponent(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '+' -> {
                    sb.append(' ')
                    i++
                }
                c == '%' && i + 2 < s.length -> {
                    val hex = s.substring(i + 1, i + 3)
                    val code = hex.toIntOrNull(16)
                    if (code != null) {
                        sb.append(code.toChar())
                        i += 3
                    } else {
                        sb.append(c)
                        i++
                    }
                }
                else -> {
                    sb.append(c)
                    i++
                }
            }
        }
        return sb.toString()
    }

    // ---- Pembentukan respons ----

    fun writeResponse(out: OutputStream, resp: HttpResponse) {
        val reason = when (resp.status) {
            200 -> "OK"
            400 -> "Bad Request"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            409 -> "Conflict"
            410 -> "Gone"
            413 -> "Payload Too Large"
            500 -> "Internal Server Error"
            501 -> "Not Implemented"
            else -> "OK"
        }
        val head = StringBuilder()
        head.append("HTTP/1.1 ${resp.status} $reason\r\n")
        head.append("Content-Type: ${resp.contentType}\r\n")
        head.append("Content-Length: ${resp.body.size}\r\n")
        for ((k, v) in resp.extraHeaders) {
            head.append("$k: $v\r\n")
        }
        head.append("Connection: close\r\n\r\n")
        out.write(head.toString().toByteArray(Charsets.US_ASCII))
        out.write(resp.body)
        out.flush()
    }

    /** Hanya http/https dengan host — file:// dan skema lain ditolak API. */
    fun isValidWebUrl(url: String): Boolean {
        return try {
            val u = URI(url)
            (u.scheme == "http" || u.scheme == "https") && !u.host.isNullOrEmpty()
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Tulis respons MJPEG (multipart/x-mixed-replace) — dipakai GET /stream.
     * Satu frame tiap ~500ms (2 fps). Berhenti bila sesi berakhir
     * (source.isActive() false), klien putus, atau 65 menit (pengaman di
     * atas durasi sesi maks 60 menit). Murni Kotlin (tanpa Android).
     */
    fun writeStreamResponse(out: OutputStream, resp: HttpResponse) {
        val source = resp.stream ?: return
        val head = StringBuilder()
        head.append("HTTP/1.1 200 OK\r\n")
        head.append("Content-Type: multipart/x-mixed-replace; boundary=frame\r\n")
        head.append("Cache-Control: no-cache, no-store, must-revalidate\r\n")
        head.append("Pragma: no-cache\r\n")
        head.append("Connection: close\r\n\r\n")
        out.write(head.toString().toByteArray(Charsets.US_ASCII))
        out.flush()
        val deadlineMs = System.currentTimeMillis() + 65 * 60_000L
        while (source.isActive() && System.currentTimeMillis() < deadlineMs) {
            val frame = try {
                source.nextFrame()
            } catch (_: Exception) {
                null
            }
            if (frame != null) {
                try {
                    val part =
                        "--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ${frame.size}\r\n\r\n"
                    out.write(part.toByteArray(Charsets.US_ASCII))
                    out.write(frame)
                    out.write("\r\n".toByteArray(Charsets.US_ASCII))
                    out.flush()
                } catch (_: Exception) {
                    break // klien putus
                }
            }
            try {
                Thread.sleep(500)
            } catch (_: InterruptedException) {
                break
            }
        }
    }
}

/** Routing endpoint -> [HttpApi.VirtControl]. Murni, tanpa Android. */
class ApiRouter(
    private val control: HttpApi.VirtControl,
    private val def: ScreensConfig.ScreenDef,
) {

    fun handle(req: HttpApi.HttpRequest): HttpApi.HttpResponse {
        return try {
            when (req.path) {
                "/health" -> {
                    if (req.method != "GET") {
                        return HttpApi.HttpResponse.error(405, "method harus GET")
                    }
                    val st = control.state()
                    HttpApi.HttpResponse.okJson(
                        MiniJson.ok(
                            "version" to control.version(),
                            "screen" to def.id,
                            "port" to def.port,
                            "display" to def.displayName,
                            // displayId dibaca LIVE dari sini, JANGAN
                            // di-hardcode pekerja (tidak bisa dipaksa).
                            "displayId" to st.displayId,
                            "displayName" to def.displayName,
                            "on" to st.on,
                            "tempC" to st.tempC,
                            "screenStatus" to st.screenStatus,
                            "url" to st.url,
                        )
                    )
                }
                "/state" -> {
                    if (req.method != "GET") {
                        return HttpApi.HttpResponse.error(405, "method harus GET")
                    }
                    val st = control.state()
                    HttpApi.HttpResponse.okJson(
                        MiniJson.ok(
                            "url" to st.url,
                            "title" to st.title,
                            "displayId" to st.displayId,
                            "width" to st.width,
                            "height" to st.height,
                            "screenStatus" to st.screenStatus,
                            "tempC" to st.tempC,
                            "ramMb" to st.ramMb,
                            "currentPackage" to st.currentPackage,
                            "rootAvailable" to st.rootAvailable,
                            "systemApp" to st.systemApp,
                            "apkPath" to st.apkPath,
                            "rootStatus" to RootShell.statusLine(),
                            "displayActive" to st.displayActive,
                            "displayStatus" to (if (st.displayActive) "AKTIF" else "OFF — nyalakan lewat client :8789"),
                            "screenshotMode" to st.screenshotMode,
                            "screenshotAvailable" to st.screenshotAvailable,
                            "clickMethod" to st.clickMethod,
                            "apiVersion" to HttpApi.API_VERSION,
                            "screen" to def.id,
                            "port" to def.port,
                            "display" to def.displayName,
                            "on" to st.on,
                        )
                    )
                }
                "/screens" -> {
                    if (req.method != "GET") {
                        return HttpApi.HttpResponse.error(405, "method harus GET")
                    }
                    val st = control.state()
                    val one = MiniJson.obj(
                        "screen" to def.id,
                        "port" to def.port,
                        "display" to def.displayName,
                        "displayId" to st.displayId,
                        "width" to st.width,
                        "height" to st.height,
                        "screenStatus" to st.screenStatus,
                        "on" to st.on,
                        "url" to st.url,
                        "title" to st.title,
                        "tempC" to st.tempC,
                        "ramMb" to st.ramMb,
                    )
                    HttpApi.HttpResponse.okJson(
                        MiniJson.ok("screens" to MiniJson.Raw("[$one]"))
                    )
                }
                // Endpoint navigasi DIHAPUS TOTAL di v0.2.9 (perintah Pak:
                // "GOTO dihapus", "Gausah kasih timeout"). Tidak ada lagi
                // rute di sini — panggilan ke path itu jatuh ke 404 di
                // bawah. Navigasi dilakukan HOST: tap omnibox ->
                // POST /screen/key hapus sampai bersih (verifikasi
                // /screenshot) -> POST /screen/type ketik 2 chunk ->
                // /screenshot verifikasi -> POST /screen/click GO.
                "/eval" -> {
                    // DIHAPUS di v0.2.0: tidak ada tampilan-web / JavaScript lagi.
                    HttpApi.HttpResponse.error(
                        410, "/eval dihapus di v0.2.0 — tidak ada tampilan-web/JS; " +
                            "pakai /screen/click {x,y}, /screen/type {text}"
                    )
                }
                "/screen/type" -> {
                    if (req.method != "POST") {
                        return HttpApi.HttpResponse.error(405, "method harus POST")
                    }
                    val body = bodyObject(req)
                        ?: return HttpApi.HttpResponse.error(400, "body harus objek JSON")
                    val text = body["text"]
                        ?: return HttpApi.HttpResponse.error(400, "field text wajib")
                    HttpApi.HttpResponse.okJson(
                        MiniJson.ok("typed" to control.typeText(text))
                    )
                }
                "/wait" -> {
                    // 8-in-1: hanya jeda ms (tanpa aksesibilitas, tidak
                    // ada tunggu-teks). {ms: 0..30000}
                    if (req.method != "POST") {
                        return HttpApi.HttpResponse.error(405, "method harus POST")
                    }
                    val body = bodyObject(req)
                        ?: return HttpApi.HttpResponse.error(400, "body harus objek JSON")
                    val msRaw = body["ms"]
                        ?: return HttpApi.HttpResponse.error(400, "field ms wajib")
                    val ms = msRaw.toLongOrNull()
                        ?: return HttpApi.HttpResponse.error(400, "ms harus angka")
                    if (ms < 0 || ms > HttpApi.MAX_WAIT_MS) {
                        return HttpApi.HttpResponse.error(
                            400, "ms harus 0..${HttpApi.MAX_WAIT_MS}"
                        )
                    }
                    Thread.sleep(ms)
                    HttpApi.HttpResponse.okJson(MiniJson.ok("waitedMs" to ms))
                }
                "/screenshot" -> {
                    if (req.method != "GET") {
                        return HttpApi.HttpResponse.error(405, "method harus GET")
                    }
                    // v0.2.6: ImageReader / root screencap — JPEG hemat.
                    // ?force=1 paksa kirim ulang walau layar tidak berubah.
                    return control.screenshot(req.query["force"] == "1")
                }
                "/screen/click" -> {
                    if (req.method != "POST") {
                        return HttpApi.HttpResponse.error(405, "method harus POST")
                    }
                    val body = bodyObject(req)
                        ?: return HttpApi.HttpResponse.error(400, "body harus objek JSON")
                    val x = body["x"]?.toFloatOrNull()
                        ?: return HttpApi.HttpResponse.error(400, "field x wajib (angka)")
                    val y = body["y"]?.toFloatOrNull()
                        ?: return HttpApi.HttpResponse.error(400, "field y wajib (angka)")
                    HttpApi.HttpResponse.okJson(control.clickAt(x, y))
                }
                "/screen/swipe" -> {
                    // v0.2.10: geser (swipe) di display virtual — root
                    // `input -d <display> swipe x1 y1 x2 y2 [durasi]`.
                    // Menggulir panel native di bawah lipatan (form impor
                    // Wallet browser, tombol Sible) yang tidak bisa
                    // digeser DPAD/TAB/PageDown. Koordinat piksel 480x854
                    // (sama seperti /screen/click); durasi ms (50..5000,
                    // default 300).
                    if (req.method != "POST") {
                        return HttpApi.HttpResponse.error(405, "method harus POST")
                    }
                    val body = bodyObject(req)
                        ?: return HttpApi.HttpResponse.error(400, "body harus objek JSON")
                    val x1 = body["x1"]?.toFloatOrNull()
                        ?: return HttpApi.HttpResponse.error(400, "field x1 wajib (angka)")
                    val y1 = body["y1"]?.toFloatOrNull()
                        ?: return HttpApi.HttpResponse.error(400, "field y1 wajib (angka)")
                    val x2 = body["x2"]?.toFloatOrNull()
                        ?: return HttpApi.HttpResponse.error(400, "field x2 wajib (angka)")
                    val y2 = body["y2"]?.toFloatOrNull()
                        ?: return HttpApi.HttpResponse.error(400, "field y2 wajib (angka)")
                    val durationMs = body["durationMs"]?.toIntOrNull() ?: 300
                    if (durationMs < 50 || durationMs > 5000) {
                        return HttpApi.HttpResponse.error(
                            400, "durationMs harus 50..5000"
                        )
                    }
                    HttpApi.HttpResponse.okJson(control.swipeAt(x1, y1, x2, y2, durationMs))
                }
                "/screen/scroll" -> {
                    // v0.2.10 (item 1): gulir layar virtual — direction
                    // up|down (durasi ms 50..5000, default 400).
                    // "down" = swipe ke atas (240,640 -> 240,200),
                    // konten naik, yang di bawah muncul.
                    if (req.method != "POST") {
                        return HttpApi.HttpResponse.error(405, "method harus POST")
                    }
                    val body = bodyObject(req)
                        ?: return HttpApi.HttpResponse.error(400, "body harus objek JSON")
                    val direction = body["direction"]
                        ?: return HttpApi.HttpResponse.error(400, "field direction wajib (up|down)")
                    val durationMs = body["durationMs"]?.toIntOrNull() ?: 400
                    if (durationMs < 50 || durationMs > 5000) {
                        return HttpApi.HttpResponse.error(
                            400, "durationMs harus 50..5000"
                        )
                    }
                    HttpApi.HttpResponse.okJson(control.scrollScreen(direction, durationMs))
                }
                "/screen/key" -> {
                    // v0.2.9: SATU root keyevent per panggilan — cepat
                    // (~0,3 dtk), tanpa loop, tanpa risiko timeout 15 dtk.
                    // Host memanggil ini berulang (satu ketukan per
                    // panggilan) + verifikasi /screenshot sampai omnibox
                    // bersih. Keycode umum: 67 DEL, 112 FORWARD_DEL, 66 Enter.
                    if (req.method != "POST") {
                        return HttpApi.HttpResponse.error(405, "method harus POST")
                    }
                    val body = bodyObject(req)
                        ?: return HttpApi.HttpResponse.error(400, "body harus objek JSON")
                    val keycode = body["keycode"]?.toIntOrNull()
                        ?: return HttpApi.HttpResponse.error(400, "field keycode wajib (angka)")
                    if (keycode < 0 || keycode > 300) {
                        return HttpApi.HttpResponse.error(
                            400, "keycode harus 0..300"
                        )
                    }
                    val pressed = control.pressKey(keycode)
                    HttpApi.HttpResponse.okJson(
                        MiniJson.ok("pressed" to pressed, "keycode" to keycode)
                    )
                }
                "/screen/launch" -> {
                    if (req.method != "POST") {
                        return HttpApi.HttpResponse.error(405, "method harus POST")
                    }
                    val body = bodyObject(req)
                        ?: return HttpApi.HttpResponse.error(400, "body harus objek JSON")
                    val pkg = body["package"]
                        ?: return HttpApi.HttpResponse.error(400, "field package wajib")
                    val launched = control.launchPackage(pkg)
                    if (!launched) {
                        // v0.2.9: package sudah jalan di display lain
                        // (single-instance) -> 409, JANGAN mencuri.
                        val conflict = control.launchConflict()
                        if (conflict != null) {
                            return HttpApi.HttpResponse.error(409, conflict)
                        }
                    }
                    HttpApi.HttpResponse.okJson(MiniJson.ok("launched" to launched))
                }
                // v0.3.0: POST /screen/kill {package} — force-stop satu
                // package di layar ini (kill-after-task langsung dari
                // host, tanpa placeholder + stop_app :8789). Menolak
                // mematikan host virt (diri sendiri / virt lain).
                "/screen/kill" -> {
                    if (req.method != "POST") {
                        return HttpApi.HttpResponse.error(405, "method harus POST")
                    }
                    val body = bodyObject(req)
                        ?: return HttpApi.HttpResponse.error(400, "body harus objek JSON")
                    val pkg = body["package"]
                        ?: return HttpApi.HttpResponse.error(400, "field package wajib")
                    HttpApi.HttpResponse.okJson(control.killPackage(pkg))
                }
                // v2.0.0 — screen sharing (MJPEG, hanya LIHAT, tanpa sentuhan):
                //   POST /stream/start {minutes?} -> mulai sesi (default 5 mnt,
                //       maks 60 mnt; berhenti sendiri walau masih ditonton)
                //   POST /stream/stop              -> hentikan sesi layar ini
                //   GET  /stream/status            -> {sharing, streaming,
                //       remainingSeconds, minutes, startedAtMs, expiresAtMs}
                //   GET  /stream                   -> aliran MJPEG (2 fps),
                //       hanya selama sesi aktif; koneksi ditutup saat sesi
                //       berakhir / sharing dimatikan / klien putus.
                "/stream/start" -> {
                    if (req.method != "POST") {
                        return HttpApi.HttpResponse.error(405, "method harus POST")
                    }
                    val body = bodyObject(req)
                    val minutes = body?.get("minutes")?.toIntOrNull()
                        ?: ScreensService.DEFAULT_STREAM_MINUTES
                    HttpApi.HttpResponse.okJson(control.startStream(minutes))
                }
                "/stream/stop" -> {
                    if (req.method != "POST") {
                        return HttpApi.HttpResponse.error(405, "method harus POST")
                    }
                    HttpApi.HttpResponse.okJson(control.stopStream())
                }
                "/stream/status" -> {
                    if (req.method != "GET") {
                        return HttpApi.HttpResponse.error(405, "method harus GET")
                    }
                    HttpApi.HttpResponse.okJson(control.streamStatusJson())
                }
                "/stream" -> {
                    if (req.method != "GET") {
                        return HttpApi.HttpResponse.error(405, "method harus GET")
                    }
                    if (!control.isStreaming()) {
                        return HttpApi.HttpResponse.error(
                            403, "tidak ada sesi stream aktif — mulai dulu lewat POST /stream/start"
                        )
                    }
                    val source = object : HttpApi.StreamSource {
                        override fun nextFrame(): ByteArray? = control.streamFrame()
                        override fun isActive(): Boolean = control.isStreaming()
                    }
                    HttpApi.HttpResponse.streaming(source)
                }
                                                                                                                                                                                                                else -> HttpApi.HttpResponse.error(
                    404, "endpoint tidak dikenal: ${req.path}"
                )
            }
        } catch (e: HttpApi.HttpException) {
            HttpApi.HttpResponse.error(e.status, e.message ?: "error")
        } catch (e: Exception) {
            HttpApi.HttpResponse.error(500, e.message ?: "error internal")
        }
    }

    private fun bodyObject(req: HttpApi.HttpRequest): Map<String, String>? {
        if (req.body.isBlank()) return null
        return try {
            MiniJson.parseObject(req.body)
        } catch (e: Exception) {
            null
        }
    }

    /** Seperti bodyObject, tapi nilai array/objek dipertahankan mentah. */
    private fun bodyObjectRaw(req: HttpApi.HttpRequest): Map<String, String>? {
        return bodyObject(req)
    }

    /** Parse array JSON berisi string saja, mis. ["a","b"]. Null bila tidak cocok. */
    private fun parseStringArray(raw: String): List<String>? {
        val t = raw.trim()
        if (!t.startsWith("[") || !t.endsWith("]")) return null
        val inner = t.substring(1, t.length - 1).trim()
        if (inner.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        var i = 0
        while (i < inner.length) {
            while (i < inner.length && inner[i].isWhitespace()) i++
            if (i >= inner.length || inner[i] != '"') return null
            val sb = StringBuilder()
            i++
            while (i < inner.length) {
                val c = inner[i]
                if (c == '\\' && i + 1 < inner.length) {
                    sb.append(inner[i + 1])
                    i += 2
                } else if (c == '"') {
                    i++
                    break
                } else {
                    sb.append(c)
                    i++
                }
            }
            out.add(sb.toString())
            while (i < inner.length && (inner[i].isWhitespace() || inner[i] == ',')) i++
        }
        return out
    }
}
