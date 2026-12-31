package com.example.privacy

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.os.IBinder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import net.freehaven.tor.control.TorControlConnection
import org.torproject.jni.TorService

data class TorBootstrapInfo(
    val percent: Int,
    val summary: String,
)

object TorBootstrapParser {
    private val PROGRESS_REGEX = Regex("""PROGRESS=(\d{1,3})""")
    private val SUMMARY_REGEX = Regex("""SUMMARY="([^"]+)"""")

    /**
     * Parses a real Tor control-port `status/bootstrap-phase` response line such as:
     * `NOTICE BOOTSTRAP PROGRESS=50 TAG=loading_descriptors SUMMARY="Loading relay descriptors"`
     */
    fun parse(line: String?): TorBootstrapInfo? {
        if (line.isNullOrBlank()) return null
        val pctMatch = PROGRESS_REGEX.find(line) ?: return null
        val pct = pctMatch.groupValues[1].toIntOrNull()?.coerceIn(0, 100) ?: return null
        val summary = SUMMARY_REGEX.find(line)?.groupValues?.get(1)?.trim().orEmpty()
        return TorBootstrapInfo(percent = pct, summary = summary)
    }
}

/**
 * Lifecycle manager for NetSwitch's bundled native Tor daemon (`info.guardianproject:tor-android`,
 * `libtor.so`). Runs inside the same process as [com.example.vpn.AppNetworkVpnService] so:
 *  - No companion app (like Orbot) is required.
 *  - No extra foreground notification or Android 8+ FGS crash risk (bound to VPN foreground service).
 *  - Outbound Tor traffic shares NetSwitch's UID and is automatically excluded from the VPN TUN loop.
 */
object EmbeddedTorController {
    private const val RESTART_COOLDOWN_MS = 1_200L

