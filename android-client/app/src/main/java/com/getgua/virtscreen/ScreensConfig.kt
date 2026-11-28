package com.getgua.virtscreen

/**
 * Konfigurasi Getgua virtual v2.0.0 — DITULIS TANGAN, bukan digenerate build.
 *
 * Satu aplikasi (com.getgua.layarvirtual), SATU proses, 8 layar virtual
 * kosong (480x854 dpi 160) + 8 server HTTP (satu per layar).
 *
 * Layar 1..8 = port :8781..:8788 (8780 + id). TIDAK ADA tugas default,
 * TIDAK ADA antrean, TIDAK ADA browser bawaan — layar mulai KOSONG,
 * aplikasi diluncurkan nanti via POST /screen/launch.
 *
 * ON/OFF per layar (Pak 28 Nov 2026 ~17:15–17:21 WIB): saklarnya ada di
 * getgua client (:8789, SELALU ON) lewat POST /virt/power — BUKAN lewat
 * API layar itu sendiri, karena port layar MATI saat layarnya OFF dan
 * sleep saja kurang bersih (aplikasi tetap stay di layar). OFF = bersih
 * total: force-stop aplikasi di layar itu + hancurkan display + matikan
 * servernya. ON = display baru yang kosong + server hidup.
 *
 * Screen sharing (v2.0.0): tiap layar bisa di-stream (MJPEG) ke aplikasi
 * penonton "screen sharing" — satu sesi maks 5 menit (default, bisa
 * dicustom), berhenti sendiri walau masih ditonton.
 *
 * Identitas perangkat (Android ID, model, fingerprint) TIDAK diubah.
 */
object ScreensConfig {
    const val PACKAGE_NAME = "com.getgua.layarvirtual"
    const val VERSION_NAME = "2.0.0"
    const val VERSION_CODE = 5
    const val APP_NAME = "Getgua virtual"

    /** Satu layar virtual: id, port API, nama display, suffix file data. */
    data class ScreenDef(
        val id: Int,
        val port: Int,
        val displayName: String,
        val dataSuffix: String,
    )

    const val SCREEN_COUNT = 8

    /** Layar 1..8 — port 8781..8788. */
    val SCREENS: List<ScreenDef> = (1..SCREEN_COUNT).map { id ->
        ScreenDef(
            id = id,
            port = 8780 + id,
            displayName = "Layar8-$id",
            dataSuffix = "s$id",
        )
    }

    fun defFor(id: Int): ScreenDef? = SCREENS.firstOrNull { it.id == id }
}
