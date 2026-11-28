package com.getgua.virtscreen

import android.content.Context
import android.os.Process
import android.util.Log

/**
 * Helper root shell (v0.2.3 + root) — perintah Pak 26 Nov 2026 13:09 WIB:
 * "Bangun dengan akses root — aplikasinya, biar punya akses root, biar ga ke kill."
 *
 * Menjalankan perintah lewat `su -c <cmd>` (Magisk). Dipakai untuk:
 *  (1) ANTI-KILL: masukkan paket sendiri ke whitelist Doze
 *      (`dumpsys deviceidle whitelist +<package>`), set OOM adjustment
 *      proses sendiri ke -1000 (`/proc/<pid>/oom_score_adj`) supaya
 *      low-memory killer menghindarinya, dan izinkan background via appops.
 *  (2) DIAGNOSA priv-app (teori Pak: sistem menganggap aplikasi sebagai
 *      aplikasi biasa): cek apakah APK sendiri ada di /system/priv-app.
 *
 * SEMUA pemakaian dibungkus try-catch + timeout: bila root ditolak /
 * tidak ada, JANGAN crash — catat di log + Status "Root: TIDAK ADA",
 * aplikasi tetap jalan (graceful degradation). Pemanggilan PERTAMA
 * `su` akan memunculkan dialog Magisk di layar fisik ("Izinkan akses
 * root?") — Pak tap "Izinkan" sekali (centang "ingat pilihan" bila ada);
 * sesudah itu su berjalan diam-diam tanpa dialog.
 *
 * JUJUR (anti-kill): root membuat service JAUH lebih sulit dimatikan
 * (Doze whitelist + oom -1000 + appops background allow), tapi 100%
 * tidak bisa di-kill itu tetap tidak ada di Android — kalau RAM
 * benar-benar habis, LMK tetap bisa mematikan proses. Bila mati,
 * START_STICKY + BootReceiver + onTaskRemoved menghidupkannya lagi.
 * OOM adjustment juga bisa ditulis ulang sistem (lmkd) saat status
 * proses berubah — karena itu applyAntiKill dijalankan tiap kali
 * service start (bukan sekali saja).
 */
object RootShell {
    private const val TAG = "RootShell"

    data class Result(val exitCode: Int, val stdout: String, val stderr: String) {
        val ok: Boolean get() = exitCode == 0
    }

    @Volatile
    var available: Boolean = false
        private set

    @Volatile
    var lastError: String = ""
        private set

    @Volatile
    var apkPath: String = ""
        private set

    @Volatile
    var isSystemApp: Boolean = false
        private set

    @Volatile
    var privAppCopyPresent: Boolean = false
        private set

    @Volatile
    var whitelistOk: Boolean = false
        private set

    @Volatile
    var oomOk: Boolean = false
        private set

    @Volatile
    var oomValue: String = ""
        private set

    @Volatile
    var appopsOk: Boolean = false
        private set

    @Volatile
    var setupDone: Boolean = false
        private set

    /** Satu baris ringkas untuk Status MainActivity + /state. */
    fun statusLine(): String {
        val root = if (available) "OK" else "TIDAK ADA"
        val sys = if (isSystemApp) "YA" else "TIDAK"
        return "Root: $root | SystemApp: $sys | APK: ${apkPath.ifBlank { "?" }}"
    }

    /** Jalankan satu perintah shell sebagai root. Null bila su tidak bisa dijalankan. */
    fun run(cmd: String, timeoutMs: Long = 15_000): Result? {
        return try {
            val proc = ProcessBuilder("su", "-c", cmd)
                .redirectErrorStream(false)
                .start()
            val finished = proc.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (!finished) {
                try {
                    proc.destroyForcibly()
                } catch (e: Exception) {
                }
                return Result(-1, "", "timeout ${timeoutMs}ms")
            }
            val out = proc.inputStream.bufferedReader().readText().trim()
            val err = proc.errorStream.bufferedReader().readText().trim()
            Result(proc.exitValue(), out, err)
        } catch (e: Exception) {
            Log.w(TAG, "su -c gagal: ${e.message}")
            null
        }
    }