    private val lock = Any()
    private var boundAppContext: Context? = null
    private var receiverRegistered = false
    @Volatile
    private var serviceBound = false
    @Volatile
    private var lastStoppedAtMs = 0L
    @Volatile
    private var torService: TorService? = null
    private var scope: CoroutineScope? = null
    private var bootstrapJob: Job? = null
    private var pendingStartJob: Job? = null
    private var readyCallback: ((host: String, port: Int) -> Unit)? = null
    private var stoppedCallback: (() -> Unit)? = null

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != TorService.ACTION_STATUS) return
            val status = intent.getStringExtra(TorService.EXTRA_STATUS) ?: return
            handleTorStatusBroadcast(status)
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val local = service as? TorService.LocalBinder ?: return
            synchronized(lock) {
                if (!serviceBound) return
                torService = local.service
            }
            startBootstrapPolling()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            val cb: (() -> Unit)?
            synchronized(lock) {
                torService = null
                bootstrapJob?.cancel()
                bootstrapJob = null
                cb = stoppedCallback
            }
            cb?.invoke()
            PrivacyStatusManager.update {
                it.copy(
                    isTorBuiltInRunning = false,
                    torBootstrapPercent = 0,
                    torBootstrapSummary = "",
                    torStatus = ModuleStatus.UNAVAILABLE,
                    torStatusDetail = "Built-in Tor disconnected",
                )
            }
        }
    }

    fun start(
        context: Context,
        onReady: (host: String, port: Int) -> Unit,
        onStopped: () -> Unit,
    ) {
        val appContext = context.applicationContext
        synchronized(lock) {
            readyCallback = onReady
            stoppedCallback = onStopped
            if (serviceBound && torService != null) {
                startBootstrapPolling()
                return
            }
            if (pendingStartJob?.isActive == true) {
                return
            }
            boundAppContext = appContext
            val activeScope = scope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
            val elapsedSinceStop = System.currentTimeMillis() - lastStoppedAtMs
            if (lastStoppedAtMs > 0L && elapsedSinceStop < RESTART_COOLDOWN_MS) {
                val waitMs = RESTART_COOLDOWN_MS - elapsedSinceStop
                pendingStartJob = activeScope.launch {
                    delay(waitMs)
                    synchronized(lock) {
                        if (boundAppContext == null || serviceBound) return@launch
                        bindTorServiceLocked(appContext, onStopped)
                    }
                }
                return
            }
            bindTorServiceLocked(appContext, onStopped)
        }
    }

    private fun bindTorServiceLocked(
        appContext: Context,
        onStopped: () -> Unit,
    ) {
        if (serviceBound) return
        configureTorrc(appContext)
        registerStatusReceiver(appContext)
        PrivacyStatusManager.update {
            it.copy(
                torStatus = ModuleStatus.CHECKING,
                torStatusDetail = "Starting built-in Tor...",
                torBootstrapPercent = 0,
                torBootstrapSummary = "Initializing native Tor daemon",
                isTorBuiltInRunning = true,
            )
        }
        val bindIntent = Intent(appContext, TorService::class.java).apply {
            action = TorService.ACTION_START
        }
        // Bind directly to our already-foreground VPN service instead of calling startForegroundService,
        // because TorService does not invoke startForeground() itself.
        serviceBound = runCatching {
            appContext.bindService(bindIntent, connection, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
        if (!serviceBound) {
            PrivacyStatusManager.update {
                it.copy(
                    isTorBuiltInRunning = false,
                    torStatus = ModuleStatus.ERROR,
                    torStatusDetail = "Unable to start built-in Tor service",
                )
            }
            onStopped()
        }
    }

    fun stop() {
        val ctx: Context?
        val wasBound: Boolean
        synchronized(lock) {
            pendingStartJob?.cancel()
            pendingStartJob = null
            bootstrapJob?.cancel()
            bootstrapJob = null
            ctx = boundAppContext
            wasBound = serviceBound
            if (serviceBound && ctx != null) {
                runCatching { ctx.unbindService(connection) }
            }
            serviceBound = false
            if (receiverRegistered && ctx != null) {
                runCatching { ctx.unregisterReceiver(statusReceiver) }
            }
            receiverRegistered = false
            torService = null
            boundAppContext = null
            readyCallback = null
            stoppedCallback = null
            scope?.cancel()
            scope = null
            if (wasBound) {
                lastStoppedAtMs = System.currentTimeMillis()
            }
        }
        PrivacyStatusManager.update {
            it.copy(
                isTorBuiltInRunning = false,
                torBootstrapPercent = 0,
                torBootstrapSummary = "",
            )
        }
    }

    fun currentSocksPort(): Int? {
        val port = runCatching { torService?.socksPort ?: -1 }.getOrDefault(-1)
        return port.takeIf { it in 1..65535 }
    }

    fun isRunning(): Boolean = serviceBound && torService != null

    fun requestNewIdentity(onResult: (Boolean, String) -> Unit) {
        val service: TorService?
        val activeScope: CoroutineScope?
        synchronized(lock) {
            service = torService
            activeScope = scope
        }
        if (service == null || activeScope == null || !serviceBound) {
            onResult(false, "Start the VPN shield with built-in Tor first.")
            return
        }
        val launched = runCatching {
            activeScope.launch {
                val ok = runCatching {
                    val ctrl: TorControlConnection = service.torControlConnection ?: return@runCatching false
                    ctrl.signal("NEWNYM")
                    true
                }.getOrDefault(false)
                onResult(
                    ok,
                    if (ok) "Requested fresh Tor exit circuit (NEWNYM)." else "Tor control connection is not ready yet.",
                )
            }
        }.isSuccess
        if (!launched) {
            onResult(false, "Built-in Tor is restarting. Try again in a moment.")
        }
    }

    private fun configureTorrc(context: Context) {
        runCatching {
            val torrc = TorService.getTorrc(context)
            torrc.parentFile?.mkdirs()
            val config = buildString {
                appendLine("# Managed by NetSwitch Built-in Tor")
                appendLine("AvoidDiskWrites 1")
                appendLine("ClientOnly 1")
            }
            torrc.writeText(config)
        }
    }

    private fun registerStatusReceiver(context: Context) {
        if (receiverRegistered) return
        val filter = IntentFilter(TorService.ACTION_STATUS)
        runCatching {
            ContextCompat.registerReceiver(
                context,
                statusReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiverRegistered = true
        }
    }

    private fun handleTorStatusBroadcast(status: String) {
        when (status) {
            TorService.STATUS_ON -> {
                startBootstrapPolling()
            }
            TorService.STATUS_STARTING -> {
                PrivacyStatusManager.update {
                    it.copy(
                        isTorBuiltInRunning = true,
                        torStatus = ModuleStatus.CHECKING,
                        torStatusDetail = if (it.torBootstrapPercent > 0) {
                            "Bootstrapping ${it.torBootstrapPercent}%..."
                        } else {
                            "Starting built-in Tor..."
                        },
                    )
                }
            }
            TorService.STATUS_OFF, TorService.STATUS_STOPPING -> {
                val cb: (() -> Unit)?
                synchronized(lock) {
                    bootstrapJob?.cancel()
                    bootstrapJob = null
                    cb = stoppedCallback
                    // Release BIND_AUTO_CREATE when TorService fails or self-stops so retries can re-bind cleanly.
                    val ctx = boundAppContext
                    if (serviceBound && ctx != null) {
                        runCatching { ctx.unbindService(connection) }
                        serviceBound = false
                        torService = null
                        lastStoppedAtMs = System.currentTimeMillis()
                    }
                }
                cb?.invoke()
                PrivacyStatusManager.update {
                    it.copy(
                        isTorBuiltInRunning = false,
                        torBootstrapPercent = 0,
                        torBootstrapSummary = "",
                        torStatus = ModuleStatus.STOPPED,
                        torStatusDetail = "Stopped",
                    )
                }
            }
        }
    }

    private fun startBootstrapPolling() {
        val activeScope: CoroutineScope
        synchronized(lock) {
            if (!serviceBound || bootstrapJob?.isActive == true) return
            activeScope = scope ?: return
            bootstrapJob = activeScope.launch {
                runBootstrapPollingLoop()
            }
        }
    }

    private suspend fun runBootstrapPollingLoop() {
        var notifiedReady = false
        while (serviceBound) {
                val svc = torService
                val socksPort = runCatching { svc?.socksPort ?: -1 }.getOrDefault(-1)
                val bootstrapLine = runCatching {
                    svc?.torControlConnection?.getInfo("status/bootstrap-phase")
                }.getOrNull()
                val parsed = TorBootstrapParser.parse(bootstrapLine)

                if (parsed != null && parsed.percent < 100) {
                    notifiedReady = false
                    PrivacyStatusManager.update {
                        it.copy(
                            isTorBuiltInRunning = true,
                            torStatus = ModuleStatus.CHECKING,
                            torBootstrapPercent = parsed.percent,
                            torBootstrapSummary = parsed.summary,
                            torStatusDetail = "Bootstrapping ${parsed.percent}%${if (parsed.summary.isNotEmpty()) " · ${parsed.summary}" else ""}",
                        )
                    }
                } else if (socksPort in 1..65535 && (parsed == null || parsed.percent >= 100)) {
                    val probe = Socks5ProxyClient.probeSocks5(PrivacyConfig.DEFAULT_LOCAL_HOST, socksPort, timeoutMs = 1_200)
                    if (probe.reachable) {
                        val readyPort = socksPort
                        PrivacyStatusManager.update {
                            it.copy(
                                isTorBuiltInRunning = true,
                                torStatus = ModuleStatus.ACTIVE,
                                torBootstrapPercent = 100,
                                torBootstrapSummary = "Connected to the Tor network",
                                torStatusDetail = "Active · Built-in Tor (127.0.0.1:$readyPort)",
                                torLastLatencyMs = probe.latencyMs,
                            )
                        }
                        if (!notifiedReady) {
                            notifiedReady = true
                            readyCallback?.invoke(PrivacyConfig.DEFAULT_LOCAL_HOST, readyPort)
                        }
                        // Stay active and re-verify health slowly
                        delay(10_000L)
                        continue
                    } else if (notifiedReady) {
                        notifiedReady = false
                        stoppedCallback?.invoke()
                    }
                }
                delay(1_000L)
            }
        }
}
