package com.example.privacy

import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

data class ProxyProbeResult(
    val reachable: Boolean,
    val latencyMs: Long,
    val message: String,
)

/**
 * Pure Kotlin RFC 1928 SOCKS5 client helper used to verify and tunnel TCP connections
 * through a real local Tor (e.g. Orbot 127.0.0.1:9050) or Purple I2P (127.0.0.1:4447) daemon.
 */
object Socks5ProxyClient {
    private const val SOCKS_VERSION = 0x05
    private const val AUTH_NONE = 0x00
    private const val CMD_CONNECT = 0x01
    private const val ATYP_IPV4 = 0x01
    private const val ATYP_IPV6 = 0x04
    private const val REPLY_SUCCEEDED = 0x00

    /**
     * Connects to [host]:[port] and verifies it speaks SOCKS5 no-auth greeting (0x05 0x00).
     */
    fun probeSocks5(
        host: String,
        port: Int,
        timeoutMs: Int = 1_500,
    ): ProxyProbeResult {
        val started = System.currentTimeMillis()
        var socket: Socket? = null
        return try {
            socket = Socket()
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            socket.soTimeout = timeoutMs
            val out = socket.getOutputStream()
            val input = socket.getInputStream()
            out.write(byteArrayOf(SOCKS_VERSION.toByte(), 0x01, AUTH_NONE.toByte()))
            out.flush()
            val reply = ByteArray(2)
            if (!readFully(input, reply)) {
                val ms = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                return ProxyProbeResult(false, ms, "Port open, but no SOCKS5 greeting reply.")
            }
            val ms = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            if (reply[0].toInt() == SOCKS_VERSION && reply[1].toInt() == AUTH_NONE) {
                ProxyProbeResult(true, ms, "SOCKS5 ready at $host:$port (${ms} ms)")
            } else {
                ProxyProbeResult(false, ms, "Unexpected SOCKS5 reply (${reply[0].toInt()}, ${reply[1].toInt()})")
            }
        } catch (_: Exception) {
            val ms = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            ProxyProbeResult(false, ms, "No proxy listening at $host:$port")
        } finally {
            runCatching { socket?.close() }
        }
    }

    /**
     * Performs a complete RFC 1928 SOCKS5 CONNECT handshake on an already-connected [socket].
     */
    fun performConnectHandshake(
        socket: Socket,
        dstIpBytes: ByteArray,
        dstPort: Int,
        timeoutMs: Int = 5_000,
    ): Boolean {
        return try {
            val prevTimeout = socket.soTimeout
            socket.soTimeout = timeoutMs
            val out: OutputStream = socket.getOutputStream()
            val input: InputStream = socket.getInputStream()

            // 1. Greeting: VER=5, NMETHODS=1, METHOD=NO_AUTH(0)
            out.write(byteArrayOf(SOCKS_VERSION.toByte(), 0x01, AUTH_NONE.toByte()))
            out.flush()
            val greetReply = ByteArray(2)
            if (!readFully(input, greetReply) ||
                greetReply[0].toInt() != SOCKS_VERSION ||
                greetReply[1].toInt() != AUTH_NONE
            ) {
                return false
            }

            // 2. CONNECT request
            val req = buildConnectRequest(dstIpBytes, dstPort) ?: return false
            out.write(req)
            out.flush()

            // 3. CONNECT reply: VER, REP, RSV, ATYP, BND.ADDR, BND.PORT
            val header = ByteArray(4)
            if (!readFully(input, header) ||
                header[0].toInt() != SOCKS_VERSION ||
                header[1].toInt() != REPLY_SUCCEEDED
            ) {
                return false
            }
            val addrLen = when (header[3].toInt() and 0xFF) {
                ATYP_IPV4 -> 4
                ATYP_IPV6 -> 16
                0x03 -> {
                    val lenByte = input.read()
                    if (lenByte < 0) return false
                    lenByte
                }
                else -> return false
            }
            val skipBuf = ByteArray(addrLen + 2)
            if (!readFully(input, skipBuf)) return false
            socket.soTimeout = prevTimeout
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Builds an RFC 1928 SOCKS5 CONNECT frame for IPv4 (4 bytes) or IPv6 (16 bytes).
     */
    fun buildConnectRequest(dstIpBytes: ByteArray, dstPort: Int): ByteArray? {
        if (dstPort !in 1..65535) return null
        val atyp = when (dstIpBytes.size) {
            4 -> ATYP_IPV4
            16 -> ATYP_IPV6
            else -> return null
        }
        val req = ByteArray(4 + dstIpBytes.size + 2)
        req[0] = SOCKS_VERSION.toByte()
        req[1] = CMD_CONNECT.toByte()
        req[2] = 0x00
        req[3] = atyp.toByte()
        System.arraycopy(dstIpBytes, 0, req, 4, dstIpBytes.size)
        req[4 + dstIpBytes.size] = ((dstPort ushr 8) and 0xFF).toByte()
        req[5 + dstIpBytes.size] = (dstPort and 0xFF).toByte()
        return req
    }

    private fun readFully(input: InputStream, dest: ByteArray): Boolean {
        var offset = 0
        while (offset < dest.size) {
            val n = input.read(dest, offset, dest.size - offset)
            if (n < 0) return false
            offset += n
        }
        return true
    }
}