    /** Cek root tersedia (uid=0). */
    @Synchronized
    fun check(): Boolean {
        val r = run("id", timeoutMs = 10_000)
        available = r != null && r.ok && r.stdout.contains("uid=0")
        if (!available) {
            lastError = (r?.let { "exit=${it.exitCode} ${it.stderr.trim()} ${it.stdout.trim()}" }
                ?: "su tidak bisa dijalankan").trim()
        } else {
            lastError = ""
        }
        Log.i(TAG, "root tersedia: $available ($lastError)")
        return available
    }

    /** Diagnosa priv-app: dari mana APK ini dimuat (tanpa root pun bisa). */
    fun diagnose(context: Context) {
        try {
            apkPath = context.applicationInfo.sourceDir ?: ""
        } catch (e: Exception) {
            apkPath = ""
        }
        isSystemApp = apkPath.startsWith("/system/")
        // Konfirmasi via su: apakah ada salinan di /system/priv-app?
        if (available) {
            val pkg = context.packageName
            val r1 = run("[ -d /system/priv-app/$pkg ] && echo YA || echo TIDAK")
            val r2 = run("[ -d /system/product/priv-app/$pkg ] && echo YA || echo TIDAK")
            privAppCopyPresent = (r1?.stdout?.contains("YA") == true) ||
                (r2?.stdout?.contains("YA") == true)
        }
        Log.i(TAG, "diagnosa: apk=$apkPath systemApp=$isSystemApp privAppCopy=$privAppCopyPresent")
    }

    /**
     * Anti-kill via root — dipanggil tiap kali service start.
     *  - Doze whitelist: dumpsys deviceidle whitelist +<pkg>
     *  - OOM: echo -1000 > /proc/<pid>/oom_score_adj (lalu baca balik)
     *  - Background: appops RUN_IN_BACKGROUND + RUN_ANY_IN_BACKGROUND allow
     */
    fun applyAntiKill(context: Context) {
        if (!available) return
        val pkg = context.packageName
        try {
            val w = run("dumpsys deviceidle whitelist +$pkg")
            val check = run("dumpsys deviceidle whitelist")
            whitelistOk = (w?.ok == true) &&
                (check?.stdout?.contains(pkg) == true)
            Log.i(TAG, "doze whitelist $pkg: $whitelistOk")
        } catch (e: Exception) {
            Log.w(TAG, "doze whitelist gagal: ${e.message}")
        }
        try {
            val pid = Process.myPid()
            val w = run("echo -1000 > /proc/$pid/oom_score_adj")
            val back = run("cat /proc/$pid/oom_score_adj")
            oomValue = back?.stdout?.trim() ?: ""
            oomOk = (w?.ok == true) && oomValue == "-1000"
            Log.i(TAG, "oom_score_adj pid=$pid: $oomValue (ok=$oomOk)")
        } catch (e: Exception) {
            Log.w(TAG, "oom_score_adj gagal: ${e.message}")
        }
        try {
            val a1 = run("appops set --uid $pkg RUN_IN_BACKGROUND allow")
            val a2 = run("appops set --uid $pkg RUN_ANY_IN_BACKGROUND allow")
            appopsOk = (a1?.ok == true) && (a2?.ok == true)
            Log.i(TAG, "appops background $pkg: $appopsOk")
        } catch (e: Exception) {
            Log.w(TAG, "appops gagal: ${e.message}")
        }
    }

    /**
     * Entry point — dipanggil dari service onCreate (background thread)
     * dan dari MainActivity onCreate (background thread). Idempotent dan
     * sinkron: bila dua pemanggil bersamaan, yang kedua menunggu.
     * Selalu jalan sampai selesai (tanpa root pun): diagnose sourceDir
     * tidak butuh root, dan anti-kill dilewati bila root tidak ada.
     */
    @Synchronized
    fun setup(context: Context) {
        try {
            check()
            diagnose(context.applicationContext)
            if (available) applyAntiKill(context.applicationContext)
        } catch (e: Exception) {
            Log.w(TAG, "setup root gagal: ${e.message}")
        } finally {
            setupDone = true
        }
    }
}
