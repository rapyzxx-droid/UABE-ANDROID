package com.rapyzxx.uabe

/**
 * Dekoder ASTC (LDR) murni software — cadangan kalau GPU HP tidak bisa decode.
 * Port dari Texture2DDecoder (MIT). Hasil: piksel ARGB, baris pertama = baris pertama data (Unity: bawah).
 */
object AstcSoft {
    private val TRITS_S = "0120012101220122012001210122012001200121012201220120012101220121012001210122012201200121012201220120" +
        "0121012201220120012101220122012001210122012201200121012201200120012101220122012001210122012101200121" +
        "0122012201200121012201220120012101220122012001210122012200001110222022200001111122210000000011102220" +
        "2220000111112221111000001110222022200001111122212220000011102220222000011111222122200000111022202220" +
        "0001111122210001000011102220222000011111222111110000111022202220000111112221222100001110222022200001" +
        "1111222122210002000200022222111211121112000200020002000222221112111211120002000200020002222211121112" +
        "1112000200020002000222221112111211122222000200020002222211121112111211120002000200022222111211121112" +
        "1112000200020002222211121112111211120002000200022222111211121112222200000000000000000000000000002222" +
        "1111111111111111111111111111222222222222222222222222222222222222000000000000000000000000000022220000" +
        "0000000000000000000000002222111111111111111111111111111122222222222222222222222222222222222211111111" +
        "1111111111111111111122220000000000000000000000000000222200000000000000000000000000002222000000000000" +
        "0000000000000000222222222222222222222222222222222222111111111111111111111111111122221111111111111111" +
        "11111111111122221111111111111111111111111111222222222222222222222222222222222222"
    private val QUINTS_S = "0123404401234144012342440123434401234040012341410123424201234343012340230123412301234223012343230123" +
        "4001012341010123420101234301000004441111144422222444333334440000040411111414222224243333343400000400" +
        "1111141122222422333334330000040011111411222224223333343300000004000000140000002400000034111111441111" +
        "114411111144111111442222224422222244222222442222224433333344333333443333334433333344"

    private val trits = IntArray(5 * 256) { TRITS_S[it] - '0' }
    private val quints = IntArray(3 * 128) { QUINTS_S[it] - '0' }
    private val WPA = intArrayOf(0, 0, 0, 3, 0, 5, 3, 0, 0, 0, 5, 3, 0, 5, 3, 0)
    private val WPB = intArrayOf(0, 0, 1, 0, 2, 0, 1, 3, 0, 0, 1, 2, 4, 2, 3, 5)
    private val CA = intArrayOf(0, 3, 5, 0, 3, 5, 0, 3, 5, 0, 3, 5, 0, 3, 5, 0, 3, 0, 0)
    private val CB = intArrayOf(8, 6, 5, 7, 5, 4, 6, 4, 3, 5, 3, 2, 4, 2, 1, 3, 1, 2, 1)
    private val MT = intArrayOf(0, 2, 4, 5, 7)
    private val MQ = intArrayOf(0, 3, 5)
    private val TRIT_C = intArrayOf(0, 204, 93, 44, 22, 11, 5)
    private val QUINT_C = intArrayOf(0, 113, 54, 26, 13, 6)
    private const val MAGENTA = (255 shl 24) or (255 shl 16) or 255

    private class Bits(b: ByteArray, o: Int) {
        val lo: Long
        val hi: Long
        init {
            var l = 0L; var h = 0L
            for (i in 7 downTo 0) {
                l = (l shl 8) or (b[o + i].toLong() and 255)
                h = (h shl 8) or (b[o + 8 + i].toLong() and 255)
            }
            lo = l; hi = h
        }
        fun get64(bit: Int, len: Int): Long {
            if (len < 1) return 0
            val mask = if (len == 64) -1L else (1L shl len) - 1
            return when {
                bit >= 64 -> (hi ushr (bit - 64)) and mask
                bit <= 0 -> (lo shl -bit) and mask
                bit + len <= 64 -> (lo ushr bit) and mask
                else -> ((lo ushr bit) or (hi shl (64 - bit))) and mask
            }
        }
        fun get(bit: Int, len: Int) = get64(bit, len).toInt()
    }

