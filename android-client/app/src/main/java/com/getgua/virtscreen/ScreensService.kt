package com.getgua.virtscreen

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Display
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Service Getgua virtual v2.0.0 — SATU proses, 8 layar virtual kosong + 8 server HTTP.
 *
 * Layar 1..8 = port :8781..:8788. TIDAK ADA antrean, laporan, alert,
 * settings, watchdog browser, alarm, atau mesin airdrop — layar mulai
 * KOSONG, aplikasi diluncurkan nanti via POST /screen/launch.
 *
 * ON/OFF per layar (Pak 28 Nov 2026 ~17:15–17:21 WIB): saklarnya ada di
 * getgua client (:8789, SELALU ON) — client kirim broadcast
 * com.getgua.layarvirtual.POWER {screen: 1..8, on: true/false} (atau root
 * `am broadcast` sebagai fallback). Service ini TIDAK PERNAH mati
 * sendiri (START_STICKY + notifikasi foreground ongoing) — yang mati
 * hanya layar yang di-OFF-kan: servernya berhenti, displaynya
 * dihancurkan, aplikasinya di-force-stop (BERSIH TOTAL). ON = display
 * baru yang kosong + server hidup lagi.
 *
 * State ON/OFF tersimpan di filesDir/screens-power.json — sesudah
 * reboot, hanya layar yang ON yang dibuat ulang (BootReceiver).
 * INJECT_EVENTS (priv-app via modul Magisk) membuat sentuhan langsung
 * (InputManager.injectInputEvent di host) punya izin — itu yang
 * memperbaiki sentuhan yang mati di layar virtual sejak 28 Nov 2026.
 *
 * Screen sharing (v2.0.0): saklar global `sharingEnabled` (tersimpan di
 * filesDir/sharing.json, default HIDUP) + satu sesi stream per layar
 * (maks 5 menit default, bisa dicustom 1..60 menit, berhenti sendiri
 * walau masih ditonton). Pemulihan aplikasi di layar sesudah reboot
 * TIDAK otomatis (keputusan Pak 28 Nov 2026 ~20:47 WIB) — getgua.ai
 * yang membuka/memulihkan sendiri.
 */
class ScreensService : Service(), VirtualScreenHost.Callbacks {

    companion object {
        private const val TAG = "ScreensService"
        private const val CHANNEL_ID = "getgua_virtual"
        private const val NOTIF_ID = 88
        private const val POWER_FILE = "screens-power.json"
        private const val SHARING_FILE = "sharing.json"

        /** Durasi default satu sesi stream (menit) — aturan Pak 20:15 WIB. */
        const val DEFAULT_STREAM_MINUTES = 5
        const val MAX_STREAM_MINUTES = 60

        const val ACTION_START = "com.getgua.layarvirtual.START"
        const val ACTION_STOP = "com.getgua.layarvirtual.STOP"
        const val ACTION_POWER = "com.getgua.layarvirtual.POWER"
        const val EXTRA_SCREEN = "screen"
        const val EXTRA_ON = "on"

        @Volatile
        var instance: ScreensService? = null
            private set

        @Volatile
        var statusLine: String = "Getgua virtual: belum jalan"
            private set

        fun startIntent(context: Context): Intent =
            Intent(context, ScreensService::class.java).setAction(ACTION_START)
    }

    private val handler = Handler(Looper.getMainLooper())

    private val hosts = arrayOfNulls<VirtualScreenHost>(ScreensConfig.SCREEN_COUNT)
    private val servers = arrayOfNulls<AutomationServer>(ScreensConfig.SCREEN_COUNT)
    private val controls = arrayOfNulls<ScreenControl>(ScreensConfig.SCREEN_COUNT)

    /** Satu executor per layar — operasi berat layar 1 tidak memblokir layar 2. */
    private val heavyOps = Array<ExecutorService>(ScreensConfig.SCREEN_COUNT) {
        Executors.newSingleThreadExecutor()
    }

    /** Status ON/OFF per layar (index 0 = layar 1). Tersimpan di POWER_FILE. */
    private val powerOn = BooleanArray(ScreensConfig.SCREEN_COUNT) { true }

    // ---- Screen sharing (v2.0.0) ----

    /** Saklar global screen sharing (default HIDUP). Tersimpan di SHARING_FILE. */
    @Volatile
    var sharingEnabled: Boolean = true
        private set

