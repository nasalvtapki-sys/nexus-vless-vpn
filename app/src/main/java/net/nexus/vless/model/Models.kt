package net.nexus.vless.model

import androidx.compose.ui.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class ServerCategory {
    WIFI,
    WL_BYPASS
}

enum class ServerTag {
    ALL,
    AI,
    GAMES
}

data class VlessNode(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val flagEmoji: String,
    val address: String,
    val port: Int,
    val uuid: String,
    val flow: String = "",
    val network: String = "tcp",
    val security: String = "reality",
    val sni: String = "",
    val fingerprint: String = "chrome",
    val publicKey: String = "",
    val shortId: String = "",
    val spiderX: String = "/",
    val path: String = "",
    val host: String = "",
    val serviceName: String = "",
    val rawUri: String = "",
    val category: ServerCategory = ServerCategory.WIFI,
    val lteBadge: String? = null,
    val supportsAi: Boolean = true,
    val supportsGames: Boolean = false,
    val pingMs: Int? = null,
    val isPinging: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("flagEmoji", flagEmoji)
        put("address", address)
        put("port", port)
        put("uuid", uuid)
        put("flow", flow)
        put("network", network)
        put("security", security)
        put("sni", sni)
        put("fingerprint", fingerprint)
        put("publicKey", publicKey)
        put("shortId", shortId)
        put("spiderX", spiderX)
        put("path", path)
        put("host", host)
        put("serviceName", serviceName)
        put("rawUri", rawUri)
        put("category", category.name)
        put("lteBadge", lteBadge ?: "")
        put("supportsAi", supportsAi)
        put("supportsGames", supportsGames)
    }

    companion object {
        fun fromJson(obj: JSONObject): VlessNode = VlessNode(
            id = obj.optString("id", UUID.randomUUID().toString()),
            name = obj.optString("name", "VLESS"),
            flagEmoji = obj.optString("flagEmoji", "🌐"),
            address = obj.optString("address", ""),
            port = obj.optInt("port", 443),
            uuid = obj.optString("uuid", ""),
            flow = obj.optString("flow", ""),
            network = obj.optString("network", "tcp"),
            security = obj.optString("security", "reality"),
            sni = obj.optString("sni", ""),
            fingerprint = obj.optString("fingerprint", "chrome"),
            publicKey = obj.optString("publicKey", ""),
            shortId = obj.optString("shortId", ""),
            spiderX = obj.optString("spiderX", "/"),
            path = obj.optString("path", ""),
            host = obj.optString("host", ""),
            serviceName = obj.optString("serviceName", ""),
            rawUri = obj.optString("rawUri", ""),
            category = runCatching { ServerCategory.valueOf(obj.optString("category")) }
                .getOrDefault(ServerCategory.WIFI),
            lteBadge = obj.optString("lteBadge").takeIf { it.isNotEmpty() },
            supportsAi = obj.optBoolean("supportsAi", true),
            supportsGames = obj.optBoolean("supportsGames", false),
            pingMs = null
        )

        fun listToJsonString(list: List<VlessNode>): String =
            JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()

        fun listFromJsonString(raw: String): List<VlessNode> = runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { fromJson(arr.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }
}

data class SubscriptionInfo(
    val title: String = "Нет подписки",
    val url: String = "",
    val isActive: Boolean = false,
    val expireDateText: String = "Добавьте ссылку VLESS",
    val isExpiringSoon: Boolean = false,
    val uploadBytes: Long = 0L,
    val downloadBytes: Long = 0L,
    val totalBytes: Long = 0L
)

enum class SplitTunnelMode(val title: String) {
    ALL("Все приложения"),
    BYPASS_SELECTED("Обходить выбранные"),
    ONLY_SELECTED("Только выбранные")
}

enum class ThemePreset(
    val id: String,
    val label: String,
    val accent: Color,
    val secondaryAccent: Color = accent
) {
    HOME_SCREEN("home", "Home Screen", Color(0xFF8B5CF6)),
    BASE("base", "Base", Color(0xFF7C3AED)),
    GREEN("green", "Green", Color(0xFF22C55E)),
    BLUE("blue", "Blue", Color(0xFF3B82F6)),
    RED("red", "Red", Color(0xFFEF4444)),
    WHITE("white", "White", Color(0xFFE5E7EB)),
    PINK("pink", "Pink", Color(0xFFEC4899)),
    YELLOW("yellow", "Yellow", Color(0xFFEAB308)),
    BLACK("black", "Black", Color(0xFF3F3F46)),
    SAKURA("sakura", "Sakura", Color(0xFFF472B6), Color(0xFFFBCFE8)),
    WINTER("winter", "Winter", Color(0xFF38BDF8), Color(0xFFBAE6FD)),
    RGB("rgb", "RGB", Color(0xFFFF0080), Color(0xFF00DFD8))
}

enum class VibrationLevel(val label: String, val durationMs: Long) {
    OFF("Выключен", 0L),
    WEAK("Слабый", 12L),
    MEDIUM("Средний (по умолчанию)", 25L),
    STRONG("Сильный", 45L)
}

enum class AppIconStyle(val id: String, val label: String, val aliasClass: String) {
    NEXUS("nexus", "NEXUS", ".MainActivity"),
    NEXUS_DARK("nexus_dark", "NEXUS dark", ".IconNexusDark"),
    DARK_SAYKO("dark_sayko", "Dark Sayko", ".IconDarkSayko"),
    VIOLET_NEIZIS("violet_neizis", "Violet Neizis", ".IconVioletNeizis"),
    MD3("md3", "MD3", ".IconMd3"),
    GREY_NEIZIS("grey_neizis", "Grey Neizis", ".IconGreyNeizis")
}

enum class KotokrolSize(val label: String, val scale: Float) {
    MINI("Мини", 0.72f),
    NORMAL("Обычный", 1.0f),
    LARGE("Большой", 1.32f)
}

enum class KotokrolChattiness(val label: String) {
    SILENT("Молчат"),
    SOMETIMES("Иногда"),
    OFTEN("Часто")
}

enum class KotokrolSkin(val id: String, val label: String, val badge: String) {
    NEXUS("nexus", "NEXUS", "1 день"),
    ARMY("army", "Армейский", "2 дня"),
    SANTA("santa", "Дед Мороз", "3 дня"),
    ASTRONAUT("astronaut", "Космонавт", "4 дня"),
    CHONKY("chonky", "Толстый", "5 дней"),
    ROYAL("royal", "Королевский", "7 дней")
}

data class AppSettings(
    val splitTunnelMode: SplitTunnelMode = SplitTunnelMode.ALL,
    val selectedPackages: Set<String> = emptySet(),
    val connectOnLaunch: Boolean = false,
    val killSwitch: Boolean = false,
    val bypassRussianApps: Boolean = true,
    val adGuardDns: Boolean = false,
    val amoledMode: Boolean = false,
    val lightTheme: Boolean = false,
    val themePreset: ThemePreset = ThemePreset.BLACK,
    val buttonShapeIndex: Int = 0,
    val vibrationLevel: VibrationLevel = VibrationLevel.WEAK,
    val appIcon: AppIconStyle = AppIconStyle.NEXUS,
    val kotokrolEnabled: Boolean = false,
    val kotokrolCount: Int = 6,
    val kotokrolSize: KotokrolSize = KotokrolSize.LARGE,
    val kotokrolFrenzy: Int = 3,
    val kotokrolChattiness: KotokrolChattiness = KotokrolChattiness.SOMETIMES,
    val kotokrolSkin: KotokrolSkin = KotokrolSkin.NEXUS,
    val lagMode: Boolean = false,
    val slopDesign: Boolean = false,
    val australiaMode: Boolean = false,
    val autoCheckUpdates: Boolean = false
)
