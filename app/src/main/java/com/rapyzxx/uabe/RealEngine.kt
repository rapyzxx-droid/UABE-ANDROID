package com.rapyzxx.uabe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.opengl.*
import android.provider.DocumentsContract
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Dekode tekstur untuk preview/export. Coba GPU dulu (cepat); kalau GPU HP menolak
 * (tidak ada dukungan ASTC, ukuran blok tidak didukung, dll.) pakai dekoder software.
 */
private fun decodeAstc(t: Tex, maxSize: Int): Bitmap {
    try {
        return decodeGpu(t, maxSize)
    } catch (e: Throwable) {
        if (t.format !in 48..59) throw e
        return decodeAstcSoft(t, maxSize)
    }
}

/** Dekode ASTC murni software (tanpa GPU). Alpha ditampilkan solid, sama seperti jalur GPU. */
private fun decodeAstcSoft(t: Tex, maxSize: Int): Bitmap {
    val bs = intArrayOf(4, 5, 6, 8, 10, 12)[(t.format - 48) % 6]
    val need = (t.width + bs - 1) / bs * ((t.height + bs - 1) / bs) * 16
    check(t.data.limit() >= need) { "Data tekstur kurang (${t.data.limit()} < $need)" }
    val raw = ByteArray(need)
    t.data.duplicate().apply { position(0); limit(need) }.get(raw)
    val px = AstcSoft.decode(raw, 0, t.width, t.height, bs, bs)
    // Data Unity mulai dari baris bawah -> balik vertikal, alpha dibuat solid
    val out = IntArray(px.size)
    for (y in 0 until t.height) {
        val src = (t.height - 1 - y) * t.width
        val dst = y * t.width
        for (x in 0 until t.width) out[dst + x] = px[src + x] or (0xFF shl 24)
    }
    val bmp = Bitmap.createBitmap(t.width, t.height, Bitmap.Config.ARGB_8888)
    bmp.setPixels(out, 0, t.width, 0, 0, t.width, t.height)
    val scale = minOf(1f, maxSize.toFloat() / maxOf(t.width, t.height))
    if (scale >= 1f) return bmp
    val w = maxOf(1, (t.width * scale).toInt())
    val h = maxOf(1, (t.height * scale).toInt())
    return Bitmap.createScaledBitmap(bmp, w, h, true).also { if (it !== bmp) bmp.recycle() }
}

/** Dekode lewat GPU HP (OpenGL offscreen). Alpha ditampilkan solid. */
private fun decodeGpu(t: Tex, maxSize: Int): Bitmap {
    if (t.format == 4) { // RGBA32 hasil import
        val raw = Bitmap.createBitmap(t.width, t.height, Bitmap.Config.ARGB_8888)
        raw.copyPixelsFromBuffer(t.data.duplicate())
        val m = android.graphics.Matrix().apply { preScale(1f, -1f) }
        return Bitmap.createBitmap(raw, 0, 0, t.width, t.height, m, true)
    }
    // Unity 34 = ETC1, 45 = ETC2 RGB, 47 = ETC2 RGBA, 48..59 = ASTC
    val astc = t.format in 48..59
    val block = if (astc) intArrayOf(4, 5, 6, 8, 10, 12)[(t.format - 48) % 6] else 4
    val glFormat = when {
        astc -> intArrayOf(0x93B0, 0x93B2, 0x93B4, 0x93B7, 0x93BB, 0x93BD)[(t.format - 48) % 6]
        t.format == 34 -> 0x8D64
        t.format == 45 -> 0x9274
        t.format == 47 -> 0x9278
        else -> error("Format ${t.format} belum didukung")
    }
    val blockBytes = if (astc || t.format == 47) 16 else 8
    val bytes = (t.width + block - 1) / block * ((t.height + block - 1) / block) * blockBytes
    val scale = minOf(1f, maxSize.toFloat() / maxOf(t.width, t.height))
    val w = maxOf(1, (t.width * scale).toInt())
    val h = maxOf(1, (t.height * scale).toInt())

    val dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    EGL14.eglInitialize(dpy, IntArray(1), 0, IntArray(1), 0)
    val cfg = arrayOfNulls<EGLConfig>(1)
    EGL14.eglChooseConfig(dpy, intArrayOf(EGL14.EGL_RENDERABLE_TYPE, 4, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
        EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
        EGL14.EGL_NONE), 0, cfg, 0, 1, IntArray(1), 0)
    val ctx = EGL14.eglCreateContext(dpy, cfg[0], EGL14.EGL_NO_CONTEXT,
        intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
    val surf = EGL14.eglCreatePbufferSurface(dpy, cfg[0],
        intArrayOf(EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE), 0)
    try {
        check(EGL14.eglMakeCurrent(dpy, surf, surf, ctx)) { "OpenGL gagal" }
        val prog = GLES20.glCreateProgram()
        fun shader(type: Int, code: String) {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, code); GLES20.glCompileShader(s); GLES20.glAttachShader(prog, s)
        }
        // v dibalik: data Unity mulai dari baris bawah
        shader(GLES20.GL_VERTEX_SHADER,
            "attribute vec2 p;varying vec2 v;void main(){v=vec2(p.x*.5+.5,.5-p.y*.5);gl_Position=vec4(p,0.,1.);}")
        shader(GLES20.GL_FRAGMENT_SHADER,
            "precision mediump float;varying vec2 v;uniform sampler2D s;void main(){gl_FragColor=vec4(texture2D(s,v).rgb,1.);}")
        GLES20.glLinkProgram(prog); GLES20.glUseProgram(prog)

        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
        for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER))
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_LINEAR)
        for (p in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T))
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_CLAMP_TO_EDGE)
        val data = ByteBuffer.allocateDirect(bytes)
        data.put(t.data.duplicate().apply { position(0); limit(bytes) }).position(0)
        GLES20.glCompressedTexImage2D(GLES20.GL_TEXTURE_2D, 0, glFormat, t.width, t.height, 0, bytes, data)
        check(GLES20.glGetError() == 0) { "GPU menolak format ${t.format}" }

        val quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
        quad.put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)).position(0)
        val a = GLES20.glGetAttribLocation(prog, "p")
        GLES20.glEnableVertexAttribArray(a)
        GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glViewport(0, 0, w, h)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        val px = ByteBuffer.allocateDirect(w * h * 4)
        GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px)
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(px) }
    } finally {
        EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(dpy, surf)
        EGL14.eglDestroyContext(dpy, ctx)
    }
}

