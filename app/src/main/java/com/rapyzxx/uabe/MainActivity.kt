package com.rapyzxx.uabe

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Bg = Color(0xFF0A0A0C)
private val Panel = Color(0xFF1C1F2A)
private val Line = Color(0xFF3A3D48)
private val Muted = Color(0xFF9A9DA8)
private val Accent = Color(0xFFB7C4FF)

private val RowShape = RoundedCornerShape(20.dp)
private val ThumbShape = RoundedCornerShape(12.dp)
private val PillShape = RoundedCornerShape(50)

enum class SortMode(val label: String) { NAME("Nama"), SIZE("Ukuran"), ID("ID") }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestHighRefreshRate(this)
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

/** Minta layar pakai refresh rate tertinggi (90/120 Hz) pada resolusi yang sama. */
@Suppress("DEPRECATION")
private fun requestHighRefreshRate(activity: Activity) {
    try {
        val d = activity.windowManager.defaultDisplay ?: return
        val cur = d.mode
        val best = d.supportedModes
            .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
            .maxByOrNull { it.refreshRate } ?: return
        val lp = activity.window.attributes
        lp.preferredDisplayModeId = best.modeId
        activity.window.attributes = lp
    } catch (_: Throwable) {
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
    val engine: BundleEngine = RealEngine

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

    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf<List<TexItem>>(emptyList()) }

    fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()

    // Kerjaan berat (baca/tulis bundle) jalan di IO thread, bukan di main thread.
    fun runIo(block: () -> String) {
        scope.launch {
            val msg = withContext(Dispatchers.IO) {
                try {
                    block()
                } catch (e: Exception) {
                    "Gagal: ${e.message}"
                }
            }
            toast(msg)
        }
    }

    var alias by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<String?>(null) }
    var marks by remember { mutableStateOf(emptySet<Long>()) }
    var onlyMarks by remember { mutableStateOf(false) }
    var openDialog by remember { mutableStateOf(false) }

    var batch by remember { mutableStateOf(false) }
    var batchTarget by remember { mutableStateOf<TexItem?>(null) }
    var batchImages by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var batchBusy by remember { mutableStateOf(false) }

    fun load(uri: Uri) {
        if (loading) return
        batch = false
        loading = true
        preview = null
        query = ""
        bundleUri = uri
        bundleName = displayName(ctx, uri)
        alias = Marks.alias(ctx, uri)
        marks = Marks.bookmarks(ctx, displayName(ctx, uri))
        onlyMarks = false
        scope.launch {
            allItems = try {
                withContext(Dispatchers.IO) { engine.listTextures(ctx, uri) }
                    .also { Recent.add(ctx, uri) }
            } catch (e: Exception) {
                toast("Gagal membuka bundle: ${e.message}")
                emptyList()
            }
            loading = false
        }
    }

    val openBundle = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) load(uri)
    }
    // Saat aplikasi dibuka, muat file terakhir
    LaunchedEffect(Unit) { Recent.list(ctx).firstOrNull()?.let { load(it) } }
    val saveBundle = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) runIo { engine.saveBundle(ctx, uri) }
    }
    val exportPng = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/png")
    ) { uri ->
        val t = pending
        if (uri != null && t != null) runIo { engine.exportPng(ctx, t, uri) }
    }
    val importPng = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val t = pending
        if (uri != null && t != null) scope.launch {
            val msg = withContext(Dispatchers.IO) {
                try { engine.importPng(ctx, t, uri) } catch (e: Throwable) { "Gagal: ${e.message}" }
            }
            preview = null
            allItems = RealEngine.items()
            toast(msg)
        }
    }

    val batchFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val t = batchTarget
        val images = batchImages
        val name = bundleName
        if (tree != null && t != null && name != null && images.isNotEmpty()) scope.launch {
            batchBusy = true
            val msg = withContext(Dispatchers.IO) {
                try { RealEngine.batchReplace(ctx, t, images, tree, name) }
                catch (e: Throwable) { "Gagal: ${e.message}" }
            }
            batchBusy = false
            batch = false
            toast(msg)
        }
    }
    val batchPick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            batchImages = uris.sortedBy { displayName(ctx, it).lowercase() }
            toast("${uris.size} gambar dipilih, sekarang pilih folder hasil")
            batchFolder.launch(null)
        }
    }
    val batchOpen = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !loading) {
            load(uri)
            batch = true
        }
    }

    fun startExport(t: TexItem) {
        pending = t
        exportPng.launch(t.name + ".png")
    }

    fun startImport(t: TexItem) {
        pending = t
        importPng.launch(arrayOf("image/png"))
    }

    // Filter + sort di background, dengan debounce saat mengetik.
    LaunchedEffect(allItems, query, sortMode, marks, onlyMarks) {
        if (query.isNotEmpty()) delay(150)
        val q = query.trim().lowercase()
        val src = if (onlyMarks) allItems.filter { it.id in marks } else allItems
        val mode = sortMode
        val pinned = marks
        shown = withContext(Dispatchers.Default) {
            val f = if (q.isEmpty()) src else src.filter { it.nameLower.contains(q) }
            when (mode) {
                SortMode.NAME -> f.sortedBy { it.nameLower }
                SortMode.SIZE -> f.sortedByDescending { it.size }
                SortMode.ID -> f.sortedBy { it.id }
            }.sortedByDescending { it.id in pinned } // bookmark selalu di atas
        }
    }

    // Lambda stabil -> baris yang tidak berubah di-skip saat scroll.
    val onRowClick = remember {
        { t: TexItem ->
            if (batch) {
                batchTarget = t
                batchPick.launch(arrayOf("image/*"))
            } else preview = t
        }
    }
    val onRowLong = remember { { t: TexItem -> actionItem = t } }

    Box(Modifier.fillMaxSize()) {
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
                    val bn = alias ?: bundleName
                    if (bn != null) {
                        Text(bn, fontSize = 13.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                TextButton(onClick = { openDialog = true }, enabled = !loading) { Text("OPEN") }
                TextButton(
                    onClick = { saveBundle.launch(bundleName ?: "bundle") },
                    enabled = bundleUri != null
                ) { Text("EXPORT") }
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Menu")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        if (bundleUri != null) DropdownMenuItem(
                            text = { Text("Ganti nama") },
                            onClick = {
                                menuOpen = false
                                renaming = alias ?: bundleName
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Batch replace") },
                            enabled = !loading && !batchBusy,
                            onClick = {
                                menuOpen = false
                                batchOpen.launch(arrayOf("*/*"))
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Tentang") },
                            onClick = {
                                menuOpen = false
                                toast("UABE-ANDROID v1.8")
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
                OutlinedButton(onClick = { onlyMarks = !onlyMarks }) {
                    Text(if (onlyMarks) "★ Bookmark" else "☆ Bookmark")
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                singleLine = true,
                placeholder = { Text("Cari nama") },
                shape = RoundedCornerShape(16.dp)
            )

            Spacer(Modifier.height(12.dp))

            if (batch) Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Batch replace: cari nama, lalu ketuk", color = Accent, modifier = Modifier.weight(1f))
                TextButton(onClick = { batch = false }, enabled = !batchBusy) { Text("Batal") }
            }

            // Daftar Texture2D
            if (loading || batchBusy) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (shown.isEmpty()) {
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
                    items(shown, key = { it.id }, contentType = { "tex" }) { t ->
                        TexRow(t, marked = t.id in marks, onClick = onRowClick, onLong = onRowLong)
                    }
                }
            }
        }
    }

        // Layar preview: overlay biasa (tanpa Dialog/window baru) -> buka lebih cepat
        val p = preview
        if (p != null) {
            PreviewScreen(
                engine = engine,
                t = p,
                onClose = { preview = null },
                onExport = { startExport(p) },
                onImport = { startImport(p) }
            )
        }
    }

    val newName = renaming
    if (newName != null) {
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Ganti nama") },
            text = { OutlinedTextField(value = newName, onValueChange = { renaming = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    bundleUri?.let {
                        Marks.setAlias(ctx, it, newName)
                        alias = Marks.alias(ctx, it)
                    }
                    renaming = null
                }) { Text("Simpan") }
            }
        )
    }

    if (openDialog) {
        OpenDialog(
            onPick = { openDialog = false; load(it) },
            onRename = { u, _ -> if (u == bundleUri) alias = Marks.alias(ctx, u) },
            onBrowse = { openDialog = false; openBundle.launch(arrayOf("*/*")) },
            onDismiss = { openDialog = false }
        )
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
                    ActionRow(if (a.id in marks) "★ Hapus bookmark" else "☆ Bookmark") {
                        actionItem = null
                        bundleName?.let { marks = Marks.toggle(ctx, it, a.id) }
                    }
                    ActionRow("Edit/Preview") { actionItem = null; preview = a }
                    ActionRow("Export png") { actionItem = null; startExport(a) }
                    ActionRow("Import png") { actionItem = null; startImport(a) }
                }
            },
            containerColor = Panel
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
fun TexRow(t: TexItem, marked: Boolean, onClick: (TexItem) -> Unit, onLong: (TexItem) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RowShape)
            .border(1.dp, Line, RowShape)
            .combinedClickable(onClick = { onClick(t) }, onLongClick = { onLong(t) })
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(52.dp)
                .clip(ThumbShape)
                .background(Panel),
            contentAlignment = Alignment.Center
        ) {
            Text("▨", fontSize = 22.sp, color = Muted)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(if (marked) "★ ${t.name}" else t.name, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(t.subtitle, fontSize = 13.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier
                .clip(PillShape)
                .background(Panel)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text("Texture2D", fontSize = 12.sp, color = Muted)
        }
    }
}

