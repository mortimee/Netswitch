package com.example.vpn

import java.net.InetAddress
import java.nio.ByteBuffer

object IpPacketParser {
    const val PROTO_ICMP = 1
    const val PROTO_TCP = 6
    const val PROTO_UDP = 17
    const val PROTO_ICMPV6 = 58

    const val ICMPV4_TYPE_DEST_UNREACHABLE = 3
    const val ICMPV4_CODE_PORT_UNREACHABLE = 3
    const val ICMPV4_CODE_ADMIN_PROHIBITED = 13

    const val ICMPV6_TYPE_DEST_UNREACHABLE = 1
    const val ICMPV6_CODE_ADMIN_PROHIBITED = 1
    const val ICMPV6_CODE_PORT_UNREACHABLE = 4

    const val IPV6_HEADER_LEN = 40
    private const val IPV4_MIN_MTU = 576
    private const val IPV6_MIN_MTU = 1280
    private const val ICMP_HEADER_LEN = 8
    private const val IPV6_EXT_HOP_BY_HOP = 0
    private const val IPV6_EXT_ROUTING = 43
    private const val IPV6_EXT_FRAGMENT = 44
    private const val IPV6_EXT_DEST_OPTS = 60

    const val TCP_FIN = 0x01
    const val TCP_SYN = 0x02
    const val TCP_RST = 0x04
    const val TCP_PSH = 0x08
    const val TCP_ACK = 0x10
    // Keeps IPv4 (20+20) and IPv6 (40+20) TCP packets safely inside a 1500-byte TUN MTU
    const val MAX_TCP_SEGMENT_PAYLOAD = 1400

    data class ParsedIpPacket(
        val version: Int,
        val ihlBytes: Int,
        val totalLength: Int,
        val protocol: Int,
        val srcIpBytes: ByteArray,
        val dstIpBytes: ByteArray,
        val srcPort: Int,
        val dstPort: Int,
        val tcpSeq: Long,
        val tcpAck: Long,
        val tcpFlags: Int,
        val payloadOffset: Int,
        val payloadLength: Int,
    ) {
        val isIpv6: Boolean
            get() = version == 6

        val srcAddress: InetAddress
            get() = InetAddress.getByAddress(srcIpBytes)

        val dstAddress: InetAddress
            get() = InetAddress.getByAddress(dstIpBytes)

        val dstIpString: String
            get() = formatIpBytes(dstIpBytes)
    }

    fun parse(buffer: ByteArray, length: Int): ParsedIpPacket? {
        if (length < 1) return null
        val version = (buffer[0].toInt() ushr 4) and 0x0F
        return when (version) {
            4 -> parseIpv4(buffer, length)
            6 -> parseIpv6(buffer, length)
            else -> null
        }
    }

    private fun parseIpv4(buffer: ByteArray, length: Int): ParsedIpPacket? {
        if (length < 20) return null
        val ihlBytes = (buffer[0].toInt() and 0x0F) * 4
        if (ihlBytes < 20 || length < ihlBytes) return null

        val totalLength = readUShort(buffer, 2)
        if (totalLength < ihlBytes || totalLength > length) return null

        val protocol = buffer[9].toInt() and 0xFF
        val srcIp = buffer.copyOfRange(12, 16)
        val dstIp = buffer.copyOfRange(16, 20)
        return parseTransport(
            buffer = buffer,
            version = 4,
            headerBytes = ihlBytes,
            totalLength = totalLength,
            protocol = protocol,
            srcIp = srcIp,
            dstIp = dstIp,
        )
    }