object RealEngine : BundleEngine {
    override val connected = true
    private var textures: Map<Long, Tex> = emptyMap()

    private var source: ByteArray? = null

    override fun listTextures(ctx: Context, bundle: Uri): List<TexItem> {
        textures = emptyMap()
        source = null
        val bytes = ctx.contentResolver.openInputStream(bundle)!!.use { it.readBytes() }
        textures = readTextures(bytes).associateBy { it.id }
        source = bytes
        return items()
    }

    fun items() = textures.values.map { TexItem(it.name, it.id, it.data.limit().toLong()) }

    override fun loadPreview(ctx: Context, item: TexItem, maxSize: Int): Bitmap? =
        textures[item.id]?.let { decodeAstc(it, maxSize) }

    override fun exportPng(ctx: Context, item: TexItem, dest: Uri): String {
        val bmp = decodeAstc(textures.getValue(item.id), 4096)
        ctx.contentResolver.openOutputStream(dest)!!.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return "PNG disimpan"
    }

    override fun importPng(ctx: Context, item: TexItem, src: Uri): String {
        val bytes = source ?: return "Belum ada bundle"
        val neu = withImage(ctx, bytes, textures.getValue(item.id), src)
            ?: return "PNG tidak bisa dibaca"
        textures = readTextures(neu).associateBy { it.id }
        source = neu
        return "Import berhasil. Tekan EXPORT untuk menyimpan"
    }

    /** Hasil bundle baru dengan satu tekstur diganti gambar; null jika gambar tidak terbaca. */
    private fun withImage(ctx: Context, bytes: ByteArray, t: Tex, src: Uri): ByteArray? {
        val png = ctx.contentResolver.openInputStream(src)!!.use { BitmapFactory.decodeStream(it) }
            ?: return null
        val bmp = Bitmap.createScaledBitmap(png, t.width, t.height, true)
        val px = IntArray(t.width * t.height)
        bmp.getPixels(px, 0, t.width, 0, 0, t.width, t.height)
        val rgba = ByteArray(px.size * 4)
        var o = 0
        for (y in t.height - 1 downTo 0) for (x in 0 until t.width) {
            val c = px[y * t.width + x]
            rgba[o++] = (c shr 16).toByte(); rgba[o++] = (c shr 8).toByte()
            rgba[o++] = c.toByte(); rgba[o++] = -1   // selalu solid
        }
        return replaceTexture(bytes, t, rgba)
    }

    /**
     * Satu gambar = satu salinan bundle: <folder>/<nama gambar>/<nama bundle>.
     * Bundle yang sedang dibuka tidak diubah.
     */
    fun batchReplace(ctx: Context, item: TexItem, images: List<Uri>, tree: Uri, fileName: String): String {
        val bytes = source ?: return "Belum ada bundle"
        val t = textures.getValue(item.id)
        val cr = ctx.contentResolver
        fun create(parent: Uri, mime: String, name: String) =
            DocumentsContract.createDocument(cr, parent, mime, name) ?: error("Tidak bisa membuat $name")
        val top = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val dir = DocumentsContract.Document.MIME_TYPE_DIR
        var ok = 0
        val failed = ArrayList<Int>()
        images.forEachIndexed { i, img ->
            try {
                val neu = withImage(ctx, bytes, t, img) ?: error("gambar rusak")
                // Nama folder = nama gambar tanpa format; kalau sudah ada, Android menambah (1), (2), ...
                val label = displayName(ctx, img).substringBeforeLast('.').ifBlank { "${i + 1}" }
                val sub = create(top, dir, label)
                val out = create(sub, "application/octet-stream", fileName)
                cr.openOutputStream(out, "wt")!!.use { it.write(neu) }
                ok++
            } catch (e: Throwable) {
                failed.add(i + 1)
            }
        }
        return "Batch selesai: $ok/${images.size} file" +
            if (failed.isEmpty()) "" else " (gagal nomor ${failed.joinToString()})"
    }
    override fun saveBundle(ctx: Context, dest: Uri): String {
        // Dari memori, jadi aman walau tujuannya file yang sama
        val bytes = source ?: return "Belum ada bundle"
        ctx.contentResolver.openOutputStream(dest, "wt")!!.use { it.write(bytes) }
        return "Bundle disimpan"
    }
}
