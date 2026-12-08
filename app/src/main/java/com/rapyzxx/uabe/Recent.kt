package com.rapyzxx.uabe

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Daftar bundle yang pernah dibuka; urutan pertama = terakhir dimuat. */
object Recent {
    private fun prefs(c: Context) = c.getSharedPreferences("recent", Context.MODE_PRIVATE)

    fun list(c: Context): List<Uri> =
        prefs(c).getString("uris", "")!!.split("\n").filter { it.isNotEmpty() }.map(Uri::parse)

    private fun save(c: Context, l: List<Uri>) =
        prefs(c).edit().putString("uris", l.joinToString("\n")).apply()

    fun add(c: Context, u: Uri) {
        // Izin permanen supaya file bisa dibuka lagi setelah aplikasi ditutup
        try {
            c.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
        }
        save(c, listOf(u) + (list(c) - u))
    }

    /** Hanya hapus dari daftar, file aslinya tetap ada. */
    fun remove(c: Context, u: Uri) {
        save(c, list(c) - u)
        try {
            c.contentResolver.releasePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OpenDialog(onPick: (Uri) -> Unit, onRename: (Uri, String) -> Unit, onBrowse: () -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var files by remember { mutableStateOf(Recent.list(ctx).map { it to (Marks.alias(ctx, it) ?: displayName(ctx, it)) }) }
    var manage by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Pair<Uri, String>?>(null) }
    editing?.let { (uri, text) ->
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Ganti nama") },
            text = { OutlinedTextField(value = text, onValueChange = { editing = uri to it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    Marks.setAlias(ctx, uri, text)
                    val shown = Marks.alias(ctx, uri) ?: displayName(ctx, uri)
                    files = files.map { if (it.first == uri) uri to shown else it }
                    onRename(uri, text)
                    editing = null
                }) { Text("Simpan") }
            }
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Open bundle") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                files.forEach { (uri, name) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            Text(
                                name,
                                fontSize = 18.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(
                                        onClick = { if (!manage) onPick(uri) },
                                        onLongClick = { editing = uri to name }
                                    )
                                    .padding(vertical = 14.dp)
                            )
                        }
                        if (manage) TextButton(onClick = {
                            Recent.remove(ctx, uri)
                            files = files.filter { it.first != uri }
                        }) { Text("Hapus") }
                    }
                }
                ActionRow("Browse…", onBrowse)
            }
        },
        confirmButton = {
            TextButton(onClick = { manage = !manage }) { Text(if (manage) "Selesai" else "Manage") }
        }
    )
}
