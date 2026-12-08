package com.rapyzxx.uabe

import android.content.Context
import android.net.Uri

/** Nama panggilan file (hanya di aplikasi) dan bookmark tekstur. */
object Marks {
    private fun prefs(c: Context) = c.getSharedPreferences("marks", Context.MODE_PRIVATE)

    fun alias(c: Context, u: Uri): String? = prefs(c).getString("alias:$u", null)

    fun setAlias(c: Context, u: Uri, name: String) = prefs(c).edit().apply {
        if (name.isBlank()) remove("alias:$u") else putString("alias:$u", name.trim())
    }.apply()

    // Disimpan per nama file asli, jadi tetap ada walau file dipilih ulang
    fun bookmarks(c: Context, file: String): Set<Long> =
        prefs(c).getStringSet("mark:$file", emptySet())!!.map { it.toLong() }.toSet()

    fun toggle(c: Context, file: String, id: Long): Set<Long> {
        val old = bookmarks(c, file)
        val new = if (id in old) old - id else old + id
        prefs(c).edit().putStringSet("mark:$file", new.map { it.toString() }.toSet()).apply()
        return new
    }
}
