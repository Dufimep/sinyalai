package com.sinyalai.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

object Tools {

    private val probe = RouterProbe()

    fun definitions(): JSONArray {
        val arr = JSONArray()
        arr.put(
            tool(
                "get_network_status",
                "Baca kondisi Wi-Fi HP saat ini: band, channel, kekuatan sinyal, gateway, DNS, latensi, dan status internet. Tidak mengubah apa pun.",
                JSONObject()
            )
        )
        arr.put(
            tool(
                "scan_wifi",
                "Pindai Wi-Fi sekitar dan rekomendasikan channel 2.4 GHz atau 5 GHz yang paling sepi. Butuh izin lokasi.",
                JSONObject()
            )
        )
        arr.put(
            tool(
                "speed_test",
                "Jalankan tes kecepatan internet (unduh, unggah, ping) dari HP. Membutuhkan waktu sekitar 10-20 detik.",
                JSONObject()
            )
        )
        arr.put(
            tool(
                "get_router_status",
                "Baca status router memakai kredensial tersimpan: channel, DNS, WAN IP, uptime, dan jumlah perangkat. Tidak mengubah setting.",
                JSONObject()
            )
        )
        arr.put(
            tool(
                "list_devices",
                "Baca daftar perangkat yang terhubung ke router. MAC disamarkan untuk privasi.",
                JSONObject()
            )
        )
        return arr
    }

    private fun tool(name: String, description: String, properties: JSONObject): JSONObject {
        val parameters = JSONObject()
            .put("type", "object")
            .put("properties", properties)
        val function = JSONObject()
            .put("name", name)
            .put("description", description)
            .put("parameters", parameters)
        return JSONObject().put("type", "function").put("function", function)
    }

    suspend fun execute(context: Context, name: String, args: JSONObject): String =
        withContext(Dispatchers.IO) {
            try {
                when (name) {
                    "get_network_status" -> networkStatus(context).toString()
                    "scan_wifi" -> scanWifi(context).toString()
                    "speed_test" -> speedTest(context).toString()
                    "get_router_status" -> routerStatus(context).toString()
                    "list_devices" -> listDevices(context).toString()
                    else -> JSONObject().put("error", "Tool tidak dikenal: $name").toString()
                }
            } catch (e: Exception) {
                JSONObject().put("error", e.message ?: "gagal menjalankan tool").toString()
            }
        }

    private suspend fun networkStatus(context: Context): JSONObject {
        val wifi = Net.snapshot(context)
        val latency = Net.latency()
        val internet = Net.isInternetOk()

        return JSONObject()
            .put("connected", wifi.connected)
            .put("band", wifi.band)
            .put("channel", wifi.channel)
            .put("rssi_dbm", wifi.rssi)
            .put("signal", wifi.signalLabel)
            .put("link_speed_mbps", wifi.linkSpeed)
            .put("gateway", wifi.gateway)
            .put("dns", JSONArray(wifi.dns))
            .put("latency_ms", latency)
            .put("internet", internet)
            .put("vpn_active", wifi.vpn)
    }

    private suspend fun scanWifi(context: Context): JSONObject {
        val wifi = Net.snapshot(context)
        val aps = Net.scanWifi(context)
        val advice = Net.channelAdvice(aps, wifi.channel, wifi.band, wifi.ssid)

        return JSONObject()
            .put("scan_ok", aps.isNotEmpty())
            .put("networks_found", aps.size)
            .put("band", advice.band)
            .put("current_channel", advice.currentChannel)
            .put("recommended_channel", advice.recommendedChannel)
            .put("neighbors_near_current", advice.currentCount)
            .put("neighbors_near_recommended", advice.neighborCount)
            .put("congested", advice.congested)
            .put("summary", advice.summary)
            .put("detail", advice.detail)
    }

    private suspend fun speedTest(context: Context): JSONObject {
        val prefs = Prefs(context)
        val result = SpeedTest().run()
        prefs.saveSpeed(result)

        return JSONObject()
            .put("download_mbps", result.downMbps)
            .put("upload_mbps", result.upMbps)
            .put("ping_ms", result.pingMs)
            .put("jitter_ms", result.jitterMs)
            .put("previous_download_mbps", prefs.lastBeforeDown)
            .put("note", "Tes dari HP; hasil bisa dibatasi kemampuan Wi-Fi HP.")
    }

    private suspend fun routerStatus(context: Context): JSONObject {
        val prefs = Prefs(context)
        if (!prefs.hasSavedLogin) {
            return JSONObject()
                .put("ok", false)
                .put("error", "Login router belum disimpan. Minta pengguna masuk ke router dulu di dashboard.")
        }

        val login = probe.login(prefs.routerUrl, prefs.routerUser, prefs.routerPassword)
        if (!login.ok) {
            return JSONObject()
                .put("ok", false)
                .put("error", login.message)
                .put("hint", "Coba tombol Buka admin untuk login manual.")
        }

        val status = probe.status(prefs.routerUrl)
        if (!status.ok) {
            return JSONObject()
                .put("ok", false)
                .put("error", status.message)
        }

        val fields = JSONObject()
        status.fields.forEach { (key, value) -> fields.put(key, value) }

        return JSONObject()
            .put("ok", true)
            .put("brand", prefs.routerBrand)
            .put("fields", fields)
            .put("device_count", status.devices.size)
            .put("page", status.pageTitle)
    }

    private suspend fun listDevices(context: Context): JSONObject {
        val prefs = Prefs(context)
        if (!prefs.hasSavedLogin) {
            return JSONObject()
                .put("ok", false)
                .put("error", "Login router belum disimpan.")
        }

        val login = probe.login(prefs.routerUrl, prefs.routerUser, prefs.routerPassword)
        if (!login.ok) {
            return JSONObject().put("ok", false).put("error", login.message)
        }

        val status = probe.status(prefs.routerUrl)
        val devices = JSONArray()
        status.devices.forEach { device ->
            devices.put(
                JSONObject()
                    .put("ip", device.ip)
                    .put("mac", maskMac(device.mac))
                    .put("name", device.name)
            )
        }

        return JSONObject()
            .put("ok", status.ok)
            .put("count", status.devices.size)
            .put("devices", devices)
            .put("note", "MAC disamarkan; data ini hanya untuk analisis.")
    }

    private fun maskMac(mac: String): String {
        val parts = mac.split(":")
        if (parts.size != 6) return "xx:xx:xx:xx:xx:xx"
        return parts.take(3).joinToString(":") + ":xx:xx:xx"
    }
}
