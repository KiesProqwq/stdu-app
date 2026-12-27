package top.kiespro.stdu.data.campusnet

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

data class BoundCampusNetClients(
    val probeClient: OkHttpClient,
    val apiClient: OkHttpClient,
    val reportConnected: () -> Unit = {},
)

internal interface CampusNetNetworkProvider {
    fun hasActiveWifi(): Boolean
    fun isWifiCaptivePortalQuick(): Boolean
    fun bindWifiClients(): BoundCampusNetClients?
}

/**
 * 校园网专用 Wi-Fi 网络绑定器：
 * - 通过 `ConnectivityManager.allNetworks` 主动选择 `TRANSPORT_WIFI` 网络
 *   （优先待认证/未校验网络，解决双通道/移动数据兜底导致无法访问内网网关的问题）；
 * - 构造独立 `OkHttpClient` 绑定 `network.socketFactory`、Wi-Fi 专属 `Dns` 与 `Proxy.NO_PROXY`，
 *   绝不修改 `SharedHttpClient`；
 * - 认证成功后上报 `reportNetworkConnectivity(network, true)` 消除系统感叹号；
 * - 不读取 Wi-Fi SSID，不申请任何定位权限。
 */
class CampusNetNetworkBinder(context: Context) : CampusNetNetworkProvider {

    private val appContext = context.applicationContext
    private val connectivityManager: ConnectivityManager?
        get() = runCatching {
            appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        }.getOrNull()

    // 独立于 SharedHttpClient 的调度器，避免重复创建线程池同时绝不污染全局连接池。
    private val campusNetDispatcher = Dispatcher()

    private var cachedNetwork: Network? = null
    private var cachedProbeClient: OkHttpClient? = null
    private var cachedApiClient: OkHttpClient? = null
    private var cachedPool: ConnectionPool? = null

    @Suppress("DEPRECATION")
    fun findWifiNetwork(): Network? {
        val cm = connectivityManager ?: return null
        val networks = runCatching { cm.allNetworks }.getOrNull().orEmpty()
        if (networks.isEmpty()) return null

        val activeNetwork = runCatching { cm.activeNetwork }.getOrNull()
        var captiveWifi: Network? = null
        var unvalidatedWifi: Network? = null
        var activeWifi: Network? = null
        var anyWifi: Network? = null

        for (network in networks) {
            val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull() ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue

            if (captiveWifi == null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)) {
                captiveWifi = network
            }
            if (unvalidatedWifi == null && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                unvalidatedWifi = network
            }
            if (activeWifi == null && network == activeNetwork) {
                activeWifi = network
            }
            if (anyWifi == null) {
                anyWifi = network
            }
        }
        return captiveWifi ?: unvalidatedWifi ?: activeWifi ?: anyWifi
    }

    override fun hasActiveWifi(): Boolean = findWifiNetwork() != null

    override fun isWifiCaptivePortalQuick(): Boolean {
        val cm = connectivityManager ?: return false
        val wifi = findWifiNetwork() ?: return false
        val caps = runCatching { cm.getNetworkCapabilities(wifi) }.getOrNull() ?: return false
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) ||
            (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
    }

    fun reportConnectivity(network: Network? = null) {
        val cm = connectivityManager ?: return
        val target = network ?: findWifiNetwork() ?: return
        try {
            cm.reportNetworkConnectivity(target, true)
        } catch (_: Exception) {
        }
    }

    @Synchronized
    override fun bindWifiClients(): BoundCampusNetClients? {
        val network = findWifiNetwork() ?: return null
        if (cachedNetwork == network && cachedProbeClient != null && cachedApiClient != null) {
            return BoundCampusNetClients(
                probeClient = cachedProbeClient!!,
                apiClient = cachedApiClient!!,
                reportConnected = { reportConnectivity(network) },
            )
        }

        cachedPool?.evictAll()
        val pool = ConnectionPool(4, 30, TimeUnit.SECONDS)
        val wifiDns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val resolved = runCatching { network.getAllByName(hostname).toList() }.getOrElse { err ->
                    throw UnknownHostException("Wi-Fi DNS 解析失败: $hostname").apply { initCause(err) }
                }
                if (resolved.isEmpty()) {
                    throw UnknownHostException("Wi-Fi DNS 返回空记录: $hostname")
                }
                return resolved
            }
        }

        val probeClient = OkHttpClient.Builder()
            .dispatcher(campusNetDispatcher)
            .connectionPool(pool)
            .socketFactory(network.socketFactory)
            .dns(wifiDns)
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .writeTimeout(3, TimeUnit.SECONDS)
            .callTimeout(4, TimeUnit.SECONDS)
            .build()

        val apiClient = OkHttpClient.Builder()
            .dispatcher(campusNetDispatcher)
            .connectionPool(pool)
            .socketFactory(network.socketFactory)
            .dns(wifiDns)
            .proxy(Proxy.NO_PROXY)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(false)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()

        cachedNetwork = network
        cachedPool = pool
        cachedProbeClient = probeClient
        cachedApiClient = apiClient

        return BoundCampusNetClients(
            probeClient = probeClient,
            apiClient = apiClient,
            reportConnected = { reportConnectivity(network) },
        )
    }
}