    private class BD(val bw: Int, val bh: Int) {
        var width = 0; var height = 0; var partNum = 0
        var dual = false; var planeSel = 0
        var wRange = 0; var wNum = 0
        val cem = IntArray(4)
        var cemRange = 0; var epNum = 0
        val endpoints = Array(4) { IntArray(8) }
        val weights = Array(144) { IntArray(2) }
        val partition = IntArray(144)
    }

    private fun clamp(n: Int) = if (n < 0) 0 else if (n > 255) 255 else n

    private fun rev8(c: Int, bits: Int) = (Integer.reverse(c) ushr 24) ushr (8 - bits)
    private fun rev64(d: Long, bits: Int) = java.lang.Long.reverse(d) ushr (64 - bits)

    private fun intSeq(bs: Bits, offset: Int, a: Int, b: Int, count: Int, reverse: Boolean,
                       outBits: IntArray, outNon: IntArray) {
        if (count <= 0) return
        var n = 0
        if (a == 3) {
            val mask = (1L shl b) - 1
            val blockCount = (count + 4) / 5
            val lastBlockCount = (count + 4) % 5 + 1
            val blockSize = 8 + 5 * b
            val lastBlockSize = (blockSize * lastBlockCount + 4) / 5
            var p = offset
            for (i in 0 until blockCount) {
                val now = if (i < blockCount - 1) blockSize else lastBlockSize
                val d = if (reverse) rev64(bs.get64(p - now, now), now) else bs.get64(p, now)
                val x = (((d ushr b) and 3) or ((d ushr (b * 2)) and 0xc) or ((d ushr (b * 3)) and 0x10) or
                        ((d ushr (b * 4)) and 0x60) or ((d ushr (b * 5)) and 0x80)).toInt()
                var j = 0
                while (j < 5 && n < count) {
                    outBits[n] = ((d ushr (MT[j] + b * j)) and mask).toInt()
                    outNon[n] = trits[j * 256 + x]
                    j++; n++
                }
                p += if (reverse) -blockSize else blockSize
            }
        } else if (a == 5) {
            val mask = (1L shl b) - 1
            val blockCount = (count + 2) / 3
            val lastBlockCount = (count + 2) % 3 + 1
            val blockSize = 7 + 3 * b
            val lastBlockSize = (blockSize * lastBlockCount + 2) / 3
            var p = offset
            for (i in 0 until blockCount) {
                val now = if (i < blockCount - 1) blockSize else lastBlockSize
                val d = if (reverse) rev64(bs.get64(p - now, now), now) else bs.get64(p, now)
                val x = (((d ushr b) and 7) or ((d ushr (b * 2)) and 0x18) or ((d ushr (b * 3)) and 0x60)).toInt()
                var j = 0
                while (j < 3 && n < count) {
                    outBits[n] = ((d ushr (MQ[j] + b * j)) and mask).toInt()
                    outNon[n] = quints[j * 128 + x]
                    j++; n++
                }
                p += if (reverse) -blockSize else blockSize
            }
        } else {
            var p = if (reverse) offset - b else offset
            while (n < count) {
                outBits[n] = if (reverse) rev8(bs.get(p, b), b) else bs.get(p, b)
                outNon[n] = 0
                n++
                p += if (reverse) -b else b
            }
        }
    }

    private fun u16(buf: ByteArray, o: Int) = (buf[o].toInt() and 255) or ((buf[o + 1].toInt() and 255) shl 8)

