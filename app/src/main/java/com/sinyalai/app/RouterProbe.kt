package com.sinyalai.app

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Credentials
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.RSAPublicKeySpec
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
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
        val hint: String,
        val passwordOnly: Boolean = false
    )

    data class LoginResult(
        val ok: Boolean,
        val message: String,
        val finalUrl: String,
        val stok: String = "",
        val method: String = "",
        val trace: String = ""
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

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    @Volatile
    private var basicAuth: String? = null

    private val client = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(true)
        .cookieJar(MemoryCookieJar())
        .addInterceptor { chain ->
            val auth = basicAuth
            val request = if (auth.isNullOrBlank()) {
                chain.request()
            } else {
                chain.request().newBuilder()
                    .header("Authorization", auth)
                    .build()
            }
            chain.proceed(request)
        }
        .build()

    private data class Page(val url: String, val body: String, val code: Int, val server: String)

    private fun fetch(url: String): Page? {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) SinyalAI/1.1")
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

    suspend fun reachable(url: String): Boolean = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext false
        fetch(url) != null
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
        val passwordInputs = doc.select("input[type=password]")
        val needsLogin = passwordInputs.isNotEmpty()
        val hasUserField = doc.select("input").any {
            it.attr("type").lowercase() in listOf("text", "email") && looksLikeUser(it.attr("name"))
        }
        val passwordOnly = needsLogin && !hasUserField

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
            hint = hintFor(brand, needsLogin, passwordOnly),
            passwordOnly = passwordOnly
        )
    }

    private fun detectBrand(haystack: String, title: String): Pair<String, Int> {
        val rules = listOf(
            "ZTE" to listOf("zte", "f609", "f670", "f660", "zxhn"),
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

    private fun hintFor(brand: String, needsLogin: Boolean, passwordOnly: Boolean): String {
        if (!needsLogin) {
            return "Halaman admin terbuka tanpa login. Sebagian router hanya menampilkan status."
        }
        if (passwordOnly) {
            return "Router ini hanya meminta password. Isi password admin saja — username tidak diperlukan."
        }
        return when (brand) {
            "ZTE" -> "ZTE/IndiHome: biasanya username admin, password dari stiker router atau ISP. Beberapa menu dikunci ISP."
            "Huawei" -> "Huawei: username admin, password dari stiker atau ISP. Coba juga user admin bila perlu."
            "TP-Link" -> "TP-Link: password admin dibuat saat setup pertama. Model baru hanya meminta password."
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

            val trace = StringBuilder()
            fun note(line: String) {
                trace.append(line).append('\n')
            }

            var page = fetch(baseUrl)
            if (page == null) {
                note("Halaman admin tidak bisa dibuka.")
                val tp = tpLinkLogin(originOf(baseUrl), user, pass, trace)
                if (tp.ok) return@withContext tp.copy(trace = trace.toString())
                return@withContext LoginResult(
                    false,
                    "Router tidak merespons halaman admin. Coba Buka admin.",
                    baseUrl,
                    trace = trace.toString()
                )
            }

            // Sebagian firmware Archer lama memakai HTTP Basic auth, bukan form.
            if (page.code == 401) {
                note("Router meminta HTTP Basic auth. Mencoba kredensial…")
                basicAuth = Credentials.basic(user.ifBlank { "admin" }, pass)
                val retry = fetch(baseUrl)
                if (retry != null && retry.code != 401) {
                    page = retry
                    note("Basic auth diterima (HTTP ${retry.code}).")
                } else {
                    basicAuth = null
                    note("Basic auth ditolak router.")
                }
            }

            note("HTTP ${page.code} · ${page.url} · server=${page.server.ifBlank { "-" }}")
            val doc = Jsoup.parse(page.body, page.url)
            note("Judul: ${doc.title().ifBlank { "(tanpa judul)" }}")

            if (basicAuth != null && page.code in 200..299 &&
                doc.select("input[type=password]").isEmpty() && page.body.length > 80
            ) {
                note("Halaman admin terbuka lewat Basic auth.")
                return@withContext LoginResult(
                    true,
                    "Sesi router terbuka (Basic auth).",
                    page.url,
                    extractStok(page.url),
                    "basic",
                    trace.toString()
                )
            }

            val form = doc.select("form").firstOrNull {
                it.selectFirst("input[type=password]") != null
            }
            note("Form password: ${if (form == null) "tidak ada" else "ada"}")

            val pageLower = (page.body.take(200_000) + " " + page.url + " " + page.server).lowercase()
            val looksTpLink = pageLower.contains("tp-link") || pageLower.contains("tplink") ||
                pageLower.contains("archer") || pageLower.contains("cgi-bin/luci") ||
                page.url.contains("/webpages/")

            // Archer sering menampilkan form kosong/JS. Coba endpoint Archer dulu
            // agar tidak membuang percobaan login ke form yang tidak dipakai.
            if (looksTpLink) {
                note("Halaman terlihat TP-Link/Archer. Mencoba endpoint Archer…")
                val tp = tpLinkLogin(originOf(page.url), user, pass, trace)
                if (tp.ok) return@withContext tp.copy(trace = trace.toString())
                note("Endpoint Archer: ${tp.message}")
            }

            if (form != null) {
                val first = submitForm(form, page, user, pass)
                note("Form login: ${first.message}")
                if (first.ok) return@withContext first.copy(trace = trace.toString())

                val encoded = Base64.encodeToString(pass.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                val second = submitForm(form, page, user, encoded)
                note("Form login (base64): ${second.message}")
                if (second.ok) return@withContext second.copy(trace = trace.toString())
            }

            if (!looksTpLink) {
                note("Mencoba endpoint TP-Link Archer…")
                val tp = tpLinkLogin(originOf(page.url), user, pass, trace)
                if (tp.ok) return@withContext tp.copy(trace = trace.toString())

                LoginResult(
                    false,
                    "Login otomatis belum berhasil.\n" + tp.message +
                        "\nCoba tombol Buka admin untuk login manual.",
                    page.url,
                    trace = trace.toString()
                )
            } else {
                LoginResult(
                    false,
                    "Login otomatis belum berhasil.\nCoba tombol Buka admin untuk login manual.",
                    page.url,
                    trace = trace.toString()
                )
            }
        }

    private data class RsaKey(val n: String, val e: String, val source: String)
    private data class RsaAuth(val seq: Long, val n: String, val e: String)

    /**
     * Login TP-Link Archer. Firmware baru memakai RSA 2048 + form sederhana,
     * firmware klasik memakai RSA 1024 + AES/signature.
     */
    private fun tpLinkLogin(
        origin: String,
        user: String,
        pass: String,
        trace: StringBuilder
    ): LoginResult {
        val keys = fetchKey(origin, "form=keys", trace)

        if (keys != null && keys.n.length >= 512) {
            trace.append("Terdeteksi firmware TP-Link baru (RSA 2048).\n")
            return tpLinkV11Login(origin, pass, keys, trace)
        }

        if (keys != null && keys.n.length == 256) {
            val auth = fetchAuth(origin, trace)
            if (auth != null) {
                trace.append("Terdeteksi firmware TP-Link klasik (AES + signature).\n")
                val pkcs = tpLinkClassicLogin(origin, user, pass, keys, auth, noPadding = false, trace)
                if (pkcs.ok) return pkcs
                return tpLinkClassicLogin(origin, user, pass, keys, auth, noPadding = true, trace)
            }
        }

        val key = keys ?: fetchKey(origin, "form=login", trace)
        if (key != null) {
            trace.append("Mencoba login RSA sederhana…\n")
            val rawFirst = key.source == "login"
            val first = tpLinkRsaLogin(origin, pass, key, pkcs1 = !rawFirst, trace)
            if (first.ok) return first
            return tpLinkRsaLogin(origin, pass, key, pkcs1 = rawFirst, trace)
        }

        trace.append("Mencoba login JSON/form sederhana…\n")
        val json = tpLinkJsonLogin(origin, user, pass)
        trace.append("JSON base64: ${json.message}\n")
        if (json.ok) return json

        val form = tpLinkFormLogin(origin, user, pass)
        trace.append("Form base64: ${form.message}\n")
        if (form.ok) return form

        return LoginResult(false, "Endpoint TP-Link tidak menerima password.", origin)
    }

    private fun fetchKey(origin: String, form: String, trace: StringBuilder): RsaKey? {
        val base = "$origin/cgi-bin/luci/;stok=/login?$form"
        val attempts = listOf(
            "$base&operation=read" to "",
            base to "operation=read",
            base to "{\"operation\":\"read\"}"
        )

        for ((url, body) in attempts) {
            val json = postRaw(url, body, body.startsWith("{")) ?: getJson(url) ?: continue
            val data = json.optJSONObject("data") ?: json.optJSONObject("result") ?: json
            val array = data.optJSONArray("password") ?: continue
            if (array.length() < 2) continue

            val n = array.optString(0)
            val e = array.optString(1)
            if (n.isNotBlank() && e.isNotBlank()) {
                val source = if (form == "form=keys") "keys" else "login"
                trace.append("Kunci RSA password: $source (${n.length} hex)\n")
                return RsaKey(n, e, source)
            }
        }
        return null
    }

    private fun fetchAuth(origin: String, trace: StringBuilder): RsaAuth? {
        val base = "$origin/cgi-bin/luci/;stok=/login?form=auth"
        val attempts = listOf(
            "$base&operation=read" to "",
            base to "operation=read",
            base to "{\"operation\":\"read\"}"
        )

        for ((url, body) in attempts) {
            val json = postRaw(url, body, body.startsWith("{")) ?: getJson(url) ?: continue
            val data = json.optJSONObject("data") ?: json.optJSONObject("result") ?: continue
            val array = data.optJSONArray("key") ?: continue
            val seq = data.optString("seq", "")
            if (array.length() >= 2 && seq.isNotBlank()) {
                trace.append("Kunci signature + seq: ada\n")
                return RsaAuth(seq.toLongOrNull() ?: 0L, array.optString(0), array.optString(1))
            }
        }
        trace.append("Kunci signature: tidak tersedia\n")
        return null
    }

    private fun tpLinkV11Login(
        origin: String,
        pass: String,
        key: RsaKey,
        trace: StringBuilder
    ): LoginResult {
        val password = rsaEncryptPkcs1(pass, key.n, key.e)
        val bodies = listOf(
            "operation=login&password=$password",
            "operation=login&password=$password&confirm=true"
        )

        for (body in bodies) {
            val json = postRaw("$origin/cgi-bin/luci/;stok=/login?form=login", body) ?: continue
            val stok = stokOf(json)
            if (stok.isNotBlank() || json.optBoolean("success", false)) {
                return LoginResult(true, "Sesi TP-Link terbuka.", origin, stok, "tplink-v11")
            }
            trace.append("V1_11: ${errorOf(json)}\n")
        }

        return LoginResult(false, "Login TP-Link V1_11 gagal.", origin)
    }

    private fun tpLinkRsaLogin(
        origin: String,
        pass: String,
        key: RsaKey,
        pkcs1: Boolean,
        trace: StringBuilder
    ): LoginResult {
        val password = if (pkcs1) {
            rsaEncryptPkcs1(pass, key.n, key.e)
        } else {
            rsaEncryptRaw(pass, key.n, key.e)
        }

        val bodies = listOf(
            "operation=login&password=$password",
            "operation=login&password=$password&confirm=true"
        )

        for (body in bodies) {
            val json = postRaw("$origin/cgi-bin/luci/;stok=/login?form=login", body) ?: continue
            val stok = stokOf(json)
            if (stok.isNotBlank() || json.optBoolean("success", false)) {
                return LoginResult(
                    true,
                    "Sesi TP-Link terbuka.",
                    origin,
                    stok,
                    if (pkcs1) "tplink-rsa" else "tplink-rsa-raw"
                )
            }
            trace.append("RSA ${if (pkcs1) "PKCS1" else "raw"}: ${errorOf(json)}\n")
        }

        return LoginResult(false, "Login RSA TP-Link gagal.", origin)
    }

    private fun tpLinkClassicLogin(
        origin: String,
        user: String,
        pass: String,
        pwdKey: RsaKey,
        auth: RsaAuth,
        noPadding: Boolean,
        trace: StringBuilder
    ): LoginResult {
        val aesKey = randomHex(8)
        val aesIv = randomHex(8)
        val encryptedPassword = rsaEncryptPkcs1(pass, pwdKey.n, pwdKey.e)
        val plain = "operation=login&password=$encryptedPassword&confirm=true"
        val data = aesEncrypt(plain, aesKey, aesIv)
            ?: return LoginResult(false, "Enkripsi AES gagal.", origin)

        val hash = md5Hex(user + pass)
        val signData = "k=$aesKey&i=$aesIv&h=$hash&s=${auth.seq + data.length}"
        val sign = rsaSign(signData, auth.n, auth.e, pkcs1 = !noPadding)
        if (sign.isBlank()) {
            return LoginResult(false, "Signature RSA gagal.", origin)
        }

        val body = FormBody.Builder()
            .add("sign", sign)
            .add("data", data)
            .build()

        val request = Request.Builder()
            .url("$origin/cgi-bin/luci/;stok=/login?form=login")
            .header("Referer", "$origin/webpages/index.html")
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("X-Requested-With", "XMLHttpRequest")
            .post(body)
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                val text = response.body?.string() ?: ""
                val json = try {
                    JSONObject(text.trim())
                } catch (_: Exception) {
                    null
                }

                if (json == null) {
                    trace.append("Signed ${if (noPadding) "raw" else "PKCS1"}: respons bukan JSON\n")
                    return LoginResult(false, "Respons TP-Link tidak dikenali.", origin)
                }

                val payload = decodeSignedPayload(json, aesKey, aesIv)
                val stok = payload?.let { stokOf(it) } ?: stokOf(json)
                val success = stok.isNotBlank() ||
                    json.optBoolean("success", false) ||
                    payload?.optBoolean("success", false) == true

                if (success) {
                    LoginResult(
                        true,
                        "Sesi TP-Link terbuka.",
                        response.request.url.toString(),
                        stok,
                        "tplink-classic"
                    )
                } else {
                    trace.append(
                        "Signed ${if (noPadding) "raw" else "PKCS1"}: ${errorOf(payload ?: json)}\n"
                    )
                    LoginResult(false, "Login TP-Link klasik gagal.", origin)
                }
            }
        } catch (e: Exception) {
            trace.append("Signed: ${e.message ?: "kesalahan jaringan"}\n")
            LoginResult(false, "Login TP-Link klasik gagal.", origin)
        }
    }

    private fun decodeSignedPayload(json: JSONObject, key: String, iv: String): JSONObject? {
        val dataObject = json.optJSONObject("data")
        if (dataObject != null) {
            return if (dataObject.has("stok") || dataObject.has("success")) dataObject else null
        }

        val dataString = json.optString("data", "")
        if (dataString.isBlank()) return null
        val decrypted = aesDecrypt(dataString, key, iv) ?: return null
        return try {
            JSONObject(decrypted)
        } catch (_: Exception) {
            null
        }
    }

    private fun postRaw(url: String, body: String, jsonBody: Boolean = false): JSONObject? {
        return try {
            val type = if (jsonBody) {
                "application/json; charset=utf-8"
            } else {
                "application/x-www-form-urlencoded"
            }
            val request = Request.Builder()
                .url(url)
                .header("Referer", originOf(url) + "/webpages/index.html")
                .header("Content-Type", type)
                .post(body.toRequestBody(type.toMediaType()))
                .build()

            client.newCall(request).execute().use { response ->
                val text = response.body?.string() ?: ""
                try {
                    JSONObject(text.trim())
                } catch (_: Exception) {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun getJson(url: String): JSONObject? {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("Referer", originOf(url) + "/webpages/index.html")
                .header("Accept", "application/json")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                val text = response.body?.string() ?: ""
                try {
                    JSONObject(text.trim())
                } catch (_: Exception) {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun stokOf(json: JSONObject): String {
        val data = json.optJSONObject("data")
        val nested = data?.optString("stok", "") ?: ""
        if (nested.isNotBlank()) return nested
        return json.optString("stok", "")
    }

    private fun errorOf(json: JSONObject): String {
        val data = json.optJSONObject("data")
        val nested = data?.optString("errorcode", "")?.ifBlank { null }
        val direct = json.optString("errorcode", "").ifBlank { null }
        val code = json.optString("error_code", "").ifBlank { null }
        return nested ?: direct ?: code ?: "gagal"
    }

    private fun rsaEncryptPkcs1(data: String, nn: String, ee: String): String {
        val key = KeyFactory.getInstance("RSA").generatePublic(
            RSAPublicKeySpec(BigInteger(nn, 16), BigInteger(ee, 16))
        )
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return hex(cipher.doFinal(data.toByteArray(Charsets.UTF_8)))
    }

    private fun rsaEncryptRaw(data: String, nn: String, ee: String): String {
        val n = BigInteger(nn, 16)
        val e = BigInteger(ee, 16)
        val size = (n.bitLength() + 7) / 8
        val raw = data.toByteArray(Charsets.UTF_8)
        val block = ByteArray(size)
        System.arraycopy(raw, 0, block, 0, minOf(raw.size, size))
        val encrypted = BigInteger(1, block).modPow(e, n)
        return fixedHex(encrypted, size)
    }

    private fun rsaSign(data: String, nn: String, ee: String, pkcs1: Boolean): String {
        // TP-Link JS memecah string signature menjadi blok 53 karakter
        // (PKCS#1) atau 64 karakter (raw RSA), bukan sebesar modulus.
        val chunk = if (pkcs1) 53 else 64

        val builder = StringBuilder()
        var position = 0
        while (position < data.length) {
            val part = data.substring(position, minOf(position + chunk, data.length))
            builder.append(
                if (pkcs1) rsaEncryptPkcs1(part, nn, ee) else rsaEncryptRaw(part, nn, ee)
            )
            position += chunk
        }
        return builder.toString()
    }

    private fun aesEncrypt(data: String, keyHex: String, ivHex: String): String? {
        return try {
            val key = SecretKeySpec(keyHex.toByteArray(Charsets.UTF_8), "AES")
            val iv = IvParameterSpec(ivHex.toByteArray(Charsets.UTF_8))
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, key, iv)
            Base64.encodeToString(
                cipher.doFinal(data.toByteArray(Charsets.UTF_8)),
                Base64.NO_WRAP
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun aesDecrypt(data: String, keyHex: String, ivHex: String): String? {
        return try {
            val key = SecretKeySpec(keyHex.toByteArray(Charsets.UTF_8), "AES")
            val iv = IvParameterSpec(ivHex.toByteArray(Charsets.UTF_8))
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, key, iv)
            String(cipher.doFinal(Base64.decode(data, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    private fun randomHex(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        SecureRandom().nextBytes(bytes)
        return hex(bytes)
    }

    private fun md5Hex(text: String): String {
        return hex(MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8)))
    }

    private fun hex(bytes: ByteArray): String {
        val builder = StringBuilder(bytes.size * 2)
        for (byte in bytes) {
            val value = byte.toInt() and 0xff
            builder.append(Character.forDigit(value shr 4, 16))
            builder.append(Character.forDigit(value and 0x0f, 16))
        }
        return builder.toString()
    }

    private fun fixedHex(value: BigInteger, size: Int): String {
        val bytes = value.toByteArray()
        val out = ByteArray(size)
        val source = if (bytes.size > size) {
            bytes.copyOfRange(bytes.size - size, bytes.size)
        } else {
            bytes
        }
        System.arraycopy(source, 0, out, size - source.size, source.size)
        return hex(out)
    }

    private fun submitForm(
        form: Element,
        page: Page,
        user: String,
        pass: String
    ): LoginResult {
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
                .firstOrNull { looksLikeUser(it.attr("name")) }?.attr("name")
            if (!usernameName.isNullOrBlank()) fields.add(usernameName to user)
        }

        val response = try {
            val builder = Request.Builder()
                .url(action)
                .header("Referer", page.url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) SinyalAI/1.1")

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
            return LoginResult(false, "Tidak bisa mengirim login: ${e.message ?: "kesalahan jaringan"}", page.url)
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

        val jsonFailed = try {
            val json = JSONObject(text.trim())
            (json.has("success") && !json.optBoolean("success", true)) ||
                (json.has("error_code") && json.optInt("error_code", 0) != 0)
        } catch (_: Exception) {
            false
        }

        val stillLogin = after.select("input[type=password]").isNotEmpty()
        val successMarker = listOf("logout", "log out", "keluar", "reboot", "restart")
            .any { lower.contains(it) }

        val ok = !failed && !jsonFailed && (!stillLogin || successMarker)
        val stok = extractStok(finalUrl).ifBlank { extractStok(text) }
        val message = when {
            ok -> "Sesi router terbuka."
            failed || jsonFailed -> "Password ditolak router. Periksa lagi atau pakai Buka admin."
            else -> "Login belum pasti berhasil. Coba Buka admin untuk memastikan."
        }

        return LoginResult(ok, message, finalUrl, stok, "form")
    }

    private fun tpLinkJsonLogin(origin: String, user: String, pass: String): LoginResult {
        val url = "$origin/cgi-bin/luci/;stok=/login?form=login"
        val encoded = Base64.encodeToString(pass.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val loginUser = user.ifBlank { "admin" }

        for (candidate in listOf(encoded, pass)) {
            try {
                val payload = JSONObject()
                    .put("method", "do")
                    .put(
                        "login",
                        JSONObject()
                            .put("username", loginUser)
                            .put("password", candidate)
                    )

                val request = Request.Builder()
                    .url(url)
                    .header("Referer", "$origin/webpages/index.html")
                    .header("Content-Type", "application/json")
                    .post(payload.toString().toRequestBody(jsonType))
                    .build()

                client.newCall(request).execute().use { response ->
                    val text = response.body?.string() ?: ""
                    val json = try {
                        JSONObject(text.trim())
                    } catch (_: Exception) {
                        null
                    }

                    val success = json != null && (
                        json.optBoolean("success", false) ||
                            (json.has("error_code") && json.optInt("error_code", -1) == 0)
                        )

                    if (success) {
                        val stok = json?.optString("stok", "")?.ifBlank {
                            json?.optJSONObject("data")?.optString("stok", "") ?: ""
                        } ?: ""
                        return LoginResult(
                            true,
                            "Sesi TP-Link terbuka.",
                            response.request.url.toString(),
                            stok,
                            "tplink-json"
                        )
                    }
                }
            } catch (_: Exception) {
            }
        }

        return LoginResult(false, "Login TP-Link (JSON) gagal.", origin)
    }

    private fun tpLinkFormLogin(origin: String, user: String, pass: String): LoginResult {
        val url = "$origin/cgi-bin/luci/;stok=/login?form=login"
        val encoded = Base64.encodeToString(pass.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val loginUser = user.ifBlank { "admin" }

        // Firmware Archer lama menerima password polos + username, baik di body
        // maupun sebagai query string (lihat skrip komunitas Archer C6).
        val candidates = listOf(encoded, pass)
        for (candidate in candidates) {
            try {
                val body = FormBody.Builder()
                    .add("operation", "login")
                    .add("username", loginUser)
                    .add("password", candidate)
                    .build()

                val request = Request.Builder()
                    .url(url)
                    .header("Referer", "$origin/webpages/index.html")
                    .post(body)
                    .build()

                client.newCall(request).execute().use { response ->
                    val text = response.body?.string() ?: ""
                    val stok = extractStok(text)
                    val json = try {
                        JSONObject(text.trim())
                    } catch (_: Exception) {
                        null
                    }
                    val success = stok.isNotBlank() || (json != null && (
                        json.optBoolean("success", false) ||
                            (json.has("error_code") && json.optInt("error_code", -1) == 0)
                        ))

                    if (success) {
                        return LoginResult(
                            true,
                            "Sesi TP-Link terbuka.",
                            response.request.url.toString(),
                            stok.ifBlank { json?.optString("stok", "") ?: "" },
                            "tplink-form"
                        )
                    }
                }
            } catch (_: Exception) {
            }
        }

        // Variasi query string: POST tanpa body, parameter di URL.
        for (candidate in candidates) {
            try {
                val httpUrl = url.toHttpUrlOrNull()?.newBuilder()
                    ?.addQueryParameter("operation", "login")
                    ?.addQueryParameter("username", loginUser)
                    ?.addQueryParameter("password", candidate)
                    ?.build() ?: continue

                val request = Request.Builder()
                    .url(httpUrl)
                    .header("Referer", "$origin/webpages/index.html")
                    .post(ByteArray(0).toRequestBody(null))
                    .build()

                client.newCall(request).execute().use { response ->
                    val text = response.body?.string() ?: ""
                    val stok = extractStok(text)
                    val json = try {
                        JSONObject(text.trim())
                    } catch (_: Exception) {
                        null
                    }
                    val success = stok.isNotBlank() || (json != null && (
                        json.optBoolean("success", false) ||
                            (json.has("error_code") && json.optInt("error_code", -1) == 0)
                        ))

                    if (success) {
                        return LoginResult(
                            true,
                            "Sesi TP-Link terbuka.",
                            response.request.url.toString(),
                            stok.ifBlank { json?.optString("stok", "") ?: "" },
                            "tplink-query"
                        )
                    }
                }
            } catch (_: Exception) {
            }
        }

        return LoginResult(false, "Login TP-Link gagal. Coba Buka admin.", origin)
    }

    fun originOf(url: String): String {
        val parsed = url.toHttpUrlOrNull() ?: return url.trimEnd('/')
        return "${parsed.scheme}://${parsed.host}:${parsed.port}"
    }

    fun extractStok(text: String): String {
        return Regex(";stok=([A-Za-z0-9]+)").find(text)?.groupValues?.get(1) ?: ""
    }

    private fun looksLikeUser(name: String): Boolean {
        val n = name.lowercase()
        return n.contains("user") || n.contains("login") || n.contains("account") || n.contains("name")
    }

    suspend fun apiGet(url: String): JSONObject? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("Referer", originOf(url) + "/webpages/index.html")
                .build()
            client.newCall(request).execute().use { response ->
                val text = response.body?.string() ?: ""
                try {
                    JSONObject(text.trim())
                } catch (_: Exception) {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun apiPost(url: String, payload: JSONObject): JSONObject? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(url)
                .header("Content-Type", "application/json")
                .header("Referer", originOf(url) + "/webpages/index.html")
                .post(payload.toString().toRequestBody(jsonType))
                .build()
            client.newCall(request).execute().use { response ->
                val text = response.body?.string() ?: ""
                if (text.isBlank() && response.isSuccessful) {
                    return@use JSONObject().put("_empty", true)
                }
                try {
                    JSONObject(text.trim())
                } catch (_: Exception) {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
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
