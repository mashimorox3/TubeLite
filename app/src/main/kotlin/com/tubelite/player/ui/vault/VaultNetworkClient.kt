package com.tubelite.player.ui.vault

import android.content.Context
import coil.ImageLoader
import coil.request.CachePolicy
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Private-mode dedicated HTTP & Image client powered by encrypted US DNS-over-HTTPS
 * (Cloudflare 1.1.1.1 / 1.0.0.1 and Google 8.8.8.8) connecting directly by IP so ISP DNS
 * blocks are bypassed automatically upon entering Private Mode — with ZERO VPN required
 * and ZERO disk caching of images or media!
 */
object VaultNetworkClient {

    private data class CachedDnsEntry(
        val addresses: List<InetAddress>,
        val expiresAtMs: Long
    )

    private val dnsCache = ConcurrentHashMap<String, CachedDnsEntry>()
    private const val DNS_TTL_MS = 10L * 60L * 1000L

    // Bootstrap client used solely to query 1.1.1.1 / 8.8.8.8 DoH JSON endpoints directly by numeric IP
    private val dohBootstrapClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .build()

    private val dohEndpoints = listOf(
        "https://1.1.1.1/dns-query",
        "https://1.0.0.1/dns-query",
        "https://8.8.8.8/resolve"
    )

    val usDohDns: Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val cleanHost = hostname.trim().lowercase()
            // Numeric IPs resolve directly without DoH
            if (isIpLiteral(cleanHost)) {
                return listOf(InetAddress.getByName(cleanHost))
            }

            val now = System.currentTimeMillis()
            dnsCache[cleanHost]?.let { entry ->
                if (now < entry.expiresAtMs && entry.addresses.isNotEmpty()) {
                    return entry.addresses
                }
            }

            val resolved = resolveViaUsDoh(cleanHost)
            if (resolved.isNotEmpty()) {
                dnsCache[cleanHost] = CachedDnsEntry(resolved, now + DNS_TTL_MS)
                return resolved
            }

            // Fallback to system DNS only if all DoH endpoints are unreachable
            return Dns.SYSTEM.lookup(hostname)
        }
    }

    /**
     * Dedicated OkHttpClient for Private Mode:
     * - Automatically resolves all domains via encrypted US DoH (1.1.1.1 / 8.8.8.8)
     * - Zero HTTP disk cache
     */
    val client: OkHttpClient = OkHttpClient.Builder()
        .dns(usDohDns)
        .connectionPool(ConnectionPool(12, 3, TimeUnit.MINUTES))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    @Volatile
    private var vaultImageLoader: ImageLoader? = null

    /**
     * Private Coil ImageLoader using US DoH OkHttpClient with disk caching strictly DISABLED
     * so ZERO private thumbnails are ever written to device storage!
     */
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
        runCatching { vaultImageLoader?.memoryCache?.clear() }
    }

    private fun resolveViaUsDoh(hostname: String): List<InetAddress> {
        for (baseUrl in dohEndpoints) {
            val ips = queryDohJsonEndpoint(baseUrl, hostname)
            if (ips.isNotEmpty()) {
                val addrs = ips.mapNotNull { ip ->
                    runCatching { InetAddress.getByName(ip) }.getOrNull()
                }
                if (addrs.isNotEmpty()) return addrs
            }
        }
        return emptyList()
    }

    private fun queryDohJsonEndpoint(baseUrl: String, hostname: String): List<String> {
        return runCatching {
            val req = Request.Builder()
                .url("$baseUrl?name=$hostname&type=A")
                .header("Accept", "application/dns-json")
                .build()
            dohBootstrapClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val body = resp.body?.string().orEmpty()
                parseDohAnswerIps(body)
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Parses RFC 8484 / Cloudflare & Google JSON DNS answers (type 1 = IPv4 A record).
     */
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
