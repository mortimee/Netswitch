package com.example.vpn

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.ErrnoException
import android.system.OsConstants
import com.example.data.NetworkMode
import com.example.data.TrafficEventEntity
import com.example.privacy.DohDnsResolver
import com.example.privacy.LeakBlockReason
import com.example.privacy.LeakGuard
import com.example.privacy.PrivacyStatusManager
import com.example.privacy.Socks5ProxyClient
import com.example.security.IpBlocklistMatcher
import com.example.security.KgAgentBlocker
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.channels.CancelledKeyException
import java.nio.channels.ClosedSelectorException
import java.nio.channels.DatagramChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class SocksProxyTarget(
    val host: String,
    val port: Int,
    val isTor: Boolean,
)

class TunPacketForwarder(
    private val vpnService: VpnService,
    private val tunFd: ParcelFileDescriptor,
    private val capturedTargets: List<CapturedAppTarget>,
    private val cellularNetwork: Network?,
    private val onEvent: (TrafficEventEntity) -> Unit,
    private val onReaderDied: (() -> Unit)? = null,
    private val onKgAgentPacketBlocked: ((packageName: String, bytes: Long) -> Unit)? = null,
    private val isOnlineProvider: () -> Boolean = { true },
    private val ipBlocklistMatcher: IpBlocklistMatcher = IpBlocklistMatcher(emptyList()),
    private val dohDnsResolver: DohDnsResolver? = null,
    private val dnsStrictMode: Boolean = false,
    private val blockDnsBypass: Boolean = false,
    private val socksProxyProvider: (() -> SocksProxyTarget?)? = null,
    private val isProxyKillSwitchBlocking: () -> Boolean = { false },
    private val isNonDnsUdpProxyLeakBlocked: () -> Boolean = { false },
    private val captureAllByDefault: Boolean = false,
    private val defaultDenyUnknownPackages: Boolean = false,
    private val customHardBlockedPackages: Set<String> = emptySet(),
    private val systemPackages: Set<String> = emptySet(),
    private val blockUnlistedSystemOnMobile: Boolean = false,
) {
    private val normalizedCustomHardBlocked = KgAgentBlocker.normalizeCustomPackages(customHardBlockedPackages)
    private val running = AtomicBoolean(true)
    private val connectivityManager =
        vpnService.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val packageManager: PackageManager = vpnService.packageManager

    private val targetsByPackage = capturedTargets.associateBy { it.packageName }
    private val lastLogTimestamps = ConcurrentHashMap<String, Long>()

    private data class SessionKey(
        val ipVersion: Int,
        val protocol: Int,
        val srcPort: Int,
        val dstIp: String,
        val dstPort: Int,
    )

    private data class UdpSession(
        val key: SessionKey,
        val channel: DatagramChannel,
        val srcIp: ByteArray,
        val dstIpBytes: ByteArray,
        val target: CapturedAppTarget,
        val boundNetwork: Network?,
        @Volatile var lastActiveMs: Long = System.currentTimeMillis(),
    )

    private data class TcpSession(
        val key: SessionKey,
        val channel: SocketChannel,
        val srcIp: ByteArray,
        val dstIpBytes: ByteArray,
        val target: CapturedAppTarget,
        val boundNetwork: Network?,
        var mySeq: Long,
        var clientAck: Long,
        @Volatile var connected: Boolean = false,
        @Volatile var closed: Boolean = false,
        @Volatile var lastActiveMs: Long = System.currentTimeMillis(),
    )

    private data class ProxiedTcpSession(
        val key: SessionKey,
        val srcIp: ByteArray,
        val dstIpBytes: ByteArray,
        val isTor: Boolean,
        @Volatile var socket: Socket? = null,
        @Volatile var outStream: OutputStream? = null,
        @Volatile var mySeq: Long,
        @Volatile var clientAck: Long,
        @Volatile var connected: Boolean = false,
        @Volatile var closed: Boolean = false,
        @Volatile var lastActiveMs: Long = System.currentTimeMillis(),
    )

    @Volatile
    private var activeCellularNetwork: Network? = cellularNetwork
    private val udpSessions = ConcurrentHashMap<SessionKey, UdpSession>()
    private val tcpSessions = ConcurrentHashMap<SessionKey, TcpSession>()
    private val proxiedTcpSessions = ConcurrentHashMap<SessionKey, ProxiedTcpSession>()
    private val selector: Selector = Selector.open()
    private val tunOutputLock = Any()

    private val dohExecutor: ExecutorService? = if (dohDnsResolver != null) {
        Executors.newFixedThreadPool(6) { r ->
            Thread(r, "NetSwitch-DoH").apply { isDaemon = true }
        }
    } else {
        null
    }

    private val proxyExecutor: ExecutorService? = if (socksProxyProvider != null) {
        ThreadPoolExecutor(
            0,
            32,
            30L,
            TimeUnit.SECONDS,
            SynchronousQueue(),
        ) { r ->
            Thread(r, "NetSwitch-ProxyRelay").apply { isDaemon = true }
        }
    } else {
        null
    }

    private var readerThread: Thread? = null
    private var selectorThread: Thread? = null
    private var tunOut: FileOutputStream? = null

    fun start() {
        val fd = tunFd.fileDescriptor
        val tunIn = FileInputStream(fd)
        val out = FileOutputStream(fd)
        tunOut = out

        selectorThread = Thread({
            runSelectorLoop(out)
        }, "NetSwitch-Selector").apply { start() }

        readerThread = Thread({
            runTunReaderLoop(tunIn, out)
        }, "NetSwitch-TunReader").apply { start() }
    }

    fun isHealthy(): Boolean =
        running.get() && readerThread?.isAlive == true && selectorThread?.isAlive == true

    /**
     * Flushes stale UDP/TCP sessions bound to an expired cellular network handle (e.g. after a
     * ~24h carrier IP lease renewal) and sends clean TCP RSTs so apps reconnect immediately on
     * the fresh mobile IP without modifying any firewall routing rules.
     */
    fun updateCellularNetwork(newCellular: Network?) {
        val previous = activeCellularNetwork
        activeCellularNetwork = newCellular
        if (previous == null || previous == newCellular) return
        val out = tunOut

        udpSessions.entries.removeIf { (_, session) ->
            val stale = session.boundNetwork == previous
            if (stale) runCatching { session.channel.close() }
            stale
        }
        tcpSessions.entries.removeIf { (_, session) ->
            val stale = session.boundNetwork == previous
            if (stale) {
                session.closed = true
                if (out != null) {
                    runCatching {
                        val rst = IpPacketParser.buildTcpPacket(
                            srcIp = session.dstIpBytes,
                            dstIp = session.srcIp,
                            srcPort = session.key.dstPort,
                            dstPort = session.key.srcPort,
                            seqNum = session.mySeq,
                            ackNum = session.clientAck,
                            flags = IpPacketParser.TCP_RST or IpPacketParser.TCP_ACK,
                        )
                        writeToTun(out, rst)
                    }
                }
                runCatching { session.channel.close() }
            }
            stale
        }
        runCatching { selector.wakeup() }
    }

    fun stop() {
        running.set(false)
        runCatching { selector.wakeup() }
        udpSessions.values.forEach { runCatching { it.channel.close() } }
        tcpSessions.values.forEach { runCatching { it.channel.close() } }
        proxiedTcpSessions.values.forEach {
            it.closed = true
            runCatching { it.socket?.close() }
        }
        udpSessions.clear()
        tcpSessions.clear()
        proxiedTcpSessions.clear()
        runCatching { dohExecutor?.shutdownNow() }
        runCatching { proxyExecutor?.shutdownNow() }
        runCatching { selector.close() }
        readerThread?.interrupt()
        selectorThread?.interrupt()
    }

    private fun runTunReaderLoop(tunIn: FileInputStream, tunOut: FileOutputStream) {
        val packetBuffer = ByteArray(32767)
        var consecutiveTransientErrors = 0
        try {
            while (running.get()) {
                val readLen = try {
                    val n = tunIn.read(packetBuffer)
                    consecutiveTransientErrors = 0
                    n
                } catch (e: Exception) {
                    if (!running.get()) break
                    if (isTransientReadError(e) && consecutiveTransientErrors < MAX_TRANSIENT_READ_RETRIES) {
                        consecutiveTransientErrors++
                        runCatching { Thread.sleep((TRANSIENT_RETRY_BASE_MS * consecutiveTransientErrors).coerceAtMost(250L)) }
                        continue
                    }
                    break
                }
                if (readLen < 0) break
                if (readLen == 0) continue

                val parsed = IpPacketParser.parse(packetBuffer, readLen) ?: continue
                val target = resolveAppTarget(parsed) ?: continue

                if (target.isHardBlockedKgAgent || KgAgentBlocker.isKgAgentPackage(target.packageName)) {
                    handleBlockedPacket(
                        rawBuffer = packetBuffer,
                        rawLength = readLen,
                        packet = parsed,
                        target = target,
                        tunOut = tunOut,
                        actionOverride = "BLOCKED_KG_AGENT",
                        isKgAgent = true,
                    )
                    continue
                }

                if (!ipBlocklistMatcher.isEmpty() && ipBlocklistMatcher.isBlocked(parsed.dstIpBytes)) {
                    handleBlockedPacket(
                        rawBuffer = packetBuffer,
                        rawLength = readLen,
                        packet = parsed,
                        target = target,
                        tunOut = tunOut,
                        actionOverride = "BLOCKED_IP_RULE",
                        isIpBlocklist = true,
                    )
                    continue
                }

                val isLan = IpPacketParser.isLanAddress(parsed.dstIpBytes)
                when (target.disposition) {
                    CaptureDisposition.BLOCK_OFFLINE -> {
                        if (isLan && target.allowLan) {
                            forwardOverNetwork(packetBuffer, parsed, target, null, tunOut, "ROUTED_LAN")
                        } else {
                            handleBlockedPacket(
                                rawBuffer = packetBuffer,
                                rawLength = readLen,
                                packet = parsed,
                                target = target,
                                tunOut = tunOut,
                                actionOverride = if (isLan && !target.allowLan) "BLOCKED_LAN" else null,
                            )
                        }
                    }
                CaptureDisposition.BLOCK_WRONG_NETWORK -> {
                    if (isLan && target.allowLan) {
                        forwardOverNetwork(packetBuffer, parsed, target, null, tunOut, "ROUTED_LAN")
                    } else {
                        handleBlockedPacket(
                            rawBuffer = packetBuffer,
                            rawLength = readLen,
                            packet = parsed,
                            target = target,
                            tunOut = tunOut,
                            actionOverride = if (isLan && !target.allowLan) "BLOCKED_LAN" else null,
                        )
                    }
                }
                CaptureDisposition.BLOCK_LAN_ONLY -> {
                    if (isLan) {
                        handleBlockedPacket(
                            rawBuffer = packetBuffer,
                            rawLength = readLen,
                            packet = parsed,
                            target = target,
                            tunOut = tunOut,
                            actionOverride = "BLOCKED_LAN",
                        )
                    } else {
                        forwardOverNetwork(packetBuffer, parsed, target, null, tunOut, "ROUTED_INTERNET")
                    }
                }
                CaptureDisposition.FORWARD_CELLULAR -> {
                    if (isLan && !target.allowLan) {
                        handleBlockedPacket(
                            rawBuffer = packetBuffer,
                            rawLength = readLen,
                            packet = parsed,
                            target = target,
                            tunOut = tunOut,
                            actionOverride = "BLOCKED_LAN",
                        )
                    } else {
                        val cellNet = activeCellularNetwork
                        if (cellNet == null) {
                            handleBlockedPacket(
                                rawBuffer = packetBuffer,
                                rawLength = readLen,
                                packet = parsed,
                                target = target,
                                tunOut = tunOut,
                            )
                        } else {
                            forwardOverNetwork(packetBuffer, parsed, target, cellNet, tunOut, "ROUTED_MOBILE")
                        }
                    }
                }
                CaptureDisposition.FORWARD_DEFAULT -> {
                    forwardOverNetwork(
                        rawBuffer = packetBuffer,
                        packet = parsed,
                        target = target,
                        network = null,
                        tunOut = tunOut,
                        eventAction = if (isLan) "ROUTED_LAN" else "ROUTED_INTERNET",
                        logEvent = false,
                    )
                }
                }
            }
        } finally {
            if (running.get()) {
                onReaderDied?.invoke()
            }
        }
    }

    private fun handleBlockedPacket(
        rawBuffer: ByteArray,
        rawLength: Int,
        packet: IpPacketParser.ParsedIpPacket,
        target: CapturedAppTarget,
        tunOut: FileOutputStream,
        actionOverride: String? = null,
        isKgAgent: Boolean = false,
        isIpBlocklist: Boolean = false,
    ) {
        val isOnline = isOnlineProvider()
        val rejectReply = IpPacketParser.buildRejectReply(rawBuffer, rawLength, packet)
        if (rejectReply != null) {
            writeToTun(tunOut, rejectReply)
        }
        // Do not count or log packets when the device has no Wi-Fi or mobile connection
        if (!isOnline) {
            return
        }
        VpnStatusManager.incrementBlockedPacket(isKgAgent = isKgAgent, isIpBlocklist = isIpBlocklist)
        if (isKgAgent) {
            onKgAgentPacketBlocked?.invoke(target.packageName, packet.totalLength.toLong())
        }
        val rejectTag = when {
            rejectReply == null -> ""
            packet.protocol == IpPacketParser.PROTO_TCP -> "→RST"
            packet.isIpv6 -> "→ICMPv6"
            else -> "→ICMP"
        }
        val action = actionOverride ?: when (target.mode) {
            NetworkMode.WIFI_ONLY -> "BLOCKED_MOBILE_LEAK"
            NetworkMode.MOBILE_ONLY -> "BLOCKED_WIFI_LEAK"
            NetworkMode.BLOCKED -> "BLOCKED_OFFLINE"
            NetworkMode.AUTO -> "BLOCKED"
        }
        val isLocal = IpPacketParser.isLanAddress(packet.dstIpBytes)
        if (shouldLogBlockedEvent(
                action = action,
                isKgAgent = isKgAgent,
                isLocalDestination = isLocal,
                packageName = target.packageName,
                isDeviceOnline = isOnline,
            )
        ) {
            emitThrottledEvent(
                target = target,
                action = action,
                protocol = "${formatProtocolLabel(packet)}$rejectTag",
                destination = IpPacketParser.formatEndpoint(packet.dstIpString, packet.dstPort),
                bytes = packet.totalLength.toLong(),
            )
        }
    }

    private fun forwardOverNetwork(
        rawBuffer: ByteArray,
        packet: IpPacketParser.ParsedIpPacket,
        target: CapturedAppTarget,
        network: Network?,
        tunOut: FileOutputStream,
        eventAction: String,
        logEvent: Boolean = true,
    ) {
        val key = SessionKey(packet.version, packet.protocol, packet.srcPort, packet.dstIpString, packet.dstPort)
        val isLan = IpPacketParser.isLanAddress(packet.dstIpBytes)
        val internetAllowed = target.disposition == CaptureDisposition.FORWARD_DEFAULT ||
            target.disposition == CaptureDisposition.BLOCK_LAN_ONLY
        if (packet.protocol == IpPacketParser.PROTO_UDP) {
            // Close QUIC (UDP 443) and non-DNS UDP leaks around DoH / TCP-only SOCKS5 proxies
            if (network == null && internetAllowed) {
                val udpLeak = LeakGuard.evaluateUdpLeak(
                    dstPort = packet.dstPort,
                    isLan = isLan,
                    blockDnsBypass = blockDnsBypass,
                    blockNonDnsUdpForProxy = isNonDnsUdpProxyLeakBlocked(),
                )
                if (udpLeak != LeakBlockReason.NONE) {
                    PrivacyStatusManager.recordLeakBypassDrop()
                    val reject = IpPacketParser.buildRejectReply(
                        originalBuffer = rawBuffer,
                        originalLength = packet.totalLength.coerceAtMost(rawBuffer.size),
                        packet = packet,
                    )
                    if (reject != null) {
                        writeToTun(tunOut, reject)
                    }
                    return
                }
            }

            val payload = IpPacketParser.copyPayload(rawBuffer, packet)
            if (payload.isEmpty()) return

            // Intercept UDP port 53 queries via real encrypted DNS-over-HTTPS ONLY for apps allowed internet access
            val resolver = dohDnsResolver
            val executor = dohExecutor
            if (packet.dstPort == DohDnsResolver.DNS_PORT &&
                resolver != null &&
                executor != null &&
                network == null &&
                internetAllowed
            ) {
                val srcIpCopy = packet.srcIpBytes.copyOf()
                val dstIpCopy = packet.dstIpBytes.copyOf()
                val srcPort = packet.srcPort
                val dstPort = packet.dstPort
                val appLabel = target.appName
                val submitted = runCatching {
                    executor.execute {
                        if (!running.get()) return@execute
                        val dnsReply = resolver.resolve(payload, appName = appLabel)
                        if (dnsReply != null && running.get()) {
                            val respPkt = IpPacketParser.buildUdpResponse(
                                srcIp = dstIpCopy,
                                dstIp = srcIpCopy,
                                srcPort = dstPort,
                                dstPort = srcPort,
                                payload = dnsReply,
                                payloadLength = dnsReply.size,
                            )
                            writeToTun(tunOut, respPkt)
                        } else if (running.get()) {
                            if (dnsStrictMode) {
                                // Fail-closed: never leak plaintext UDP DNS when Strict DoH is active
                                val servFail = DohDnsResolver.buildErrorResponse(payload, DohDnsResolver.RCODE_SERVFAIL)
                                if (servFail != null) {
                                    val errPkt = IpPacketParser.buildUdpResponse(
                                        srcIp = dstIpCopy,
                                        dstIp = srcIpCopy,
                                        srcPort = dstPort,
                                        dstPort = srcPort,
                                        payload = servFail,
                                        payloadLength = servFail.size,
                                    )
                                    writeToTun(tunOut, errPkt)
                                }
                            } else {
                                // Safe fallback to normal UDP if DoH endpoint temporarily unreachable
                                forwardRawUdpPayload(key, packet, payload, target, null, eventAction, logEvent)
                            }
                        }
                    }
                }.isSuccess
                if (submitted) return
            }

            forwardRawUdpPayload(key, packet, payload, target, network, eventAction, logEvent)
        } else if (packet.protocol == IpPacketParser.PROTO_TCP) {
            // Close TCP port 53 and DNS-over-TLS (port 853) bypasses so apps must use encrypted DoH
            if (network == null && internetAllowed) {
                val tcpLeak = LeakGuard.evaluateTcpLeak(
                    dstPort = packet.dstPort,
                    isLan = isLan,
                    blockDnsBypass = blockDnsBypass,
                )
                if (tcpLeak != LeakBlockReason.NONE) {
                    PrivacyStatusManager.recordLeakBypassDrop()
                    writeToTun(tunOut, IpPacketParser.buildTcpRstReply(packet))
                    return
                }
            }
            val proxyTarget = if (network == null && !isLan && internetAllowed) socksProxyProvider?.invoke() else null
            if (network == null && !isLan && internetAllowed && proxyTarget == null && isProxyKillSwitchBlocking()) {
                PrivacyStatusManager.recordProxyKillSwitchDrop()
                writeToTun(tunOut, IpPacketParser.buildTcpRstReply(packet))
                return
            }
            if (proxiedTcpSessions.containsKey(key) || (proxyTarget != null && (packet.tcpFlags and IpPacketParser.TCP_SYN) != 0 && (packet.tcpFlags and IpPacketParser.TCP_ACK) == 0)) {
                handleProxiedTcpPacket(rawBuffer, packet, key, proxyTarget, tunOut)
                return
            }
            handleTcpClientPacket(rawBuffer, packet, key, target, network, tunOut, logEvent)
        }
    }

    private fun forwardRawUdpPayload(
        key: SessionKey,
        packet: IpPacketParser.ParsedIpPacket,
        payload: ByteArray,
        target: CapturedAppTarget,
        network: Network?,
        eventAction: String,
        logEvent: Boolean,
    ) {
        var session = udpSessions[key]
        if (session == null) {
            session = createUdpSession(key, packet, target, network) ?: return
        }
        session.lastActiveMs = System.currentTimeMillis()
        runCatching {
            session.channel.write(ByteBuffer.wrap(payload))
            if (eventAction == "ROUTED_MOBILE") {
                VpnStatusManager.addMobileRoutedBytes(payload.size.toLong())
            }
            if (logEvent) {
                emitThrottledEvent(
                    target = target,
                    action = eventAction,
                    protocol = formatProtocolLabel(packet),
                    destination = IpPacketParser.formatEndpoint(packet.dstIpString, packet.dstPort),
                    bytes = payload.size.toLong(),
                )
            }
        }
    }

    private fun handleProxiedTcpPacket(
        rawBuffer: ByteArray,
        packet: IpPacketParser.ParsedIpPacket,
        key: SessionKey,
        proxyTarget: SocksProxyTarget?,
        tunOut: FileOutputStream,
    ) {
        if ((packet.tcpFlags and IpPacketParser.TCP_RST) != 0) {
            proxiedTcpSessions.remove(key)?.let {
                it.closed = true
                runCatching { it.socket?.close() }
            }
            return
        }

        if ((packet.tcpFlags and IpPacketParser.TCP_SYN) != 0 && (packet.tcpFlags and IpPacketParser.TCP_ACK) == 0) {
            val proxy = proxyTarget ?: return
            val executor = proxyExecutor ?: return
            proxiedTcpSessions.remove(key)?.let {
                it.closed = true
                runCatching { it.socket?.close() }
            }
            val session = ProxiedTcpSession(
                key = key,
                srcIp = packet.srcIpBytes.copyOf(),
                dstIpBytes = packet.dstIpBytes.copyOf(),
                isTor = proxy.isTor,
                mySeq = (System.nanoTime() and 0x7FFFFFFFL),
                clientAck = (packet.tcpSeq + 1L) and 0xFFFFFFFFL,
            )
            proxiedTcpSessions[key] = session
            val submitted = runCatching {
                executor.execute {
                    runProxiedTcpWorker(session, proxy, packet, tunOut)
                }
            }.isSuccess
            if (!submitted) {
                proxiedTcpSessions.remove(key)
                writeToTun(tunOut, IpPacketParser.buildTcpRstReply(packet))
            }
            return
        }

        val session = proxiedTcpSessions[key] ?: return
        session.lastActiveMs = System.currentTimeMillis()

        if ((packet.tcpFlags and IpPacketParser.TCP_FIN) != 0) {
            val finAck = synchronized(session) {
                if (session.closed) return
                session.closed = true
                session.clientAck = (packet.tcpSeq + packet.payloadLength + 1L) and 0xFFFFFFFFL
                IpPacketParser.buildTcpPacket(
                    srcIp = session.dstIpBytes,
                    dstIp = session.srcIp,
                    srcPort = key.dstPort,
                    dstPort = key.srcPort,
                    seqNum = session.mySeq,
                    ackNum = session.clientAck,
                    flags = IpPacketParser.TCP_FIN or IpPacketParser.TCP_ACK,
                )
            }
            writeToTun(tunOut, finAck)
            proxiedTcpSessions.remove(key)
            runCatching { session.socket?.close() }
            return
        }

        if (packet.payloadLength > 0 && session.connected && !session.closed) {
            val payload = IpPacketParser.copyPayload(rawBuffer, packet)
            if (payload.isEmpty()) return
            val out = session.outStream ?: return
            runCatching {
                val ackPkt = synchronized(session) {
                    if (session.closed) return
                    session.clientAck = (packet.tcpSeq + payload.size) and 0xFFFFFFFFL
                    out.write(payload)
                    out.flush()
                    IpPacketParser.buildTcpPacket(
                        srcIp = session.dstIpBytes,
                        dstIp = session.srcIp,
                        srcPort = key.dstPort,
                        dstPort = key.srcPort,
                        seqNum = session.mySeq,
                        ackNum = session.clientAck,
                        flags = IpPacketParser.TCP_ACK,
                    )
                }
                writeToTun(tunOut, ackPkt)
            }.onFailure {
                session.closed = true
                proxiedTcpSessions.remove(key)
                runCatching { session.socket?.close() }
                writeToTun(tunOut, IpPacketParser.buildTcpRstReply(packet))
            }
        }
    }

    private fun runProxiedTcpWorker(
        session: ProxiedTcpSession,
        proxy: SocksProxyTarget,
        synPacket: IpPacketParser.ParsedIpPacket,
        tunOut: FileOutputStream,
    ) {
        var sock: Socket? = null
        try {
            sock = Socket()
            vpnService.protect(sock)
            sock.connect(InetSocketAddress(proxy.host, proxy.port), 3_000)
            sock.soTimeout = 0
            val ok = Socks5ProxyClient.performConnectHandshake(
                socket = sock,
                dstIpBytes = session.dstIpBytes,
                dstPort = session.key.dstPort,
                timeoutMs = 8_000,
            )
            if (!ok || session.closed || !running.get()) {
                if (proxy.isTor) PrivacyStatusManager.recordTorError() else PrivacyStatusManager.recordI2pError()
                writeToTun(tunOut, IpPacketParser.buildTcpRstReply(synPacket))
                return
            }

            session.socket = sock
            session.outStream = sock.getOutputStream()
            session.connected = true
            if (proxy.isTor) PrivacyStatusManager.recordTorConnection() else PrivacyStatusManager.recordI2pConnection()

            val synAck = synchronized(session) {
                if (session.closed || !running.get()) return
                val pkt = IpPacketParser.buildTcpPacket(
                    srcIp = session.dstIpBytes,
                    dstIp = session.srcIp,
                    srcPort = session.key.dstPort,
                    dstPort = session.key.srcPort,
                    seqNum = session.mySeq,
                    ackNum = session.clientAck,
                    flags = IpPacketParser.TCP_SYN or IpPacketParser.TCP_ACK,
                )
                session.mySeq = (session.mySeq + 1L) and 0xFFFFFFFFL
                pkt
            }
            writeToTun(tunOut, synAck)

            val input = sock.getInputStream()
            val buf = ByteArray(16384)
            while (running.get() && !session.closed) {
                val n = input.read(buf)
                if (n < 0) {
                    val fin = synchronized(session) {
                        IpPacketParser.buildTcpPacket(
                            srcIp = session.dstIpBytes,
                            dstIp = session.srcIp,
                            srcPort = session.key.dstPort,
                            dstPort = session.key.srcPort,
                            seqNum = session.mySeq,
                            ackNum = session.clientAck,
                            flags = IpPacketParser.TCP_FIN or IpPacketParser.TCP_ACK,
                        )
                    }
                    writeToTun(tunOut, fin)
                    break
                }
                if (n > 0) {
                    session.lastActiveMs = System.currentTimeMillis()
                    var offset = 0
                    while (offset < n && running.get() && !session.closed) {
                        val chunkLen = minOf(IpPacketParser.MAX_TCP_SEGMENT_PAYLOAD, n - offset)
                        val resp = synchronized(session) {
                            val pkt = IpPacketParser.buildTcpPacket(
                                srcIp = session.dstIpBytes,
                                dstIp = session.srcIp,
                                srcPort = session.key.dstPort,
                                dstPort = session.key.srcPort,
                                seqNum = session.mySeq,
                                ackNum = session.clientAck,
                                flags = IpPacketParser.TCP_ACK or IpPacketParser.TCP_PSH,
                                payload = buf,
                                payloadLength = chunkLen,
                                payloadOffset = offset,
                            )
                            session.mySeq = (session.mySeq + chunkLen) and 0xFFFFFFFFL
                            pkt
                        }
                        offset += chunkLen
                        writeToTun(tunOut, resp)
                    }
                }
            }
        } catch (_: Exception) {
            if (!session.connected) {
                if (proxy.isTor) PrivacyStatusManager.recordTorError() else PrivacyStatusManager.recordI2pError()
            }
            if (!session.closed && running.get()) {
                writeToTun(tunOut, IpPacketParser.buildTcpRstReply(synPacket))
            }
        } finally {
            session.closed = true
            proxiedTcpSessions.remove(session.key)
            runCatching { sock?.close() }
        }
    }

    private fun createUdpSession(
        key: SessionKey,
        packet: IpPacketParser.ParsedIpPacket,
        target: CapturedAppTarget,
        network: Network?,
    ): UdpSession? {
        var channel: DatagramChannel? = null
        return try {
            channel = DatagramChannel.open()
            channel.configureBlocking(false)
            vpnService.protect(channel.socket())
            network?.bindSocket(channel.socket())
            channel.connect(InetSocketAddress(packet.dstAddress, packet.dstPort))
            val session = UdpSession(
                key = key,
                channel = channel,
                srcIp = packet.srcIpBytes,
                dstIpBytes = packet.dstIpBytes,
                target = target,
                boundNetwork = network,
            )
            selector.wakeup()
            channel.register(selector, SelectionKey.OP_READ, session)
            if (channel.isOpen) {
                udpSessions[key] = session
                session
            } else {
                null
            }
        } catch (_: Exception) {
            udpSessions.remove(key)
            runCatching { channel?.close() }
            null
        }
    }

    private fun handleTcpClientPacket(
        rawBuffer: ByteArray,
        packet: IpPacketParser.ParsedIpPacket,
        key: SessionKey,
        target: CapturedAppTarget,
        network: Network?,
        tunOut: FileOutputStream,
        logEvent: Boolean = true,
    ) {
        if ((packet.tcpFlags and IpPacketParser.TCP_RST) != 0) {
            tcpSessions.remove(key)?.let {
                it.closed = true
                runCatching { it.channel.close() }
            }
            return
        }

        if ((packet.tcpFlags and IpPacketParser.TCP_SYN) != 0 && (packet.tcpFlags and IpPacketParser.TCP_ACK) == 0) {
            // New outbound TCP connection
            tcpSessions.remove(key)?.let {
                it.closed = true
                runCatching { it.channel.close() }
            }
            var channel: SocketChannel? = null
            try {
                channel = SocketChannel.open()
                channel.configureBlocking(false)
                vpnService.protect(channel.socket())
                network?.bindSocket(channel.socket())
                val connectedImmediately = channel.connect(InetSocketAddress(packet.dstAddress, packet.dstPort))
                val initialSeq = (System.nanoTime() and 0x7FFFFFFFL)
                val session = TcpSession(
                    key = key,
                    channel = channel,
                    srcIp = packet.srcIpBytes,
                    dstIpBytes = packet.dstIpBytes,
                    target = target,
                    boundNetwork = network,
                    mySeq = initialSeq,
                    clientAck = (packet.tcpSeq + 1L) and 0xFFFFFFFFL,
                    connected = connectedImmediately,
                )
                selector.wakeup()
                val ops = if (connectedImmediately) SelectionKey.OP_READ else SelectionKey.OP_CONNECT
                channel.register(selector, ops, session)
                if (channel.isOpen) {
                    tcpSessions[key] = session
                    if (connectedImmediately) {
                        sendTcpSynAck(session, tunOut)
                    }
                }
            } catch (_: Exception) {
                tcpSessions.remove(key)
                runCatching { channel?.close() }
                writeToTun(tunOut, IpPacketParser.buildTcpRstReply(packet))
            }
            return
        }

        val session = tcpSessions[key] ?: return
        session.lastActiveMs = System.currentTimeMillis()

        if ((packet.tcpFlags and IpPacketParser.TCP_FIN) != 0) {
            session.clientAck = (packet.tcpSeq + packet.payloadLength + 1L) and 0xFFFFFFFFL
            val ack = IpPacketParser.buildTcpPacket(
                srcIp = session.dstIpBytes,
                dstIp = session.srcIp,
                srcPort = key.dstPort,
                dstPort = key.srcPort,
                seqNum = session.mySeq,
                ackNum = session.clientAck,
                flags = IpPacketParser.TCP_FIN or IpPacketParser.TCP_ACK,
            )
            writeToTun(tunOut, ack)
            tcpSessions.remove(key)
            runCatching { session.channel.close() }
            return
        }

        if (packet.payloadLength > 0 && session.connected) {
            val payload = IpPacketParser.copyPayload(rawBuffer, packet)
            session.clientAck = (packet.tcpSeq + payload.size) and 0xFFFFFFFFL
            runCatching {
                val buf = ByteBuffer.wrap(payload)
                var zeroWriteRetries = 0
                while (buf.hasRemaining()) {
                    val written = session.channel.write(buf)
                    if (written == 0) {
                        zeroWriteRetries++
                        if (zeroWriteRetries > MAX_WRITE_ZERO_RETRIES) {
                            throw java.io.IOException("Socket send buffer full")
                        }
                        Thread.yield()
                    } else {
                        zeroWriteRetries = 0
                    }
                }
                if (network != null) {
                    VpnStatusManager.addMobileRoutedBytes(payload.size.toLong())
                }
                val ackPkt = IpPacketParser.buildTcpPacket(
                    srcIp = session.dstIpBytes,
                    dstIp = session.srcIp,
                    srcPort = key.dstPort,
                    dstPort = key.srcPort,
                    seqNum = session.mySeq,
                    ackNum = session.clientAck,
                    flags = IpPacketParser.TCP_ACK,
                )
                writeToTun(tunOut, ackPkt)
                if (logEvent) {
                    emitThrottledEvent(
                        target = target,
                        action = if (network != null) "ROUTED_MOBILE" else "ROUTED_INTERNET",
                        protocol = formatProtocolLabel(packet),
                        destination = IpPacketParser.formatEndpoint(packet.dstIpString, packet.dstPort),
                        bytes = payload.size.toLong(),
                    )
                }
            }.onFailure {
                tcpSessions.remove(key)
                runCatching { session.channel.close() }
                writeToTun(tunOut, IpPacketParser.buildTcpRstReply(packet))
            }
        }
    }

    private fun runSelectorLoop(tunOut: FileOutputStream) {
        val readBuf = ByteBuffer.allocate(16384)
        var lastSweepMs = System.currentTimeMillis()

        while (running.get()) {
            try {
                selector.select(100L)
                val keys = selector.selectedKeys().iterator()
                while (keys.hasNext()) {
                    val key = keys.next()
                    keys.remove()
                    if (!key.isValid) continue

                    when (val attachment = key.attachment()) {
                        is UdpSession -> {
                            if (key.isReadable) {
                                readBuf.clear()
                                val bytesRead = runCatching { attachment.channel.read(readBuf) }.getOrDefault(-1)
                                if (bytesRead > 0) {
                                    attachment.lastActiveMs = System.currentTimeMillis()
                                    val data = ByteArray(bytesRead)
                                    readBuf.flip()
                                    readBuf.get(data)
                                    if (attachment.boundNetwork != null) {
                                        VpnStatusManager.addMobileRoutedBytes(bytesRead.toLong())
                                    }
                                    val resp = IpPacketParser.buildUdpResponse(
                                        srcIp = attachment.dstIpBytes,
                                        dstIp = attachment.srcIp,
                                        srcPort = attachment.key.dstPort,
                                        dstPort = attachment.key.srcPort,
                                        payload = data,
                                        payloadLength = bytesRead,
                                    )
                                    writeToTun(tunOut, resp)
                                } else if (bytesRead < 0) {
                                    // Close errored UDP channels immediately to prevent selector busy-spinning
                                    udpSessions.remove(attachment.key)
                                    runCatching { key.cancel() }
                                    runCatching { attachment.channel.close() }
                                }
                            }
                        }
                        is TcpSession -> {
                            if (key.isConnectable) {
                                val finished = runCatching { attachment.channel.finishConnect() }.getOrDefault(false)
                                if (finished) {
                                    attachment.connected = true
                                    runCatching { key.interestOps(SelectionKey.OP_READ) }
                                    sendTcpSynAck(attachment, tunOut)
                                } else {
                                    attachment.closed = true
                                    val rst = IpPacketParser.buildTcpPacket(
                                        srcIp = attachment.dstIpBytes,
                                        dstIp = attachment.srcIp,
                                        srcPort = attachment.key.dstPort,
                                        dstPort = attachment.key.srcPort,
                                        seqNum = attachment.mySeq,
                                        ackNum = attachment.clientAck,
                                        flags = IpPacketParser.TCP_RST or IpPacketParser.TCP_ACK,
                                    )
                                    writeToTun(tunOut, rst)
                                    tcpSessions.remove(attachment.key)
                                    runCatching { attachment.channel.close() }
                                }
                            } else if (key.isReadable) {
                                readBuf.clear()
                                val bytesRead = runCatching { attachment.channel.read(readBuf) }.getOrDefault(-1)
                                if (bytesRead > 0) {
                                    attachment.lastActiveMs = System.currentTimeMillis()
                                    val data = ByteArray(bytesRead)
                                    readBuf.flip()
                                    readBuf.get(data)
                                    if (attachment.boundNetwork != null) {
                                        VpnStatusManager.addMobileRoutedBytes(bytesRead.toLong())
                                    }
                                    var offset = 0
                                    while (offset < bytesRead && running.get()) {
                                        val chunkLen = minOf(IpPacketParser.MAX_TCP_SEGMENT_PAYLOAD, bytesRead - offset)
                                        val resp = IpPacketParser.buildTcpPacket(
                                            srcIp = attachment.dstIpBytes,
                                            dstIp = attachment.srcIp,
                                            srcPort = attachment.key.dstPort,
                                            dstPort = attachment.key.srcPort,
                                            seqNum = attachment.mySeq,
                                            ackNum = attachment.clientAck,
                                            flags = IpPacketParser.TCP_ACK or IpPacketParser.TCP_PSH,
                                            payload = data,
                                            payloadLength = chunkLen,
                                            payloadOffset = offset,
                                        )
                                        attachment.mySeq = (attachment.mySeq + chunkLen) and 0xFFFFFFFFL
                                        offset += chunkLen
                                        writeToTun(tunOut, resp)
                                    }
                                } else if (bytesRead < 0) {
                                    attachment.closed = true
                                    val fin = IpPacketParser.buildTcpPacket(
                                        srcIp = attachment.dstIpBytes,
                                        dstIp = attachment.srcIp,
                                        srcPort = attachment.key.dstPort,
                                        dstPort = attachment.key.srcPort,
                                        seqNum = attachment.mySeq,
                                        ackNum = attachment.clientAck,
                                        flags = IpPacketParser.TCP_FIN or IpPacketParser.TCP_ACK,
                                    )
                                    writeToTun(tunOut, fin)
                                    tcpSessions.remove(attachment.key)
                                    runCatching { key.cancel() }
                                    runCatching { attachment.channel.close() }
                                }
                            }
                        }
                    }
                }

                val now = System.currentTimeMillis()
                if (now - lastSweepMs > 10_000L) {
                    lastSweepMs = now
                    sweepExpiredSessions(now)
                }
            } catch (_: ClosedSelectorException) {
                break
            } catch (_: CancelledKeyException) {
                continue
            } catch (_: Exception) {
                if (!running.get()) break
            }
        }
    }

    private fun sendTcpSynAck(session: TcpSession, tunOut: FileOutputStream) {
        val synAck = IpPacketParser.buildTcpPacket(
            srcIp = session.dstIpBytes,
            dstIp = session.srcIp,
            srcPort = session.key.dstPort,
            dstPort = session.key.srcPort,
            seqNum = session.mySeq,
            ackNum = session.clientAck,
            flags = IpPacketParser.TCP_SYN or IpPacketParser.TCP_ACK,
        )
        session.mySeq = (session.mySeq + 1L) and 0xFFFFFFFFL
        writeToTun(tunOut, synAck)
    }

    private fun sweepExpiredSessions(nowMs: Long) {
        udpSessions.entries.removeIf { (_, s) ->
            val expired = nowMs - s.lastActiveMs > 45_000L
            if (expired) runCatching { s.channel.close() }
            expired
        }
        tcpSessions.entries.removeIf { (_, s) ->
            val expired = s.closed || (nowMs - s.lastActiveMs > 120_000L)
            if (expired) {
                s.closed = true
                runCatching { s.channel.close() }
            }
            expired
        }
        proxiedTcpSessions.entries.removeIf { (_, s) ->
            val expired = s.closed || (nowMs - s.lastActiveMs > 180_000L)
            if (expired) {
                s.closed = true
                runCatching { s.socket?.close() }
            }
            expired
        }
        if (lastLogTimestamps.size > MAX_LOG_THROTTLE_ENTRIES) {
            lastLogTimestamps.entries.removeIf { (_, ts) -> nowMs - ts > 60_000L }
            if (lastLogTimestamps.size > MAX_LOG_THROTTLE_ENTRIES) {
                lastLogTimestamps.clear()
            }
        }
    }

    private fun writeToTun(tunOut: FileOutputStream, data: ByteArray) {
        synchronized(tunOutputLock) {
            runCatching { tunOut.write(data) }
        }
    }

    private fun resolveAppTarget(packet: IpPacketParser.ParsedIpPacket): CapturedAppTarget? {
        if (capturedTargets.isEmpty()) return null
        if (!captureAllByDefault && capturedTargets.size == 1) return capturedTargets.first()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val cm = connectivityManager
            val uid = if (cm != null) {
                runCatching {
                    cm.getConnectionOwnerUid(
                        packet.protocol,
                        InetSocketAddress(packet.srcAddress, packet.srcPort),
                        InetSocketAddress(packet.dstAddress, packet.dstPort),
                    )
                }.getOrNull() ?: Process.INVALID_UID
            } else {
                Process.INVALID_UID
            }

            if (uid != Process.INVALID_UID) {
                val pkgs = runCatching { packageManager.getPackagesForUid(uid) }.getOrNull()
                if (pkgs != null && pkgs.isNotEmpty()) {
                    // Always evaluate EVERY package sharing this UID and apply the strictest rule
                    val matches = pkgs.mapNotNull { targetsByPackage[it] }
                    VpnStatusManager.pickStrictestTarget(matches)?.let { return it }

                    // Whole-device disallowed mode caught a newly installed, hidden, or shared-UID package
                    if (captureAllByDefault) {
                        val hardBlockedPkg = pkgs.firstOrNull { pkg ->
                            KgAgentBlocker.isHardBlocked(pkg, "", normalizedCustomHardBlocked)
                        }
                        if (hardBlockedPkg != null) {
                            return CapturedAppTarget(
                                packageName = hardBlockedPkg,
                                appName = if (KgAgentBlocker.isKgAgentPackage(hardBlockedPkg)) {
                                    KgAgentBlocker.displayNameFor(hardBlockedPkg)
                                } else {
                                    hardBlockedPkg
                                },
                                mode = NetworkMode.BLOCKED,
                                disposition = CaptureDisposition.BLOCK_OFFLINE,
                                allowLan = false,
                                isHardBlockedKgAgent = true,
                            )
                        }
                        val pkg = pkgs.first()
                        if (defaultDenyUnknownPackages) {
                            return CapturedAppTarget(
                                packageName = pkg,
                                appName = pkg,
                                mode = NetworkMode.BLOCKED,
                                disposition = CaptureDisposition.BLOCK_OFFLINE,
                                allowLan = false,
                                isHardBlockedKgAgent = false,
                            )
                        }
                        val isSystemUid = uid < Process.FIRST_APPLICATION_UID ||
                            pkgs.any { it in systemPackages }
                        if (blockUnlistedSystemOnMobile && isSystemUid) {
                            return CapturedAppTarget(
                                packageName = pkg,
                                appName = pkg,
                                mode = NetworkMode.WIFI_ONLY,
                                disposition = CaptureDisposition.BLOCK_WRONG_NETWORK,
                                allowLan = true,
                            )
                        }
                        return CapturedAppTarget(
                            packageName = pkg,
                            appName = pkg,
                            mode = NetworkMode.AUTO,
                            disposition = CaptureDisposition.FORWARD_DEFAULT,
                            allowLan = true,
                        )
                    }
                } else if (captureAllByDefault && uid < Process.FIRST_APPLICATION_UID &&
                    (defaultDenyUnknownPackages || blockUnlistedSystemOnMobile)
                ) {
                    // Kernel/system daemon UID without a package listing must fail closed when blocking system apps
                    return CapturedAppTarget(
                        packageName = "android.uid.$uid",
                        appName = "System UID $uid",
                        mode = if (defaultDenyUnknownPackages) NetworkMode.BLOCKED else NetworkMode.WIFI_ONLY,
                        disposition = if (defaultDenyUnknownPackages) {
                            CaptureDisposition.BLOCK_OFFLINE
                        } else {
                            CaptureDisposition.BLOCK_WRONG_NETWORK
                        },
                        allowLan = !defaultDenyUnknownPackages,
                    )
                }
            }
        }
        // Fail-closed: if UID lookup failed, never accidentally forward a potentially blocked app's packet
        return capturedTargets.firstOrNull { it.isHardBlockedKgAgent }
            ?: capturedTargets.firstOrNull { it.disposition == CaptureDisposition.BLOCK_OFFLINE }
    }

    private fun formatProtocolLabel(packet: IpPacketParser.ParsedIpPacket): String {
        val base = if (packet.protocol == IpPacketParser.PROTO_TCP) "TCP" else "UDP"
        return if (packet.isIpv6) "${base}v6" else base
    }

    private fun emitThrottledEvent(
        target: CapturedAppTarget,
        action: String,
        protocol: String,
        destination: String,
        bytes: Long,
    ) {
        val now = System.currentTimeMillis()
        val throttleKey = "${target.packageName}:$action:$destination"
        val prev = lastLogTimestamps[throttleKey] ?: 0L
        if (now - prev < 400L) return
        lastLogTimestamps[throttleKey] = now
        onEvent(
            TrafficEventEntity(
                packageName = target.packageName,
                appName = target.appName,
                action = action,
                protocol = protocol,
                destination = destination,
                bytes = bytes,
                timestamp = now,
            ),
        )
    }

    companion object {
        private const val MAX_TRANSIENT_READ_RETRIES = 8
        private const val TRANSIENT_RETRY_BASE_MS = 35L
        private const val MAX_WRITE_ZERO_RETRIES = 200
        private const val MAX_LOG_THROTTLE_ENTRIES = 1_024

        /**
         * Returns true only for recoverable transient read errors (never closed/revoked FD errors
         * like EBADF/ENODEV/EIO, which must exit and rebuild the TUN interface).
         */
        fun isTransientReadError(error: Throwable): Boolean {
            if (error is InterruptedIOException) return true
            val cause = error.cause
            if (cause is InterruptedIOException) return true
            val errNo = (error as? ErrnoException)?.errno ?: (cause as? ErrnoException)?.errno
            if (errNo != null) {
                return errNo == OsConstants.EAGAIN ||
                    errNo == OsConstants.EINTR ||
                    errNo == OsConstants.ENOBUFS
            }
            val msg = error.message.orEmpty().uppercase()
            return msg.contains("EAGAIN") || msg.contains("EWOULDBLOCK") ||
                msg.contains("EINTR") || msg.contains("ENOBUFS")
        }

        fun shouldLogBlockedEvent(
            action: String,
            isKgAgent: Boolean,
            isLocalDestination: Boolean,
            packageName: String = "",
            isDeviceOnline: Boolean = true,
        ): Boolean {
            if (!isDeviceOnline) {
                return false
            }
            if (isKgAgent || action == "BLOCKED_KG_AGENT" || KgAgentBlocker.isKgAgentPackage(packageName)) {
                return false
            }
            if (action == "BLOCKED_LAN" || isLocalDestination) {
                return false
            }
            return true
        }
    }
}