    private fun params(buf: ByteArray, o: Int, bs: Bits, d: BD): Boolean {
        val b0 = buf[o].toInt() and 255
        val b1 = buf[o + 1].toInt() and 255
        val b3 = buf[o + 3].toInt() and 255
        val w16 = u16(buf, o)
        d.dual = (b1 and 4) != 0
        d.wRange = ((b0 shr 4) and 1) or ((b1 shl 2) and 8)
        if ((b0 and 3) != 0) {
            d.wRange = d.wRange or ((b0 shl 1) and 6)
            when (b0 and 0xc) {
                0 -> { d.width = ((w16 shr 7) and 3) + 4; d.height = ((b0 shr 5) and 3) + 2 }
                4 -> { d.width = ((w16 shr 7) and 3) + 8; d.height = ((b0 shr 5) and 3) + 2 }
                8 -> { d.width = ((b0 shr 5) and 3) + 2; d.height = ((w16 shr 7) and 3) + 8 }
                else -> if ((b1 and 1) != 0) {
                    d.width = ((b0 shr 7) and 1) + 2; d.height = ((b0 shr 5) and 3) + 2
                } else {
                    d.width = ((b0 shr 5) and 3) + 2; d.height = ((b0 shr 7) and 1) + 6
                }
            }
        } else {
            d.wRange = d.wRange or ((b0 shr 1) and 6)
            when (w16 and 0x180) {
                0 -> { d.width = 12; d.height = ((b0 shr 5) and 3) + 2 }
                0x80 -> { d.width = ((b0 shr 5) and 3) + 2; d.height = 12 }
                0x100 -> {
                    d.width = ((b0 shr 5) and 3) + 6; d.height = ((b1 shr 1) and 3) + 6
                    d.dual = false; d.wRange = d.wRange and 7
                }
                else -> {
                    d.width = if ((b0 and 0x20) != 0) 10 else 6
                    d.height = if ((b0 and 0x20) != 0) 6 else 10
                }
            }
        }
        d.partNum = ((b1 shr 3) and 3) + 1
        d.wNum = d.width * d.height * (if (d.dual) 2 else 1)
        val wa = WPA[d.wRange]; val wb = WPB[d.wRange]
        if (wa == 0 && wb == 0) return false
        if (d.width > d.bw || d.height > d.bh || d.wNum > 64) return false
        val weightBits = when (wa) {
            3 -> d.wNum * wb + (d.wNum * 8 + 4) / 5
            5 -> d.wNum * wb + (d.wNum * 7 + 2) / 3
            else -> d.wNum * wb
        }
        if (weightBits < 24 || weightBits > 96) return false
        var cemBase = 0
        val configBits: Int
        var cfg: Int
        if (d.partNum == 1) {
            d.cem[0] = (u16(buf, o + 1) shr 5) and 0xf
            cfg = 17
        } else {
            cemBase = (u16(buf, o + 2) shr 7) and 3
            if (cemBase == 0) {
                val c = (b3 shr 1) and 0xf
                for (i in 0 until d.partNum) d.cem[i] = c
                cfg = 29
            } else {
                for (i in 0 until d.partNum) d.cem[i] = (((b3 shr (i + 1)) and 1) + cemBase - 1) shl 2
                when (d.partNum) {
                    2 -> {
                        d.cem[0] = d.cem[0] or ((b3 shr 3) and 3)
                        d.cem[1] = d.cem[1] or bs.get(126 - weightBits, 2)
                    }
                    3 -> {
                        d.cem[0] = d.cem[0] or ((b3 shr 4) and 1)
                        d.cem[0] = d.cem[0] or (bs.get(122 - weightBits, 2) and 2)
                        d.cem[1] = d.cem[1] or bs.get(124 - weightBits, 2)
                        d.cem[2] = d.cem[2] or bs.get(126 - weightBits, 2)
                    }
                    else -> for (i in 0 until 4) d.cem[i] = d.cem[i] or bs.get(120 + i * 2 - weightBits, 2)
                }
                cfg = 25 + d.partNum * 3
            }
        }
        if (d.dual) {
            cfg += 2
            d.planeSel = bs.get(if (cemBase != 0) 130 - weightBits - d.partNum * 3 else 126 - weightBits, 2)
        }
        configBits = cfg
        val remain = 128 - configBits - weightBits
        d.epNum = 0
        for (i in 0 until d.partNum) d.epNum += ((d.cem[i] shr 1) and 6) + 2
        if (d.epNum > 18) return false
        var found = false
        for (i in CA.indices) {
            val bits = when (CA[i]) {
                3 -> d.epNum * CB[i] + (d.epNum * 8 + 4) / 5
                5 -> d.epNum * CB[i] + (d.epNum * 7 + 2) / 3
                else -> d.epNum * CB[i]
            }
            if (bits <= remain) { d.cemRange = i; found = true; break }
        }
        return found
    }

