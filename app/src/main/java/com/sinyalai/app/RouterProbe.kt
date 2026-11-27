package com.sinyalai.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

class RouterProbe {

    data class Info(
        val url: String,
        val brand: String,
        val model: String,
        val title: String,
        val server: String,
        val reachable: Boolean,
        val needsLogin: Boolean,
        val confidence: Int,
        val hint: String
    )

    data class LoginResult(
        val ok: Boolean,
        val message: String,
        val finalUrl: String
    )

    data class RouterDevice(
        val ip: String,
        val mac: String,
        val name: String
    )

    data class Status(
        val ok: Boolean,
        val fields: Map<String, String>,
        val devices: List<RouterDevice>,
        val pageTitle: String,
        val message: String
    )

    private class MemoryCookieJar : CookieJar {
        private val store = HashMap<String, MutableMap<String, Cookie>>()

        @Synchronized
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val bucket = store.getOrPut(url.host) { HashMap() }
            cookies.forEach { bucket[it.name] = it }
        }

        @Synchronized
        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            return store[url.host]?.values?.toList() ?: emptyList()
        }
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .followRedirects(true)
        .cookieJar(MemoryCookieJar())
        .build()

    private data class Page(val url: String, val body: String, val code: Int, val server: String)

    private fun fetch(url: String): Page? {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) SinyalAI/1.0")
                .build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string() ?: ""
                Page(
                    url = response.request.url.toString(),
                    body = body.take(400_000),
                    code = response.code,
                    server = response.header("Server") ?: ""
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun probe(gateway: String): Info = withContext(Dispatchers.IO) {
        if (gateway.isBlank()) {
            return@withContext Info(
                url = "", brand = "", model = "", title = "", server = "",
                reachable = false, needsLogin = false, confidence = 0,
                hint = "Gateway belum ditemukan. Pastikan HP tersambung ke Wi-Fi rumah."
            )
        }

        val candidates = listOf(
            "http://$gateway",
            "http://$gateway:8080",
            "http://$gateway:8000"
        )

        var page: Page? = null
        for (candidate in candidates) {
            val found = fetch(candidate)
            if (found != null && (found.body.isNotBlank() || found.code in 200..499)) {
                page = found
                break
            }
        }

        if (page == null) {
            return@withContext Info(
                url = "http://$gateway", brand = "", model = "", title = "", server = "",
                reachable = false, needsLogin = false, confidence = 0,
                hint = "Halaman admin tidak merespons. Router mungkin memakai HTTPS atau port lain."
            )
        }

        val doc = Jsoup.parse(page.body, page.url)
        val title = doc.title().ifBlank { "Halaman router" }
        val lower = (page.body.take(250_000) + " " + page.server + " " + title).lowercase()
        val needsLogin = doc.select("input[type=password]").isNotEmpty()

        val detected = detectBrand(lower, title)
        val brand = detected.first
        val model = detectModel(lower + " " + title)
        val confidence = when {
            brand != "Generic" && needsLogin -> 3
            brand != "Generic" -> 2
            needsLogin -> 2
            else -> 1
        }

        Info(
            url = page.url,
            brand = brand,
            model = model,
            title = title,
            server = page.server,
            reachable = true,
            needsLogin = needsLogin,
            confidence = confidence,
            hint = hintFor(brand, needsLogin)
        )
    }

    private fun detectBrand(haystack: String, title: String): Pair<String, Int> {
        val rules = listOf(
            "zte" to listOf("zte", "f609", "f670", "f660", "zxhn"),
            "Huawei" to listOf("huawei", "hg8245", "hg8546", "hg8010", "echolife"),
            "TP-Link" to listOf("tp-link", "tplink", "archer", "tl-wr", "tl-mr"),
            "Tenda" to listOf("tenda", "ac6", "ac10", "f3"),
            "Xiaomi" to listOf("miwifi", "xiaomi", "redmi", "mi router"),
            "ASUS" to listOf("asus", "rt-ac", "rt-ax"),
            "MikroTik" to listOf("mikrotik", "routeros"),
            "FiberHome" to listOf("fiberhome", "an5506", "hg150"),
            "Nokia" to listOf("nokia", "ont"),
            "IndiHome" to listOf("indihome", "telkom"),
            "OpenWrt" to listOf("openwrt", "luci")
        )
        for ((brand, words) in rules) {
            if (words.any { haystack.contains(it) || title.lowercase().contains(it) }) return brand to 3
        }
        return "Generic" to 1
    }

    private fun detectModel(haystack: String): String {
        val patterns = listOf(
            "\\b(F609|F660|F670L?|F677V2?)\\b",
            "\\b(HG8245[A-Z0-9]*|HG8546[A-Z0-9]*|HG8010[A-Z0-9]*)\\b",
            "\\b(Archer\\s?[A-Z]?\\d{1,4}[A-Z]?)\\b",
            "\\b(TL-[A-Z]{2}\\d{1,4}[A-Z]?)\\b",
            "\\b(RT-[A-Z]{2}\\d{1,4}[A-Z]?)\\b",
            "\\b(AN5506-\\d{2})\\b",
            "\\b(AX\\d{3,4})\\b"
        )
        for (pattern in patterns) {
            val match = Regex(pattern, RegexOption.IGNORE_CASE).find(haystack)
            if (match != null) return match.value.uppercase()
        }
        return ""
    }

    private fun hintFor(brand: String, needsLogin: Boolean): String {
        if (!needsLogin) {
            return "Halaman admin terbuka tanpa login. Sebagian router hanya menampilkan status."
        }
        return when (brand) {
            "ZTE" -> "ZTE/IndiHome: biasanya username admin, password dari stiker router atau ISP. Beberapa menu dikunci ISP."
            "Huawei" -> "Huawei: username admin, password dari stiker atau ISP. Coba juga user admin bila perlu."
            "TP-Link" -> "TP-Link: password admin dibuat saat setup pertama. Kalau lupa, tekan reset di router."
            "Tenda" -> "Tenda: password admin dibuat saat setup. Username biasanya admin."
            "Xiaomi" -> "Xiaomi memakai hash password di browser. Kalau login otomatis gagal, pakai tombol Buka admin."
            "ASUS" -> "ASUS: username dan password admin dari setup awal. Coba admin/admin bila belum diubah."
            "MikroTik" -> "MikroTik: username admin tanpa password dari pabrik. Segera ganti setelah login."
            "IndiHome" -> "IndiHome: password admin ada di stiker router. Sebagian setting dikunci ISP."
            "OpenWrt" -> "OpenWrt: username root, password dari setup LuCI."
            else -> "Merek belum dikenali. Coba Masuk dengan password admin, atau Buka admin untuk login manual."
        }
    }

    suspend fun login(baseUrl: String, user: String, pass: String): LoginResult =
        withContext(Dispatchers.IO) {
            if (baseUrl.isBlank()) {
                return@withContext LoginResult(false, "Alamat router belum diketahui.", baseUrl)
            }
            val page = fetch(baseUrl)
                ?: return@withContext LoginResult(false, "Router tidak merespons.", baseUrl)

            val doc = Jsoup.parse(page.body, page.url)
            val form = doc.select("form").firstOrNull {
                it.selectFirst("input[type=password]") != null
            } ?: return@withContext LoginResult(
                false,
                "Form login tidak ditemukan di halaman ini. Pakai Buka admin.",
                page.url
            )

            val action = form.absUrl("action").ifBlank { page.url }
            val method = form.attr("method").ifBlank { "post" }.uppercase()

            val fields = ArrayList<Pair<String, String>>()
            for (input in form.select("input")) {
                val type = input.attr("type").lowercase()
                val name = input.attr("name")
                if (name.isBlank()) continue
                if (type in listOf("submit", "button", "checkbox", "radio", "file")) continue
                val value = when {
                    type == "password" -> pass
                    looksLikeUser(name) -> user
                    else -> input.attr("value")
                }
                fields.add(name to value)
            }

            if (fields.none { looksLikeUser(it.first) } && user.isNotBlank()) {
                val usernameName = form.select("input[type=text], input[type=email]")
                    .firstOrNull()?.attr("name")
                if (!usernameName.isNullOrBlank()) fields.add(usernameName to user)
            }

            val response = try {
                val builder = Request.Builder()
                    .url(action)
                    .header("Referer", page.url)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) SinyalAI/1.0")

                if (method == "GET") {
                    val httpUrl = action.toHttpUrlOrNull()
                    if (httpUrl != null) {
                        val urlBuilder = httpUrl.newBuilder()
                        fields.forEach { urlBuilder.addQueryParameter(it.first, it.second) }
                        builder.url(urlBuilder.build())
                    }
                    builder.get()
                } else {
                    val bodyBuilder = FormBody.Builder()
                    fields.forEach { bodyBuilder.add(it.first, it.second) }
                    builder.post(bodyBuilder.build())
                }

                client.newCall(builder.build()).execute()
            } catch (e: Exception) {
                return@withContext LoginResult(
                    false,
                    "Tidak bisa mengirim login: ${e.message ?: "kesalahan jaringan"}",
                    page.url
                )
            }

            val finalUrl = response.request.url.toString()
            val text = try {
                response.body?.string() ?: ""
            } catch (_: Exception) {
                ""
            } finally {
                response.close()
            }

            val after = Jsoup.parse(text, finalUrl)
            val lower = text.lowercase()
            val failed = listOf(
                "invalid password", "incorrect password", "password salah",
                "login failed", "authentication failed", "wrong password",
                "nama pengguna atau kata sandi salah"
            ).any { lower.contains(it) }
            val stillLogin = after.select("input[type=password]").isNotEmpty()
            val successMarker = listOf("logout", "log out", "keluar", "reboot", "restart")
                .any { lower.contains(it) }

            val ok = !failed && (!stillLogin || successMarker)
            val message = when {
                ok -> "Sesi router terbuka."
                failed -> "Password ditolak router. Periksa lagi atau pakai Buka admin."
                else -> "Login belum pasti berhasil. Coba Buka admin untuk memastikan."
            }

            LoginResult(ok, message, finalUrl)
        }

    private fun looksLikeUser(name: String): Boolean {
        val n = name.lowercase()
        return n.contains("user") || n.contains("login") || n.contains("account") || n.contains("name")
    }

    suspend fun status(baseUrl: String): Status = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank()) {
            return@withContext Status(false, emptyMap(), emptyList(), "", "Alamat router belum diketahui.")
        }

        val paths = listOf(
            "",
            "/status.html",
            "/status.asp",
            "/info.html",
            "/html/status.html",
            "/html/home.html",
            "/cgi-bin/luci",
            "/userRpm/StatusRpm.htm",
            "/cgi-bin/home",
            "/admin/status.asp",
            "/getpage.gch?pid=1002&nextpage=status_dev_info_t.gch"
        )

        var best: Document? = null
        var bestScore = -1
        var bestUrl = baseUrl

        for (path in paths) {
            val url = if (path.isEmpty()) baseUrl else baseUrl.trimEnd('/') + path
            val page = fetch(url) ?: continue
            if (page.body.isBlank()) continue
            if (page.body.contains("type=\"password\"") && page.body.length < 8000) continue

            val doc = Jsoup.parse(page.body, page.url)
            val text = doc.text()
            val score = listOf("channel", "dns", "wan", "ip address", "uptime", "mac", "device")
                .count { text.contains(it, true) }
            if (score > bestScore) {
                best = doc
                bestScore = score
                bestUrl = page.url
            }
        }

        if (best == null) {
            return@withContext Status(
                false, emptyMap(), emptyList(), "",
                "Status router belum bisa dibaca. Coba Buka admin untuk melihat halaman asli."
            )
        }

        val doc = best!!
        val text = doc.text()

        val fields = LinkedHashMap<String, String>()
        firstMatch(text, listOf("Channel[\\s:]*([0-9]{1,3})", "Channel Width[\\s:]*([0-9]{1,4})"))
            ?.let { fields["channel"] = it }
        firstMatch(text, listOf("DNS[^0-9]{0,30}(\\d{1,3}(?:\\.\\d{1,3}){3})"))
            ?.let { fields["dns"] = it }
        firstMatch(text, listOf("(?:WAN|Internet)\\s*IP[^0-9]{0,30}(\\d{1,3}(?:\\.\\d{1,3}){3})"))
            ?.let { fields["wan_ip"] = it }
        firstMatch(text, listOf("Uptime[^0-9]{0,10}([0-9dhms: ]{3,30})"))
            ?.let { fields["uptime"] = it.trim() }
        firstMatch(text, listOf("(?:SSID|Network Name)[:\\s]+([^\\n]{1,40})"))
            ?.let { fields["ssid"] = it.trim() }

        val devices = readDevices(text)

        Status(
            ok = true,
            fields = fields,
            devices = devices,
            pageTitle = doc.title().ifBlank { "Status router" },
            message = "Status terbaca dari $bestUrl"
        )
    }

    private fun firstMatch(text: String, patterns: List<String>): String? {
        for (pattern in patterns) {
            val match = Regex(pattern, RegexOption.IGNORE_CASE).find(text)
            if (match != null) return match.groupValues[1].trim()
        }
        return null
    }

    private fun readDevices(text: String): List<RouterDevice> {
        val lower = text.lowercase()
        val macRegex = Regex("([0-9a-f]{2}(?::[0-9a-f]{2}){5})")
        val ipRegex = Regex("(\\d{1,3}(?:\\.\\d{1,3}){3})")
        val seen = HashSet<String>()
        val out = ArrayList<RouterDevice>()

        for (match in macRegex.findAll(lower)) {
            val mac = match.value
            if (mac.startsWith("ff:ff:ff") || mac.startsWith("00:00:00")) continue
            if (!seen.add(mac)) continue

            val index = lower.indexOf(mac)
            val start = max(0, index - 140)
            val end = min(lower.length, index + 140)
            val window = lower.substring(start, end)
            val ip = ipRegex.find(window)?.value ?: ""
            out.add(RouterDevice(ip = ip, mac = mac, name = ""))
            if (out.size >= 40) break
        }
        return out
    }
}
