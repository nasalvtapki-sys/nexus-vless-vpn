package net.nexus.vless.vless

import android.util.Base64
import net.nexus.vless.model.ServerCategory
import net.nexus.vless.model.SubscriptionInfo
import net.nexus.vless.model.VlessNode
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

object VlessUriParser {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    data class SubscriptionFetchResult(
        val info: SubscriptionInfo,
        val nodes: List<VlessNode>
    )

    fun fetchAndParseSubscription(rawInput: String): Result<SubscriptionFetchResult> = runCatching {
        val trimmed = rawInput.trim()

        if (trimmed.lines().any { it.trim().startsWith("vless://", ignoreCase = true) }) {
            val nodes = trimmed.lines()
                .map { it.trim() }
                .filter { it.startsWith("vless://", ignoreCase = true) }
                .mapIndexedNotNull { index, line -> parseSingleVlessUri(line, index) }

            if (nodes.isEmpty()) {
                throw IllegalArgumentException("Не удалось разобрать ссылку vless://")
            }
            return@runCatching SubscriptionFetchResult(
                info = SubscriptionInfo(
                    title = if (nodes.size == 1) nodes.first().name.take(24) else "VLESS Ключи (${nodes.size})",
                    url = trimmed,
                    isActive = true,
                    expireDateText = "Локальные ключи VLESS"
                ),
                nodes = nodes
            )
        }

        val request = Request.Builder()
            .url(trimmed)
            .header("User-Agent", "v2rayNG/1.9.16 (NEXUS.net-VPN/5.1.1)")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("HTTP ${response.code}: сервер подписки вернул ошибку")
            }
            val bodyRaw = response.body?.string().orEmpty().trim()
            val decoded = tryDecodeBase64(bodyRaw)
            val lines = decoded.lines()
                .map { it.trim() }
                .filter { it.startsWith("vless://", ignoreCase = true) }

            val nodes = lines.mapIndexedNotNull { index, line ->
                parseSingleVlessUri(line, index)
            }
            if (nodes.isEmpty()) {
                throw IllegalStateException("В подписке не найдено ни одного VLESS-сервера")
            }

            val profileTitleHeader = response.header("Profile-Title")
            val title = decodeProfileTitle(profileTitleHeader) ?: "VLESS Подписка"
            val userInfoHeader = response.header("Subscription-Userinfo").orEmpty()
            val parsedInfo = parseUserInfoHeader(userInfoHeader, title, trimmed)

