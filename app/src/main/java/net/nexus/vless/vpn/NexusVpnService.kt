package net.nexus.vless.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.net.TrafficStats
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import net.nexus.vless.MainActivity
import net.nexus.vless.model.SplitTunnelMode
import java.io.File

class NexusVpnService : VpnService() {

    companion object {
        const val ACTION_START = "net.nexus.vless.START"
        const val ACTION_STOP = "net.nexus.vless.STOP"
        const val EXTRA_CONFIG_JSON = "extra_config_json"
        const val EXTRA_SERVER_NAME = "extra_server_name"
        const val EXTRA_BYPASS_RU = "extra_bypass_ru"
        const val EXTRA_ADGUARD_DNS = "extra_adguard_dns"
        const val EXTRA_SPLIT_MODE = "extra_split_mode"
        const val EXTRA_SELECTED_PACKAGES = "extra_selected_packages"

        const val LOCAL_SOCKS_PORT = 10808
        private const val CHANNEL_ID = "nexus_vpn_channel"
        private const val NOTIFICATION_ID = 5101

        val isConnected = MutableStateFlow(false)
        val isConnecting = MutableStateFlow(false)
        val activeServerName = MutableStateFlow("")
        val liveSpeedText = MutableStateFlow("—")
        val lastError = MutableStateFlow<String?>(null)

        val RUSSIAN_APP_PACKAGES = listOf(
            "ru.sberbankmobile",          // СберБанк
            "ru.rostel",                  // Госуслуги
            "ru.ozon.app.android",        // Ozon
            "com.wildberries.ru",         // Wildberries
            "com.vkontakte.android",      // ВКонтакте
            "ru.yandex.taxi",             // Яндекс Go
            "com.idamob.tinkoff.android", // Т-Банк
            "ru.alfabank.mobile.android", // Альфа-Банк
            "ru.dublgis.dgismobile"       // 2ГИС
        )
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var vpnInterface: ParcelFileDescriptor? = null
    private var coreController: Any? = null
    private var speedMonitorJob: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopVpn()
            return START_NOT_STICKY
        }

        val configJson = intent?.getStringExtra(EXTRA_CONFIG_JSON).orEmpty()
        val serverName = intent?.getStringExtra(EXTRA_SERVER_NAME) ?: "VLESS"
        val bypassRu = intent?.getBooleanExtra(EXTRA_BYPASS_RU, true) ?: true
        val adGuardDns = intent?.getBooleanExtra(EXTRA_ADGUARD_DNS, false) ?: false
        val splitModeName = intent?.getStringExtra(EXTRA_SPLIT_MODE) ?: SplitTunnelMode.ALL.name
        val selectedPackages = intent?.getStringArrayListExtra(EXTRA_SELECTED_PACKAGES)?.toSet() ?: emptySet()

        if (configJson.isBlank()) {
            lastError.value = "Сначала добавьте VLESS подписку или ключ"
            stopSelf()
            return START_NOT_STICKY
        }

        lastError.value = null
        isConnecting.value = true
        activeServerName.value = serverName
        startForeground(NOTIFICATION_ID, buildNotification("Подключение к $serverName..."))

