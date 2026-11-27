package com.sinyalai.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Aksi tulis ke router. Fokus TP-Link Archer (API LuCI/JSON).
 * Merek lain akan mendapat panduan menu, bukan aksi buta.
 */
class RouterWriter(private val prefs: Prefs) {

    data class ActionResult(
        val ok: Boolean,
        val message: String,
        val detail: String = ""
    )

    private val probe = RouterProbe()
    private var base = ""
    private var stok = ""

    private suspend fun connect(): ActionResult? {
        if (!prefs.hasSavedLogin) {
            return ActionResult(
                false,
                "Belum login ke router.",
                "Jalankan `login <password>` dulu di terminal."
            )
        }

        val login = if (base.isBlank() || stok.isBlank()) {
            probe.login(prefs.routerUrl, prefs.routerUser, prefs.routerPassword)
        } else {
            RouterProbe.LoginResult(true, "Sesi masih aktif.", prefs.routerUrl, stok, "cache")
        }
        if (!login.ok) {
            base = ""
            stok = ""
            return ActionResult(false, login.message, "Coba `login <password>` lagi atau Buka admin.")
        }

        base = probe.originOf(prefs.routerUrl.ifBlank { login.finalUrl })
        stok = login.stok.ifBlank { stok }.ifBlank { probe.extractStok(login.finalUrl) }

        if (stok.isBlank()) {
            return ActionResult(
                false,
                "Login berhasil, tapi token admin tidak ditemukan.",
                "Model ini belum mendukung aksi otomatis.\n" + guide()
            )
        }

        return null
    }

    private fun api(path: String): String {
        return "$base/cgi-bin/luci/;stok=$stok/$path"
    }

    private fun success(json: JSONObject?): Boolean {
        if (json == null) return false
        // Beberapa firmware membalas 200 dengan body kosong saat aksi berhasil.
        if (json.optBoolean("_empty", false)) return true
        if (json.has("success")) return json.optBoolean("success", false)
        if (json.has("error_code")) return json.optInt("error_code", -1) == 0
        return false
    }

    suspend fun setChannel(channel: Int): ActionResult = withContext(Dispatchers.IO) {
        if (channel !in 1..13 && channel !in 36..165) {
            return@withContext ActionResult(false, "Channel $channel tidak valid.", "2.4 GHz: 1-13 · 5 GHz: 36-165.")
        }

        val error = connect()
        if (error != null) return@withContext error

        val backup = backupInternal()
        val band = if (channel >= 36) "5g" else "2g"
        val url = api("admin/wireless?form=wireless_$band")

        val payloads = listOf(
            JSONObject().put("method", "do")
                .put("wireless", JSONObject().put("channel", channel.toString())),
            JSONObject().put("method", "do")
                .put("wireless", JSONObject().put("channel", channel)),
            JSONObject().put("method", "set")
                .put("wireless", JSONObject().put("channel", channel.toString()))
        )

        for (payload in payloads) {
            if (success(probe.apiPost(url, payload))) {
                return@withContext ActionResult(
                    true,
                    "Channel $band diubah ke $channel.",
                    summary(backup) + "\nTes kecepatan lagi untuk membandingkan."
                )
            }
        }

        ActionResult(
            false,
            "Router menolak perubahan channel.",
            guide()
        )
    }

    suspend fun setDns(primary: String, secondary: String): ActionResult = withContext(Dispatchers.IO) {
        if (!validIp(primary)) {
            return@withContext ActionResult(false, "DNS utama tidak valid.", "Contoh: 1.1.1.1 atau 94.140.14.14")
        }
        if (secondary.isNotBlank() && !validIp(secondary)) {
            return@withContext ActionResult(false, "DNS kedua tidak valid.", "Kosongkan atau isi IP lain.")
        }

        val error = connect()
        if (error != null) return@withContext error

        val backup = backupInternal()
        val dns2 = secondary.ifBlank { "0.0.0.0" }
        val url = api("admin/network?form=wan")

        val payloads = listOf(
            JSONObject().put("method", "do")
                .put("network", JSONObject().put("wan", JSONObject().put("dns1", primary).put("dns2", dns2))),
            JSONObject().put("method", "set")
                .put("network", JSONObject().put("wan", JSONObject().put("dns1", primary).put("dns2", dns2))),
            JSONObject().put("method", "do")
                .put("network", JSONObject().put("wan", JSONObject().put("dns_1", primary).put("dns_2", dns2)))
        )

        for (payload in payloads) {
            if (success(probe.apiPost(url, payload))) {
                return@withContext ActionResult(
                    true,
                    "DNS diubah ke $primary${if (secondary.isNotBlank()) " · $secondary" else ""}.",
                    summary(backup)
                )
            }
        }

        ActionResult(false, "Router menolak perubahan DNS.", guide())
    }