    /** Satu sesi stream per layar: mulai + durasi (ms). null = tidak ada sesi. */
    data class StreamSession(val startedAtMs: Long, val durationMs: Long) {
        fun expiresAtMs(): Long = startedAtMs + durationMs
        fun remainingMs(nowMs: Long): Long = (expiresAtMs() - nowMs).coerceAtLeast(0)
    }

    /** Ringkasan satu layar untuk Router :8789 / MainActivity (baca in-process). */
    data class ScreenInfo(
        val id: Int,
        val port: Int,
        val displayName: String,
        val on: Boolean,
        val displayId: Int,
        val screenStatus: String,
        val currentPackage: String?,
    )

    /** Saklar global sharing — dipakai Router :8789 (POST /sharing) + MainActivity. */
    fun setSharingEnabled(enabled: Boolean) {
        sharingEnabled = enabled
        persistSharing()
        if (!enabled) {
            // Matikan semua sesi stream yang sedang jalan.
            for (c in controls) c?.stopStream()
        }
        Log.i(TAG, "screen sharing ${if (enabled) "HIDUP" else "MATI"}")
    }

    private fun persistSharing() {
        try {
            File(filesDir, SHARING_FILE).writeText(MiniJson.obj("sharing" to sharingEnabled))
        } catch (e: Exception) {
            Log.w(TAG, "simpan sharing gagal: $e")
        }
    }

    private fun loadSharing() {
        try {
            val f = File(filesDir, SHARING_FILE)
            if (!f.exists()) return
            val m = MiniJson.parseObject(f.readText())
            m["sharing"]?.let { sharingEnabled = it == "true" }
        } catch (e: Exception) {
            Log.w(TAG, "baca sharing gagal (pakai default HIDUP): $e")
        }
    }

    /**
     * Keadaan 8 layar, dibaca IN-PROCESS (tanpa probe HTTP — probe
     * 127.0.0.1 ke /health layar terbukti gagal terus, v0.3.0).
     * "on" = server layar itu benar-benar jalan + display valid.
     */
    fun screensInfo(): List<ScreenInfo> = ScreensConfig.SCREENS.map { def ->
        val host = hosts[def.id - 1]
        val serverRunning = servers[def.id - 1]?.isRunning() == true
        val displayOk = host != null && host.displayId != Display.INVALID_DISPLAY
        ScreenInfo(
            id = def.id,
            port = def.port,
            displayName = def.displayName,
            on = serverRunning && displayOk,
            displayId = host?.displayId ?: -1,
            screenStatus = host?.screenStatus ?: "OFF",
            currentPackage = host?.currentPackage,
        )
    }

    /** Apakah ada layar yang sedang di-stream sekarang. */
    fun anyStreaming(): Boolean = controls.any { it?.isStreaming() == true }

    // ---- Siklus hidup service ----

