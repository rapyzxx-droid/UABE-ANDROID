package com.rapyzxx.uabe

import android.content.Context
import android.net.Uri

data class TexItem(
    val name: String,
    val id: Long,
    val size: Long
)

/**
 * Pemisah antara UI dan mesin bundle.
 * Nanti DemoEngine diganti mesin asli (baca UnityFS, decode/encode tekstur)
 * tanpa mengubah UI.
 */
interface BundleEngine {
    fun listTextures(ctx: Context, bundle: Uri): List<TexItem>
    fun exportPng(ctx: Context, item: TexItem, dest: Uri): String
    fun importPng(ctx: Context, item: TexItem, src: Uri): String
    fun saveBundle(ctx: Context, dest: Uri): String
}

/** Data contoh agar tampilan bisa dites dulu. Belum membaca bundle sungguhan. */
object DemoEngine : BundleEngine {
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

    override fun exportPng(ctx: Context, item: TexItem, dest: Uri) =
        "Engine belum tersambung: export ${item.name} belum dilakukan"

    override fun importPng(ctx: Context, item: TexItem, src: Uri) =
        "Engine belum tersambung: import ke ${item.name} belum dilakukan"

    override fun saveBundle(ctx: Context, dest: Uri) =
        "Engine belum tersambung: bundle belum disimpan"
}