    private fun parseIpv6(buffer: ByteArray, length: Int): ParsedIpPacket? {
        if (length < IPV6_HEADER_LEN) return null
        val ipPayloadLen = readUShort(buffer, 4)
        val totalLength = IPV6_HEADER_LEN + ipPayloadLen
        if (totalLength > length) return null

        var nextHeader = buffer[6].toInt() and 0xFF
        val srcIp = buffer.copyOfRange(8, 24)
        val dstIp = buffer.copyOfRange(24, 40)

        var offset = IPV6_HEADER_LEN
        var extCount = 0
        while (extCount < 8) {
            when (nextHeader) {
                IPV6_EXT_HOP_BY_HOP, IPV6_EXT_ROUTING, IPV6_EXT_DEST_OPTS -> {
                    if (offset + 2 > totalLength) return null
                    val newNext = buffer[offset].toInt() and 0xFF
                    val extLen = ((buffer[offset + 1].toInt() and 0xFF) + 1) * 8
                    if (offset + extLen > totalLength) return null
                    nextHeader = newNext
                    offset += extLen
                    extCount++
                }
                IPV6_EXT_FRAGMENT -> {
                    if (offset + 8 > totalLength) return null
                    // Non-initial fragment does not carry a transport header
                    val fragOffset = readUShort(buffer, offset + 2) ushr 3
                    if (fragOffset != 0) return null
                    nextHeader = buffer[offset].toInt() and 0xFF
                    offset += 8
                    extCount++
                }
                else -> break
            }
        }

        return parseTransport(
            buffer = buffer,
            version = 6,
            headerBytes = offset,
            totalLength = totalLength,
            protocol = nextHeader,
            srcIp = srcIp,
            dstIp = dstIp,
        )
    }

    private fun parseTransport(
        buffer: ByteArray,
        version: Int,
        headerBytes: Int,
        totalLength: Int,
        protocol: Int,
        srcIp: ByteArray,
        dstIp: ByteArray,
    ): ParsedIpPacket? {
        return when (protocol) {
            PROTO_UDP -> {
                if (totalLength < headerBytes + 8) return null
                val srcPort = readUShort(buffer, headerBytes)
                val dstPort = readUShort(buffer, headerBytes + 2)
                val payloadOffset = headerBytes + 8
                val payloadLength = (totalLength - payloadOffset).coerceAtLeast(0)
                ParsedIpPacket(
                    version = version,
                    ihlBytes = headerBytes,
                    totalLength = totalLength,
                    protocol = protocol,
                    srcIpBytes = srcIp,
                    dstIpBytes = dstIp,
                    srcPort = srcPort,
                    dstPort = dstPort,
                    tcpSeq = 0L,
                    tcpAck = 0L,
                    tcpFlags = 0,
                    payloadOffset = payloadOffset,
                    payloadLength = payloadLength,
                )
            }
            PROTO_TCP -> {
                if (totalLength < headerBytes + 20) return null
                val srcPort = readUShort(buffer, headerBytes)
                val dstPort = readUShort(buffer, headerBytes + 2)
                val tcpSeq = readUInt(buffer, headerBytes + 4)
                val tcpAck = readUInt(buffer, headerBytes + 8)
                val dataOffsetBytes = ((buffer[headerBytes + 12].toInt() ushr 4) and 0x0F) * 4
                if (dataOffsetBytes < 20 || totalLength < headerBytes + dataOffsetBytes) return null
                val tcpFlags = buffer[headerBytes + 13].toInt() and 0x3F
                val payloadOffset = headerBytes + dataOffsetBytes
                val payloadLength = (totalLength - payloadOffset).coerceAtLeast(0)
                ParsedIpPacket(
                    version = version,
                    ihlBytes = headerBytes,
                    totalLength = totalLength,
                    protocol = protocol,
                    srcIpBytes = srcIp,
                    dstIpBytes = dstIp,
                    srcPort = srcPort,
                    dstPort = dstPort,
                    tcpSeq = tcpSeq,
                    tcpAck = tcpAck,
                    tcpFlags = tcpFlags,
                    payloadOffset = payloadOffset,
                    payloadLength = payloadLength,
                )
            }
            else -> null
        }
    }

