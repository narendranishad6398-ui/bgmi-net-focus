package com.netfocus.bgmi

/**
 * Lightweight IPv4 TCP RST+ACK responder for blocked background apps.
 *
 * When a non-game app attempts to open a TCP connection into the sinkhole TUN,
 * replying with a valid RST+ACK causes it to fail fast (ECONNREFUSED) and stop
 * hammering the radio with SYN retransmissions. Non-SYN TCP, RST, UDP, and IPv6
 * packets are dropped silently to guarantee zero loops and zero forwarding.
 */
object PacketSinkhole {

    const val RST_PACKET_SIZE = 40

    /**
     * If [packet] is an IPv4 TCP SYN packet (without ACK or RST), writes a valid
     * 40-byte IPv4 TCP RST+ACK packet into [outRst] and returns true.
     */
    fun buildTcpRstForSyn(packet: ByteArray, length: Int, outRst: ByteArray): Boolean {
        if (length < 40 || outRst.size < RST_PACKET_SIZE) return false

        val version = (packet[0].toInt() ushr 4) and 0x0F
        if (version != 4) return false

        val ihl = (packet[0].toInt() and 0x0F) * 4
        if (ihl < 20 || length < ihl + 20) return false

        // Ignore fragmented IPv4 packets (offset != 0 or MF flag set)
        val fragWord = readUInt16(packet, 6)
        if ((fragWord and 0x3FFF) != 0) return false

        val protocol = packet[9].toInt() and 0xFF
        if (protocol != 6) return false // TCP only

        val tcpFlags = packet[ihl + 13].toInt() and 0xFF
        val isSyn = (tcpFlags and 0x02) != 0
        val isAck = (tcpFlags and 0x10) != 0
        val isRst = (tcpFlags and 0x04) != 0
        if (!isSyn || isAck || isRst) return false

        val origSrcPort = readUInt16(packet, ihl)
        val origDstPort = readUInt16(packet, ihl + 2)
        val origSeq = readUInt32(packet, ihl + 4)
        val replyAck = (origSeq + 1L) and 0xFFFFFFFFL

        // Clear reply buffer
        for (i in 0 until RST_PACKET_SIZE) {
            outRst[i] = 0
        }

        // IPv4 Header (20 bytes)
        outRst[0] = 0x45.toByte() // Version 4, IHL 5
        outRst[1] = 0x00.toByte()
        writeUInt16(outRst, 2, RST_PACKET_SIZE) // Total length = 40
        writeUInt16(outRst, 4, 0)               // Identification
        writeUInt16(outRst, 6, 0x4000)          // Don't Fragment
        outRst[8] = 64.toByte()                 // TTL
        outRst[9] = 6.toByte()                  // TCP
        writeUInt16(outRst, 10, 0)              // Header checksum placeholder

        // Swap source and destination IPv4 addresses
        System.arraycopy(packet, 16, outRst, 12, 4) // reply src = original dst
        System.arraycopy(packet, 12, outRst, 16, 4) // reply dst = original src

        val ipChecksum = onesComplementChecksum(outRst, 0, 20)
        writeUInt16(outRst, 10, ipChecksum)

        // TCP Header (20 bytes starting at offset 20)
        writeUInt16(outRst, 20, origDstPort) // reply src port
        writeUInt16(outRst, 22, origSrcPort) // reply dst port
        writeUInt32(outRst, 24, 0L)          // seq = 0
        writeUInt32(outRst, 28, replyAck)    // ack = origSeq + 1
        outRst[32] = 0x50.toByte()           // Data offset = 5 (20 bytes)
        outRst[33] = 0x14.toByte()           // Flags: RST (0x04) | ACK (0x10)
        writeUInt16(outRst, 34, 0)           // Window = 0
        writeUInt16(outRst, 36, 0)           // TCP checksum placeholder
        writeUInt16(outRst, 38, 0)           // Urgent pointer = 0

        val tcpChecksum = computeTcpChecksum(outRst, 12, 16, 20, 20)
        writeUInt16(outRst, 36, tcpChecksum)
        return true
    }

    private fun readUInt16(buf: ByteArray, offset: Int): Int {
        return ((buf[offset].toInt() and 0xFF) shl 8) or (buf[offset + 1].toInt() and 0xFF)
    }

    private fun readUInt32(buf: ByteArray, offset: Int): Long {
        return ((buf[offset].toLong() and 0xFFL) shl 24) or
            ((buf[offset + 1].toLong() and 0xFFL) shl 16) or
            ((buf[offset + 2].toLong() and 0xFFL) shl 8) or
            (buf[offset + 3].toLong() and 0xFFL)
    }

    private fun writeUInt16(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 1] = (value and 0xFF).toByte()
    }

    private fun writeUInt32(buf: ByteArray, offset: Int, value: Long) {
        buf[offset] = ((value ushr 24) and 0xFFL).toByte()
        buf[offset + 1] = ((value ushr 16) and 0xFFL).toByte()
        buf[offset + 2] = ((value ushr 8) and 0xFFL).toByte()
        buf[offset + 3] = (value and 0xFFL).toByte()
    }

    private fun onesComplementChecksum(buf: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L
        var i = offset
        val end = offset + length
        while (i + 1 < end) {
            sum += readUInt16(buf, i).toLong()
            i += 2
        }
        if (i < end) {
            sum += ((buf[i].toInt() and 0xFF) shl 8).toLong()
        }
        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFFL) + (sum ushr 16)
        }
        return (sum.inv() and 0xFFFFL).toInt()
    }

    private fun computeTcpChecksum(
        buf: ByteArray,
        srcIpOffset: Int,
        dstIpOffset: Int,
        tcpOffset: Int,
        tcpLength: Int
    ): Int {
        var sum = 0L

        // Pseudo-header: src IP (4), dst IP (4), zero + protocol (6), TCP length
        sum += readUInt16(buf, srcIpOffset).toLong()
        sum += readUInt16(buf, srcIpOffset + 2).toLong()
        sum += readUInt16(buf, dstIpOffset).toLong()
        sum += readUInt16(buf, dstIpOffset + 2).toLong()
        sum += 6L
        sum += tcpLength.toLong()

        var i = tcpOffset
        val end = tcpOffset + tcpLength
        while (i + 1 < end) {
            sum += readUInt16(buf, i).toLong()
            i += 2
        }
        if (i < end) {
            sum += ((buf[i].toInt() and 0xFF) shl 8).toLong()
        }

        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFFL) + (sum ushr 16)
        }
        return (sum.inv() and 0xFFFFL).toInt()
    }
}