    override fun onCreate() {
        super.onCreate()
        instance = this
        loadPower()
        loadSharing()
        createNotificationChannel()
        // 8 host (display BELUM dibuat — startAll yang membuatnya, di main thread).
        for (def in ScreensConfig.SCREENS) {
            hosts[def.id - 1] = VirtualScreenHost(
                this, def.id, def.displayName, "screen-state-${def.dataSuffix}.json", this,
            )
        }
        Thread {
            try {
                RootShell.setup(applicationContext)
            } catch (e: Exception) {
                Log.w(TAG, "RootShell.setup gagal: $e")
            }
        }.start()
        Log.i(TAG, "ScreensService dibuat: 8 host, power=${powerOn.joinToString(",")}")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        startForeground(NOTIF_ID, buildNotification(statusLine))
        when (action) {
            ACTION_STOP -> {
                stopAll()
                stopForeground(true)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_POWER -> {
                val screen = intent.getIntExtra(EXTRA_SCREEN, -1)
                val on = intent.getBooleanExtra(EXTRA_ON, false)
                handler.post { powerScreen(screen, on) }
                return START_STICKY
            }
            else -> {
                handler.post { startAll() }
                return START_STICKY
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopAll()
        for (ex in heavyOps) {
            try {
                ex.shutdownNow()
            } catch (e: Exception) {
            }
        }
        instance = null
        super.onDestroy()
    }

    /** v0.2.3 anti-kill: service restart sendiri bila di-swipe dari Recents. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        try {
            val svc = startIntent(this)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svc)
            } else {
                startService(svc)
            }
        } catch (e: Exception) {
            Log.w(TAG, "restart sesudah onTaskRemoved gagal: $e")
        }
        super.onTaskRemoved(rootIntent)
    }

    // ---- ON/OFF layar (main thread — createVirtualDisplay butuh itu) ----

    /** Nyalakan semua layar yang tersimpan ON. Dipanggil sekali saat service start. */
    private fun startAll() {
        for (def in ScreensConfig.SCREENS) {
            if (powerOn[def.id - 1]) startScreen(def.id)
        }
        updateStatus()
    }

    /** Matikan SEMUA layar + server (dipanggil saat service berhenti). */
    private fun stopAll() {
        for (def in ScreensConfig.SCREENS) {
            if (powerOn[def.id - 1]) stopScreen(def.id)
        }
        updateStatus()
    }

    /**
     * Saklar ON/OFF satu layar — satu-satunya jalan (client :8789 via
     * broadcast, atau root `am broadcast`). Id di luar 1..8 diabaikan.
     * Kembalikan status ON sesudahnya.
     */
    fun powerScreen(screen: Int, on: Boolean): Boolean {
        if (screen < 1 || screen > ScreensConfig.SCREEN_COUNT) {
            Log.w(TAG, "powerScreen ditolak: layar $screen di luar 1..8")
            return false
        }
        if (powerOn[screen - 1] == on) {
            Log.i(TAG, "Layar $screen sudah ${if (on) "ON" else "OFF"} — tidak ada perubahan")
            return on
        }
        powerOn[screen - 1] = on
        persistPower()
        if (on) {
            startScreen(screen)
        } else {
            stopScreen(screen)
        }
        updateStatus()
        return on
    }

    /** ON: buat display kosong + hidupkan server :878N. */
    private fun startScreen(screen: Int) {
        val def = ScreensConfig.defFor(screen) ?: return
        val host = hosts[screen - 1] ?: return
        // Idempotent: layar yang sudah ON (server jalan) jangan dibuatkan
        // server kedua — bind kedua gagal dan referensi server yang sedang
        // jalan akan hilang (ditemukan saat merge client, 28 Nov 2026:
        // ClientService + BootReceiver sama-sama menyalakan service ini).
        if (servers[screen - 1]?.isRunning() == true) return
        try {
            if (!host.start()) {
                statusLine = "Layar $screen GAGAL start (display DEAD)"
                Log.e(TAG, "Layar $screen: host.start() gagal")
                return
            }
        } catch (e: Exception) {
            statusLine = "Layar $screen GAGAL start: ${e.message}"
            Log.e(TAG, "Layar $screen: host.start() melempar: $e")
            return
        }
        val control = ScreenControl(host, def)
        controls[screen - 1] = control
        val server = AutomationServer(control, def)
        servers[screen - 1] = server
        try {
            server.start()
            Log.i(TAG, "Layar $screen ON: displayId=${host.displayId} port :${def.port}")
        } catch (e: Exception) {
            statusLine = "Layar $screen ON tapi server :${def.port} gagal bind: ${e.message}"
            Log.e(TAG, "Layar $screen: server.start() gagal: $e")
        }
    }

    /**
     * OFF = BERSIH TOTAL (Pak 17:20 WIB — sleep saja kurang bersih):
     * force-stop semua aplikasi di layar itu, hancurkan display,
     * matikan server :878N. Layar kembali KOSONG saat dinyalakan lagi.
     */
    private fun stopScreen(screen: Int) {
        val host = hosts[screen - 1] ?: return
        try {
            servers[screen - 1]?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "Layar $screen: server.stop() gagal: $e")
        }
        servers[screen - 1] = null
        controls[screen - 1] = null
        // Force-stop dulu semua yang diluncurkan ke layar ini, baru hancurkan display.
        for (pkg in host.launchedPackages()) {
            try {
                host.killPackage(pkg)
            } catch (e: Exception) {
            }
        }
        host.currentPackage?.let {
            try {
                host.killPackage(it)
            } catch (e: Exception) {
            }
        }
        try {
            host.stop()
        } catch (e: Exception) {
            Log.w(TAG, "Layar $screen: host.stop() gagal: $e")
        }
        Log.i(TAG, "Layar $screen OFF: display dihancurkan, port :${8780 + screen} mati")
    }

    // ---- Status ON/OFF tersimpan ----

    private fun persistPower() {
        try {
            val pairs = ScreensConfig.SCREENS.map { def ->
                "s${def.id}" to powerOn[def.id - 1]
            }.toTypedArray()
            File(filesDir, POWER_FILE).writeText(MiniJson.obj(*pairs))
        } catch (e: Exception) {
            Log.w(TAG, "simpan power gagal: $e")
        }
    }

    private fun loadPower() {
        try {
            val f = File(filesDir, POWER_FILE)
            if (!f.exists()) return
            val m = MiniJson.parseObject(f.readText())
            for (def in ScreensConfig.SCREENS) {
                m["s${def.id}"]?.let { powerOn[def.id - 1] = it == "true" }
            }
        } catch (e: Exception) {
            Log.w(TAG, "baca power gagal (pakai default semua ON): $e")
        }
    }

    // ---- Notifikasi + status (untuk MainActivity) ----

    private fun updateStatus() {
        val onCount = powerOn.count { it }
        val parts = ScreensConfig.SCREENS.map { def ->
            val host = hosts[def.id - 1]
            val st = if (powerOn[def.id - 1]) {
                "ON d${host?.displayId ?: -1}${host?.currentPackage?.let { " $it" } ?: ""}"
            } else {
                "OFF"
            }
            "L${def.id}:$st"
        }
        statusLine = "Getgua virtual: $onCount/8 ON — " + parts.joinToString(" ")
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification(statusLine))
        } catch (e: Exception) {
        }
    }

