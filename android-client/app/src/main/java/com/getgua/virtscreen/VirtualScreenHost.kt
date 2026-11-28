package com.getgua.virtscreen

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import android.view.Surface
import java.io.File

/**
 * SATU LAYAR VIRTUAL BENARAN + APLIKASI ASLI di dalamnya (v0.2.0).
 *
 * KOREKSI ARSITEKTUR Pak 26 Nov 2026 03:21 WIB: "Layar virtual itu
 * bukan android tampilan-web". Maka tampilan-web + Presentation DIHAPUS TOTAL
 * dari aplikasi ini — tidak ada lagi tampilan-web, tidak ada lagi jendela
 * yang ditempel di layar fisik. Yang ada:
 *
 *   DisplayManager.createVirtualDisplay (480x854, dpi 160, surface
 *   NULL — tanpa ImageReader, tanpa CAPTURE_VIDEO_OUTPUT) MILIK
 *   APLIKASI SENDIRI (flags=0, bukan PUBLIC, bukan "screen sharing")
 *   + APLIKASI ASLI yang diluncurkan ke display itu via
 *   ActivityOptions.setLaunchDisplayId — seperti layar kedua HP.
 *
 * v0.2.5 (26 Nov 2026): LAYAR MILIK APLIKASI — perintah Pak 15:10 WIB.
 * v0.2.4 GAGAL verifikasi (2 blokir sistem): (1) aplikasi TIDAK BISA
 * diluncurkan ke layar MediaProjection — logcat Permission Denial,
 * layar milik sistem bukan aplikasi; (2) token MediaProjection tidak
 * bertahan/berbarengan (layar dibuat lalu dihapus 57 mdtk; token baru
 * mematikan proyeksi hidup; skor 2 hidup vs 5 mati). Maka MediaProjection
 * DIHAPUS TOTAL — display kini dibuat lewat
 * DisplayManager.createVirtualDisplay(...) MILIK APLIKASI SENDIRI
 * (flags=0, TANPA flag PUBLIC, TANPA MediaProjection, surface NULL).
 * v0.2.3 hanya membuktikan flag PUBLIC yang melempar SecurityException;
 * layar milik sendiri (bukan PUBLIC, bukan "screen sharing")
 * TIDAK menuntut CAPTURE_VIDEO_OUTPUT dan — karena aplikasi pemilik
 * layar — ia BISA meluncurkan aplikasi lain ke layar itu (pola standar
 * setLaunchDisplayId untuk display milik sendiri). TIDAK ADA token,
 * TIDAK ADA dialog "Mulai sekarang". Fallback peluncuran: bila
 * setLaunchDisplayId ditolak, coba root `su -c am start --display N`
 * (UID 0 tidak terikat penolakan launchDisplayId).
 *
 * v0.2.7 (26 Nov 2026): "DIKURUNG SENDIRI" — perintah Pak 17:04 WIB
 * ("Ok perbaiki", "Bikin 1 aplikasi dulu aja"). v0.2.6 BOCOR ke layar
 * fisik lewat 2 jalur, keduanya DIHAPUS TOTAL di sini:
 *  (1) dispatchGesture DIHAPUS — API itu HANYA menargetkan display
 *      default (fisik); klik-koordinat kini LANGSUNG root
 *      `input -d <display> tap x y` (satu-satunya jalur klik).
 *  (2) VIEW intent DIHAPUS — Chrome singleTask mengabaikan
 *      --display (tab baru di display fisik) dan VIEW intent ke
 *      getgua-browser malah memicu Chrome tampil Google di layar
 *      fisik. Navigasi UI automation DI DALAM layar virtual saat itu:
 *      tap omnibox -> bersihkan -> ketik URL via root
 *      `input -d text` -> submit (tombol GO / Enter). TANPA :8767
 *      (Pak: :8767 cuma bisa layar fisik), TANPA VIEW intent.
 *  (3) /screen/type: IME diganti root `input -d <display> text` —
 *      keyboard/IME hanya ada di layar fisik (itu sebabnya dulu
 *      typed:false); root input menyuntik langsung ke field fokus.
 *  (4) Preview MainActivity: frame terbaru ImageReader diekspos
 *      lewat previewFrame() (tanpa jalur capture baru).
 * - Browser default untuk tugas web adalah
 *   getgua-browser (com.getgua.browser) — aturan Pak: semua kerja
 *   airdrop di browser client; dan itu browser yang sudah jalan di
 *   display virtual. BUKAN browser default sistem (Chrome).
 * - /ui-dump tetap kosong (batasan Android 11, bukan kegagalan).
 *
 * v0.2.9 (26 Nov 2026): "TANPA GOTO" — perintah Pak 18:11 WIB
 * ("GOTO dihapus") + 18:14 WIB (hapus omnibox sampai bersih dengan
 * verifikasi screenshot SEBELUM ketik alamat baru) + "Gausah kasih
 * timeout" (timeout RootShell 15 dtk TIDAK dinaikkan). Navigasi
 * aplikasi (launchUrl/navigateViaOmnibox) DIHAPUS TOTAL — navigasi
 * dilakukan HOST lewat /screen/click + /screen/key (SATU keyevent per
 * panggilan, tanpa loop) + /screen/type (2 chunk) + /screenshot.
 * BARU: /screen/key (pressKeyViaRoot) + pengaman single-instance di
 * launchPackage (409 bila package sudah jalan di display lain,
 * best-effort via dumpsys window, fail-open).
 *
 * - Tugas web (mis. halaman airdrop): luncurkan APLIKASI BROWSER
 *   (getgua-browser) ke display virtual, lalu navigasi dilakukan HOST
 *   (tap omnibox -> hapus per ketukan sampai bersih -> ketik URL
 *   2 chunk -> verifikasi screenshot -> tap GO) — TANPA VIEW intent
 *   (bocor), TANPA :8767 (cuma layar fisik).
 * - Tugas aplikasi native: luncurkan package itu langsung ke display.
 * - Kendali (klik, isi teks, baca layar, deteksi face check/CAPTCHA)
 *   lewat root input — BUKAN DOM/JS (tidak ada lagi
 *   JavaScript di aplikasi ini).
 *
 * 100% LATAR BELAKANG (penegasan Pak 26 Nov 2026 03:22 WIB): seluruh
 * kerja terjadi di display virtual. Layar FISIK tidak dipakai sama
 * sekali — tidak ada window di layar fisik, tidak perlu dibuka/dilihat.
 * Foreground service menjaga VirtualDisplay tetap hidup.
 *
 * Isolasi data (BUKAN identitas): tiap salinan APK punya filesDir /
 * antrean / laporan sendiri. Identitas perangkat (Android ID, model,
 * fingerprint) TIDAK diubah — perintah Pak 22:27 WIB.
 */
