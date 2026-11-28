package com.getgua.virtscreen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.PixelFormat
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Display
import android.view.Surface
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/**
 * Mesin screenshot layar virtual — v0.2.6 (26 Nov 2026).
 *
 * "MATA" pengganti /ui-dump: /ui-dump KOSONG di semua salinan v0.2.5
 * karena Android 11 / Infinix TIDAK mengembalikan jendela VirtualDisplay
 * buatan aplikasi ke AccessibilityService.getWindows() (terbukti 15:53
 * WIB — bukan salah instalasi, bukan salah config). Satu-satunya cara
 * membaca layar virtual adalah MENANGKAP GAMBARnya + mengeklik pakai
 * koordinat (root `input -d` — v0.2.7, dispatchGesture DIHAPUS).
 *
 * DUA MODE (dipilih otomatis saat display dibuat, lihat
 * VirtualScreenHost.start()):
 *  (1) IMAGEREADER — display dibuat DENGAN surface ImageReader
 *      (480x854 RGBA_8888). Hipotesis kunci v0.2.6 (BELUM TERUJI
 *      sebelum build ini): layar milik aplikasi + surface TIDAK
 *      menuntut CAPTURE_VIDEO_OUTPUT — v0.2.3 hanya membuktikan flag
 *      PUBLIC yang melempar SecurityException. Frame masuk lewat
 *      OnImageAvailableListener (HandlerThread sendiri), diubah jadi
 *      JPEG kualitas rendah (~20-40 KB), di-hash.
 *  (2) ROOT_SCREENCAP — fallback bila createVirtualDisplay + surface
 *      melempar SecurityException: display dibuat surface NULL
 *      (seperti v0.2.5) dan /screenshot dijalankan lewat root
 *      `screencap -d <displayId> -p <file>` (SurfaceFlinger).
 *      CATATAN: root screencap di display TANPA surface BELUM TERUJI —
 *      SurfaceFlinger mungkin tidak me-render display tanpa surface
 *      (hasil bisa hitam/kosong); hasil diuji + dilaporkan apa adanya.
 *  (3) NONE — tidak ada ImageReader DAN tidak ada root: /screenshot
 *      tidak tersedia (HTTP 501).
 *
 * SCREENSHOT HEMAT (tambahan Pak #1, 26 Nov 15:59 WIB):
 *  - JPEG kualitas rendah (55) + resolusi layar virtual 480x854.
 *  - /screenshot HANYA mengembalikan gambar bila isi layar BERUBAH
 *    (hash SHA-256 frame terbaru != hash frame terakhir yang dikirim).
 *    Bila sama -> kembalikan {"unchanged":true, "hash":...} TANPA
 *    gambar (hemat bandwidth; layar diam = tidak ada gambar dikirim).
 *    Paksa kirim ulang dengan ?force=1.
 *  - Frame baru HANYA tiba bila ada perubahan di layar (ImageReader
 *    tidak memproduksi frame untuk layar statis) — jadi "terus-terusan
 *    kirim layar" TIDAK terjadi; gambar hanya diambil saat dibutuhkan
 *    (titik keputusan), bukan stream video.
 *
 * v0.2.7 (26 Nov 2026): frame terbaru diekspos lewat latestFrame()
 * untuk preview MainActivity (ImageView di bawah menu — refresh hanya
 * saat aplikasi dibuka). Mode ROOT_SCREENCAP kini juga menyimpan
 * frame terakhir ke latestJpeg supaya preview jalan di kedua mode.
 * TANPA jalur capture baru — preview memakai frame yang sudah ada.
 *
 * TIDAK PERNAH crash service: semua kegagalan (tidak ada frame, file
 * screencap kosong, decode gagal) ditangkap -> CaptureResult.Error
 * dengan pesan yang jelas. Image selalu ditutup (maxImages=2, bila
 * tidak ditutup reader macet).
 */
