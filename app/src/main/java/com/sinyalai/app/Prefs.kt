package com.sinyalai.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class Prefs(context: Context) {

    private val sp = context.applicationContext.getSharedPreferences("sinyalai", Context.MODE_PRIVATE)

    var apiKey: String
        get() = sp.getString("api_key", "") ?: ""
        set(value) = sp.edit().putString("api_key", value.trim()).apply()

    var baseUrl: String
        get() = sp.getString("base_url", "https://api.openai.com/v1")
            ?.takeIf { it.isNotBlank() } ?: "https://api.openai.com/v1"
        set(value) = sp.edit().putString("base_url", value.trim().trimEnd('/')).apply()

    var model: String
        get() = sp.getString("model", "gpt-4o-mini")?.takeIf { it.isNotBlank() } ?: "gpt-4o-mini"
        set(value) = sp.edit().putString("model", value.trim()).apply()

    val cloudReady: Boolean get() = apiKey.isNotBlank()

    var routerUrl: String
        get() = sp.getString("router_url", "") ?: ""
        set(value) = sp.edit().putString("router_url", value).apply()

    var routerBrand: String
        get() = sp.getString("router_brand", "") ?: ""
        set(value) = sp.edit().putString("router_brand", value).apply()

    var routerUser: String
        get() = sp.getString("router_user", "admin") ?: "admin"
        set(value) = sp.edit().putString("router_user", value).apply()

    var routerPassword: String
        get() = SecureStore.decrypt(sp.getString("router_pw", "") ?: "") ?: ""
        set(value) = sp.edit().putString("router_pw", SecureStore.encrypt(value) ?: "").apply()

    val hasRouter: Boolean get() = routerUrl.isNotBlank()
    val hasSavedLogin: Boolean get() = hasRouter && routerPassword.isNotBlank()

    fun saveRouter(url: String, brand: String, user: String, password: String) {
        routerUrl = url
        routerBrand = brand
        routerUser = user
        routerPassword = password
    }

    fun forgetRouter() {
        sp.edit()
            .remove("router_url")
            .remove("router_brand")
            .remove("router_user")
            .remove("router_pw")
            .remove("router_backup")
            .remove("wifi_psk_backup")
            .apply()
    }

    var lastDown: Double
        get() = sp.getFloat("last_down", 0f).toDouble()
        set(value) = sp.edit().putFloat("last_down", value.toFloat()).apply()

    var lastUp: Double
        get() = sp.getFloat("last_up", 0f).toDouble()
        set(value) = sp.edit().putFloat("last_up", value.toFloat()).apply()

    var lastPing: Long
        get() = sp.getLong("last_ping", 0L)
        set(value) = sp.edit().putLong("last_ping", value).apply()

    var lastSpeedAt: Long
        get() = sp.getLong("last_speed_at", 0L)
        set(value) = sp.edit().putLong("last_speed_at", value).apply()

    fun saveSpeed(result: SpeedTest.Result) {
        if (lastSpeedAt > 0 && lastDown > 0) {
            lastBeforeDown = lastDown
        }
        lastDown = result.downMbps
        lastUp = result.upMbps
        lastPing = result.pingMs
        lastSpeedAt = result.at
        pushHistory(result)
    }

    var lastBeforeDown: Double
        get() = sp.getFloat("before_down", 0f).toDouble()
        set(value) = sp.edit().putFloat("before_down", value.toFloat()).apply()

    private fun pushHistory(result: SpeedTest.Result) {
        val arr = try {
            JSONArray(sp.getString("speed_history", "[]") ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }
        arr.put(
            JSONObject()
                .put("down", result.downMbps)
                .put("up", result.upMbps)
                .put("ping", result.pingMs)
                .put("at", result.at)
        )
        val trimmed = JSONArray()
        val start = (arr.length() - 30).coerceAtLeast(0)
        for (i in start until arr.length()) trimmed.put(arr.get(i))
        sp.edit().putString("speed_history", trimmed.toString()).apply()
    }

    fun history(): List<SpeedTest.Result> {
        val arr = try {
            JSONArray(sp.getString("speed_history", "[]") ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }
        val out = ArrayList<SpeedTest.Result>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                SpeedTest.Result(
                    downMbps = o.optDouble("down", 0.0),
                    upMbps = o.optDouble("up", 0.0),
                    pingMs = o.optLong("ping", 0L),
                    jitterMs = 0,
                    at = o.optLong("at", 0L)
                )
            )
        }
        return out
    }

    var lastRouterDevices: Int
        get() = sp.getInt("router_devices", -1)
        set(value) = sp.edit().putInt("router_devices", value).apply()

    var routerBackup: String
        get() = sp.getString("router_backup", "") ?: ""
        set(value) = sp.edit().putString("router_backup", value).apply()

    var wifiPskBackup: String
        get() = SecureStore.decrypt(sp.getString("wifi_psk_backup", "") ?: "") ?: ""
        set(value) = sp.edit().putString("wifi_psk_backup", SecureStore.encrypt(value) ?: "").apply()
}
