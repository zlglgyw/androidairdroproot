package com.getgua.client

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.getgua.virtscreen.ScreensService

/**
 * Nyalakan service otomatis sesudah HP reboot.
 *
 * Catatan: receiver ini baru bekerja sesudah Pak membuka aplikasi
 * sekali (Android tidak mengirim BOOT_COMPLETED ke aplikasi yang
 * belum pernah dibuka).
 *
 * Gabungan v1.1.0 (28 Nov 2026): satu receiver menyalakan DUA service —
 * ClientService (server kendali :8789) dan ScreensService (8 layar
 * virtual :8781–:8788) — juga sesudah aplikasi di-update
 * (MY_PACKAGE_REPLACED), supaya layar yang tersimpan ON kembali hidup.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                try {
                    context.startForegroundService(Intent(context, ClientService::class.java))
                } catch (_: Exception) {
                    // Diabaikan: service bisa dinyalakan manual dari aplikasi.
                }
                try {
                    context.startForegroundService(ScreensService.startIntent(context))
                } catch (_: Exception) {
                    // Diabaikan: layar bisa dinyalakan manual dari aplikasi.
                }
            }
        }
    }
}