    private fun setEp(e: IntArray, r1: Int, g1: Int, b1: Int, a1: Int, r2: Int, g2: Int, b2: Int, a2: Int) {
        e[0] = r1; e[1] = g1; e[2] = b1; e[3] = a1; e[4] = r2; e[5] = g2; e[6] = b2; e[7] = a2
    }
    private fun setEpClamp(e: IntArray, r1: Int, g1: Int, b1: Int, a1: Int, r2: Int, g2: Int, b2: Int, a2: Int) =
        setEp(e, clamp(r1), clamp(g1), clamp(b1), clamp(a1), clamp(r2), clamp(g2), clamp(b2), clamp(a2))
    private fun setEpBlue(e: IntArray, r1: Int, g1: Int, b1: Int, a1: Int, r2: Int, g2: Int, b2: Int, a2: Int) =
        setEp(e, (r1 + b1) shr 1, (g1 + b1) shr 1, b1, a1, (r2 + b2) shr 1, (g2 + b2) shr 1, b2, a2)
    private fun setEpBlueClamp(e: IntArray, r1: Int, g1: Int, b1: Int, a1: Int, r2: Int, g2: Int, b2: Int, a2: Int) =
        setEp(e, clamp((r1 + b1) shr 1), clamp((g1 + b1) shr 1), clamp(b1), clamp(a1),
            clamp((r2 + b2) shr 1), clamp((g2 + b2) shr 1), clamp(b2), clamp(a2))

    private fun bts(v: IntArray, ia: Int, ib: Int) {
        v[ib] = (v[ib] shr 1) or (v[ia] and 0x80)
        v[ia] = (v[ia] shr 1) and 0x3f
        if ((v[ia] and 0x20) != 0) v[ia] -= 0x40
    }