/**
 * Satu layar virtual (8-in-1): display 480x854 + screenshot + input root.
 * Satu host per layar (id 1..8); file state per layar ([stateFileName]).
 */
class VirtualScreenHost(
    private val context: Context,
    val screenId: Int,
    private val displayName: String,
    private val stateFileName: String,
    private val callbacks: Callbacks,
) {
    interface Callbacks {
        fun onGuardTriggered(keywords: List<String>)
        fun onPageLoaded(url: String)
    }

    companion object {
        private const val TAG = "VirtualScreenHost"
        const val WIDTH = 480
        const val HEIGHT = 854
        const val DENSITY = 160

        /** Kata kunci deteksi face check / CAPTCHA / permintaan kode (fitur (5)). */
        val GUARD_KEYWORDS = listOf(
            "face verification", "face id", "liveness", "selfie",
            "captcha", "i'm not a robot", "human verification",
            "verification code", "enter code", "kode verifikasi",
            "enter the code", "verifikasi wajah", "verifikasi kode",
        )

        /**
         * Browser default untuk tugas web bila package browser tidak
         * disebut (v0.2.7): getgua-browser — aturan Pak (semua kerja
         * airdrop di browser client) dan browser yang sudah jalan di
         * display virtual. BUKAN browser default sistem (Chrome).
         */
        const val DEFAULT_BROWSER_PKG = "com.getgua.browser"


        /**
         * Koordinat omnibox (address bar) di layar virtual 480x854
         * (v0.2.7 — diukur dari screenshot virtual). Sejak v0.2.9 ini
         * REFERENSI UNTUK HOST (skrip navigasi host memakai koordinat
         * ini lewat /screen/click) — aplikasi sendiri tidak lagi
         * menavigasi:
         *  - getgua-browser: field URL di kiri atas (x 8..132, y 8..42)
         *    -> tengah (70, 25); tombol GO di (140..240, 8..42) -> (190, 25).
         *  - Chrome / lain: omnibox lebar di atas -> tengah (200, 28).
         */
        fun omniboxXY(pkg: String): Pair<Float, Float> =
            if (pkg == "com.getgua.browser") Pair(70f, 25f) else Pair(200f, 28f)

        /** Tombol submit getgua-browser (GO di samping omnibox); null = pakai Enter. */
        fun submitXY(pkg: String): Pair<Float, Float>? =
            if (pkg == "com.getgua.browser") Pair(190f, 25f) else null
    }

    private val displayManager =
        context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager

    @Volatile
    var displayId: Int = Display.INVALID_DISPLAY
        private set

    @Volatile
    var screenStatus: String = "OFF"
        private set

    /** URL terakhir yang dibuka lewat browser di layar ini ("" bila belum ada). */
    @Volatile
    var lastUrl: String = ""
        private set

    /** Label aplikasi yang terakhir diluncurkan ke layar ini. */
    @Volatile
    var lastTitle: String = ""
        private set

    /** Package aplikasi yang terakhir diluncurkan ke layar ini. */
    @Volatile
    var currentPackage: String? = null
        private set

    /** Semua package yang pernah diluncurkan ke layar ini (untuk OFF bersih). */
    private val launchedPkgs = mutableSetOf<String>()

    /** Package yang sedang jalan di layar ini (untuk force-stop saat OFF). */
    fun launchedPackages(): Set<String> = launchedPkgs.toSet()

    /**
     * v0.2.9: pesan konflik peluncuran terakhir (HTTP 409) — null bila
     * peluncuran terakhir tidak ditolak karena konflik. Dibaca service
     * lewat launchConflict() sesudah launchPackage() false.
     */
    @Volatile
    var lastLaunchConflict: String? = null
        private set

    private var virtualDisplay: VirtualDisplay? = null

    /** Mesin screenshot v0.2.6 (ImageReader / root screencap / none). */
    private val capture = ScreenCapture(context, WIDTH, HEIGHT)

    /** Mode screenshot aktif: "imagereader" | "root-screencap" | "none". */
    @Volatile
    var screenshotMode: String = "none"
        private set

    /** Metode klik-koordinat terakhir yang berhasil: root-input / "". (v0.2.7: dispatchGesture DIHAPUS.) */
    @Volatile
    var lastClickMethod: String = ""
        private set

    private val stateFile = File(context.filesDir, stateFileName)

    /** Hasil klik-koordinat (v0.2.6). */
    data class ClickResult(val clicked: Boolean, val method: String, val detail: String)

    /**
     * Buat VirtualDisplay. HARUS dipanggil dari main thread (UI thread)
     * — DisplayManager + peluncuran Activity tidak boleh dari thread
     * mentah tanpa Looper (itu salah satu penyebab v0.1.0 gagal saat
     * dibuka/ditekan Start).
     *
     * v0.2.6 (26 Nov 2026): display MILIK APLIKASI SENDIRI (flags=0,
     * TANPA flag PUBLIC, TANPA MediaProjection) DENGAN surface
     * ImageReader — HIPOTESIS KUNCI: layar milik aplikasi + surface
     * TIDAK menuntut CAPTURE_VIDEO_OUTPUT (v0.2.3 hanya membuktikan
     * flag PUBLIC yang melempar SecurityException). Bila
     * createVirtualDisplay + surface melempar SecurityException ->
     * FALLBACK: display dibuat surface NULL (seperti v0.2.5) dan
     * /screenshot beralih ke root `screencap -d` (tambahan Pak #2).
     * Bila root juga tidak ada -> screenshotMode "none" (/screenshot 501).
     * Display yang dibuat SELALU dicatat modenya di screenshotMode
     * (terbaca di /state + /test) supaya kegagalan bisa didiagnosis
     * tanpa tebak-tebakan.
     */
    @Synchronized
    fun start(): Boolean {
        if (virtualDisplay != null) return true

        // Percobaan 1: display milik aplikasi + surface ImageReader.
        var surface: Surface? = null
        var vd: VirtualDisplay? = null
        var mode = "none"
        try {
            surface = capture.createReaderSurface()
            vd = displayManager.createVirtualDisplay(
                displayName, WIDTH, HEIGHT, DENSITY,
                surface, 0,
            )
            if (vd == null) {
                Log.e(TAG, "createVirtualDisplay + ImageReader mengembalikan null")
                capture.discardReader()
                surface = null
            } else {
                capture.activateReaderMode()
                mode = "imagereader"
                Log.i(TAG, "VirtualDisplay ${displayName} ${WIDTH}x$HEIGHT dpi=$DENSITY (app-owned, flags=0, surface ImageReader)")
            }
        } catch (e: Exception) {
            Log.w(TAG, "createVirtualDisplay + ImageReader gagal: $e — fallback surface NULL + root screencap")
            if (surface != null) capture.discardReader()
            surface = null
            vd = null
        }
        // Percobaan 2 (fallback): surface NULL, seperti v0.2.5.
        if (vd == null) {
            try {
                vd = displayManager.createVirtualDisplay(
                    displayName, WIDTH, HEIGHT, DENSITY,
                    null, 0,
                )
                if (vd == null) {
                    Log.e(TAG, "createVirtualDisplay surface NULL mengembalikan null")
                    screenStatus = "DEAD"
                    return false
                }
                Log.i(TAG, "VirtualDisplay ${displayName} ${WIDTH}x$HEIGHT dpi=$DENSITY (app-owned, flags=0, surface NULL — fallback v0.2.5)")
            } catch (e: Exception) {
                Log.e(TAG, "createVirtualDisplay surface NULL juga gagal: $e")
                screenStatus = "DEAD"
                throw e
            }
        }
        virtualDisplay = vd
        displayId = vd.display.displayId
        // v0.2.10 (item 2): beri tahu ScreenCapture displayId di SEMUA
        // mode — supaya refresh paksa ?force=1 bisa lewat root screencap
        // juga saat mode IMAGEREADER (sebelumnya displayId hanya diisi
        // di mode ROOT_SCREENCAP).
        capture.setDisplayId(displayId)
        if (mode == "imagereader") {
            screenshotMode = "imagereader"
        } else if (RootShell.available) {
            capture.activateRootMode(displayId)
            screenshotMode = "root-screencap"
            mode = "root-screencap"
        } else {
            capture.setNone("display surface NULL + root tidak tersedia")
            screenshotMode = "none"
        }
        Log.i(TAG, "VirtualDisplay ${displayName} id=$displayId ${WIDTH}x$HEIGHT dpi=$DENSITY (app-owned, flags=0, screenshot=$screenshotMode)")
        screenStatus = "IDLE"
        restoreState()
        return true
    }

    @Synchronized
    fun stop() {
        try {
            virtualDisplay?.release()
        } catch (e: Exception) {
        }
        virtualDisplay = null
        displayId = Display.INVALID_DISPLAY
        screenStatus = "OFF"
        currentPackage = null
        launchedPkgs.clear()
        screenshotMode = "none"
        try {
            capture.stop()
        } catch (e: Exception) {
        }
    }

    // ---- Screenshot (v0.2.6 — "mata" pengganti /ui-dump) ----

    /** Ambil screenshot layar virtual (hemat: Unchanged bila tidak berubah). */
    fun screenshot(force: Boolean): ScreenCapture.CaptureResult {
        if (displayId == Display.INVALID_DISPLAY) {
            return ScreenCapture.CaptureResult.Error(
                "display virtual belum dibuat — ketuk START layar virtual",
                capture.mode,
            )
        }
        return capture.capture(force)
    }

    /** Hash frame terakhir (untuk /state). */
    fun lastScreenshotHash(): String = capture.lastHash()

    fun lastScreenshotAtMs(): Long = capture.lastFrameAtMs()

    fun lastScreenshotBlank(): Boolean = capture.lastFrameBlank()

    fun screenshotError(): String = capture.lastError

    /** Frame JPEG terbaru (ImageReader / root-screencap) untuk preview MainActivity. */
    fun previewFrame(): Pair<ByteArray, String>? = capture.latestFrame()

    // ---- Injeksi sentuh langsung via InputManager (v0.3.2) ----
    //
    // Perintah Pak 28 Nov 2026: sentuhan MATI TOTAL di semua layar
    // virtual — `input -d` exit 0 tapi tap/swipe tidak mendarat
    // (keyevent JALAN, sentuh MATI). Reboot/reinstall/restart host
    // TIDAK memperbaiki (tes ketat pasca-reboot 28 Nov 13:30 WIB:
    // virt1/2/3 semua mati). Root OK. Dugaan: perintah `input`
    // (shell) gagal menyuntik MotionEvent ke display virtual di HP
    // ini (InputManager membuang MotionEvent, tapi KeyEvent lolos).
    // Perbaikan: suntik MotionEvent LANGSUNG via InputManager API
    // (refleksi, karena injectInputEvent @hide) dari dalam aplikasi
    // pemilik display — bypass perintah `input` sepenuhnya.
    // Bila refleksi gagal, pemanggil fallback ke root `input -d`.
    //
    // mode injeksi: ASYNC (1) — tidak blokir; sama seperti `input`.
    // v2.1.0: cache metode injectInputEvent (refleksi sekali saja).
    // 3-arg (event, displayId, mode) = API 30+; bila tidak ada,
    // injeksi langsung tidak bisa (fallback root `input -d`).
    private val injectMethod3: java.lang.reflect.Method? by lazy {
        try {
            val imClass = Class.forName("android.hardware.input.InputManager")
            val m = imClass.getDeclaredMethod(
                "injectInputEvent",
                InputEvent::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
            )
            m.isAccessible = true
            m
        } catch (e: Exception) {
            Log.w(TAG, "injectInputEvent 3-arg tidak ada: ${e.message}")
            null
        }
    }

    private val inputManagerInstance: Any? by lazy {
        try {
            val imClass = Class.forName("android.hardware.input.InputManager")
            imClass.getDeclaredMethod("getInstance").invoke(null)
        } catch (e: Exception) {
            Log.w(TAG, "InputManager.getInstance gagal: ${e.message}")
            null
        }
    }

    /**
     * v2.1.0 — suntik SATU MotionEvent (DOWN/MOVE/UP) ke display virtual.
     * Perbaikan dari v0.3.2 (28 Nov 2026): v0.3.2 memakai
     * `MotionEvent.obtain(downTime, eventTime, action, x, y, 0)` (event
     * sederhana, toolType tidak diset) DAN menyuntik DOWN+UP/MOVE
     * berurutan TANPA jeda waktu nyata — eventTime bilang 50 ms tapi
     * kenyataannya semua event tiba nyaris bersamaan. Hasilnya:
     * tombol sederhana merespons, tapi omnibox tidak fokus, kartu tab
     * tidak terpilih, dan swipe tidak menggulir (RecyclerView butuh
     * MOVE yang tersebar dalam waktu nyata untuk menghitung kecepatan).
     * Perbaikan: (1) bangun MotionEvent LENGKAP seperti perintah
     * `input` — PointerProperties toolType=FINGER + PointerCoords
     * pressure=1/size=1; (2) pemanggil (clickAt/swipeAt) memberi jeda
     * SystemClock.sleep NYATA antar event supaya gestur punya durasi
     * seperti jari asli. Mode injeksi ASYNC (1).
     */
    private fun injectMotionEventDirect(
        action: Int,
        x: Float,
        y: Float,
        downTime: Long,
        eventTime: Long,
    ): Boolean {
        val im = inputManagerInstance ?: return false
        val inject = injectMethod3 ?: return false
        return try {
            val props = arrayOf(
                MotionEvent.PointerProperties().apply {
                    id = 0
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                },
            )
            val coords = arrayOf(
                MotionEvent.PointerCoords().apply {
                    this.x = x
                    this.y = y
                    pressure = 1.0f
                    size = 1.0f
                },
            )
            val ev = MotionEvent.obtain(
                downTime, eventTime, action, 1, props, coords,
                0, 0, 1.0f, 1.0f, 0, 0,
                InputDevice.SOURCE_TOUCHSCREEN, 0,
            )
            try {
                val setDisplayId = MotionEvent::class.java.getMethod(
                    "setDisplayId", Int::class.javaPrimitiveType,
                )
                setDisplayId.invoke(ev, displayId)
            } catch (e: Exception) {
                // API <30 tidak punya setDisplayId — lanjut tanpa itu.
            }
            val result = inject.invoke(im, ev, displayId, 1) as? Boolean ?: false
            ev.recycle()
            if (!result) Log.w(TAG, "injectInputEvent kembalikan false (action=$action x=$x y=$y display=$displayId)")
            result
        } catch (e: Exception) {
            Log.w(TAG, "injeksi langsung gagal: ${e.message}")
            false
        }
    }

    // ---- Klik koordinat (v0.2.7 — "DIKURUNG SENDIRI") ----

    /**
     * Ketuk koordinat (x, y) di display virtual — LANGSUNG root
     * `input -d <displayId> tap x y` (v0.2.7).
     * dispatchGesture DIHAPUS TOTAL: API itu HANYA menargetkan display
     * default (fisik) — itu kebocoran #2 v0.2.6 (layar fisik berubah
     * Recents -> Magisk saat klik). Root input dengan flag -d
     * menargetkan display virtual secara eksplisit (terbukti v0.2.6:
     * tap mendarat tepat di display 13).
     */
    fun clickAt(x: Float, y: Float): ClickResult {
        if (displayId == Display.INVALID_DISPLAY) {
            return ClickResult(false, "none", "display virtual belum dibuat")
        }
        if (x < 0 || x > WIDTH || y < 0 || y > HEIGHT) {
            return ClickResult(false, "none", "koordinat di luar layar ${WIDTH}x$HEIGHT: ($x,$y)")
        }
        // v2.1.0: injeksi langsung dulu. Jeda NYATA 90 ms antara DOWN
        // dan UP — ketukan jari asli punya durasi; tanpa jeda, DOWN+UP
        // tiba bersamaan dan sebagian view (omnibox, kartu tab) tidak
        // mengenalinya sebagai ketukan.
        val now = SystemClock.uptimeMillis()
        val downOk = injectMotionEventDirect(MotionEvent.ACTION_DOWN, x, y, now, now)
        val upOk = if (downOk) {
            SystemClock.sleep(90)
            injectMotionEventDirect(MotionEvent.ACTION_UP, x, y, now, SystemClock.uptimeMillis())
        } else {
            false
        }
        if (downOk && upOk) {
            lastClickMethod = "direct-input"
            Log.i(TAG, "klik-koordinat via injeksi langsung: DOWN+UP ($x,$y) display $displayId")
            return ClickResult(true, "direct-input", "injeksi langsung DOWN+UP ($x,$y) display $displayId")
        }
        Log.w(TAG, "injeksi langsung gagal (down=$downOk up=$upOk) — fallback root input -d")
        if (!RootShell.available) {
            return ClickResult(false, "none", "root tidak tersedia (klik-koordinat butuh root input -d)")
        }
        val xi = x.toInt()
        val yi = y.toInt()
        val r = RootShell.run("input -d $displayId tap $xi $yi", timeoutMs = 10_000)
        val ok = r != null && r.ok &&
            !r.stdout.contains("Error", ignoreCase = true) &&
            !r.stderr.contains("Error", ignoreCase = true) &&
            !r.stderr.contains("usage", ignoreCase = true)
        Log.i(
            TAG,
            "klik-koordinat via root input -d: exit=${r?.exitCode} ok=$ok " +
                "out=${r?.stdout} err=${r?.stderr}",
        )
        if (ok) {
            lastClickMethod = "root-input"
            return ClickResult(true, "root-input", "input -d $displayId tap $xi $yi exit 0")
        }
        return ClickResult(
            false, "root-input",
            "input -d gagal: exit=${r?.exitCode} err=${r?.stderr} out=${r?.stdout}",
        )
    }

    // ---- Geser layar (v0.2.10 — scroll panel native yang di bawah lipatan) ----

    /**
     * Geser (swipe) dari (x1, y1) ke (x2, y2) di display virtual — LANGSUNG
     * root `input -d <displayId> swipe x1 y1 x2 y2 [durasi]` (v0.2.10).
     * Pola sama dengan clickAt (v0.2.7): root input -d menargetkan display
     * virtual secara eksplisit. Dipakai host untuk menggulir panel native
     * yang tidak bisa digeser tombol (DPAD/TAB/PageDown tidak mempan):
     * panel Wallet browser (form impor 12 kolom kata di paling bawah,
     * di bawah daftar chain — import seed Saya64 ke browser3 virt3,
     * 27 Nov 2026) dan tombol mulai Sible (virt2, di bawah lipatan).
     * Koordinat = piksel display 480x854 (sama seperti /screen/click).
     * Durasi milidetik (50..5000, default 300) — swipe lambat = scroll
     * halus; swipe cepat = fling. Kembalikan ClickResult (clicked=true
     * bila perintah exit 0 tanpa Error/usage).
     */
    fun swipeAt(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Int): ClickResult {
        if (displayId == Display.INVALID_DISPLAY) {
            return ClickResult(false, "none", "display virtual belum dibuat")
        }
        if (x1 < 0 || x1 > WIDTH || y1 < 0 || y1 > HEIGHT ||
            x2 < 0 || x2 > WIDTH || y2 < 0 || y2 > HEIGHT
        ) {
            return ClickResult(
                false, "none",
                "koordinat di luar layar ${WIDTH}x$HEIGHT: ($x1,$y1)->($x2,$y2)",
            )
        }
        if (!RootShell.available) {
            return ClickResult(false, "none", "root tidak tersedia (geser butuh root input -d)")
        }
        // v0.3.2: coba injeksi langsung dulu (DOWN + MOVE + UP).
        // Bila injeksi langsung berhasil, JANGAN jalankan `input -d`
        // (mencegah geser ganda).
        run {
            val t0 = SystemClock.uptimeMillis()
            val durL = durationMs.toLong()
            val downOk = injectMotionEventDirect(MotionEvent.ACTION_DOWN, x1, y1, t0, t0)
            var moveOk = downOk
            if (downOk) {
                // v2.1.0: 16 langkah + jeda NYATA tiap langkah — geser
                // jari asli tersebar dalam waktu; tanpa jeda, semua
                // MOVE tiba bersamaan dan RecyclerView tidak menggulir.
                val steps = 16
                val stepMs = durL / steps
                for (i in 1..steps) {
                    SystemClock.sleep(stepMs)
                    val f = i.toFloat() / steps
                    val mx = x1 + (x2 - x1) * f
                    val my = y1 + (y2 - y1) * f
                    val mt = SystemClock.uptimeMillis()
                    if (!injectMotionEventDirect(MotionEvent.ACTION_MOVE, mx, my, t0, mt)) {
                        moveOk = false
                        break
                    }
                }
            }
            val upOk = if (moveOk) {
                injectMotionEventDirect(MotionEvent.ACTION_UP, x2, y2, t0, SystemClock.uptimeMillis())
            } else {
                false
            }
            if (downOk && moveOk && upOk) {
                lastClickMethod = "direct-input"
                Log.i(TAG, "geser via injeksi langsung: ($x1,$y1)->($x2,$y2) ${durationMs}ms display $displayId")
                return ClickResult(
                    true, "direct-input",
                    "injeksi langsung geser ($x1,$y1)->($x2,$y2) display $displayId",
                )
            }
            Log.w(TAG, "injeksi langsung geser gagal (down=$downOk move=$moveOk up=$upOk) — fallback root input -d")
        }
        val x1i = x1.toInt()
        val y1i = y1.toInt()
        val x2i = x2.toInt()
        val y2i = y2.toInt()
        val dur = durationMs.coerceIn(50, 5000)
        val r = RootShell.run(
            "input -d $displayId swipe $x1i $y1i $x2i $y2i $dur",
            timeoutMs = 10_000,
        )
        val ok = r != null && r.ok &&
            !r.stdout.contains("Error", ignoreCase = true) &&
            !r.stderr.contains("Error", ignoreCase = true) &&
            !r.stderr.contains("usage", ignoreCase = true)
        Log.i(
            TAG,
            "geser via root input -d: exit=${r?.exitCode} ok=$ok " +
                "out=${r?.stdout} err=${r?.stderr}",
        )
        if (ok) {
            lastClickMethod = "root-input"
            return ClickResult(true, "root-input", "input -d $displayId swipe $x1i $y1i $x2i $y2i $dur exit 0")
        }
        return ClickResult(
            false, "root-input",
            "input -d gagal: exit=${r?.exitCode} err=${r?.stderr} out=${r?.stdout}",
        )
    }

    // ---- Gulir layar (v0.2.10, item 1 — POST /screen/scroll) ----
    //
    // "down" = isi bergerak ke bawah terlihat seperti jari menggeser ke
    // ATAS (swipe 640 -> 200, konten naik, yang di bawah muncul);
    // "up" = sebaliknya (swipe 200 -> 640). Implementasi = swipeAt
    // dengan koordinat tetap di tengah layar 480x854; durasi 50..5000
    // (default 400) — swipe lambat = scroll halus.
    fun scrollAt(direction: String, durationMs: Int): ClickResult {
        return when (direction.lowercase()) {
            "down" -> swipeAt(240f, 640f, 240f, 200f, durationMs)
            "up" -> swipeAt(240f, 200f, 240f, 640f, durationMs)
            else -> ClickResult(false, "none", "direction harus up|down: $direction")
        }
    }

    // ---- Ketik teks (v0.2.7 — root input text, TANPA keyboard/IME) ----

    /**
     * Ketik teks ke field yang sedang fokus via root
     * `input -d <displayId> text <teks>` (v0.2.7).
     * Menggantikan typing berbasis IME (keyboard/IME hanya ada di layar
     * fisik).
     * Root input menyuntik teks langsung ke field yang fokus, tanpa
     * keyboard tampil. Harus tap field dulu supaya fokus (navigasi URL
     * dilakukan host — lihat catatan v0.2.9 di bawah). Kembalikan true bila perintah jalan (exit 0);
     * bukti sebenarnya adalah screenshot sesudahnya.
     */
    fun typeTextViaRoot(text: String): Boolean {
        if (displayId == Display.INVALID_DISPLAY) return false
        if (!RootShell.available) {
            Log.w(TAG, "ketik via root tidak bisa: root tidak tersedia")
            return false
        }
        if (text.isEmpty()) return false
        // Kutip dengan single-quote untuk shell; escape ' di dalam teks.
        val safe = "'" + text.replace("'", "'\\''") + "'"
        val r = RootShell.run("input -d $displayId text $safe", timeoutMs = 15_000)
        val ok = r != null && r.ok &&
            !r.stderr.contains("Error", ignoreCase = true) &&
            !r.stderr.contains("usage", ignoreCase = true)
        Log.i(
            TAG,
            "ketik via root input -d text: exit=${r?.exitCode} ok=$ok " +
                "len=${text.length} err=${r?.stderr}",
        )
        return ok
    }

    /** Tekan Enter di display virtual (root keyevent 66). */
    fun pressEnterViaRoot(): Boolean = pressKeyViaRoot(66)

    /**
     * v0.2.9 — kirim SATU root keyevent ke display virtual
     * (`input -d <display> keyevent <code>`). Satu ketukan, langsung
     * kembali (~0,3 dtk), tanpa loop — inilah yang dipakai host lewat
     * POST /screen/key untuk menghapus isi omnibox per ketukan (DEL 67 /
     * FORWARD_DEL 112) dengan verifikasi /screenshot antar ketukan.
     * Ini TIDAK mengulang diagnosis v0.2.8: loop 60x keyevent di dalam
     * satu perintah dipotong timeout 15 dtk RootShell — satu keyevent
     * per panggilan tidak pernah kena timeout itu.
     */
    fun pressKeyViaRoot(keycode: Int): Boolean {
        if (displayId == Display.INVALID_DISPLAY) return false
        if (!RootShell.available) return false
        if (keycode < 0 || keycode > 300) return false
        val r = RootShell.run("input -d $displayId keyevent $keycode", timeoutMs = 10_000)
        val ok = r != null && r.ok &&
            !r.stderr.contains("Error", ignoreCase = true) &&
            !r.stderr.contains("usage", ignoreCase = true)
        if (!ok) {
            Log.w(TAG, "keyevent $keycode gagal: exit=${r?.exitCode} err=${r?.stderr}")
        }
        return ok
    }

    // ---- Luncurkan aplikasi asli ke layar virtual ----

    /**
     * Luncurkan aplikasi native (package apapun) ke display ini.
     * Jalur 1 (normal): setLaunchDisplayId — aplikasi pemilik display
     * (v0.2.5, app-owned). Jalur 2 (fallback): root
     * `su -c am start --display N -n <component>` — UID 0 tidak terikat
     * penolakan launchDisplayId (blokir v0.2.4: Permission Denial dari
     * UID aplikasi ke layar milik sistem).
     */
    fun launchPackage(pkg: String): Boolean {
        if (displayId == Display.INVALID_DISPLAY) return false
        lastLaunchConflict = null
        // v0.2.9 pengaman single-instance (best-effort, fail-open):
        // bila package sudah punya jendela di display LAIN, TOLAK —
        // browser single-instance akan tercuri dari layar itu bila
        // tetap diluncurkan ke sini. Relance di display SENDIRI tetap
        // diizinkan (jendela di displayId sendiri bukan konflik).
        val conflict = checkPackageOnOtherDisplay(pkg)
        if (conflict != null) {
            lastLaunchConflict = conflict
            Log.w(TAG, "launch $pkg DITOLAK: $conflict")
            return false
        }
        // Jalur 1: setLaunchDisplayId.
        try {
            val intent = context.packageManager.getLaunchIntentForPackage(pkg)
                ?: return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val opts = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
            context.startActivity(intent, opts.toBundle())
            currentPackage = pkg
            launchedPkgs.add(pkg)
            lastTitle = appLabel(pkg)
            lastUrl = ""
            saveState()
            screenStatus = "ACTIVE"
            Log.i(TAG, "launch $pkg ke display $displayId (setLaunchDisplayId)")
            return true
        } catch (e: Exception) {
            Log.w(TAG, "launch $pkg via setLaunchDisplayId gagal: ${e.message} — coba root am start")
        }
        // Jalur 2: fallback root.
        return launchPackageViaRoot(pkg)
    }

    /**
     * v0.2.9 pengaman single-instance (BEST-EFFORT, FAIL-OPEN — belum
     * teruji di HP, jadi kegagalan cek = izinkan, bukan blokir).
     * Cek apakah [pkg] sudah punya jendela di display SELAIN display
     * virtual ini, lewat `dumpsys window windows` (root). Format yang
     * diparse (Android 11):
     *   Window #N Window{... u0 com.contoh.app/com.contoh.app.Activity}:
     *     mDisplayId=15 ...
     * Kembalikan pesan konflik bila ditemukan jendela [pkg] dengan
     * mDisplayId != displayId sendiri (termasuk display 0/fisik —
     * browser yang sedang dibuka Pak di layar fisik juga akan tercuri
     * bila diluncurkan ke sini). Null bila: tidak ditemukan, dumpsys
     * gagal, atau format tidak dikenali (fail-open).
     * BATASAN: jendela yang sudah tidak terlihat (activity di
     * background tanpa window) tidak terdeteksi — penugasan tetap 1-1
     * antar layar tetap berlaku sebagai pengaman operasional.
     */
    private fun checkPackageOnOtherDisplay(pkg: String): String? {
        if (!RootShell.available) return null
        return try {
            val r = RootShell.run("dumpsys window windows", timeoutMs = 15_000)
                ?: return null
            if (!r.ok) return null
            val windowRe = Regex("""Window\{[^}]*\s+u0\s+(\S+?)/""")
            val displayRe = Regex("""mDisplayId=(\d+)""")
            var curPkg: String? = null
            var curDisplay: Int? = null
            fun flush(): String? {
                val p = curPkg
                val d = curDisplay
                if (p == pkg && d != null && d != displayId) {
                    return "package $pkg sudah jalan di display $d " +
                        "(layar lain) — single-instance, tidak bisa " +
                        "dibuka juga di display $displayId; tutup/pindahkan " +
                        "dulu dari display $d, atau pakai browser lain"
                }
                return null
            }
            for (line in r.stdout.lineSequence()) {
                val t = line.trim()
                if (t.startsWith("Window #") || t.startsWith("Window{")) {
                    flush()?.let { return it }
                    curPkg = windowRe.find(t)?.groupValues?.getOrNull(1)
                    // mDisplayId kadang sebaris dengan Window{...} — cek juga di sini.
                    curDisplay = displayRe.find(t)?.groupValues?.getOrNull(1)?.toIntOrNull()
                } else if (curPkg != null && curDisplay == null) {
                    displayRe.find(t)?.let { curDisplay = it.groupValues[1].toIntOrNull() }
                }
            }
            flush()
        } catch (e: Exception) {
            Log.w(TAG, "cek konflik display gagal (fail-open): ${e.message}")
            null
        }
    }

    /** Fallback root: `su -c am start --display N -n <component>`. */
    private fun launchPackageViaRoot(pkg: String): Boolean {
        if (!RootShell.available) {
            Log.w(TAG, "root fallback launch $pkg tidak bisa: RootShell TIDAK ADA")
            return false
        }
        return try {
            val intent = context.packageManager.getLaunchIntentForPackage(pkg)
                ?: return false
            val comp = intent.component ?: return false
            val compStr = comp.flattenToString()
            val r = RootShell.run(
                "am start --display $displayId -n $compStr",
                timeoutMs = 15_000,
            )
            // `am start` sukses mencetak "Starting: Intent {...}"; bila
            // ditolak, keluarannya mengandung "Error".
            val ok = r != null && r.ok &&
                r.stdout.contains("Starting:") &&
                !r.stdout.contains("Error", ignoreCase = true)
            Log.i(
                TAG,
                "root am start $pkg display $displayId: exit=${r?.exitCode} ok=$ok " +
                    "out=${r?.stdout} err=${r?.stderr}",
            )
            if (ok) {
                currentPackage = pkg
                launchedPkgs.add(pkg)
                lastTitle = appLabel(pkg)
                lastUrl = ""
                saveState()
                screenStatus = "ACTIVE"
            }
            ok
        } catch (e: Exception) {
            Log.w(TAG, "root launch $pkg gagal: ${e.message}")
            false
        }
    }

    /**
     * v0.3.0: matikan (force-stop) satu package — dipakai kill-after-task
     * lewat POST /screen/kill, langsung dari host, TANPA placeholder +
     * stop_app :8789. Root `am force-stop <pkg>`.
     *
     * PENGAMAN: menolak mematikan host virt (package sendiri /
     * com.getgua.virt* manapun) — host tidak boleh bunuh diri atau
     * membunuh layar lain. Menolak juga package kosong.
     * `am force-stop` tidak mengembalikan status sukses/gagal yang
     * bermakna (exit 0 walau package tidak jalan) — true = perintah
     * terkirim via root; verifikasi matinya lewat /state sesudahnya
     * (currentPackage kosong / display tidak lagi menampilkan package itu).
     */
    fun killPackage(pkg: String): Boolean {
        val p = pkg.trim()
        if (p.isEmpty()) {
            Log.w(TAG, "kill ditolak: package kosong")
            return false
        }
        if (p == ScreensConfig.PACKAGE_NAME || p.startsWith("com.getgua.virt")) {
            Log.w(TAG, "kill $p DITOLAK: host virt tidak boleh dimatikan")
            return false
        }
        if (!RootShell.available) {
            Log.w(TAG, "kill $p gagal: RootShell TIDAK ADA")
            return false
        }
        return try {
            val r = RootShell.run("am force-stop $p", timeoutMs = 15_000)
            val ok = r?.ok == true
            Log.i(TAG, "kill $p -> ok=$ok exit=${r?.exitCode} err=${r?.stderr}")
            if (ok) {
                launchedPkgs.remove(p)
                if (currentPackage == p) {
                    currentPackage = null
                    saveState()
                }
            }
            ok
        } catch (e: Exception) {
            Log.w(TAG, "kill $p gagal: ${e.message}")
            false
        }
    }

    // ---- v0.2.9: NAVIGASI DIHAPUS DARI APLIKASI (perintah Pak "GOTO dihapus") ----
    //
    // launchUrl() + navigateViaOmnibox() + resolveBrowserPackage()
    // DIHAPUS TOTAL di v0.2.9. Alasan (diagnosis v0.2.8): loop bersih
    // omnibox 60x keyevent dipotong timeout 15 dtk RootShell (tiap
    // keyevent ~340 mdtk, 60x butuh ~20 dtk) sehingga FORWARD_DEL hanya
    // jalan ~44x dan sisa 14 karakter; plus `input -d text` memotong
    // 2 karakter ekor string panjang di dalam injeksi itu sendiri.
    // Navigasi kini dilakukan HOST, bukan aplikasi:
    //   1. POST /screen/launch {package} — luncurkan browser ke display ini
    //   2. POST /screen/click {omnibox x,y} — tap omnibox (koordinat di bawah)
    //   3. POST /screen/key {keycode:112/67} berulang, satu ketukan per
    //      panggilan, + GET /screenshot antar ketukan sampai omnibox bersih
    //   4. POST /screen/type {text} — ketik URL dalam 2 chunk (jeda antar chunk)
    //   5. GET /screenshot — verifikasi URL utuh sebelum submit
    //   6. POST /screen/click {tombol GO} (atau /screen/key 66 Enter)
    // TIDAK ADA timeout yang dinaikkan (perintah Pak "Gausah kasih timeout").
    // TIDAK ADA VIEW intent, TIDAK ADA dispatchGesture, TIDAK ADA :8767 —
    // ketiganya tetap 0 di aplikasi ini sejak v0.2.7.

    private fun appLabel(pkg: String): String {
        return try {
            val info = context.packageManager.getApplicationInfo(pkg, 0)
            context.packageManager.getApplicationLabel(info).toString()
        } catch (e: Exception) {
            pkg
        }
    }

    // ---- State tersimpan (fitur (2): lanjut dari tempat terakhir) ----

    private fun saveState() {
        try {
            stateFile.writeText(
                MiniJson.obj(
                    "lastUrl" to lastUrl,
                    "lastTitle" to lastTitle,
                    "currentPackage" to (currentPackage ?: ""),
                )
            )
        } catch (e: Exception) {
        }
    }

    private fun restoreState() {
        try {
            if (!stateFile.exists()) return
            val m = MiniJson.parseObject(stateFile.readText())
            lastUrl = m["lastUrl"] ?: ""
            lastTitle = m["lastTitle"] ?: ""
            currentPackage = m["currentPackage"]?.ifBlank { null }
        } catch (e: Exception) {
        }
    }
}
