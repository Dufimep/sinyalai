package com.sinyalai.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.TimeUnit
import kotlin.math.abs

data class NearbyAp(
    val ssid: String,
    val rssi: Int,
    val frequency: Int,
    val channel: Int
)

data class WifiInfoData(
    val connected: Boolean,
    val ssid: String,
    val rssi: Int,
    val frequency: Int,
    val linkSpeed: Int,
    val ip: String,
    val gateway: String,
    val dns: List<String>,
    val validated: Boolean,
    val vpn: Boolean
) {
    val band: String
        get() = when {
            frequency >= 4900 -> "5 GHz"
            frequency in 2400..2500 -> "2.4 GHz"
            frequency > 0 -> "$frequency MHz"
            else -> "-"
        }

    val channel: Int get() = Net.frequencyToChannel(frequency)

    val signalLabel: String
        get() = when {
            rssi >= -50 -> "Sangat kuat"
            rssi >= -60 -> "Kuat"
            rssi >= -70 -> "Cukup"
            rssi >= -80 -> "Lemah"
            else -> "Sangat lemah"
        }

    val hasIdentity: Boolean
        get() = ssid.isNotBlank() && ssid != "<unknown ssid>"
}

data class ChannelAdvice(
    val band: String,
    val currentChannel: Int,
    val recommendedChannel: Int,
    val neighborCount: Int,
    val currentCount: Int,
    val congested: Boolean,
    val summary: String,
    val detail: String
)

object Net {

    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .build()

    fun frequencyToChannel(freq: Int): Int = when {
        freq == 2484 -> 14
        freq in 2412..2472 -> (freq - 2407) / 5
        freq in 5000..5900 -> (freq - 5000) / 5
        freq in 5955..7115 -> (freq - 5950) / 5
        else -> 0
    }

    private fun intToIp(value: Int): String {
        return "${value and 0xff}.${(value shr 8) and 0xff}.${(value shr 16) and 0xff}.${(value shr 24) and 0xff}"
    }