class ScreenCapture(
    private val context: Context,
    private val width: Int,
    private val height: Int,
) {
    companion object {
        private const val TAG = "ScreenCapture"
        const val JPEG_QUALITY = 55
        private const val FIRST_FRAME_WAIT_MS = 2_000L
        /**
         * v0.2.10 (item 2, koreksi 27 Nov 2026 ~02:58 WIB): bila frame
         * ImageReader terakhir lebih tua dari ini, /screenshot mencoba
         * refresh paksa lewat root screencap — supaya "basi" karena
         * capture macet bisa dibedakan dari "layar memang statis".
         * Perilaku hemat DIPERTAHANKAN: layar statis tetap mengembalikan
         * {"unchanged":true} tanpa gambar (itu fitur, bukan bug).
         */
        private const val STALE_REFRESH_MS = 10_000L
    }

    enum class Mode { IMAGEREADER, ROOT_SCREENCAP, NONE }

    sealed class CaptureResult {
        /** Gambar JPEG segar (berubah sejak kiriman terakhir, atau force). */
        data class Image(
            val jpeg: ByteArray,
            val hash: String,
            val mode: Mode,
            val blank: Boolean,
        ) : CaptureResult()

        /** Isi layar sama dengan kiriman terakhir — tidak ada gambar. */
        data class Unchanged(val hash: String, val mode: Mode, val bytes: Int) :
            CaptureResult()

        data class Error(val message: String, val mode: Mode) : CaptureResult()
    }

    @Volatile
    var mode: Mode = Mode.NONE
        private set

    /** Pesan error terakhir (untuk /state + /test). */
    @Volatile
    var lastError: String = ""
        private set

    @Volatile
    private var reader: ImageReader? = null

    @Volatile
    private var displayId: Int = Display.INVALID_DISPLAY

    private var shotThread: HandlerThread? = null
    private var shotHandler: Handler? = null

    @Volatile
    private var latestJpeg: ByteArray? = null

    @Volatile
    private var latestHash: String = ""

    @Volatile
    private var latestBlank: Boolean = true

    @Volatile
    private var latestAtMs: Long = 0L

    @Volatile
    private var lastSentHash: String = ""

    /** Hash frame terakhir yang dikirim ke klien (untuk /state). */
    fun lastHash(): String = latestHash

    fun lastFrameAtMs(): Long = latestAtMs

    fun lastFrameBlank(): Boolean = latestBlank

    /**
     * Frame JPEG terbaru + hash-nya (v0.2.7 — untuk preview MainActivity).
     * Null bila belum ada frame (display baru dibuat / belum ada konten).
     * TANPA jalur capture baru: ini frame ImageReader yang sudah ada
     * (atau frame root-screencap terakhir bila mode root-screencap).
     */
    fun latestFrame(): Pair<ByteArray, String>? {
        val j = latestJpeg ?: return null
        return Pair(j, latestHash)
    }

    // ---- Mode IMAGEREADER ----

    /**
     * Buat ImageReader + kembalikan surface-nya untuk
     * DisplayManager.createVirtualDisplay. Mode BELUM diaktifkan —
     * panggil activateReaderMode() SESUDAH createVirtualDisplay
     * berhasil; bila gagal, panggil discardReader().
     */
    fun createReaderSurface(): Surface {
        val r = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        val t = HandlerThread("virtshot").apply { start() }
        shotThread = t
        val h = Handler(t.looper)
        shotHandler = h
        r.setOnImageAvailableListener({ rd ->
            try {
                val img = rd.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    imageToJpeg(img)?.let { (jpeg, hash, blank) ->
                        latestJpeg = jpeg
                        latestHash = hash
                        latestBlank = blank
                        latestAtMs = System.currentTimeMillis()
                    }
                } finally {
                    try {
                        img.close()
                    } catch (e: Exception) {
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "proses frame ImageReader gagal: ${e.message}")
            }
        }, h)
        reader = r
        Log.i(TAG, "ImageReader ${width}x$height RGBA_8888 siap (surface untuk display)")
        return r.surface
    }

    /** createVirtualDisplay + surface BERHASIL — aktifkan mode ImageReader. */
    fun activateReaderMode() {
        mode = Mode.IMAGEREADER
        lastError = ""
        Log.i(TAG, "mode screenshot: IMAGEREADER")
    }

    /** createVirtualDisplay + surface GAGAL — buang reader yang tak terpakai. */
    fun discardReader() {
        try {
            reader?.close()
        } catch (e: Exception) {
        }
        reader = null
        try {
            shotThread?.quitSafely()
        } catch (e: Exception) {
        }
        shotThread = null
        shotHandler = null
        latestJpeg = null
        latestHash = ""
        latestAtMs = 0L
        Log.i(TAG, "ImageReader dibuang (fallback surface NULL)")
    }

    // ---- Mode ROOT_SCREENCAP ----

    /** Display dibuat surface NULL — screenshot lewat root screencap. */
    fun activateRootMode(dispId: Int) {
        displayId = dispId
        mode = Mode.ROOT_SCREENCAP
        lastError = ""
        Log.i(TAG, "mode screenshot: ROOT_SCREENCAP (display $dispId)")
    }

    fun setNone(reason: String) {
        mode = Mode.NONE
        lastError = reason
        Log.w(TAG, "mode screenshot: NONE ($reason)")
    }

    /** DisplayId untuk root screencap (diisi host.start() di semua mode). */
    fun setDisplayId(dispId: Int) {
        displayId = dispId
    }

    // ---- Pengambilan gambar ----

    /**
     * Ambil screenshot (hemat: kembalikan Unchanged bila frame sama
     * dengan kiriman terakhir, kecuali force=true).
     *
     * v0.2.10 (item 2): (a) pemanggil bisa membedakan "layar statis"
     * dari "capture macet" lewat hash + waktu frame terakhir
     * (latestAtMs — diekspos service lewat header X-Shot-AtMs);
     * (b) bila force=true ATAU frame terakhir lebih tua dari
     * STALE_REFRESH_MS, coba refresh paksa lewat root screencap
     * (captureViaRoot) — jangan cuma kirim ulang JPEG lama. Bila root
     * gagal, fallback ke frame ImageReader terakhir.
     */
    fun capture(force: Boolean): CaptureResult {
        return when (mode) {
            Mode.NONE -> CaptureResult.Error(
                "screenshot tidak tersedia (mode none: " +
                    lastError.ifBlank { "display tanpa surface dan tanpa root" } + ")",
                mode,
            )
            Mode.IMAGEREADER -> {
                // v0.2.10: refresh paksa bila diminta / frame sudah tua.
                val ageMs = System.currentTimeMillis() - latestAtMs
                if ((force || ageMs > STALE_REFRESH_MS) && displayId != Display.INVALID_DISPLAY) {
                    captureViaRoot()?.let { (jpeg, hash, blank) ->
                        latestJpeg = jpeg
                        latestHash = hash
                        latestBlank = blank
                        latestAtMs = System.currentTimeMillis()
                        Log.i(TAG, "refresh paksa root screencap (force=$force ageMs=$ageMs)")
                    }
                }
                val frame = latestFrameOrWait()
                    ?: return CaptureResult.Error(
                        "belum ada frame dari ImageReader (layar mungkin belum me-render; " +
                            "coba lagi sesudah navigasi oleh host)",
                        mode,
                    )
                val (jpeg, hash, blank) = frame
                if (!force && lastSentHash.isNotEmpty() && hash == lastSentHash) {
                    CaptureResult.Unchanged(hash, mode, jpeg.size)
                } else {
                    lastSentHash = hash
                    CaptureResult.Image(jpeg, hash, mode, blank)
                }
            }
            Mode.ROOT_SCREENCAP -> {
                val frame = captureViaRoot()
                    ?: return CaptureResult.Error(lastError, mode)
                val (jpeg, hash, blank) = frame
                // Simpan sebagai frame terbaru (v0.2.7 — supaya preview
                // MainActivity jalan juga di mode root-screencap).
                latestJpeg = jpeg
                latestHash = hash
                latestBlank = blank
                latestAtMs = System.currentTimeMillis()
                if (!force && lastSentHash.isNotEmpty() && hash == lastSentHash) {
                    CaptureResult.Unchanged(hash, mode, jpeg.size)
                } else {
                    lastSentHash = hash
                    CaptureResult.Image(jpeg, hash, mode, blank)
                }
            }
        }
    }

    /** Frame terbaru; tunggu sampai 2 detik bila belum ada frame pertama. */
    private fun latestFrameOrWait(): Triple<ByteArray, String, Boolean>? {
        val deadline = System.currentTimeMillis() + FIRST_FRAME_WAIT_MS
        while (System.currentTimeMillis() < deadline) {
            val j = latestJpeg
            if (j != null) return Triple(j, latestHash, latestBlank)
            try {
                Thread.sleep(100)
            } catch (e: InterruptedException) {
                return null
            }
        }
        return null
    }

    /** Tangkap via root `screencap -d <displayId> -p <file>` (SurfaceFlinger). */
    private fun captureViaRoot(): Triple<ByteArray, String, Boolean>? {
        if (!RootShell.available) {
            lastError = "root tidak tersedia untuk screencap"
            return null
        }
        val tmp = File(context.cacheDir, "shot-$displayId.png")
        val r = RootShell.run(
            "screencap -d $displayId -p ${tmp.absolutePath}",
            timeoutMs = 15_000,
        )
        if (r == null || !r.ok) {
            lastError = "screencap -d gagal: exit=${r?.exitCode} " +
                "err=${r?.stderr} out=${r?.stdout}"
            Log.w(TAG, lastError)
            return null
        }
        if (!tmp.exists() || tmp.length() == 0L) {
            lastError = "screencap tidak menghasilkan file (display $displayId mungkin " +
                "tidak di-render SurfaceFlinger tanpa surface)"
            Log.w(TAG, lastError)
            return null
        }
        val bmp = BitmapFactory.decodeFile(tmp.absolutePath)
        if (bmp == null) {
            lastError = "screencap: PNG tidak bisa dibaca (${tmp.length()} byte)"
            return null
        }
        try {
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            val blank = isBlank(bmp)
            val bytes = out.toByteArray()
            return Triple(bytes, sha256Hex(bytes), blank)
        } finally {
            try {
                bmp.recycle()
            } catch (e: Exception) {
            }
            try {
                tmp.delete()
            } catch (e: Exception) {
            }
        }
    }

    /** Ubah frame ImageReader -> JPEG + hash + penanda blank (satu warna). */
    private fun imageToJpeg(img: Image): Triple<ByteArray, String, Boolean>? {
        return try {
            val plane = img.planes[0]
            val buffer = plane.buffer
            val rowStride = plane.rowStride
            val pixelStride = plane.pixelStride
            if (pixelStride <= 0) return null
            val rowPixels = rowStride / pixelStride
            buffer.rewind()
            val bmp = Bitmap.createBitmap(rowPixels, height, Bitmap.Config.ARGB_8888)
            bmp.copyPixelsFromBuffer(buffer)
            // Potong padding baris (rowStride bisa lebih lebar dari width).
            val cropped = if (rowPixels != width) {
                val c = Bitmap.createBitmap(bmp, 0, 0, width, height)
                bmp.recycle()
                c
            } else {
                bmp
            }
            try {
                val out = ByteArrayOutputStream()
                cropped.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                val blank = isBlank(cropped)
                val bytes = out.toByteArray()
                Triple(bytes, sha256Hex(bytes), blank)
            } finally {
                try {
                    cropped.recycle()
                } catch (e: Exception) {
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "imageToJpeg gagal: ${e.message}")
            null
        }
    }

    /** True bila semua sampel piksel berwarna sama (layar hitam/kosong). */
    private fun isBlank(bmp: Bitmap): Boolean {
        val w = bmp.width
        val h = bmp.height
        var first = 0
        var haveFirst = false
        var i = 0
        while (i < 8) {
            var j = 0
            while (j < 8) {
                val px = bmp.getPixel((i * w) / 8 + w / 16, (j * h) / 8 + h / 16)
                if (!haveFirst) {
                    first = px
                    haveFirst = true
                } else if (px != first) {
                    return false
                }
                j++
            }
            i++
        }
        return true
    }

    private fun sha256Hex(bytes: ByteArray): String {
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            val d = md.digest(bytes)
            val sb = StringBuilder(d.size * 2)
            for (b in d) sb.append(String.format("%02x", b.toInt() and 0xff))
            sb.toString()
        } catch (e: Exception) {
            bytes.size.toString()
        }
    }

    /** Lepas ImageReader + thread (dipanggil host.stop()). */
    fun stop() {
        discardReader()
        displayId = Display.INVALID_DISPLAY
        lastSentHash = ""
        mode = Mode.NONE
    }
}
