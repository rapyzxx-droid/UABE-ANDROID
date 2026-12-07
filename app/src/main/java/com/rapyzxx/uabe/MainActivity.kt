package com.rapyzxx.uabe

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private val Bg = Color(0xFF0A0A0C)
private val Panel = Color(0xFF1C1F2A)
private val Line = Color(0xFF3A3D48)
private val Muted = Color(0xFF9A9DA8)
private val Accent = Color(0xFFB7C4FF)

enum class SortMode(val label: String) { NAME("Nama"), SIZE("Ukuran"), ID("ID") }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent,
                    background = Bg,
                    surface = Bg,
                    onSurface = Color.White,
                    onBackground = Color.White
                )
            ) {
                UabeApp()
            }
        }
    }
}

fun displayName(ctx: Context, uri: Uri): String {
    var name: String? = null
    try {
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (c.moveToFirst() && i >= 0) name = c.getString(i)
        }
    } catch (_: Exception) {
    }
    return name ?: uri.lastPathSegment ?: "bundle"
}

fun fmtSize(b: Long): String = when {
    b >= 1_048_576 -> "%.1f MB".format(b / 1_048_576.0)
    b >= 1024 -> "%.1f KB".format(b / 1024.0)
    else -> "$b B"
}

@Composable
fun UabeApp() {
    val ctx = LocalContext.current
    val engine: BundleEngine = DemoEngine

    var bundleName by remember { mutableStateOf<String?>(null) }
    var bundleUri by remember { mutableStateOf<Uri?>(null) }
    var allItems by remember { mutableStateOf<List<TexItem>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var sortMode by remember { mutableStateOf(SortMode.NAME) }
    var sortOpen by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<TexItem?>(null) }
    var actionItem by remember { mutableStateOf<TexItem?>(null) }
    var pending by remember { mutableStateOf<TexItem?>(null) }

    fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()

    val openBundle = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            bundleUri = uri
            bundleName = displayName(ctx, uri)
            allItems = engine.listTextures(ctx, uri)
            query = ""
        }
    }
    val saveBundle = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) toast(engine.saveBundle(ctx, uri))
    }
    val exportPng = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/png")
    ) { uri ->
        val t = pending
        if (uri != null && t != null) toast(engine.exportPng(ctx, t, uri))
    }
    val importPng = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val t = pending
        if (uri != null && t != null) toast(engine.importPng(ctx, t, uri))
    }

    fun startExport(t: TexItem) {
        pending = t
        exportPng.launch(t.name + ".png")
    }

    fun startImport(t: TexItem) {
        pending = t
        importPng.launch(arrayOf("image/png"))
    }

    val shown = remember(allItems, query, sortMode) {
        val f = allItems.filter { it.name.contains(query.trim(), ignoreCase = true) }
        when (sortMode) {
            SortMode.NAME -> f.sortedBy { it.name.lowercase() }
            SortMode.SIZE -> f.sortedByDescending { it.size }
            SortMode.ID -> f.sortedBy { it.id }
        }
    }

    Surface(Modifier.fillMaxSize(), color = Bg) {
        Column(Modifier.fillMaxSize()) {
            // Bar atas
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Unity Assets", fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val bn = bundleName
                    if (bn != null) {
                        Text(bn, fontSize = 13.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                TextButton(onClick = { openBundle.launch(arrayOf("*/*")) }) { Text("OPEN") }
                TextButton(
                    onClick = { saveBundle.launch(bundleName ?: "bundle") },
                    enabled = bundleUri != null
                ) { Text("EXPORT") }
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Menu")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Tentang") },
                            onClick = {
                                menuOpen = false
                                toast("UABE-ANDROID v1.0 (tampilan dulu)")
                            }
                        )
                    }
                }
            }

            // Kartu info
            Box(
                Modifier
                    .padding(horizontal = 16.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .border(1.dp, Line, RoundedCornerShape(20.dp))
                    .padding(16.dp)
            ) {
                Column {
                    Text(
                        if (bundleName == null) "Buka bundle untuk mulai."
                        else "${allItems.size} Texture2D ditemukan",
                        fontSize = 17.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Tip: ketuk untuk preview, tekan lama untuk aksi (export/import).",
                        fontSize = 13.sp, color = Muted
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // Sort + cari (hanya Texture2D, jadi tidak ada Filter)
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box {
                    OutlinedButton(onClick = { sortOpen = true }) { Text("Sort: ${sortMode.label}") }
                    DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }) {
                        SortMode.values().forEach { m ->
                            DropdownMenuItem(
                                text = { Text(m.label) },
                                onClick = {
                                    sortMode = m
                                    sortOpen = false
                                }
                            )
                        }
                    }
                }
                Spacer(Modifier.width(10.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text("Cari nama") },
                    shape = RoundedCornerShape(16.dp)
                )
            }

            Spacer(Modifier.height(12.dp))

            // Daftar Texture2D
            if (shown.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        if (bundleName == null) "Belum ada bundle" else "Tidak ada Texture2D",
                        color = Muted
                    )
                }
            } else {
                LazyColumn(
                    Modifier.weight(1f),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 16.dp, end = 16.dp, bottom = 24.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(shown, key = { it.id }) { t ->
                        TexRow(
                            t,
                            onClick = { preview = t },
                            onLong = { actionItem = t }
                        )
                    }
                }
            }
        }
    }

    // Menu tekan lama
    val a = actionItem
    if (a != null) {
        AlertDialog(
            onDismissRequest = { actionItem = null },
            confirmButton = {},
            title = { Text(a.name, fontSize = 22.sp) },
            text = {
                Column {
                    ActionRow("Edit/Preview") { actionItem = null; preview = a }
                    ActionRow("Export png") { actionItem = null; startExport(a) }
                    ActionRow("Import png") { actionItem = null; startImport(a) }
                }
            },
            containerColor = Panel
        )
    }

    // Layar preview
    val p = preview
    if (p != null) {
        PreviewScreen(
            t = p,
            onClose = { preview = null },
            onExport = { startExport(p) },
            onImport = { startImport(p) }
        )
    }
}

@Composable
fun ActionRow(label: String, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 18.sp,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp)
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TexRow(t: TexItem, onClick: () -> Unit, onLong: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .border(1.dp, Line, RoundedCornerShape(20.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLong)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Panel),
            contentAlignment = Alignment.Center
        ) {
            Text("▨", fontSize = 22.sp, color = Muted)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(t.name, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "id: ${t.id} • ${fmtSize(t.size)}",
                fontSize = 13.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(Panel)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text("Texture2D", fontSize = 12.sp, color = Muted)
        }
    }
}

@Composable
fun PreviewScreen(t: TexItem, onClose: () -> Unit, onExport: () -> Unit, onImport: () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.fillMaxSize(), color = Bg) {
            Column(Modifier.padding(16.dp)) {
                TextButton(onClick = onClose) { Text("‹ Kembali") }
                Spacer(Modifier.height(8.dp))
                Text(t.name, fontSize = 22.sp)
                Text("id: ${t.id} • ${fmtSize(t.size)} • Texture2D", fontSize = 13.sp, color = Muted)
                Spacer(Modifier.height(16.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Panel)
                        .border(1.dp, Line, RoundedCornerShape(20.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Preview tampil di sini\n(engine belum tersambung)",
                        color = Muted, textAlign = TextAlign.Center
                    )
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = onExport, modifier = Modifier.weight(1f)) { Text("Export png") }
                    OutlinedButton(onClick = onImport, modifier = Modifier.weight(1f)) { Text("Import png") }
                }
            }
        }
    }
}