    /** Ringkasan per layar untuk MainActivity. */
    fun screensSummary(): List<String> = ScreensConfig.SCREENS.map { def ->
        val host = hosts[def.id - 1]
        val on = powerOn[def.id - 1]
        "Layar ${def.id} — :${def.port} — " +
            if (on) "ON, displayId=${host?.displayId ?: -1}, ${host?.screenStatus ?: "?"}, ${host?.currentPackage ?: "kosong"}" else "OFF"
    }

    /** Frame JPEG terbaru satu layar (untuk preview MainActivity). */
    fun previewFrame(screen: Int): Pair<ByteArray, String>? {
        if (screen < 1 || screen > ScreensConfig.SCREEN_COUNT) return null
        return hosts[screen - 1]?.previewFrame()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID, "Layar 8in1", NotificationManager.IMPORTANCE_LOW,
            )
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("Getgua virtual")
            .setContentText("$text — API :8781–:8788")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            // v0.2.3 anti-kill: notifikasi ongoing — tidak bisa di-swipe hilang.
            .setOngoing(true)
            .build()
    }

    // ---- VirtualScreenHost.Callbacks (tanpa a11y: hanya log) ----

    override fun onGuardTriggered(keywords: List<String>) {
        Log.w(TAG, "guard (log saja): $keywords")
    }

    override fun onPageLoaded(url: String) {
        Log.i(TAG, "halaman dimuat: $url")
    }

    // ---- Util (suhu + RAM, sama seperti v0.2.x) ----

    private fun readTempC(): Double {
        return try {
            val f = File("/sys/class/thermal/thermal_zone0/temp")
            if (f.exists()) f.readText().trim().toDouble() / 1000.0 else 0.0
        } catch (e: Exception) {
            0.0
        }
    }

    private fun readRamMb(): Long {
        return try {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            val infos = am.getProcessMemoryInfo(intArrayOf(Process.myPid()))
            if (infos.isNotEmpty()) infos[0].totalPss.toLong() / 1024 else 0
        } catch (e: Exception) {
            0
        }
    }

    // ---- HttpApi.VirtControl (satu impl per layar) ----

    inner class ScreenControl(
        private val host: VirtualScreenHost,
        private val def: ScreensConfig.ScreenDef,
    ) : HttpApi.VirtControl {

        private fun <T> heavy(block: () -> T): T {
            val future = heavyOps[def.id - 1].submit<T> { block() }
            return future.get()
        }

        override fun version(): String = ScreensConfig.VERSION_NAME

        override fun state(): HttpApi.ScreenState {
            return HttpApi.ScreenState(
                url = host.lastUrl,
                title = host.lastTitle,
                displayId = host.displayId,
                width = VirtualScreenHost.WIDTH,
                height = VirtualScreenHost.HEIGHT,
                screenStatus = host.screenStatus,
                tempC = readTempC(),
                ramMb = readRamMb(),
                currentPackage = host.currentPackage,
                rootAvailable = RootShell.available,
                systemApp = RootShell.isSystemApp,
                apkPath = RootShell.apkPath,
                displayActive = host.displayId != Display.INVALID_DISPLAY &&
                    host.screenStatus != "DEAD",
                screenshotMode = host.screenshotMode,
                screenshotAvailable = host.screenshotMode != "none",
                clickMethod = host.lastClickMethod,
                screenId = def.id,
                port = def.port,
                displayName = def.displayName,
                on = powerOn[def.id - 1] && host.displayId != Display.INVALID_DISPLAY,
            )
        }

        /** v0.2.9: SATU root keyevent ke display virtual (tanpa loop). */
        override fun pressKey(keycode: Int): Boolean =
            heavy { host.pressKeyViaRoot(keycode) }

        /** Pesan konflik peluncuran terakhir (null bila tidak ada konflik). */
        override fun launchConflict(): String? = host.lastLaunchConflict

        /** Isi teks ke field yang sedang fokus: root `input -d <display> text`. */
        override fun typeText(text: String): Boolean =
            heavy { host.typeTextViaRoot(text) }

        override fun launchPackage(pkg: String): Boolean = heavy { host.launchPackage(pkg) }

        /** v0.3.0: POST /screen/kill — force-stop satu package di layar ini. */
        override fun killPackage(pkg: String): String = heavy {
            val killed = host.killPackage(pkg)
            MiniJson.ok("killed" to killed, "package" to pkg)
        }

        // ---- Screen sharing (v2.0.0): satu sesi stream per layar ----

        @Volatile
        private var streamSession: StreamSession? = null

        @Volatile
        private var lastFallbackMs: Long = 0

        /** Apakah layar ini sedang di-stream (sesi aktif + belum kedaluwarsa + sharing HIDUP). */
        override fun isStreaming(): Boolean {
            val s = streamSession ?: return false
            if (!this@ScreensService.sharingEnabled) return false
            return SystemClock.uptimeMillis() < s.expiresAtMs()
        }

        /** Mulai sesi stream (durasi menit, 1..60; default 5). Mengembalikan JSON. */
        override fun startStream(minutes: Int): String {
            if (!this@ScreensService.sharingEnabled) {
                return MiniJson.ok("ok" to false, "error" to "sharing_off")
            }
            val mins = minutes.coerceIn(1, MAX_STREAM_MINUTES)
            val now = SystemClock.uptimeMillis()
            val session = StreamSession(startedAtMs = now, durationMs = mins * 60_000L)
            streamSession = session
            Log.i(TAG, "stream layar ${def.id} mulai ($mins mnt)")
            return MiniJson.ok(
                "streaming" to true,
                "minutes" to mins,
                "startedAtMs" to session.startedAtMs,
                "expiresAtMs" to session.expiresAtMs(),
            )
        }

        /** Hentikan sesi stream layar ini. */
        override fun stopStream(): String {
            streamSession = null
            Log.i(TAG, "stream layar ${def.id} berhenti")
            return MiniJson.ok("streaming" to false)
        }

        /** Status sesi stream layar ini. */
        override fun streamStatusJson(): String {
            val s = streamSession
            val now = SystemClock.uptimeMillis()
            val streaming = s != null && this@ScreensService.sharingEnabled && now < s.expiresAtMs()
            return MiniJson.ok(
                "sharing" to this@ScreensService.sharingEnabled,
                "streaming" to streaming,
                "remainingSeconds" to if (s == null) 0 else (s.remainingMs(now) / 1000),
                "minutes" to if (s == null) 0 else (s.durationMs / 60_000),
                "startedAtMs" to (s?.startedAtMs ?: 0),
                "expiresAtMs" to (s?.expiresAtMs() ?: 0),
            )
        }

        /**
         * Frame JPEG terbaru untuk stream: frame ImageReader yang sudah
         * ada (murah — tanpa capture baru). Bila belum ada frame,
         * fallback root-screencap, paling cepat 1x per 2 detik.
         */
        override fun streamFrame(): ByteArray? {
            host.previewFrame()?.let { return it.first }
            val now = SystemClock.uptimeMillis()
            if (now - lastFallbackMs < 2000) return null
            lastFallbackMs = now
            val r = host.screenshot(true)
            return if (r is ScreenCapture.CaptureResult.Image) r.jpeg else null
        }

        /** /screenshot v0.2.6: JPEG (bila berubah / force) / JSON unchanged / error. */
        override fun screenshot(force: Boolean): HttpApi.HttpResponse = heavy {
            when (val res = host.screenshot(force)) {
                is ScreenCapture.CaptureResult.Image -> HttpApi.HttpResponse(
                    status = 200,
                    contentType = "image/jpeg",
                    body = res.jpeg,
                    extraHeaders = mapOf(
                        "X-Shot-Hash" to res.hash,
                        "X-Shot-Mode" to res.mode.name,
                        "X-Shot-Blank" to res.blank.toString(),
                        "X-Shot-AtMs" to host.lastScreenshotAtMs().toString(),
                    ),
                )
                is ScreenCapture.CaptureResult.Unchanged -> HttpApi.HttpResponse.okJson(
                    MiniJson.ok(
                        "unchanged" to true,
                        "hash" to res.hash,
                        "mode" to res.mode.name,
                        "bytes" to res.bytes,
                        "frameAtMs" to host.lastScreenshotAtMs(),
                    )
                )
                is ScreenCapture.CaptureResult.Error -> HttpApi.HttpResponse.error(
                    if (res.mode == ScreenCapture.Mode.NONE) 501 else 500,
                    res.message,
                )
            }
        }

        /** /screen/click v0.2.6: ketuk koordinat di display virtual. */
        override fun clickAt(x: Float, y: Float): String = heavy {
            val r = host.clickAt(x, y)
            MiniJson.ok(
                "clicked" to r.clicked,
                "method" to r.method,
                "detail" to r.detail,
                "url" to host.lastUrl,
            )
        }

        /** /screen/swipe v0.2.10: geser di display virtual (scroll panel native). */
        override fun swipeAt(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Int): String = heavy {
            val r = host.swipeAt(x1, y1, x2, y2, durationMs)
            MiniJson.ok(
                "clicked" to r.clicked,
                "method" to r.method,
                "detail" to r.detail,
                "url" to host.lastUrl,
            )
        }

        /** /screen/scroll v0.2.10 (item 1): gulir layar — up|down. */
        override fun scrollScreen(direction: String, durationMs: Int): String = heavy {
            val r = host.scrollAt(direction, durationMs)
            MiniJson.ok(
                "clicked" to r.clicked,
                "method" to r.method,
                "detail" to r.detail,
                "url" to host.lastUrl,
            )
        }
    }
}

