package com.sinyalai.app

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class SettingsActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var client: CloudClient
    private lateinit var apiKey: EditText
    private lateinit var baseUrl: EditText
    private lateinit var model: EditText
    private lateinit var testResult: TextView
    private lateinit var routerSaved: TextView

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        client = CloudClient(prefs)
        setContentView(R.layout.activity_settings)

        apiKey = findViewById(R.id.apiKey)
        baseUrl = findViewById(R.id.baseUrl)
        model = findViewById(R.id.model)
        testResult = findViewById(R.id.testResult)
        routerSaved = findViewById(R.id.routerSaved)

        apiKey.setText(prefs.apiKey)
        baseUrl.setText(prefs.baseUrl)
        model.setText(prefs.model)
        findViewById<TextView>(R.id.version).text =
            "SinyalAI ${BuildConfig.VERSION_NAME} · Fase 1 (hanya baca)"

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<Button>(R.id.btnSave).setOnClickListener {
            save()
            UI.toast(this, "Pengaturan disimpan")
        }
        findViewById<Button>(R.id.btnTestAi).setOnClickListener { testAi() }
        findViewById<Button>(R.id.btnForget).setOnClickListener { forgetRouter() }

        refreshRouter()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun save() {
        prefs.apiKey = apiKey.text.toString()
        prefs.baseUrl = baseUrl.text.toString()
        prefs.model = model.text.toString()
    }

    private fun testAi() {
        save()
        if (!prefs.cloudReady) {
            testResult.setTextColor(getColor(R.color.warn))
            testResult.text = "Isi API key dulu untuk memakai AI cloud."
            return
        }

        testResult.setTextColor(getColor(R.color.muted))
        testResult.text = "Menguji koneksi…"

        scope.launch {
            val messages = JSONArray().put(
                JSONObject().put("role", "user").put("content", "Balas hanya: OK")
            )
            val result = withContext(Dispatchers.IO) {
                runCatching { client.chat(messages, null) }
            }
            result.onSuccess {
                testResult.setTextColor(getColor(R.color.ok))
                testResult.text = "Tersambung · " + it.optString("content").take(100)
            }.onFailure {
                testResult.setTextColor(getColor(R.color.danger))
                testResult.text = "Gagal: " + (it.message ?: "tidak diketahui").take(220)
            }
        }
    }

    private fun refreshRouter() {
        routerSaved.text = if (prefs.hasRouter) {
            val user = prefs.routerUser.ifBlank { "admin" }
            val brand = prefs.routerBrand.ifBlank { "Router" }
            "$brand\n${prefs.routerUrl}\nUsername $user · password tersimpan terenkripsi"
        } else {
            "Belum ada router tersimpan. Masuk ke router dari dashboard untuk menyimpan sesi."
        }
    }

    private fun forgetRouter() {
        if (!prefs.hasRouter) {
            UI.toast(this, "Tidak ada router tersimpan")
            return
        }
        UI.confirm(
            this,
            "Lupakan router?",
            "Password router yang tersimpan akan dihapus dari perangkat. Kamu bisa masuk lagi kapan saja.",
            "Hapus"
        ) {
            prefs.forgetRouter()
            SecureStore.wipe()
            refreshRouter()
            UI.toast(this, "Router dilupakan")
        }
    }
}