    private fun endpoints(bs: Bits, d: BD): Boolean {
        val sb = IntArray(40); val sn = IntArray(40); val ev = IntArray(40)
        val ca = CA[d.cemRange]; val cb = CB[d.cemRange]
        intSeq(bs, if (d.partNum == 1) 17 else 29, ca, cb, d.epNum, false, sb, sn)
        when (ca) {
            3 -> {
                val c = TRIT_C[cb]
                for (i in 0 until d.epNum) {
                    val a = (sb[i] and 1) * 0x1ff
                    val x = sb[i] shr 1
                    val b = when (cb) {
                        1 -> 0
                        2 -> 0b100010110 * x
                        3 -> (x shl 7) or (x shl 2) or x
                        4 -> (x shl 6) or x
                        5 -> (x shl 5) or (x shr 2)
                        else -> (x shl 4) or (x shr 4)
                    }
                    ev[i] = (a and 0x80) or (((sn[i] * c + b) xor a) shr 2)
                }
            }
            5 -> {
                val c = QUINT_C[cb]
                for (i in 0 until d.epNum) {
                    val a = (sb[i] and 1) * 0x1ff
                    val x = sb[i] shr 1
                    val b = when (cb) {
                        1 -> 0
                        2 -> 0b100001100 * x
                        3 -> (x shl 7) or (x shl 1) or (x shr 1)
                        4 -> (x shl 6) or (x shr 1)
                        else -> (x shl 5) or (x shr 3)
                    }
                    ev[i] = (a and 0x80) or (((sn[i] * c + b) xor a) shr 2)
                }
            }
            else -> for (i in 0 until d.epNum) {
                val s = sb[i]
                ev[i] = when (cb) {
                    1 -> s * 0xff
                    2 -> s * 0x55
                    3 -> (s shl 5) or (s shl 2) or (s shr 1)
                    4 -> (s shl 4) or s
                    5 -> (s shl 3) or (s shr 2)
                    6 -> (s shl 2) or (s shr 4)
                    7 -> (s shl 1) or (s shr 6)
                    else -> s
                }
            }
        }
        var o = 0
        for (k in 0 until d.partNum) {
            val e = d.endpoints[k]
            val v = ev
            when (d.cem[k]) {
                0 -> setEp(e, v[o], v[o], v[o], 255, v[o + 1], v[o + 1], v[o + 1], 255)
                1 -> {
                    val l0 = (v[o] shr 2) or (v[o + 1] and 0xc0)
                    val l1 = clamp(l0 + (v[o + 1] and 0x3f))
                    setEp(e, l0, l0, l0, 255, l1, l1, l1, 255)
                }
                4 -> setEp(e, v[o], v[o], v[o], v[o + 2], v[o + 1], v[o + 1], v[o + 1], v[o + 3])
                5 -> {
                    bts(v, o + 1, o); bts(v, o + 3, o + 2)
                    v[o + 1] += v[o]
                    setEpClamp(e, v[o], v[o], v[o], v[o + 2], v[o + 1], v[o + 1], v[o + 1], v[o + 2] + v[o + 3])
                }
                6 -> setEp(e, (v[o] * v[o + 3]) shr 8, (v[o + 1] * v[o + 3]) shr 8, (v[o + 2] * v[o + 3]) shr 8, 255,
                    v[o], v[o + 1], v[o + 2], 255)
                8 -> if (v[o] + v[o + 2] + v[o + 4] <= v[o + 1] + v[o + 3] + v[o + 5])
                    setEp(e, v[o], v[o + 2], v[o + 4], 255, v[o + 1], v[o + 3], v[o + 5], 255)
                else setEpBlue(e, v[o + 1], v[o + 3], v[o + 5], 255, v[o], v[o + 2], v[o + 4], 255)
                9 -> {
                    bts(v, o + 1, o); bts(v, o + 3, o + 2); bts(v, o + 5, o + 4)
                    if (v[o + 1] + v[o + 3] + v[o + 5] >= 0)
                        setEpClamp(e, v[o], v[o + 2], v[o + 4], 255, v[o] + v[o + 1], v[o + 2] + v[o + 3], v[o + 4] + v[o + 5], 255)
                    else
                        setEpBlueClamp(e, v[o] + v[o + 1], v[o + 2] + v[o + 3], v[o + 4] + v[o + 5], 255, v[o], v[o + 2], v[o + 4], 255)
                }
                10 -> setEp(e, (v[o] * v[o + 3]) shr 8, (v[o + 1] * v[o + 3]) shr 8, (v[o + 2] * v[o + 3]) shr 8, v[o + 4],
                    v[o], v[o + 1], v[o + 2], v[o + 5])
                12 -> if (v[o] + v[o + 2] + v[o + 4] <= v[o + 1] + v[o + 3] + v[o + 5])
                    setEp(e, v[o], v[o + 2], v[o + 4], v[o + 6], v[o + 1], v[o + 3], v[o + 5], v[o + 7])
                else setEpBlue(e, v[o + 1], v[o + 3], v[o + 5], v[o + 7], v[o], v[o + 2], v[o + 4], v[o + 6])
                13 -> {
                    bts(v, o + 1, o); bts(v, o + 3, o + 2); bts(v, o + 5, o + 4); bts(v, o + 7, o + 6)
                    if (v[o + 1] + v[o + 3] + v[o + 5] >= 0)
                        setEpClamp(e, v[o], v[o + 2], v[o + 4], v[o + 6], v[o] + v[o + 1], v[o + 2] + v[o + 3],
                            v[o + 4] + v[o + 5], v[o + 6] + v[o + 7])
                    else
                        setEpBlueClamp(e, v[o] + v[o + 1], v[o + 2] + v[o + 3], v[o + 4] + v[o + 5], v[o + 6] + v[o + 7],
                            v[o], v[o + 2], v[o + 4], v[o + 6])
                }
                else -> return false   // mode HDR: tidak dipakai tekstur Unity
            }
            o += ((d.cem[k] / 4) + 1) * 2
        }
        return true
    }