            SubscriptionFetchResult(info = parsedInfo, nodes = nodes)
        }
    }

    fun parseSingleVlessUri(rawUri: String, index: Int = 0): VlessNode? {
        return try {
            val clean = rawUri.trim()
            if (!clean.startsWith("vless://", ignoreCase = true)) return null
            val withoutScheme = clean.substringAfter("://")
            val fragmentPart = withoutScheme.substringAfter("#", "")
            val beforeFragment = withoutScheme.substringBefore("#")
            val userAndHost = beforeFragment.substringBefore("?")
            val queryPart = beforeFragment.substringAfter("?", "")

            val uuid = userAndHost.substringBefore("@").trim()
            val hostPort = userAndHost.substringAfter("@").trim()
            if (uuid.isEmpty() || hostPort.isEmpty()) return null

            val address: String
            val port: Int
            if (hostPort.startsWith("[")) {
                address = hostPort.substringAfter("[").substringBefore("]")
                port = hostPort.substringAfter("]:", "443").toIntOrNull() ?: 443
            } else {
                address = hostPort.substringBefore(":")
                port = hostPort.substringAfter(":", "443").toIntOrNull() ?: 443
            }

            val params = mutableMapOf<String, String>()
            if (queryPart.isNotEmpty()) {
                queryPart.split("&").forEach { pair ->
                    val k = pair.substringBefore("=")
                    val v = runCatching {
                        URLDecoder.decode(pair.substringAfter("=", ""), StandardCharsets.UTF_8.name())
                    }.getOrDefault(pair.substringAfter("=", ""))
                    if (k.isNotEmpty()) params[k.lowercase()] = v
                }
            }

            val decodedRemark = if (fragmentPart.isNotEmpty()) {
                runCatching {
                    URLDecoder.decode(fragmentPart, StandardCharsets.UTF_8.name())
                }.getOrDefault(fragmentPart)
            } else {
                "$address:$port"
            }

            val lowerRemark = decodedRemark.lowercase()
            val isBypass = lowerRemark.contains("bypass") ||
                lowerRemark.contains("lte") ||
                lowerRemark.contains("wl") ||
                lowerRemark.contains("белый")

            val lteBadge = when {
                lowerRemark.contains("lte 3") || lowerRemark.contains("lte3") -> "LTE 3"
                lowerRemark.contains("lte 2") || lowerRemark.contains("lte2") -> "LTE 2"
                isBypass -> "LTE 1"
                else -> null
            }

            VlessNode(
                name = cleanDisplayName(decodedRemark, index),
                flagEmoji = detectFlagEmoji(decodedRemark),
                address = address,
                port = port,
                uuid = uuid,
                flow = params["flow"].orEmpty(),
                network = params["type"] ?: "tcp",
                security = params["security"] ?: "reality",
                sni = params["sni"].orEmpty(),
                fingerprint = params["fp"] ?: "chrome",
                publicKey = params["pbk"].orEmpty(),
                shortId = params["sid"].orEmpty(),
                spiderX = params["spx"] ?: "/",
                path = params["path"].orEmpty(),
                host = params["host"].orEmpty(),
                serviceName = params["servicename"].orEmpty(),
                rawUri = clean,
                category = if (isBypass) ServerCategory.WL_BYPASS else ServerCategory.WIFI,
                lteBadge = lteBadge,
                supportsAi = !lowerRemark.contains("ru") && !lowerRemark.contains("россия"),
                supportsGames = lowerRemark.contains("game") ||
                    lowerRemark.contains("игр") ||
                    lowerRemark.contains("germany") ||
                    lowerRemark.contains("германия") ||
                    lowerRemark.contains("netherlands") ||
                    lowerRemark.contains("нидерланды") ||
                    lowerRemark.contains("estonia") ||
                    lowerRemark.contains("эстония"),
                pingMs = null
            )
        } catch (_: Exception) {
            null
        }
    }

    fun buildXrayConfigJson(
        node: VlessNode,
        socksPort: Int = 10808,
        httpPort: Int = 10809,
        adGuardDns: Boolean = false
    ): String {
        val dnsServers = if (adGuardDns) {
            JSONArray(listOf("94.140.14.14", "94.140.15.15", "1.1.1.1"))
        } else {
            JSONArray(listOf("1.1.1.1", "8.8.8.8"))
        }

        val userObj = JSONObject().apply {
            put("id", node.uuid)
            put("encryption", "none")
            if (node.flow.isNotEmpty()) put("flow", node.flow)
        }

        val vnextObj = JSONObject().apply {
            put("address", node.address)
            put("port", node.port)
            put("users", JSONArray().put(userObj))
        }

        val streamSettings = JSONObject().apply {
            put("network", node.network)
            put("security", node.security)
            when {
                node.security.equals("reality", ignoreCase = true) -> {
                    put("realitySettings", JSONObject().apply {
                        put("show", false)
                        put("fingerprint", node.fingerprint.ifEmpty { "chrome" })
                        put("serverName", node.sni)
                        put("publicKey", node.publicKey)
                        put("shortId", node.shortId)
                        put("spiderX", node.spiderX.ifEmpty { "/" })
                    })
                }
                node.security.equals("tls", ignoreCase = true) -> {
                    put("tlsSettings", JSONObject().apply {
                        if (node.sni.isNotEmpty()) put("serverName", node.sni)
                        put("fingerprint", node.fingerprint.ifEmpty { "chrome" })
                    })
                }
            }
            when {
                node.network.equals("ws", ignoreCase = true) -> {
                    put("wsSettings", JSONObject().apply {
                        put("path", node.path.ifEmpty { "/" })
                        if (node.host.isNotEmpty()) {
                            put("headers", JSONObject().put("Host", node.host))
                        }
                    })
                }
                node.network.equals("grpc", ignoreCase = true) -> {
                    put("grpcSettings", JSONObject().apply {
                        put("serviceName", node.serviceName)
                    })
                }
            }
        }

        val outbound = JSONObject().apply {
            put("tag", "proxy")
            put("protocol", "vless")
            put("settings", JSONObject().put("vnext", JSONArray().put(vnextObj)))
            put("streamSettings", streamSettings)
        }

        val socksInbound = JSONObject().apply {
            put("tag", "socks-in")
            put("port", socksPort)
            put("listen", "127.0.0.1")
            put("protocol", "socks")
            put("settings", JSONObject().apply {
                put("auth", "noauth")
                put("udp", true)
            })
            put("sniffing", JSONObject().apply {
                put("enabled", true)
                put("destOverride", JSONArray(listOf("http", "tls", "quic")))
            })
        }

        val httpInbound = JSONObject().apply {
            put("tag", "http-in")
            put("port", httpPort)
            put("listen", "127.0.0.1")
            put("protocol", "http")
        }

        return JSONObject().apply {
            put("log", JSONObject().put("loglevel", "warning"))
            put("dns", JSONObject().put("servers", dnsServers))
            put("inbounds", JSONArray().put(socksInbound).put(httpInbound))
            put("outbounds", JSONArray().put(outbound).put(JSONObject().apply {
                put("tag", "direct")
                put("protocol", "freedom")
            }))
        }.toString(2)
    }

    private fun tryDecodeBase64(input: String): String {
        if (input.contains("vless://", ignoreCase = true)) return input
        return try {
            val normalized = input.replace("-", "+").replace("_", "/")
            val padded = when (normalized.length % 4) {
                2 -> "$normalized=="
                3 -> "$normalized="
                else -> normalized
            }
            String(Base64.decode(padded, Base64.DEFAULT), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            input
        }
    }

    private fun decodeProfileTitle(header: String?): String? {
        if (header.isNullOrBlank()) return null
        return if (header.startsWith("base64:", ignoreCase = true)) {
            try {
                val b64 = header.substringAfter(":")
                String(Base64.decode(b64, Base64.DEFAULT), StandardCharsets.UTF_8)
            } catch (_: Exception) {
                header
            }
        } else {
            header
        }
    }

    private fun parseUserInfoHeader(header: String, title: String, url: String): SubscriptionInfo {
        var upload = 0L
        var download = 0L
        var total = 0L
        var expire = 0L
        header.split(";").forEach { part ->
            val kv = part.trim().split("=")
            if (kv.size == 2) {
                when (kv[0].trim().lowercase()) {
                    "upload" -> upload = kv[1].trim().toLongOrNull() ?: 0L
                    "download" -> download = kv[1].trim().toLongOrNull() ?: 0L
                    "total" -> total = kv[1].trim().toLongOrNull() ?: 0L
                    "expire" -> expire = kv[1].trim().toLongOrNull() ?: 0L
                }
            }
        }
        val nowSec = System.currentTimeMillis() / 1000L
        val isActive = expire == 0L || expire > nowSec
        val isExpiringSoon = expire > 0L && (expire - nowSec) in 1..(3 * 86400)
        val dateText = if (expire > 0L) {
            val sdf = SimpleDateFormat("dd.MM.yyyy", Locale("ru"))
            "до ${sdf.format(Date(expire * 1000L))}"
        } else {
            "Активна"
        }
        return SubscriptionInfo(
            title = title,
            url = url,
            isActive = isActive,
            expireDateText = dateText,
            isExpiringSoon = isExpiringSoon,
            uploadBytes = upload,
            downloadBytes = download,
            totalBytes = total
        )
    }

    private fun detectFlagEmoji(remark: String): String {
        val r = remark.lowercase()
        return when {
            r.contains("герман") || r.contains("germany") || r.contains("🇩🇪") -> "🇩🇪"
            r.contains("финлянд") || r.contains("finland") || r.contains("🇫🇮") -> "🇫🇮"
            r.contains("нидерланд") || r.contains("netherlands") || r.contains("🇳🇱") -> "🇳🇱"
            r.contains("швец") || r.contains("sweden") || r.contains("🇸🇪") -> "🇸🇪"
            r.contains("эстон") || r.contains("estonia") || r.contains("🇪🇪") -> "🇪🇪"
            r.contains("албан") || r.contains("albania") || r.contains("🇦🇱") -> "🇦🇱"
            r.contains("сша") || r.contains("usa") || r.contains("🇺🇸") -> "🇺🇸"
            r.contains("турц") || r.contains("turkey") || r.contains("🇹🇷") -> "🇹🇷"
            r.contains("казах") || r.contains("kazakh") || r.contains("🇰🇿") -> "🇰🇿"
            r.contains("польш") || r.contains("poland") || r.contains("🇵🇱") -> "🇵🇱"
            r.contains("латв") || r.contains("latvia") || r.contains("🇱🇻") -> "🇱🇻"
            else -> "🌐"
        }
    }

    private fun cleanDisplayName(remark: String, index: Int): String {
        val stripped = remark.replace(Regex("[\uD83C-\uDBFF\uDC00-\uDFFF]+"), "").trim()
        return stripped.ifEmpty { "Сервер #${index + 1}" }
    }
}