    private fun localIpv4(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            var fallback = ""
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                for (addr in nif.inetAddresses) {
                    val ip = addr.hostAddress ?: continue
                    if (addr is java.net.Inet4Address && !addr.isLoopbackAddress) {
                        if (nif.name.startsWith("wlan") || nif.name.startsWith("ap")) return ip
                        if (fallback.isBlank()) fallback = ip
                    }
                }
            }
            fallback
        } catch (_: Exception) {
            ""
        }
    }

    private fun routeGateway(): String {
        return try {
            val lines = java.io.File("/proc/net/route").readLines()
            for (line in lines.drop(1)) {
                val parts = line.trim().split(Regex("\\s+"))
                if (parts.size < 3) continue
                if (parts[1] == "00000000") {
                    val raw = parts[2].toLong(16)
                    return "${raw and 0xff}.${(raw shr 8) and 0xff}.${(raw shr 16) and 0xff}.${(raw shr 24) and 0xff}"
                }
            }
            ""
        } catch (_: Exception) {
            ""
        }
    }

    private fun isReachable(ip: String): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(ip, 80), 350)
            }
            true
        } catch (_: Exception) {
            try {
                Socket().use { socket -> socket.connect(InetSocketAddress(ip, 443), 350) }
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    suspend fun discoverGateway(context: Context, known: String = ""): String =
        withContext(Dispatchers.IO) {
            if (known.isNotBlank() && known != "0.0.0.0") return@withContext known
            val routed = routeGateway()
            if (routed.isNotBlank() && routed != "0.0.0.0") return@withContext routed
            val candidates = listOf(
                "192.168.0.1", "192.168.1.1", "192.168.100.1",
                "10.0.0.1", "192.168.2.1", "192.168.8.1"
            )
            candidates.firstOrNull { isReachable(it) } ?: ""
        }

    fun snapshot(context: Context): WifiInfoData {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

        var connected = false
        var validated = false
        var vpn = false
        var dns = listOf<String>()
        var gateway = ""

        try {
            val active = cm?.activeNetwork
            val caps = active?.let { cm.getNetworkCapabilities(it) }
            connected = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            vpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            val lp: LinkProperties? = active?.let { cm.getLinkProperties(it) }
            dns = lp?.dnsServers?.mapNotNull { it.hostAddress } ?: emptyList()
        } catch (_: Exception) {
        }

        val info = try {
            wifi?.connectionInfo
        } catch (_: Exception) {
            null
        }

        val ssid = info?.ssid?.trim('"') ?: ""
        val rssi = info?.rssi ?: -127
        val freq = info?.frequency ?: 0
        val linkSpeed = info?.linkSpeed ?: 0

        if (info != null && !ssid.isNullOrBlank() && ssid != "<unknown ssid>") {
            connected = true
        }

        try {
            gateway = wifi?.dhcpInfo?.let { intToIp(it.gateway) } ?: ""
        } catch (_: Exception) {
        }
        if (gateway == "0.0.0.0") gateway = ""

        val ip = localIpv4()

        return WifiInfoData(
            connected = connected,
            ssid = ssid,
            rssi = rssi,
            frequency = freq,
            linkSpeed = linkSpeed,
            ip = ip,
            gateway = gateway,
            dns = dns,
            validated = validated,
            vpn = vpn
        )
    }

    suspend fun latency(): Long = withContext(Dispatchers.IO) {
        val url = "https://speed.cloudflare.com/__down?bytes=0"
        val samples = ArrayList<Long>()
        repeat(3) {
            try {
                val start = System.nanoTime()
                val req = Request.Builder().url(url).header("Cache-Control", "no-store").build()
                http.newCall(req).execute().use { resp -> resp.body?.close() }
                samples.add((System.nanoTime() - start) / 1_000_000)
            } catch (_: Exception) {
            }
        }
        samples.minOrNull() ?: -1
    }

    suspend fun scanWifi(context: Context): List<NearbyAp> = withContext(Dispatchers.IO) {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return@withContext emptyList()
        try {
            @Suppress("DEPRECATION")
            wifi.startScan()
            kotlinx.coroutines.delay(1300)
            wifi.scanResults
                .filter { it.SSID.isNotBlank() }
                .map {
                    NearbyAp(
                        ssid = it.SSID,
                        rssi = it.level,
                        frequency = it.frequency,
                        channel = frequencyToChannel(it.frequency)
                    )
                }
                .filter { it.channel > 0 }
                .distinctBy { it.ssid + it.channel }
                .sortedByDescending { it.rssi }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun channelAdvice(
        aps: List<NearbyAp>,
        currentChannel: Int,
        band: String,
        ownSsid: String = ""
    ): ChannelAdvice {
        val is5 = band.startsWith("5")
        val candidates = if (is5) listOf(36, 40, 44, 48, 149, 153, 157, 161) else listOf(1, 6, 11)
        val others = aps.filter { it.ssid != ownSsid }

        fun score(ch: Int): Int = others.count { ap ->
            if (is5) ap.channel == ch else abs(ap.channel - ch) <= 4
        }

        val best = candidates.minByOrNull { score(it) } ?: candidates.first()
        val bestCount = score(best)
        val currentCount = if (currentChannel > 0) score(currentChannel) else 0
        val congested = currentChannel > 0 && currentCount > bestCount + 1

        val summary = when {
            currentChannel <= 0 -> "Channel $best paling sepi saat ini."
            currentChannel == best && !congested ->
                "Channel $currentChannel sudah paling sepi."
            else -> "Pindah ke channel $best lebih lega."
        }

        val detail = buildString {
            append("Channel sekarang: ")
            append(if (currentChannel > 0) currentChannel.toString() else "belum diketahui")
            append(" · ")
            append(currentCount)
            append(" jaringan lain berdekatan.\n")
            append("Rekomendasi channel $best · ")
            append(bestCount)
            append(" jaringan berdekatan.\n")
            append(if (is5) "Band 5 GHz punya banyak channel tidak tumpang tindih."
            else "Di 2.4 GHz hanya channel 1, 6, dan 11 yang tidak tumpang tindih.")
        }

        return ChannelAdvice(
            band = if (is5) "5 GHz" else "2.4 GHz",
            currentChannel = currentChannel,
            recommendedChannel = best,
            neighborCount = others.size,
            currentCount = currentCount,
            congested = congested,
            summary = summary,
            detail = detail
        )
    }

    suspend fun isInternetOk(): Boolean = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("https://www.gstatic.com/generate_204")
                .header("Cache-Control", "no-store")
                .build()
            http.newCall(req).execute().use { it.isSuccessful || it.code == 204 }
        } catch (_: Exception) {
            false
        }
    }

    fun dnsLabel(dns: List<String>): String {
        if (dns.isEmpty()) return "otomatis"
        return dns.joinToString(" · ")
    }

    fun resolveHost(host: String): String? = try {
        InetAddress.getByName(host).hostAddress
    } catch (_: Exception) {
        null
    }
}