    fun buildUdpResponse(
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray,
        payloadLength: Int,
    ): ByteArray {
        val safeLen = payloadLength.coerceIn(0, payload.size)
        val isIpv6 = srcIp.size == 16 && dstIp.size == 16
        val ipHeaderLen = if (isIpv6) IPV6_HEADER_LEN else 20
        val udpLen = 8 + safeLen
        val totalLength = ipHeaderLen + udpLen
        val out = ByteArray(totalLength)

        if (isIpv6) {
            writeIpv6Header(out, udpLen, PROTO_UDP, srcIp, dstIp)
        } else {
            writeIpv4Header(out, totalLength, PROTO_UDP, srcIp, dstIp)
        }

        writeUShort(out, ipHeaderLen, srcPort)
        writeUShort(out, ipHeaderLen + 2, dstPort)
        writeUShort(out, ipHeaderLen + 4, udpLen)
        writeUShort(out, ipHeaderLen + 6, 0)
        if (safeLen > 0) {
            System.arraycopy(payload, 0, out, ipHeaderLen + 8, safeLen)
        }
        val udpChecksum = computeTransportChecksum(srcIp, dstIp, PROTO_UDP, out, ipHeaderLen, udpLen)
        writeUShort(out, ipHeaderLen + 6, if (udpChecksum == 0) 0xFFFF else udpChecksum)
        return out
    }

    fun buildTcpPacket(
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        seqNum: Long,
        ackNum: Long,
        flags: Int,
        windowSize: Int = 65535,
        payload: ByteArray? = null,
        payloadLength: Int = 0,
        payloadOffset: Int = 0,
    ): ByteArray {
        val safeLen = if (payload == null) 0 else payloadLength.coerceIn(0, (payload.size - payloadOffset).coerceAtLeast(0))
        val isIpv6 = srcIp.size == 16 && dstIp.size == 16
        val ipHeaderLen = if (isIpv6) IPV6_HEADER_LEN else 20
        val tcpLen = 20 + safeLen
        val totalLength = ipHeaderLen + tcpLen
        val out = ByteArray(totalLength)

        if (isIpv6) {
            writeIpv6Header(out, tcpLen, PROTO_TCP, srcIp, dstIp)
        } else {
            writeIpv4Header(out, totalLength, PROTO_TCP, srcIp, dstIp)
        }

        writeUShort(out, ipHeaderLen, srcPort)
        writeUShort(out, ipHeaderLen + 2, dstPort)
        writeUInt(out, ipHeaderLen + 4, seqNum)
        writeUInt(out, ipHeaderLen + 8, ackNum)
        out[ipHeaderLen + 12] = (5 shl 4).toByte() // 20-byte TCP header
        out[ipHeaderLen + 13] = (flags and 0x3F).toByte()
        writeUShort(out, ipHeaderLen + 14, windowSize)
        writeUShort(out, ipHeaderLen + 16, 0) // checksum placeholder
        writeUShort(out, ipHeaderLen + 18, 0) // urgent pointer
        if (payload != null && safeLen > 0) {
            System.arraycopy(payload, payloadOffset, out, ipHeaderLen + 20, safeLen)
        }
        val tcpChecksum = computeTransportChecksum(srcIp, dstIp, PROTO_TCP, out, ipHeaderLen, tcpLen)
        writeUShort(out, ipHeaderLen + 16, tcpChecksum)
        return out
    }

    fun buildTcpRstReply(packet: ParsedIpPacket): ByteArray {
        val hasAck = (packet.tcpFlags and TCP_ACK) != 0
        val seq = if (hasAck) packet.tcpAck else 0L
        val synFinIncrement =
            (if ((packet.tcpFlags and TCP_SYN) != 0) 1L else 0L) +
                (if ((packet.tcpFlags and TCP_FIN) != 0) 1L else 0L)
        val ack = if (hasAck) {
            0L
        } else {
            (packet.tcpSeq + packet.payloadLength + synFinIncrement) and 0xFFFFFFFFL
        }
        val flags = if (hasAck) TCP_RST else (TCP_RST or TCP_ACK)
        return buildTcpPacket(
            srcIp = packet.dstIpBytes,
            dstIp = packet.srcIpBytes,
            srcPort = packet.dstPort,
            dstPort = packet.srcPort,
            seqNum = seq,
            ackNum = ack,
            flags = flags,
            windowSize = 0,
        )
    }