    suspend fun reboot(): ActionResult = withContext(Dispatchers.IO) {
        val error = connect()
        if (error != null) return@withContext error

        val url = api("admin/system?form=reboot")
        val payloads = listOf(
            JSONObject().put("method", "do")
                .put("system", JSONObject().put("reboot", JSONObject.NULL)),
            JSONObject().put("method", "do")
                .put("system", JSONObject().put("reboot", "1"))
        )

        for (payload in payloads) {
            val response = probe.apiPost(url, payload)
            if (success(response) || response == null) {
                return@withContext ActionResult(
                    true,
                    "Perintah restart dikirim.",
                    "Router akan putus sebentar. Tunggu 60 detik lalu sambungkan ulang Wi-Fi."
                )
            }
        }

        ActionResult(false, "Router menolak perintah restart.", guide())
    }

    suspend fun changeWifiPassword(newPass: String): ActionResult = withContext(Dispatchers.IO) {
        if (newPass.length < 8) {
            return@withContext ActionResult(false, "Password terlalu pendek.", "Minimal 8 karakter (WPA2).")
        }

        val error = connect()
        if (error != null) return@withContext error

        val w2 = probe.apiGet(api("admin/wireless?form=wireless_2g"))
        val old = nested(w2, "wireless", "wpa_psk").ifBlank { nested(w2, "wireless", "psk") }
        if (old.isNotBlank() && !old.contains("*")) {
            prefs.wifiPskBackup = old
        }

        var changed = 0
        val failedBands = ArrayList<String>()

        for (band in listOf("2g", "5g")) {
            val url = api("admin/wireless?form=wireless_$band")
            var bandOk = false

            val payloads = listOf(
                JSONObject().put("method", "do")
                    .put("wireless", JSONObject().put("wpa_psk", newPass)),
                JSONObject().put("method", "do")
                    .put("wireless", JSONObject().put("psk", newPass))
            )

            for (payload in payloads) {
                if (success(probe.apiPost(url, payload))) {
                    bandOk = true
                    break
                }
            }

            if (bandOk) changed++ else failedBands.add(band)
        }

        if (changed > 0) {
            ActionResult(
                true,
                "Password Wi-Fi diganti.",
                "Semua perangkat harus reconnect dengan password baru.\n" +
                    if (prefs.wifiPskBackup.isNotBlank()) {
                        "Rollback: `rollback password`."
                    } else {
                        "PSK lama tidak terbaca, jadi rollback password tidak tersedia."
                    } +
                    if (failedBands.isNotEmpty()) "\nBand gagal: ${failedBands.joinToString(", ")}" else ""
            )
        } else {
            ActionResult(false, "Router menolak perubahan password.", guide())
        }
    }

    suspend fun backup(): ActionResult = withContext(Dispatchers.IO) {
        val error = connect()
        if (error != null) return@withContext error

        val data = backupInternal()
            ?: return@withContext ActionResult(
                false,
                "Tidak bisa membaca konfigurasi router.",
                "Model ini mungkin memakai format berbeda. " + guide()
            )

        ActionResult(true, "Backup tersimpan.", summary(data))
    }

    suspend fun rollback(): ActionResult = withContext(Dispatchers.IO) {
        val raw = prefs.routerBackup
        if (raw.isBlank()) {
            return@withContext ActionResult(false, "Belum ada backup.", "Jalankan `backup` sebelum mengubah setting.")
        }

        val data = try {
            JSONObject(raw)
        } catch (_: Exception) {
            return@withContext ActionResult(false, "Data backup rusak.", "Jalankan `backup` lagi.")
        }

        val error = connect()
        if (error != null) return@withContext error

        var applied = 0
        val notes = ArrayList<String>()

        val c2 = data.optString("channel2g")
        if (c2.all { it.isDigit() } && c2.isNotBlank() && applyChannel(c2.toInt())) {
            applied++
            notes.add("channel 2.4 → $c2")
        }

        val c5 = data.optString("channel5g")
        if (c5.all { it.isDigit() } && c5.isNotBlank() && applyChannel(c5.toInt())) {
            applied++
            notes.add("channel 5 → $c5")
        }

        val d1 = data.optString("dns1")
        val d2 = data.optString("dns2")
        if (validIp(d1) && applyDns(d1, d2)) {
            applied++
            notes.add("DNS → $d1")
        }

        if (applied > 0) {
            ActionResult(true, "Rollback diterapkan.", notes.joinToString(" · "))
        } else {
            ActionResult(false, "Rollback tidak bisa diterapkan.", guide())
        }
    }