@Composable
fun PreviewScreen(
    engine: BundleEngine,
    t: TexItem,
    onClose: () -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit
) {
    val ctx = LocalContext.current
    BackHandler(onBack = onClose)

    var bmp by remember(t.id) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(t.id) { mutableStateOf(false) }
    LaunchedEffect(t.id) {
        val b = withContext(Dispatchers.Default) {
            try {
                engine.loadPreview(ctx, t, 2048)
            } catch (_: Exception) {
                null
            }
        }
        if (b != null) bmp = b.asImageBitmap() else failed = true
    }

    Surface(
        Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            ),
        color = Bg
    ) {
        Column(Modifier.padding(16.dp)) {
            TextButton(onClick = onClose) { Text("‹ Kembali") }
            Spacer(Modifier.height(8.dp))
            Text(t.name, fontSize = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(t.infoLine, fontSize = 13.sp, color = Muted)
            Spacer(Modifier.height(16.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RowShape)
                    .background(Panel)
                    .border(1.dp, Line, RowShape),
                contentAlignment = Alignment.Center
            ) {
                val b = bmp
                when {
                    b != null -> ZoomableImage(b, t.name)
                    failed -> Text("Preview tidak tersedia", color = Muted, textAlign = TextAlign.Center)
                    else -> CircularProgressIndicator()
                }
            }
            if (!engine.connected) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Preview contoh (engine belum tersambung)",
                    fontSize = 12.sp, color = Muted,
                    modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center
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
