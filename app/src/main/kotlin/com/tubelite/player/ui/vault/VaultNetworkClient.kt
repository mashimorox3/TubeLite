package com.tubelite.player.ui.vault

import android.content.Context
import android.os.SystemClock
import coil.ImageLoader
import coil.request.CachePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class VaultDnsProvider(
    val id: String,
    val displayName: String,
    val shortLabel: String
) {
    AUTO_US("auto_us", "Tự động US DoH (Google + Quad9 + Cloudflare + AdGuard)", "US Auto"),
    GOOGLE_US("google_us", "Google US DoH (8.8.8.8 + US Subnet)", "Google US"),
    QUAD9_US("quad9_us", "Quad9 US DoH (9.9.9.9)", "Quad9 US"),
    CLOUDFLARE("cloudflare", "Cloudflare DoH (1.1.1.1)", "1.1.1.1"),
    ADGUARD("adguard", "AdGuard DoH (94.140.14.14)", "AdGuard");

    companion object {
        fun fromId(id: String?): VaultDnsProvider = entries.firstOrNull { it.id == id } ?: AUTO_US
    }
}

data class VaultNetworkDiagnostic(
    val success: Boolean,
    val providerUsed: String,
    val resolvedIp: String,
    val httpCode: Int,
    val latencyMs: Long,
    val message: String
)

/**
 * High-reliability Private Mode network stack designed to bypass ISP DNS blocking AND
 * TLS-SNI Deep Packet Inspection (VNPT / Viettel / FPT) automatically with ZERO external VPN:
 * 1) Multi-provider US DNS-over-HTTPS using hardcoded bootstrap IPs (valid TLS hostnames + US ECS subnet)
 * 2) AntiDpiSocketFactory (splits TLS ClientHello across tiny TCP segments so SNI DPI cannot drop it)
 * 3) Zero disk caching for HTTP & Coil thumbnails
 */
object VaultNetworkClient {

    private data class CachedDnsEntry(
        val addresses: List<InetAddress>,
        val providerName: String,
        val expiresAtMs: Long
    )

    private data class DohEndpointConfig(
        val name: String,
        val provider: VaultDnsProvider,
        val baseUrl: String,
        val supportsUsEcs: Boolean
    )

    private const val PREFS_NAME = "tubelite_v_net"
    private const val KEY_DNS_PROVIDER = "dns_provider"
    private const val KEY_ANTI_DPI = "anti_dpi_enabled"
    private const val DNS_TTL_MS = 10L * 60L * 1000L

    // US IPv4 /24 prefix hint for EDNS Client Subnet so Geo-DNS resolves US edge servers
    private const val US_ECS_SUBNET = "23.235.33.0/24"

    private val dnsCache = ConcurrentHashMap<String, CachedDnsEntry>()

    private val _selectedProvider = MutableStateFlow(VaultDnsProvider.AUTO_US)
    val selectedProvider: StateFlow<VaultDnsProvider> = _selectedProvider.asStateFlow()

    private val _antiDpiEnabled = MutableStateFlow(true)
    val antiDpiEnabled: StateFlow<Boolean> = _antiDpiEnabled.asStateFlow()

    private val _lastActiveDnsLabel = MutableStateFlow("Google US + Anti-DPI")
    val lastActiveDnsLabel: StateFlow<String> = _lastActiveDnsLabel.asStateFlow()

    @Volatile
    private var initialized = false

    // Hardcoded bootstrap IPs so DoH hostnames verify TLS certificates validly without ever touching ISP DNS!
    private val bootstrapIpMap: Map<String, List<String>> = mapOf(
        "dns.google" to listOf("8.8.8.8", "8.8.4.4"),
        "cloudflare-dns.com" to listOf("1.1.1.1", "1.0.0.1"),
        "mozilla.cloudflare-dns.com" to listOf("104.16.248.249", "104.16.249.249"),
        "dns.quad9.net" to listOf("9.9.9.9", "149.112.112.112"),
        "dns.adguard-dns.com" to listOf("94.140.14.14", "94.140.15.15")
    )

