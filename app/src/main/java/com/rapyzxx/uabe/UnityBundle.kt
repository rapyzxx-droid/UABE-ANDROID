package com.rapyzxx.uabe

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Tex(val id: Long, val name: String, val width: Int, val height: Int,
          val format: Int, val data: ByteBuffer)

private fun ByteBuffer.skip(n: Int) { position(position() + n) }
private fun ByteBuffer.align() { position((position() + 3) and 3.inv()) }
private fun ByteBuffer.cstr(): String {
    val o = ByteArrayOutputStream()
    while (true) { val b = get().toInt(); if (b == 0) break; o.write(b) }
    return o.toString("UTF-8")
}
private fun ByteBuffer.str(): String {
    val a = ByteArray(int); get(a); align(); return String(a)
}
private fun ByteArray.part(off: Int, len: Int): ByteBuffer = ByteBuffer.wrap(this, off, len).slice()

private fun lz4(src: ByteArray, out: ByteArray) {
    var i = 0; var o = 0
    fun len(n: Int): Int {
        var l = n
        if (n == 15) do { val b = src[i++].toInt() and 255; l += b } while (b == 255)
        return l
    }
    while (i < src.size) {
        val t = src[i++].toInt() and 255
        val lit = len(t shr 4)
        System.arraycopy(src, i, out, o, lit); i += lit; o += lit
        if (i >= src.size) break
        val back = (src[i].toInt() and 255) or ((src[i + 1].toInt() and 255) shl 8); i += 2
        repeat(len(t and 15) + 4) { out[o] = out[o - back]; o++ }
    }
}

private fun unpack(src: ByteArray, size: Int, flags: Int): ByteArray = when (flags and 0x3f) {
    0 -> src
    2, 3 -> ByteArray(size).also { lz4(src, it) }
    else -> error("Kompresi bundle belum didukung (LZMA)")
}

/** UnityFS + SerializedFile versi 17 (Unity 2018.4), hanya Texture2D. */
fun readTextures(file: ByteArray): List<Tex> {
    val h = ByteBuffer.wrap(file)
    require(h.cstr() == "UnityFS") { "Bukan bundle UnityFS" }
    h.int; h.cstr(); h.cstr(); h.long
    val cSize = h.int; val uSize = h.int; val flags = h.int
    val atEnd = flags and 0x80 != 0
    val packed = ByteArray(cSize)
    if (atEnd) System.arraycopy(file, file.size - cSize, packed, 0, cSize) else h.get(packed)
    val info = ByteBuffer.wrap(unpack(packed, uSize, flags))
    info.skip(16)
    val blocks = List(info.int) { Triple(info.int, info.int, info.short.toInt()) }
    val all = ByteArray(blocks.sumOf { it.first })
    var at = 0
    for ((u, c, f) in blocks) {
        val src = ByteArray(c); h.get(src)
        System.arraycopy(unpack(src, u, f), 0, all, at, u); at += u
    }
    val nodes = HashMap<String, Pair<Int, Int>>()
    repeat(info.int) {
        val off = info.long.toInt(); val size = info.long.toInt(); info.int
        nodes[info.cstr()] = off to size
    }

    val out = ArrayList<Tex>()
    for ((name, node) in nodes) {
        if (name.endsWith(".resS") || name.endsWith(".resource")) continue
        val b = all.part(node.first, node.second)
        b.int; b.int
        require(b.int == 17) { "Versi Unity ini belum didukung" }
        val dataStart = b.int
        require(b.get().toInt() == 0) { "Big-endian belum didukung" }
        b.skip(3); b.order(ByteOrder.LITTLE_ENDIAN)
        b.cstr(); b.int
        val tree = b.get().toInt() != 0
        val classes = IntArray(b.int) {
            val cls = b.int
            b.skip(3)
            if (cls == 114) b.skip(16)
            b.skip(16)
            if (tree) { val n = b.int; val s = b.int; b.skip(n * 24 + s) }
            cls
        }
        repeat(b.int) {
            b.align()
            val id = b.long; val start = b.int; val size = b.int; val type = b.int
            if (classes[type] == 28) {
                val o = all.part(node.first + dataStart + start, size).order(ByteOrder.LITTLE_ENDIAN)
                val texName = o.str()
                o.int; o.get(); o.align()
                val w = o.int; val ht = o.int; o.int
                val format = o.int
                o.int            // mipCount
                o.skip(2); o.align()
                o.skip(3 * 4)    // priority, imageCount, dimension
                o.skip(6 * 4)    // texture settings
                o.skip(2 * 4)    // lightmap, color space
                val len = o.int
                val data = if (len > 0) {
                    o.slice().apply { limit(len) }
                } else {
                    val off = o.int; val sz = o.int
                    val res = nodes[o.str().substringAfterLast('/')]
                    if (res == null) ByteBuffer.allocate(0) else all.part(res.first + off, sz)
                }
                out.add(Tex(id, texName, w, ht, format, data))
            }
        }
    }
    return out
}