/**
 * Hidup sendiri sesudah HP restart — tanpa Pak membuka aplikasi / layar
 * fisik sama sekali. Hanya layar yang tersimpan ON yang dibuat ulang.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            try {
                val svc = ScreensService.startIntent(context)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(svc)
                } else {
                    context.startService(svc)
                }
            } catch (e: Exception) {
                Log.e("BootReceiver", "gagal auto-start service: $e")
            }
        }
    }
}

/**
 * Start service lewat broadcast — bisa dipanggil getgua client (:8789)
 * atau root `am broadcast -a com.getgua.layarvirtual.START_SERVICE`
 * tanpa menyentuh layar fisik sama sekali.
 */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            val svc = ScreensService.startIntent(context)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(svc)
            } else {
                context.startService(svc)
            }
        } catch (e: Exception) {
            Log.e("StartReceiver", "gagal start service via broadcast: $e")
        }
    }
}

/**
 * Saklar ON/OFF layar — SATU-SATUNYA jalan (Pak 17:18–17:21 WIB).
 * Getgua client (:8789, SELALU ON) kirim broadcast ini; fallback root:
 * `am broadcast -a com.getgua.layarvirtual.POWER --ei screen 3 --ez on false`.
 * Bila service belum jalan, broadcast ini MENYALAKANNYA dulu (service
 * dibuat di onCreate, lalu power diterapkan di onStartCommand).
 */
class PowerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            val screen = intent.getIntExtra(ScreensService.EXTRA_SCREEN, -1)
            val on = intent.getBooleanExtra(ScreensService.EXTRA_ON, false)
            val svc = Intent(context, ScreensService::class.java)
                .setAction(ScreensService.ACTION_POWER)
                .putExtra(ScreensService.EXTRA_SCREEN, screen)
                .putExtra(ScreensService.EXTRA_ON, on)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(svc)
            } else {
                context.startService(svc)
            }
        } catch (e: Exception) {
            Log.e("PowerReceiver", "gagal power via broadcast: $e")
        }
    }
}
