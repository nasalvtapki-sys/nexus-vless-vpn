package net.nexus.vless.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.nexus.vless.model.VlessNode
import net.nexus.vless.vless.VlessUriParser
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlin.system.measureTimeMillis

/**
 * Real VLESS proxy latency tester (NO fake/hardcoded numbers).
 * Uses standard Xray / v2rayNG / v2RayTun HTTP 204 endpoints:
 * - Primary:  https://www.gstatic.com/generate_204
 * - Fallback: https://cp.cloudflare.com/generate_204
 */
object LatencyTester {

    const val PRIMARY_PING_URL = "https://www.gstatic.com/generate_204"
    const val SECONDARY_PING_URL = "https://cp.cloudflare.com/generate_204"

    suspend fun measureNodePingMs(
        node: VlessNode,
        activeSocksPort: Int? = null
    ): Int? = withContext(Dispatchers.IO) {
        if (node.address.isBlank() || node.uuid.isBlank()) return@withContext null

        // 1. Native Xray-core outbound delay test (measures full VLESS + Reality/TLS + HTTP 204 RTT)
        val xrayDelay = measureViaLibV2ray(node)
        if (xrayDelay != null && xrayDelay > 0) {
            return@withContext xrayDelay
        }

        // 2. If VPN tunnel is active on this node, measure real HTTP 204 through local SOCKS5 proxy
        if (activeSocksPort != null) {
            val socksDelay = measureThroughLocalSocks5(activeSocksPort)
            if (socksDelay != null && socksDelay > 0) {
                return@withContext socksDelay
            }
        }

        null
    }

    private fun measureViaLibV2ray(node: VlessNode): Int? {
        return try {
            val clazz = Class.forName("libv2ray.Libv2ray")
            val method = clazz.getMethod(
                "measureOutboundDelay",
                String::class.java,
                String::class.java
            )
            val xrayJson = VlessUriParser.buildXrayConfigJson(node)
            val primaryResult = (method.invoke(null, xrayJson, PRIMARY_PING_URL) as? Long)?.toInt()
            if (primaryResult != null && primaryResult > 0) {
                return primaryResult
            }
            val fallbackResult = (method.invoke(null, xrayJson, SECONDARY_PING_URL) as? Long)?.toInt()
            if (fallbackResult != null && fallbackResult > 0) fallbackResult else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun measureThroughLocalSocks5(socksPort: Int): Int? {
        return try {
            val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", socksPort))
            val proxiedClient = OkHttpClient.Builder()
                .proxy(proxy)
                .connectTimeout(4000, TimeUnit.MILLISECONDS)
                .readTimeout(4000, TimeUnit.MILLISECONDS)
                .followRedirects(false)
                .build()

            val request = Request.Builder().url(PRIMARY_PING_URL).head().build()
            val ok = proxiedClient.newCall(request).execute().use { resp ->
                resp.code == 204 || resp.isSuccessful
            }
            if (!ok) return null

            val rtt = measureTimeMillis {
                proxiedClient.newCall(request).execute().close()
            }
            rtt.toInt().coerceAtLeast(1)
        } catch (_: Exception) {
            null
        }
    }
}