    /**
     * Crafts an RFC 792/1812 ICMPv4 Destination Unreachable or RFC 4443 ICMPv6
     * Destination Unreachable (Administratively Prohibited by default) packet
     * quoting the invoking datagram so blocked sockets abort immediately.
     */
    fun buildIcmpUnreachableReply(
        originalBuffer: ByteArray,
        originalLength: Int,
        packet: ParsedIpPacket,
        icmpCode: Int = if (packet.isIpv6) ICMPV6_CODE_ADMIN_PROHIBITED else ICMPV4_CODE_ADMIN_PROHIBITED,
    ): ByteArray? {
        if (originalLength <= 0 || originalLength > originalBuffer.size) return null
        if (packet.protocol == PROTO_ICMP || packet.protocol == PROTO_ICMPV6) return null
        if (isMulticastOrBroadcast(packet.dstIpBytes)) return null

        val validOrigLen = packet.totalLength.coerceAtMost(originalLength)
        return if (packet.isIpv6) {
            val maxQuoted = IPV6_MIN_MTU - IPV6_HEADER_LEN - ICMP_HEADER_LEN
            val quotedLen = validOrigLen.coerceAtMost(maxQuoted)
            val icmpLen = ICMP_HEADER_LEN + quotedLen
            val out = ByteArray(IPV6_HEADER_LEN + icmpLen)

            writeIpv6Header(
                out = out,
                payloadLength = icmpLen,
                nextHeader = PROTO_ICMPV6,
                srcIp = packet.dstIpBytes,
                dstIp = packet.srcIpBytes,
            )
            out[IPV6_HEADER_LEN] = ICMPV6_TYPE_DEST_UNREACHABLE.toByte()
            out[IPV6_HEADER_LEN + 1] = (icmpCode and 0xFF).toByte()
            // Bytes +2..+3 checksum placeholder, bytes +4..+7 unused (0)
            System.arraycopy(originalBuffer, 0, out, IPV6_HEADER_LEN + ICMP_HEADER_LEN, quotedLen)
            val checksum = computeTransportChecksum(
                srcIp = packet.dstIpBytes,
                dstIp = packet.srcIpBytes,
                protocol = PROTO_ICMPV6,
                packet = out,
                transportOffset = IPV6_HEADER_LEN,
                transportLength = icmpLen,
            )
            writeUShort(out, IPV6_HEADER_LEN + 2, checksum)
            out
        } else {
            val ipHeaderLen = 20
            val maxQuoted = IPV4_MIN_MTU - ipHeaderLen - ICMP_HEADER_LEN
            val quotedLen = validOrigLen.coerceAtMost(maxQuoted)
            val icmpLen = ICMP_HEADER_LEN + quotedLen
            val totalLen = ipHeaderLen + icmpLen
            val out = ByteArray(totalLen)

            writeIpv4Header(
                out = out,
                totalLength = totalLen,
                protocol = PROTO_ICMP,
                srcIp = packet.dstIpBytes,
                dstIp = packet.srcIpBytes,
            )
            out[ipHeaderLen] = ICMPV4_TYPE_DEST_UNREACHABLE.toByte()
            out[ipHeaderLen + 1] = (icmpCode and 0xFF).toByte()
            // Bytes +2..+3 checksum placeholder, bytes +4..+7 unused (0)
            System.arraycopy(originalBuffer, 0, out, ipHeaderLen + ICMP_HEADER_LEN, quotedLen)
            val checksum = onesComplementChecksum(out, ipHeaderLen, icmpLen)
            writeUShort(out, ipHeaderLen + 2, checksum)
            out
        }
    }

    /**
     * Builds the fastest RFC-compliant reject packet for a blocked outbound flow:
     * - TCP (non-RST): IPv4/IPv6 TCP RST (or RST+ACK)
     * - UDP / other: ICMPv4 / ICMPv6 Destination Unreachable (Admin Prohibited)
     * - Incoming RST, ICMP/ICMPv6, or multicast/broadcast: null (prevents loops)
     */
    fun buildRejectReply(
        originalBuffer: ByteArray,
        originalLength: Int,
        packet: ParsedIpPacket,
    ): ByteArray? {
        if (isMulticastOrBroadcast(packet.dstIpBytes)) return null
        return when (packet.protocol) {
            PROTO_TCP -> {
                if ((packet.tcpFlags and TCP_RST) != 0) null else buildTcpRstReply(packet)
            }
            PROTO_UDP -> buildIcmpUnreachableReply(originalBuffer, originalLength, packet)
            PROTO_ICMP, PROTO_ICMPV6 -> null
            else -> buildIcmpUnreachableReply(originalBuffer, originalLength, packet)
        }
    }