    private val allDohEndpoints = listOf(
        DohEndpointConfig("Google US", VaultDnsProvider.GOOGLE_US, "https://dns.google/resolve", supportsUsEcs = true),
        DohEndpointConfig("Quad9 US", VaultDnsProvider.QUAD9_US, "https://dns.quad9.net:5053/dns-query", supportsUsEcs = false),
        DohEndpointConfig("Cloudflare", VaultDnsProvider.CLOUDFLARE, "https://cloudflare-dns.com/dns-query", supportsUsEcs = false),
        DohEndpointConfig("AdGuard", VaultDnsProvider.ADGUARD, "https://dns.adguard-dns.com/resolve", supportsUsEcs = false),
        DohEndpointConfig("CF-Mozilla", VaultDnsProvider.CLOUDFLARE, "https://mozilla.cloudflare-dns.com/dns-query", supportsUsEcs = false)
    )

    private val bootstrapDns: Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val hardcoded = bootstrapIpMap[hostname.lowercase()]
            if (!hardcoded.isNullOrEmpty()) {
                return hardcoded.mapNotNull { ip -> runCatching { InetAddress.getByName(ip) }.getOrNull() }
            }
            return Dns.SYSTEM.lookup(hostname)
        }
    }

    // Bootstrap client uses hardcoded IPs + Anti-DPI so even ISP-throttled DoH hosts connect reliably!
    private val dohBootstrapClient: OkHttpClient = OkHttpClient.Builder()
        .dns(bootstrapDns)
        .socketFactory(AntiDpiSocketFactory { _antiDpiEnabled.value })
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .build()

    val usDohDns: Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val cleanHost = hostname.trim().lowercase()
            if (isIpLiteral(cleanHost)) {
                return listOf(InetAddress.getByName(cleanHost))
            }

            val now = System.currentTimeMillis()
            dnsCache[cleanHost]?.let { entry ->
                if (now < entry.expiresAtMs && entry.addresses.isNotEmpty()) {
                    return entry.addresses
                }
            }

            val (providerName, resolved) = resolveViaUsDoh(cleanHost)
            if (resolved.isNotEmpty()) {
                dnsCache[cleanHost] = CachedDnsEntry(resolved, providerName, now + DNS_TTL_MS)
                val dpiTag = if (_antiDpiEnabled.value) " + Anti-DPI" else ""
                _lastActiveDnsLabel.value = "$providerName$dpiTag"
                return resolved
            }

            return Dns.SYSTEM.lookup(hostname)
        }
    }

    /**
     * Dedicated Private Mode OkHttpClient:
     * - Multi-provider US DoH (with US ECS subnet) via hardcoded bootstrap IPs
     * - Anti-DPI TLS ClientHello segmentation to defeat Vietnamese ISP SNI DPI without external VPN!
     * - Zero HTTP disk cache
     */
    val client: OkHttpClient = OkHttpClient.Builder()
        .dns(usDohDns)
        .socketFactory(AntiDpiSocketFactory { _antiDpiEnabled.value })
        .connectionPool(ConnectionPool(12, 3, TimeUnit.MINUTES))
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    @Volatile
    private var vaultImageLoader: ImageLoader? = null

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _selectedProvider.value = VaultDnsProvider.fromId(prefs.getString(KEY_DNS_PROVIDER, VaultDnsProvider.AUTO_US.id))
        _antiDpiEnabled.value = prefs.getBoolean(KEY_ANTI_DPI, true)
        initialized = true
    }

    fun setDnsProvider(context: Context, provider: VaultDnsProvider) {
        _selectedProvider.value = provider
        dnsCache.clear()
        client.connectionPool.evictAll()
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DNS_PROVIDER, provider.id)
            .apply()
    }

    fun setAntiDpiEnabled(context: Context, enabled: Boolean) {
        _antiDpiEnabled.value = enabled
        client.connectionPool.evictAll()
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ANTI_DPI, enabled)
            .apply()
    }

    @Synchronized
    fun getNoDiskImageLoader(context: Context): ImageLoader {
        vaultImageLoader?.let { return it }
        return ImageLoader.Builder(context.applicationContext)
            .okHttpClient(client)
            .diskCachePolicy(CachePolicy.DISABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
            .also { vaultImageLoader = it }
    }

    fun clearEphemeralMemory() {
        dnsCache.clear()
        runCatching { client.connectionPool.evictAll() }
        runCatching { vaultImageLoader?.memoryCache?.clear() }
    }

    /**
     * Live self-test resolving `www.pornhub.com` via US DoH and testing the Anti-DPI HTTPS handshake.
     */
    suspend fun runConnectionDiagnostic(): VaultNetworkDiagnostic = withContext(Dispatchers.IO) {
        val t0 = SystemClock.elapsedRealtime()
        dnsCache.remove("www.pornhub.com")
        val (providerName, addrs) = resolveViaUsDoh("www.pornhub.com")
        val ipStr = addrs.firstOrNull()?.hostAddress.orEmpty()
        if (ipStr.isBlank()) {
            return@withContext VaultNetworkDiagnostic(
                success = false,
                providerUsed = providerName,
                resolvedIp = "—",
                httpCode = 0,
                latencyMs = SystemClock.elapsedRealtime() - t0,
                message = "Không phân giải được DNS US. Hãy thử chuyển nhà cung cấp DNS khác."
            )
        }

        return@withContext runCatching {
            val req = Request.Builder()
                .url("https://www.pornhub.com/")
                .head()
                .header("User-Agent", PrivateHubExtractor.USER_AGENT)
                .build()
            client.newCall(req).execute().use { resp ->
                val elapsed = SystemClock.elapsedRealtime() - t0
                val ok = resp.code in 200..399
                VaultNetworkDiagnostic(
                    success = ok,
                    providerUsed = providerName,
                    resolvedIp = ipStr,
                    httpCode = resp.code,
                    latencyMs = elapsed,
                    message = if (ok) {
                        "Kết nối trực tiếp thành công (không cần VPN)!"
                    } else {
                        "Đã thông DNS ($ipStr), máy chủ trả HTTP ${resp.code}."
                    }
                )
            }
        }.getOrElse { err ->
            VaultNetworkDiagnostic(
                success = false,
                providerUsed = providerName,
                resolvedIp = ipStr,
                httpCode = 0,
                latencyMs = SystemClock.elapsedRealtime() - t0,
                message = "DNS ra $ipStr nhưng kết nối HTTPS bị chặn: ${err.message ?: "Reset"}"
            )
        }
    }

    private fun orderedEndpointsForSelection(selection: VaultDnsProvider): List<DohEndpointConfig> {
        if (selection == VaultDnsProvider.AUTO_US) return allDohEndpoints
        val preferred = allDohEndpoints.filter { it.provider == selection }
        val others = allDohEndpoints.filter { it.provider != selection }
        return preferred + others
    }

    private fun resolveViaUsDoh(hostname: String): Pair<String, List<InetAddress>> {
        val ordered = orderedEndpointsForSelection(_selectedProvider.value)
        for (ep in ordered) {
            val url = buildDohQueryUrl(ep.baseUrl, hostname, ep.supportsUsEcs)
            val ips = queryDohJsonUrl(url)
            if (ips.isNotEmpty()) {
                val addrs = ips.mapNotNull { ip ->
                    runCatching { InetAddress.getByName(ip) }.getOrNull()
                }
                if (addrs.isNotEmpty()) return ep.name to addrs
            }
        }
        return "System DNS" to emptyList()
    }

    fun buildDohQueryUrl(baseUrl: String, hostname: String, includeUsEcs: Boolean): String {
        val base = "$baseUrl?name=$hostname&type=A"
        return if (includeUsEcs) "$base&edns_client_subnet=$US_ECS_SUBNET" else base
    }

    private fun queryDohJsonUrl(queryUrl: String): List<String> {
        return runCatching {
            val req = Request.Builder()
                .url(queryUrl)
                .header("Accept", "application/dns-json")
                .build()
            dohBootstrapClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                parseDohAnswerIps(resp.body?.string().orEmpty())
            }
        }.getOrDefault(emptyList())
    }

    fun parseDohAnswerIps(jsonText: String): List<String> {
        if (jsonText.isBlank()) return emptyList()
        return runCatching {
            val root = JSONObject(jsonText)
            if (root.optInt("Status", -1) != 0) return emptyList()
            val answers = root.optJSONArray("Answer") ?: return emptyList()
            val ips = ArrayList<String>()
            for (i in 0 until answers.length()) {
                val ans = answers.optJSONObject(i) ?: continue
                if (ans.optInt("type", -1) == 1) {
                    val data = ans.optString("data", "").trim()
                    if (isIpv4(data)) ips.add(data)
                }
            }
            ips
        }.getOrDefault(emptyList())
    }

    private fun isIpLiteral(host: String): Boolean = isIpv4(host) || host.contains(':')

    private fun isIpv4(s: String): Boolean {
        val parts = s.split('.')
        if (parts.size != 4) return false
        return parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }
    }
}
