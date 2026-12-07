package com.rapyzxx.uabe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri

data class TexItem(
    val name: String,
    val id: Long,
    val size: Long
) {
    // Dihitung SEKALI saat objek dibuat, bukan setiap baris di-recompose saat scroll.
    val nameLower: String = name.lowercase()
    val subtitle: String = "id: $id • ${fmtSize(size)}"
    val infoLine: String = "$subtitle • Texture2D"
}

/**
 * Pemisah antara UI dan mesin bundle.
 * Semua fungsi ini dipanggil dari background thread (Dispatchers.IO / Default),
 * jadi aman untuk pekerjaan berat (baca bundle, decode tekstur).
 */
interface BundleEngine {
    /** false = masih data contoh (UI menampilkan keterangan di preview). */
    val connected: Boolean

    fun listTextures(ctx: Context, bundle: Uri): List<TexItem>

    /** Kembalikan bitmap yang SUDAH di-downscale (sisi terpanjang <= maxSize), null jika gagal. */
    fun loadPreview(ctx: Context, item: TexItem, maxSize: Int): Bitmap?

    fun exportPng(ctx: Context, item: TexItem, dest: Uri): String
    fun importPng(ctx: Context, item: TexItem, src: Uri): String
    fun saveBundle(ctx: Context, dest: Uri): String
}

/** Data contoh agar tampilan bisa dites dulu. Belum membaca bundle sungguhan. */
object DemoEngine : BundleEngine {
    override val connected = false

    override fun listTextures(ctx: Context, bundle: Uri): List<TexItem> {
        val base = listOf(
            TexItem("IceWall_Bunker_New_Sutorito_ON", -8915490762217154673, 220),
            TexItem("IceWall_Bunker_New_Angelical_D", -7871297823854182242, 64_100),
            TexItem("3P_EW_Grenade_Superstar_D", -7882362714112172606, 212),
            TexItem("IceWall_Bunker_Thunder_N", -7684153735740882054, 208),
            TexItem("IceWall_Bunker_Musicfest_M", -7011223344556677, 1_048_576)
        )
        val extra = (1..40).map {
            TexItem("Texture_%02d".format(it), -1000L * it, 1_024L * it)
        }
        return base + extra
    }

    /** Preview contoh: gradien + kotak-kotak, warna beda untuk tiap tekstur. */
    override fun loadPreview(ctx: Context, item: TexItem, maxSize: Int): Bitmap? {
        val s = minOf(maxSize, 512)
        val f = s.toFloat()
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val hue = (((item.id % 360) + 360) % 360).toFloat()
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(
            0f, 0f, f, f,
            Color.HSVToColor(floatArrayOf(hue, 0.5f, 0.9f)),
            Color.HSVToColor(floatArrayOf((hue + 60f) % 360f, 0.6f, 0.35f)),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, f, f, p)
        val g = Paint().apply { color = Color.argb(40, 255, 255, 255) }
        val cell = f / 8f
        for (y in 0 until 8) for (x in 0 until 8) {
            if ((x + y) % 2 == 0) c.drawRect(x * cell, y * cell, (x + 1) * cell, (y + 1) * cell, g)
        }
        return bmp
    }

    override fun exportPng(ctx: Context, item: TexItem, dest: Uri) =
        "Engine belum tersambung: export ${item.name} belum dilakukan"

    override fun importPng(ctx: Context, item: TexItem, src: Uri) =
        "Engine belum tersambung: import ke ${item.name} belum dilakukan"

    override fun saveBundle(ctx: Context, dest: Uri) =
        "Engine belum tersambung: bundle belum disimpan"
}