        scope.launch {
            startTunnel(
                configJson = configJson,
                serverName = serverName,
                bypassRu = bypassRu,
                adGuardDns = adGuardDns,
                splitMode = SplitTunnelMode.valueOf(splitModeName),
                selectedPackages = selectedPackages
            )
        }
        return START_STICKY
    }

    private fun startTunnel(
        configJson: String,
        serverName: String,
        bypassRu: Boolean,
        adGuardDns: Boolean,
        splitMode: SplitTunnelMode,
        selectedPackages: Set<String>
    ) {
        try {
            val xrayStarted = startLibV2rayCore(configJson)
            if (!xrayStarted) {
                throw IllegalStateException("Ядро Xray (libv2ray.aar) не найдено в сборке APK")
            }

            val builder = Builder()
                .setSession("NEXUS.net VPN — $serverName")
                .setMtu(1500)
                .addAddress("10.0.0.2", 30)
                .addRoute("0.0.0.0", 0)

            if (adGuardDns) {
                builder.addDnsServer("94.140.14.14")
                builder.addDnsServer("94.140.15.15")
            } else {
                builder.addDnsServer("1.1.1.1")
                builder.addDnsServer("8.8.8.8")
            }

            runCatching { builder.addDisallowedApplication(packageName) }

            if (bypassRu) {
                RUSSIAN_APP_PACKAGES.forEach { pkg ->
                    if (isPackageInstalled(pkg)) {
                        runCatching { builder.addDisallowedApplication(pkg) }
                    }
                }
            }

            when (splitMode) {
                SplitTunnelMode.ALL -> Unit
                SplitTunnelMode.BYPASS_SELECTED -> {
                    selectedPackages.forEach { pkg ->
                        runCatching { builder.addDisallowedApplication(pkg) }
                    }
                }
                SplitTunnelMode.ONLY_SELECTED -> {
                    selectedPackages.forEach { pkg ->
                        runCatching { builder.addAllowedApplication(pkg) }
                    }
                }
            }

            val pfd = builder.establish()
                ?: throw IllegalStateException("Система не выдала разрешение на VPN интерфейс")
            vpnInterface = pfd

            startTun2SocksBridge(pfd.fd)

            isConnecting.value = false
            isConnected.value = true
            startRealSpeedMonitor()

            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIFICATION_ID, buildNotification("Подключено • $serverName"))
        } catch (e: Exception) {
            lastError.value = e.message ?: "Ошибка подключения VPN"
            stopVpn()
        }
    }

    private fun startLibV2rayCore(configJson: String): Boolean {
        return try {
            val libClass = Class.forName("libv2ray.Libv2ray")
            runCatching {
                val initMethod = libClass.getMethod("initCoreEnv", String::class.java, String::class.java)
                initMethod.invoke(null, filesDir.absolutePath, "")
            }

            val callbackInterface = Class.forName("libv2ray.CoreCallbackHandler")
            val handlerProxy = java.lang.reflect.Proxy.newProxyInstance(
                callbackInterface.classLoader,
                arrayOf(callbackInterface)
            ) { _, method, args ->
                when (method.name) {
                    "startup" -> 0L
                    "shutdown" -> 0L
                    "onEmitStatus" -> 0L
                    "protect" -> {
                        val fd = (args?.firstOrNull() as? Number)?.toInt() ?: -1
                        if (fd >= 0) protect(fd) else true
                    }
                    else -> null
                }
            }

            val newCoreMethod = libClass.getMethod("newCoreController", callbackInterface)
            val controller = newCoreMethod.invoke(null, handlerProxy)
            val withFd = runCatching {
                controller.javaClass.getMethod("startLoop", String::class.java, Int::class.javaPrimitiveType)
            }.getOrNull()
            if (withFd != null) {
                // Новые сборки libv2ray: startLoop(config, tunFd). 0 = без встроенного tun (используем tun2socks)
                withFd.invoke(controller, configJson, 0)
            } else {
                controller.javaClass.getMethod("startLoop", String::class.java).invoke(controller, configJson)
            }
            coreController = controller
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun startTun2SocksBridge(tunFd: Int) {
        val configFile = File(cacheDir, "tun2socks.yml")
        configFile.writeText(
            """
            tunnel:
              mtu: 1500
            socks5:
              port: $LOCAL_SOCKS_PORT
              address: 127.0.0.1
              udp: 'udp'
            misc:
              task-stack-size: 81920
              log-level: warn
            """.trimIndent()
        )
        runCatching {
            val tunnelServiceClass = Class.forName("hev.htproxy.TProxyService")
            val startMethod = tunnelServiceClass.getMethod(
                "TProxyStartService",
                String::class.java,
                Int::class.javaPrimitiveType
            )
            startMethod.invoke(null, configFile.absolutePath, tunFd)
        }
    }

    private fun stopTun2SocksBridge() {
        runCatching {
            val tunnelServiceClass = Class.forName("hev.htproxy.TProxyService")
            val stopMethod = tunnelServiceClass.getMethod("TProxyStopService")
            stopMethod.invoke(null)
        }
    }

    private fun startRealSpeedMonitor() {
        speedMonitorJob?.cancel()
        speedMonitorJob = scope.launch {
            val uid = Process.myUid()
            var prevRx = TrafficStats.getUidRxBytes(uid).coerceAtLeast(0L)
            var prevTx = TrafficStats.getUidTxBytes(uid).coerceAtLeast(0L)
            while (isActive && isConnected.value) {
                delay(1000L)
                val curRx = TrafficStats.getUidRxBytes(uid).coerceAtLeast(0L)
                val curTx = TrafficStats.getUidTxBytes(uid).coerceAtLeast(0L)
                val deltaBits = ((curRx - prevRx).coerceAtLeast(0L) + (curTx - prevTx).coerceAtLeast(0L)) * 8.0
                prevRx = curRx
                prevTx = curTx

                val mbps = deltaBits / 1_000_000.0
                liveSpeedText.value = when {
                    mbps >= 1.0 -> String.format("%.1f Мбит/с", mbps)
                    deltaBits >= 1_000.0 -> String.format("%.0f Кбит/с", deltaBits / 1_000.0)
                    else -> "0.0 Мбит/с"
                }
            }
            liveSpeedText.value = "—"
        }
    }

    private fun stopVpn() {
        speedMonitorJob?.cancel()
        speedMonitorJob = null
        stopTun2SocksBridge()
        runCatching {
            coreController?.javaClass?.getMethod("stopLoop")?.invoke(coreController)
        }
        coreController = null
        runCatching { vpnInterface?.close() }
        vpnInterface = null
        isConnecting.value = false
        isConnected.value = false
        liveSpeedText.value = "—"
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun isPackageInstalled(pkg: String): Boolean {
        return try {
            packageManager.getPackageInfo(pkg, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    private fun buildNotification(statusText: String): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "NEXUS.net VPN",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("NEXUS.net VPN")
            .setContentText(statusText)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        stopVpn()
        super.onDestroy()
    }
}
