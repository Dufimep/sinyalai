package com.sinyalai.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class CloudClient(private val prefs: Prefs) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun chat(messages: JSONArray, tools: JSONArray? = null): JSONObject =
        withContext(Dispatchers.IO) {
            if (prefs.apiKey.isBlank()) {
                throw IOException("API key belum diisi")
            }

            val payload = JSONObject()
                .put("model", prefs.model)
                .put("messages", messages)
                .put("temperature", 0.3)

            if (tools != null) {
                payload.put("tools", tools)
                payload.put("tool_choice", "auto")
            }

            val request = Request.Builder()
                .url(prefs.baseUrl + "/chat/completions")
                .header("Authorization", "Bearer ${prefs.apiKey}")
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(jsonType))
                .build()

            client.newCall(request).execute().use { response ->
                val body = response.body?.string() ?: ""
                if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code}: ${body.take(220)}")
                }
                val json = JSONObject(body)
                json.optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?: throw IOException("Respons AI tidak dikenali")
            }
        }
}
