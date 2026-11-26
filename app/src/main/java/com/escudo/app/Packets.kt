package com.escudo.app

import java.util.Locale

internal fun u16(b: ByteArray, off: Int): Int =
    ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

internal fun set16(b: ByteArray, off: Int, v: Int) {
    b[off] = (v shr 8).toByte()
    b[off + 1] = v.toByte()
}

object DnsPacket {
    data class Question(val name: String, val qtype: Int, val end: Int)

    /** Lee la primera pregunta de una consulta DNS. */
    fun parseQuestion(d: ByteArray): Question? {
        if (d.size < 12) return null
        if (u16(d, 4) < 1) return null
        var i = 12
        val sb = StringBuilder()
        while (true) {
            if (i >= d.size) return null
            val l = d[i].toInt() and 0xFF
            if (l == 0) { i++; break }
            if ((l and 0xC0) != 0) return null
            i++
            if (i + l > d.size) return null
            if (sb.isNotEmpty()) sb.append('.')
            for (k in 0 until l) sb.append((d[i + k].toInt() and 0xFF).toChar())
            i += l
        }
        if (i + 4 > d.size) return null
        return Question(sb.toString().lowercase(Locale.ROOT), u16(d, i), i + 4)
    }

    /** Respuesta para un dominio bloqueado: A -> 0.0.0.0, AAAA -> ::, otros tipos -> sin datos. */
    fun blockedResponse(q: ByteArray, question: Question): ByteArray {
        val hasAnswer = question.qtype == 1 || question.qtype == 28
        val rdLen = if (question.qtype == 28) 16 else 4
        val ansLen = if (hasAnswer) 12 + rdLen else 0
        val out = ByteArray(question.end + ansLen)
        System.arraycopy(q, 0, out, 0, question.end)
        val rd = q[2].toInt() and 0x01
        out[2] = (0x80 or (q[2].toInt() and 0x78) or rd).toByte() // QR=1, opcode, RD
        out[3] = 0x80.toByte() // RA=1, RCODE=0
        set16(out, 4, 1)
        set16(out, 6, if (hasAnswer) 1 else 0)
        set16(out, 8, 0)
        set16(out, 10, 0)
        if (hasAnswer) {
            var i = question.end
            out[i++] = 0xC0.toByte(); out[i++] = 0x0C // puntero al nombre de la pregunta
            set16(out, i, question.qtype); i += 2
            set16(out, i, 1); i += 2 // clase IN
            out[i++] = 0; out[i++] = 0; out[i++] = 0; out[i++] = 60 // TTL 60 s
            set16(out, i, rdLen) // la dirección queda en ceros
        }
        return out
    }
}

object IpPacket {
    /** Construye un paquete IPv4 + UDP. */
    fun buildUdp(src: ByteArray, dst: ByteArray, srcPort: Int, dstPort: Int, payload: ByteArray): ByteArray {
        val udpLen = 8 + payload.size
        val total = 20 + udpLen
        val p = ByteArray(total)
        p[0] = 0x45
        set16(p, 2, total)
        p[6] = 0x40 // no fragmentar
        p[8] = 64 // TTL
        p[9] = 17 // UDP
        System.arraycopy(src, 0, p, 12, 4)
        System.arraycopy(dst, 0, p, 16, 4)
        set16(p, 10, checksum(p, 0, 20, 0L))

        set16(p, 20, srcPort)
        set16(p, 22, dstPort)
        set16(p, 24, udpLen)
        System.arraycopy(payload, 0, p, 28, payload.size)
        val pseudo = u16(src, 0).toLong() + u16(src, 2) + u16(dst, 0) + u16(dst, 2) + 17 + udpLen
        var c = checksum(p, 20, udpLen, pseudo)
        if (c == 0) c = 0xFFFF
        set16(p, 26, c)
        return p
    }

    private fun checksum(b: ByteArray, off: Int, len: Int, initial: Long): Int {
        var sum = initial
        var i = off
        var n = len
        while (n > 1) {
            sum += u16(b, i).toLong()
            i += 2; n -= 2
        }
        if (n == 1) sum += ((b[i].toInt() and 0xFF) shl 8).toLong()
        while ((sum shr 16) != 0L) sum = (sum and 0xFFFF) + (sum shr 16)
        return (sum.inv() and 0xFFFF).toInt()
    }
}