    private fun weights(bs: Bits, d: BD) {
        val sb = IntArray(144); val sn = IntArray(144)
        val wv = IntArray(600)
        val wa = WPA[d.wRange]; val wb = WPB[d.wRange]
        val num = d.wNum
        intSeq(bs, 128, wa, wb, num, true, sb, sn)
        if (wa == 0) {
            for (i in 0 until num) {
                val s = sb[i]
                wv[i] = when (wb) {
                    1 -> if (s != 0) 63 else 0
                    2 -> (s shl 4) or (s shl 2) or s
                    3 -> (s shl 3) or s
                    4 -> (s shl 2) or (s shr 2)
                    else -> (s shl 1) or (s shr 4)
                }
                if (wv[i] > 32) wv[i]++
            }
        } else if (wb == 0) {
            val s = if (wa == 3) 32 else 16
            for (i in 0 until num) wv[i] = sn[i] * s
        } else {
            if (wa == 3) {
                for (i in 0 until num) {
                    val s = sb[i]
                    wv[i] = when (wb) {
                        1 -> sn[i] * 50
                        2 -> sn[i] * 23 + (if ((s and 2) != 0) 0b1000101 else 0)
                        else -> sn[i] * 11 + (((s shl 4) or (s shr 1)) and 0b1100011)
                    }
                }
            } else {
                for (i in 0 until num) {
                    val s = sb[i]
                    wv[i] = when (wb) {
                        1 -> sn[i] * 28
                        else -> sn[i] * 13 + (if ((s and 2) != 0) 0b1000010 else 0)
                    }
                }
            }
            for (i in 0 until num) {
                val a = (sb[i] and 1) * 0x7f
                wv[i] = (a and 0x20) or ((wv[i] xor a) shr 2)
                if (wv[i] > 32) wv[i]++
            }
        }
        val ds = (1024 + d.bw / 2) / (d.bw - 1)
        val dt = (1024 + d.bh / 2) / (d.bh - 1)
        val pn = if (d.dual) 2 else 1
        var i = 0
        for (t in 0 until d.bh) {
            for (s in 0 until d.bw) {
                val gs = (ds * s * (d.width - 1) + 32) shr 6
                val gt = (dt * t * (d.height - 1) + 32) shr 6
                val fs = gs and 0xf
                val ft = gt and 0xf
                val v = (gs shr 4) + (gt shr 4) * d.width
                val w11 = (fs * ft + 8) shr 4
                val w10 = ft - w11
                val w01 = fs - w11
                val w00 = 16 - fs - ft + w11
                for (p in 0 until pn) {
                    val p00 = wv[v * pn + p]
                    val p01 = wv[(v + 1) * pn + p]
                    val p10 = wv[(v + d.width) * pn + p]
                    val p11 = wv[(v + d.width + 1) * pn + p]
                    d.weights[i][p] = (p00 * w00 + p01 * w01 + p10 * w10 + p11 * w11 + 8) shr 4
                }
                i++
            }
        }
    }

    private fun partitions(buf: ByteArray, o: Int, d: BD) {
        val small = d.bw * d.bh < 31
        val first = (buf[o].toInt() and 255) or ((buf[o + 1].toInt() and 255) shl 8) or
                ((buf[o + 2].toInt() and 255) shl 16) or ((buf[o + 3].toInt() and 255) shl 24)
        val seed = ((first shr 13) and 0x3ff) or ((d.partNum - 1) shl 10)
        var r = seed
        r = r xor (r ushr 15)
        r -= r shl 17
        r += r shl 7
        r += r shl 4
        r = r xor (r ushr 5)
        r += r shl 16
        r = r xor (r ushr 7)
        r = r xor (r ushr 3)
        r = r xor (r shl 6)
        r = r xor (r ushr 17)
        val seeds = IntArray(8)
        for (i in 0 until 8) { seeds[i] = (r ushr (i * 4)) and 0xF; seeds[i] *= seeds[i] }
        val sh0 = if ((seed and 2) != 0) 4 else 5
        val sh1 = if (d.partNum == 3) 6 else 5
        if ((seed and 1) != 0) for (i in 0 until 8) seeds[i] = seeds[i] shr (if (i % 2 == 0) sh0 else sh1)
        else for (i in 0 until 8) seeds[i] = seeds[i] shr (if (1 - i % 2 == 0) sh0 else sh1)
        var i = 0
        for (t in 0 until d.bh) {
            for (s in 0 until d.bw) {
                val x = if (small) s shl 1 else s
                val y = if (small) t shl 1 else t
                val a = (seeds[0] * x + seeds[1] * y + (r ushr 14)) and 0x3f
                val b = (seeds[2] * x + seeds[3] * y + (r ushr 10)) and 0x3f
                val c = if (d.partNum < 3) 0 else (seeds[4] * x + seeds[5] * y + (r ushr 6)) and 0x3f
                val dd = if (d.partNum < 4) 0 else (seeds[6] * x + seeds[7] * y + (r ushr 2)) and 0x3f
                d.partition[i] = if (a >= b && a >= c && a >= dd) 0 else if (b >= c && b >= dd) 1 else if (c >= dd) 2 else 3
                i++
            }
        }
    }