    suspend fun rollbackPassword(): ActionResult = withContext(Dispatchers.IO) {
        val old = prefs.wifiPskBackup
        if (old.isBlank()) {
            return@withContext ActionResult(false, "Tidak ada password lama tersimpan.", "Rollback password tidak tersedia.")
        }

        val error = connect()
        if (error != null) return@withContext error

        var changed = 0
        for (band in listOf("2g", "5g")) {
            val url = api("admin/wireless?form=wireless_$band")
            val payload = JSONObject().put("method", "do")
                .put("wireless", JSONObject().put("wpa_psk", old))
            if (success(probe.apiPost(url, payload))) changed++
        }

        if (changed > 0) {
            ActionResult(true, "Password Wi-Fi dikembalikan.", "Reconnect dengan password lama.")
        } else {
            ActionResult(false, "Rollback password gagal.", guide())
        }
    }

    private suspend fun applyChannel(channel: Int): Boolean {
        val band = if (channel >= 36) "5g" else "2g"
        val url = api("admin/wireless?form=wireless_$band")
        val payload = JSONObject().put("method", "do")
            .put("wireless", JSONObject().put("channel", channel.toString()))
        return success(probe.apiPost(url, payload))
    }

    private suspend fun applyDns(primary: String, secondary: String): Boolean {
        val url = api("admin/network?form=wan")
        val payload = JSONObject().put("method", "do")
            .put(
                "network",
                JSONObject().put(
                    "wan",
                    JSONObject().put("dns1", primary)
                        .put("dns2", secondary.ifBlank { "0.0.0.0" })
                )
            )
        return success(probe.apiPost(url, payload))
    }

    private suspend fun backupInternal(): JSONObject? {
        val w2 = probe.apiGet(api("admin/wireless?form=wireless_2g"))
        val w5 = probe.apiGet(api("admin/wireless?form=wireless_5g"))
        val wan = probe.apiGet(api("admin/network?form=wan"))

        val data = JSONObject()
            .put("at", System.currentTimeMillis())
            .put("channel2g", nested(w2, "wireless", "channel"))
            .put("channel5g", nested(w5, "wireless", "channel"))
            .put("dns1", nested(wan, "network", "wan", "dns1"))
            .put("dns2", nested(wan, "network", "wan", "dns2"))

        val hasValue = data.optString("channel2g").isNotBlank() ||
            data.optString("channel5g").isNotBlank() ||
            data.optString("dns1").isNotBlank()

        if (!hasValue) return null

        prefs.routerBackup = data.toString()
        return data
    }

    private fun nested(json: JSONObject?, vararg path: String): String {
        if (json == null) return ""

        // Sebagian firmware membungkus hasil GET dalam { "data": { ... } }.
        val candidates = listOf(
            listOf("data") + path.toList(),
            path.toList()
        )

        for (candidate in candidates) {
            var current: JSONObject = json
            var found = true
            for ((index, key) in candidate.withIndex()) {
                if (index == candidate.lastIndex) {
                    val value = current.opt(key)
                    if (value == null || value == JSONObject.NULL) {
                        found = false
                    } else {
                        return value.toString()
                    }
                } else {
                    val next = current.optJSONObject(key)
                    if (next == null) {
                        found = false
                        break
                    }
                    current = next
                }
            }
            if (found) return ""
        }
        return ""
    }

    private fun summary(data: JSONObject?): String {
        if (data == null) return "Backup tidak tersedia."
        val c2 = data.optString("channel2g").ifBlank { "-" }
        val c5 = data.optString("channel5g").ifBlank { "-" }
        val dns = data.optString("dns1").ifBlank { "-" }
        return "Backup: channel 2.4=$c2 · channel 5=$c5 · DNS=$dns"
    }

    private fun validIp(value: String): Boolean {
        return Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(value) &&
            value.split(".").all { it.toIntOrNull() in 0..255 }
    }

    fun guide(): String {
        val brand = prefs.routerBrand.ifBlank { "router" }
        return when {
            brand.contains("TP-Link", true) ->
                "Buka admin → Advanced → Wireless → Wireless Settings (channel), atau Network → Internet (DNS)."
            brand.contains("ZTE", true) ->
                "Buka admin → Network → WLAN → Channel/DNS. Beberapa menu IndiHome dikunci ISP."
            brand.contains("Huawei", true) ->
                "Buka admin → WLAN → Basic Network Settings → Channel; DNS di WAN."
            else ->
                "Buka admin → Wireless/WLAN untuk channel, Network/WAN untuk DNS. " +
                    "Aksi otomatis saat ini hanya untuk TP-Link Archer."
        }
    }
}