    fun isMulticastOrBroadcast(ipBytes: ByteArray): Boolean {
        return if (ipBytes.size == 4) {
            val b0 = ipBytes[0].toInt() and 0xFF
            val allOnes = ipBytes.all { (it.toInt() and 0xFF) == 0xFF }
            allOnes || b0 in 224..239
        } else if (ipBytes.size == 16) {
            (ipBytes[0].toInt() and 0xFF) == 0xFF
        } else {
            false
        }
    }

    fun formatIpBytes(ipBytes: ByteArray): String {
        return if (ipBytes.size == 4) {
            "${ipBytes[0].toInt() and 0xFF}.${ipBytes[1].toInt() and 0xFF}.${ipBytes[2].toInt() and 0xFF}.${ipBytes[3].toInt() and 0xFF}"
        } else {
            runCatching { InetAddress.getByAddress(ipBytes).hostAddress }
                .getOrNull()
                ?.substringBefore('%')
                ?: ipBytes.joinToString(":") { "%02x".format(it.toInt() and 0xFF) }
        }
    }

    fun formatEndpoint(ipString: String, port: Int): String {
        return if (ipString.contains(':')) "[$ipString]:$port" else "$ipString:$port"
    }

    fun isLanAddress(ipBytes: ByteArray): Boolean {
        return if (ipBytes.size == 4) {
            val b0 = ipBytes[0].toInt() and 0xFF
            val b1 = ipBytes[1].toInt() and 0xFF
            when {
                b0 == 10 -> true // 10.0.0.0/8
                b0 == 172 && b1 in 16..31 -> true // 172.16.0.0/12
                b0 == 192 && b1 == 168 -> true // 192.168.0.0/16
                b0 == 169 && b1 == 254 -> true // 169.254.0.0/16 link-local
                b0 == 127 -> true // loopback
                else -> false
            }
        } else if (ipBytes.size == 16) {
            val b0 = ipBytes[0].toInt() and 0xFF
            val b1 = ipBytes[1].toInt() and 0xFF
            when {
                (b0 and 0xFE) == 0xFC -> true // fc00::/7 ULA
                b0 == 0xFE && (b1 and 0xC0) == 0x80 -> true // fe80::/10 link-local
                else -> false
            }
        } else {
            false
        }
    }

    private fun writeIpv4Header(
        out: ByteArray,
        totalLength: Int,
        protocol: Int,
        srcIp: ByteArray,
        dstIp: ByteArray,
    ) {
        out[0] = 0x45.toByte() // IPv4, IHL=5 (20 bytes)
        out[1] = 0
        writeUShort(out, 2, totalLength)
        writeUShort(out, 4, (System.nanoTime() and 0xFFFF).toInt())
        writeUShort(out, 6, 0x4000) // Don't fragment
        out[8] = 64.toByte() // TTL
        out[9] = protocol.toByte()
        writeUShort(out, 10, 0)
        System.arraycopy(srcIp, 0, out, 12, 4)
        System.arraycopy(dstIp, 0, out, 16, 4)
        val ipChecksum = onesComplementChecksum(out, 0, 20)
        writeUShort(out, 10, ipChecksum)
    }

    private fun writeIpv6Header(
        out: ByteArray,
        payloadLength: Int,
        nextHeader: Int,
        srcIp: ByteArray,
        dstIp: ByteArray,
    ) {
        out[0] = 0x60.toByte() // IPv6, Traffic Class = 0
        out[1] = 0
        out[2] = 0
        out[3] = 0 // Flow Label = 0
        writeUShort(out, 4, payloadLength)
        out[6] = nextHeader.toByte()
        out[7] = 64.toByte() // Hop Limit = 64
        System.arraycopy(srcIp, 0, out, 8, 16)
        System.arraycopy(dstIp, 0, out, 24, 16)
    }

