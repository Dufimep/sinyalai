package com.sinyalai.app

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class AgentActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var client: CloudClient
    private lateinit var adapter: MessageAdapter
    private lateinit var recycler: RecyclerView
    private lateinit var input: EditText
    private lateinit var btnSend: ImageButton
    private lateinit var modeChip: TextView
    private lateinit var modeText: TextView

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val history = ArrayList<JSONObject>()
    private var ctx = AgentContext()
    private var sending = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        client = CloudClient(prefs)
        setContentView(R.layout.activity_agent)

        recycler = findViewById(R.id.messages)
        input = findViewById(R.id.input)
        btnSend = findViewById(R.id.btnSend)
        modeChip = findViewById(R.id.agentChip)
        modeText = findViewById(R.id.agentMode)

        adapter = MessageAdapter()
        recycler.layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        recycler.adapter = adapter

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<ImageButton>(R.id.btnTerminal).setOnClickListener {
            startActivity(android.content.Intent(this, TerminalActivity::class.java))
        }

        updateMode()
        adapter.add(LocalAgent.greeting(), user = false)

        btnSend.setOnClickListener { send() }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                send()
                true
            } else {
                false
            }
        }

        bindSuggestion(R.id.sug1, "Kenapa lemot?")
        bindSuggestion(R.id.sug2, "Saran channel")
        bindSuggestion(R.id.sug3, "Cek perangkat")
        bindSuggestion(R.id.sug4, "Tes kecepatan")

        loadContext()
    }

    override fun onResume() {
        super.onResume()
        updateMode()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun updateMode() {
        if (prefs.cloudReady) {
            modeChip.text = "Cloud"
            modeChip.setBackgroundResource(R.drawable.bg_chip_ok)
            modeChip.setTextColor(getColor(R.color.ok))
            modeText.text = "${prefs.model} · data disanitasi"
        } else {
            modeChip.text = "Lokal"
            modeChip.setBackgroundResource(R.drawable.bg_chip)
            modeChip.setTextColor(getColor(R.color.accent))
            modeText.text = "Mode lokal · tanpa API key"
        }
    }

    private fun bindSuggestion(id: Int, prompt: String) {
        findViewById<TextView>(id).setOnClickListener {
            input.setText(prompt)
            send()
        }
    }

    private fun loadContext() {
        scope.launch {
            val wifi = withContext(Dispatchers.IO) { Net.snapshot(this@AgentActivity) }
            var advice: ChannelAdvice? = null
            if (wifi.connected &&
                checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            ) {
                val aps = withContext(Dispatchers.IO) { Net.scanWifi(this@AgentActivity) }
                if (aps.isNotEmpty()) {
                    advice = Net.channelAdvice(aps, wifi.channel, wifi.band, wifi.ssid)
                }
            }
            val speed = if (prefs.lastSpeedAt > 0) {
                SpeedTest.Result(prefs.lastDown, prefs.lastUp, prefs.lastPing, 0, prefs.lastSpeedAt)
            } else {
                null
            }
            ctx = AgentContext(
                wifi = wifi,
                advice = advice,
                speed = speed,
                brand = prefs.routerBrand,
                routerUrl = prefs.routerUrl,
                devices = prefs.lastRouterDevices,
                internetOk = wifi.validated
            )
        }
    }

    private fun send() {
        if (sending) return
        val text = input.text.toString().trim()
        if (text.isBlank()) return

        input.setText("")
        adapter.add(text, user = true)
        history.add(JSONObject().put("role", "user").put("content", text))
        val pendingIndex = adapter.add("…", user = false, pending = true)
        scrollToEnd()

        sending = true
        btnSend.isEnabled = false

        scope.launch {
            try {
                if (prefs.cloudReady) {
                    val reply = cloudReply(pendingIndex)
                    adapter.update(pendingIndex, reply)
                    history.add(JSONObject().put("role", "assistant").put("content", reply))
                } else {
                    delay(300)
                    val reply = LocalAgent.reply(text, ctx)
                    adapter.update(pendingIndex, reply)
                    history.add(JSONObject().put("role", "assistant").put("content", reply))
                }
            } catch (e: Exception) {
                val fallback = LocalAgent.reply(text, ctx)
                adapter.update(
                    pendingIndex,
                    "AI cloud gagal (${e.message ?: "tidak diketahui"}).\n\n$fallback"
                )
            } finally {
                sending = false
                btnSend.isEnabled = true
                scrollToEnd()
            }
        }
    }

    private suspend fun cloudReply(pendingIndex: Int): String {
        val messages = JSONArray()
        messages.put(
            JSONObject()
                .put("role", "system")
                .put("content", systemPrompt())
        )
        history.forEach { messages.put(it) }

        var rounds = 0
        while (rounds < 3) {
            val message = client.chat(messages, Tools.definitions())
            val toolCalls = message.optJSONArray("tool_calls")

            if (toolCalls != null && toolCalls.length() > 0) {
                messages.put(message)
                history.add(message)

                for (i in 0 until toolCalls.length()) {
                    val call = toolCalls.getJSONObject(i)
                    val id = call.optString("id")
                    val function = call.optJSONObject("function")
                    val name = function?.optString("name") ?: ""
                    val args = try {
                        JSONObject(function?.optString("arguments") ?: "{}")
                    } catch (_: Exception) {
                        JSONObject()
                    }

                    adapter.update(pendingIndex, "Mengambil data: $name…")
                    val result = Tools.execute(this@AgentActivity, name, args)
                    val toolMessage = JSONObject()
                        .put("role", "tool")
                        .put("tool_call_id", id)
                        .put("content", result)
                    messages.put(toolMessage)
                    history.add(toolMessage)
                }
                rounds++
                continue
            }

            val content = message.optString("content", "")
            return content.ifBlank { "(AI tidak mengirim jawaban)" }
        }

        return "AI butuh terlalu banyak langkah. Coba pertanyaan yang lebih sederhana."
    }

    private fun systemPrompt(): String {
        val context = JSONObject()
            .put("wifi_connected", ctx.wifi?.connected ?: false)
            .put("band", ctx.wifi?.band ?: "")
            .put("channel", ctx.wifi?.channel ?: 0)
            .put("rssi_dbm", ctx.wifi?.rssi ?: 0)
            .put("signal", ctx.wifi?.signalLabel ?: "")
            .put("dns", JSONArray(ctx.wifi?.dns ?: emptyList<String>()))
            .put("latency_hint", ctx.wifi?.validated ?: false)
            .put("router_brand", ctx.brand)
            .put("router_login_saved", prefs.hasSavedLogin)
            .put("devices_last_seen", ctx.devices)
            .put("last_download_mbps", ctx.speed?.downMbps ?: 0.0)
            .put("last_upload_mbps", ctx.speed?.upMbps ?: 0.0)
            .put("last_ping_ms", ctx.speed?.pingMs ?: 0L)
            .put("channel_advice", ctx.advice?.summary ?: "")

        return "Kamu SinyalAI, asisten Wi-Fi rumah untuk pengguna Indonesia. " +
            "Jawab singkat, jelas, dan santai dalam bahasa Indonesia. " +
            "Kamu hanya bisa MEMBACA jaringan lewat tool. Perubahan setting dilakukan pengguna sendiri " +
            "di Terminal aplikasi dengan konfirmasi; sarankan perintah yang tepat seperti " +
            "`set channel 6`, `set dns 1.1.1.1 1.0.0.1`, atau `backup`, tapi jangan pernah mengaku sudah menjalankannya. " +
            "Jangan pernah meminta atau menyebut password router. " +
            "Selalu jujur: kecepatan tidak bisa melebihi paket ISP, dan beberapa menu dikunci ISP. " +
            "Gunakan tool untuk data nyata sebelum menyimpulkan. " +
            "Data konteks yang sudah disanitasi: $context"
    }

    private fun scrollToEnd() {
        if (adapter.itemCount > 0) {
            recycler.smoothScrollToPosition(adapter.itemCount - 1)
        }
    }
}
