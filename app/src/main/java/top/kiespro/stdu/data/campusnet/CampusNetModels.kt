package top.kiespro.stdu.data.campusnet

import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale

const val DEFAULT_GATEWAY_URL = "http://192.168.252.210:8080"

@Serializable
enum class CampusNetConnectionStatus {
    ONLINE,
    CAPTIVE_PORTAL,
    NOT_CAMPUS_WIFI,
    NO_WIFI,
    UNKNOWN,
}

@Serializable
data class PortalContext(
    val gatewayBaseUrl: String,
    val ip: String = "",
    val mac: String = "",
    val vlan: String = "0.0",
    val domain: String = "",
    val acName: String = "",
)

@Serializable
enum class CampusNetSelectionType {
    RADIUS_PROXY,
    PORTAL_ISP,
}

@Serializable
data class CampusNetSelectionOption(
    val id: String,
    val label: String,
    val ispName: String = "",
    val isCurrent: Boolean = false,
)

@Serializable
data class CampusNetOnlineDevice(
    val sessionId: String,
    val userIp: String,
    val mac: String,
    val device: String,
    val devTypeText: String,
    val elapsed: String,
    val startTime: String,
    val totalTrafficBytes: Long,
    val totalTrafficText: String,
    val txBytes: Long,
    val rxBytes: Long,
    val txText: String,
    val rxText: String,
    val isCurrent: Boolean,
    val proxyAccount: String,
    val ispId: Int,
)

@Serializable
data class CampusNetProxyAccount(
    val id: Long,
    val ispId: Int,
    val ispName: String,
    val account: String,
    val enabled: Boolean,
    val successCount: Int,
    val failedCount: Int,
    val totalCount: Int,
)

@Serializable
data class CampusNetAuthLogItem(
    val id: Long,
    val sessionId: String,
    val ip: String,
    val device: String,
    val ispName: String,
    val startTime: String,
    val endTime: String,
    val sessionTimeSeconds: Long,
    val sessionTimeText: String,
    val totalTrafficBytes: Long,
    val totalTrafficText: String,
    val termDisplay: String,
)

@Serializable
data class CampusNetSnapshot(
    val status: CampusNetConnectionStatus,
    val gatewayBaseUrl: String = DEFAULT_GATEWAY_URL,
    val username: String = "",
    val currentIp: String = "",
    val loginStartTime: String = "",
    val carrierName: String = "",
    val onlineCount: Int = 0,
    val currentSessionTrafficBytes: Long = 0L,
    val monthTrafficBytes: Long = 0L,
    val last30DaysTrafficBytes: Long = 0L,
    val onlineDevices: List<CampusNetOnlineDevice> = emptyList(),
    val proxyAccounts: List<CampusNetProxyAccount> = emptyList(),
    val recentLogs: List<CampusNetAuthLogItem> = emptyList(),
    val ucenterAvailable: Boolean = false,
    val fetchedAtMillis: Long = 0L,
)

@Serializable
data class CampusNetConfig(
    val customAccount: String = "",
    val hasCustomPassword: Boolean = false,
    val gatewayBaseUrl: String = DEFAULT_GATEWAY_URL,
    val preferredProxyId: String = "",
    val lockedUntilMillis: Long = 0L,
    val needsCredentialConfirm: Boolean = false,
    val lockoutReason: String = "",
)

sealed interface CampusNetAuthResult {
    data class Success(val message: String, val snapshot: CampusNetSnapshot) : CampusNetAuthResult
    data class NeedSelection(
        val type: CampusNetSelectionType,
        val options: List<CampusNetSelectionOption>,
        val portalContext: PortalContext,
    ) : CampusNetAuthResult

    data class LockedOut(
        val reason: String,
        val lockedUntilMillis: Long = 0L,
        val remainingAttempts: Int? = null,
    ) : CampusNetAuthResult

    data class NeedCredentials(val reason: String) : CampusNetAuthResult
    data class Failure(val message: String) : CampusNetAuthResult
}

fun formatTrafficBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    val tb = gb * 1024.0
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / kb)
        bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / mb)
        bytes < 1024L * 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / gb)
        else -> String.format(Locale.US, "%.2f TB", bytes / tb)
    }
}

internal fun normalizeGatewayUrl(raw: String): String {
    val trimmed = raw.trim().trimEnd('/')
    if (trimmed.isEmpty()) return DEFAULT_GATEWAY_URL
    val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    ) {
        trimmed
    } else {
        "http://$trimmed"
    }
    val parsed = withScheme.toHttpUrlOrNull() ?: return DEFAULT_GATEWAY_URL
    val defaultPort = okhttp3.HttpUrl.defaultPort(parsed.scheme)
    return if (parsed.port == defaultPort) {
        "${parsed.scheme}://${parsed.host}"
    } else {
        "${parsed.scheme}://${parsed.host}:${parsed.port}"
    }
}