    private fun sel(v0: Int, v1: Int, w: Int) =
        ((((v0 shl 8) or v0) * (64 - w) + ((v1 shl 8) or v1) * w + 32 shr 6) * 255 + 32768) / 65536

    private fun argb(r: Int, g: Int, b: Int, a: Int) = (a shl 24) or (r shl 16) or (g shl 8) or b

    private fun block(buf: ByteArray, o: Int, bw: Int, bh: Int, out: IntArray) {
        val b0 = buf[o].toInt() and 255
        val b1 = buf[o + 1].toInt() and 255
        val n = bw * bh
        if (b0 == 0xfc && (b1 and 1) == 1) {
            if ((b1 and 2) != 0) { out.fill(MAGENTA, 0, n); return }  // void-extent HDR: tidak dipakai
            val c = argb(buf[o + 9].toInt() and 255, buf[o + 11].toInt() and 255,
                buf[o + 13].toInt() and 255, buf[o + 15].toInt() and 255)
            out.fill(c, 0, n); return
        }
        if (((b0 and 0xc3) == 0xc0 && (b1 and 1) == 1) || (b0 and 0xf) == 0) { out.fill(MAGENTA, 0, n); return }
        val d = BD(bw, bh)
        val bs = Bits(buf, o)
        if (!params(buf, o, bs, d) || !endpoints(bs, d)) { out.fill(MAGENTA, 0, n); return }
        weights(bs, d)
        if (d.partNum > 1) partitions(buf, o, d)
        val ps = IntArray(4)
        if (d.dual) ps[d.planeSel] = 1
        for (i in 0 until n) {
            val p = if (d.partNum > 1) d.partition[i] else 0
            val e = d.endpoints[p]
            val w = d.weights[i]
            val wr = if (d.dual) w[ps[0]] else w[0]
            val wg = if (d.dual) w[ps[1]] else w[0]
            val wb = if (d.dual) w[ps[2]] else w[0]
            val wa = if (d.dual) w[ps[3]] else w[0]
            out[i] = argb(sel(e[0], e[4], wr), sel(e[1], e[5], wg), sel(e[2], e[6], wb), sel(e[3], e[7], wa))
        }
    }

    /** Dekode [w]x[h] piksel dengan blok [bw]x[bh]. Hasil: ARGB, urutan baris sama dengan data. */
    fun decode(data: ByteArray, off: Int, w: Int, h: Int, bw: Int, bh: Int): IntArray {
        val img = IntArray(w * h)
        val bx = (w + bw - 1) / bw
        val by = (h + bh - 1) / bh
        val buf = IntArray(bw * bh)
        var o = off
        val need = bx * by * 16
        require(data.size - off >= need) { "Data ASTC kurang (${data.size - off} < $need)" }
        for (y in 0 until by) for (x in 0 until bx) {
            block(data, o, bw, bh, buf)
            o += 16
            for (j in 0 until bh) {
                val py = y * bh + j
                if (py >= h) break
                for (i in 0 until bw) {
                    val px = x * bw + i
                    if (px >= w) break
                    img[py * w + px] = buf[j * bw + i]
                }
            }
        }
        return img
    }
}