    private fun computeTransportChecksum(
        srcIp: ByteArray,
        dstIp: ByteArray,
        protocol: Int,
        packet: ByteArray,
        transportOffset: Int,
        transportLength: Int,
    ): Int {
        var sum = 0L
        // Works identically for IPv4 (4-byte) and IPv6 (16-byte) pseudo-headers
        var addrIdx = 0
        while (addrIdx + 1 < srcIp.size) {
            sum += (((srcIp[addrIdx].toInt() and 0xFF) shl 8) or (srcIp[addrIdx + 1].toInt() and 0xFF)).toLong()
            addrIdx += 2
        }
        addrIdx = 0
        while (addrIdx + 1 < dstIp.size) {
            sum += (((dstIp[addrIdx].toInt() and 0xFF) shl 8) or (dstIp[addrIdx + 1].toInt() and 0xFF)).toLong()
            addrIdx += 2
        }
        // RFC 8200 / RFC 793: upper-layer length (32-bit for IPv6, 16-bit for IPv4; high word is 0 for < 65535)
        sum += ((transportLength ushr 16) and 0xFFFF).toLong()
        sum += (transportLength and 0xFFFF).toLong()
        sum += protocol.toLong()

        var i = 0
        while (i + 1 < transportLength) {
            val hi = packet[transportOffset + i].toInt() and 0xFF
            val lo = packet[transportOffset + i + 1].toInt() and 0xFF
            sum += ((hi shl 8) or lo).toLong()
            i += 2
        }
        if (i < transportLength) {
            val hi = packet[transportOffset + i].toInt() and 0xFF
            sum += (hi shl 8).toLong()
        }

        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFFL) + (sum ushr 16)
        }
        return (sum.inv() and 0xFFFFL).toInt()
    }

    private fun onesComplementChecksum(data: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L
        var i = offset
        val end = offset + length
        while (i + 1 < end) {
            val hi = data[i].toInt() and 0xFF
            val lo = data[i + 1].toInt() and 0xFF
            sum += ((hi shl 8) or lo).toLong()
            i += 2
        }
        if (i < end) {
            sum += ((data[i].toInt() and 0xFF) shl 8).toLong()
        }
        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFFL) + (sum ushr 16)
        }
        return (sum.inv() and 0xFFFFL).toInt()
    }

    private fun readUShort(buf: ByteArray, offset: Int): Int =
        ((buf[offset].toInt() and 0xFF) shl 8) or (buf[offset + 1].toInt() and 0xFF)

    private fun readUInt(buf: ByteArray, offset: Int): Long =
        ((buf[offset].toLong() and 0xFFL) shl 24) or
            ((buf[offset + 1].toLong() and 0xFFL) shl 16) or
            ((buf[offset + 2].toLong() and 0xFFL) shl 8) or
            (buf[offset + 3].toLong() and 0xFFL)

    private fun writeUShort(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 1] = (value and 0xFF).toByte()
    }

    private fun writeUInt(buf: ByteArray, offset: Int, value: Long) {
        buf[offset] = ((value ushr 24) and 0xFFL).toByte()
        buf[offset + 1] = ((value ushr 16) and 0xFFL).toByte()
        buf[offset + 2] = ((value ushr 8) and 0xFFL).toByte()
        buf[offset + 3] = (value and 0xFFL).toByte()
    }

    fun copyPayload(buffer: ByteArray, packet: ParsedIpPacket): ByteArray {
        val start = packet.payloadOffset
        val end = start + packet.payloadLength
        return if (packet.payloadLength > 0 && start >= 0 && end <= buffer.size) {
            buffer.copyOfRange(start, end)
        } else {
            ByteArray(0)
        }
    }

    fun writeBufferToStream(out: ByteBuffer, data: ByteArray) {
        out.clear()
        out.put(data)
        out.flip()
    }
}
