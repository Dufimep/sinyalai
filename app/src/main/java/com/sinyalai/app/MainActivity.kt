package com.sinyalai.app

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private val probe = RouterProbe()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var heroSsid: TextView
    private lateinit var heroMeta: TextView
    private lateinit var valIp: TextView
    private lateinit var valGateway: TextView
    private lateinit var valLatency: TextView
    private lateinit var dotNet: View
    private lateinit var txtNet: TextView
    private lateinit var chipInternet: TextView
    private lateinit var cardOffline: LinearLayout
    private lateinit var cardRouter: LinearLayout
    private lateinit var cardChannel: LinearLayout
    private lateinit var cardDevices: LinearLayout
    private lateinit var routerName: TextView
    private lateinit var routerUrl: TextView
    private lateinit var routerHint: TextView
    private lateinit var btnLogin: Button
    private lateinit var speedDown: TextView
    private lateinit var speedUp: TextView
    private lateinit var speedPing: TextView
    private lateinit var speedChip: TextView
    private lateinit var speedMeta: TextView
    private lateinit var channelChip: TextView
    private lateinit var channelTitle: TextView
    private lateinit var channelText: TextView
    private lateinit var deviceChip: TextView
    private lateinit var deviceList: LinearLayout
    private lateinit var deviceEmpty: TextView
    private lateinit var loading: FrameLayout
    private lateinit var loadingText: TextView
    private lateinit var btnSpeed: Button
    private lateinit var btnScan: Button

    private var snapshot: WifiInfoData? = null
    private var advice: ChannelAdvice? = null
    private var routerInfo: RouterProbe.Info? = null
    private var devices: List<RouterProbe.RouterDevice> = emptyList()
    private var busy = false
    private var autoStatusTried = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        setContentView(R.layout.activity_main)

        heroSsid = findViewById(R.id.heroSsid)
        heroMeta = findViewById(R.id.heroMeta)
        valIp = findViewById(R.id.valIp)
        valGateway = findViewById(R.id.valGateway)
        valLatency = findViewById(R.id.valLatency)
        dotNet = findViewById(R.id.dotNet)
        txtNet = findViewById(R.id.txtNet)
        chipInternet = findViewById(R.id.chipInternet)
        cardOffline = findViewById(R.id.cardOffline)
        cardRouter = findViewById(R.id.cardRouter)
        cardChannel = findViewById(R.id.cardChannel)
        cardDevices = findViewById(R.id.cardDevices)
        routerName = findViewById(R.id.routerName)
        routerUrl = findViewById(R.id.routerUrl)
        routerHint = findViewById(R.id.routerHint)
        btnLogin = findViewById(R.id.btnLogin)
        speedDown = findViewById(R.id.speedDown)
        speedUp = findViewById(R.id.speedUp)
        speedPing = findViewById(R.id.speedPing)
        speedChip = findViewById(R.id.speedChip)
        speedMeta = findViewById(R.id.speedMeta)
        channelChip = findViewById(R.id.channelChip)
        channelTitle = findViewById(R.id.channelTitle)
        channelText = findViewById(R.id.channelText)
        deviceChip = findViewById(R.id.deviceChip)
        deviceList = findViewById(R.id.deviceList)
        deviceEmpty = findViewById(R.id.deviceEmpty)
        loading = findViewById(R.id.loading)
        loadingText = findViewById(R.id.loadingText)
        btnSpeed = findViewById(R.id.btnSpeed)
        btnScan = findViewById(R.id.btnScan)

        findViewById<ImageButton>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<ImageButton>(R.id.btnTerminalTop).setOnClickListener {
            startActivity(Intent(this, TerminalActivity::class.java))
        }
        findViewById<ImageButton>(R.id.btnRefresh).setOnClickListener {
            autoStatusTried = false
            refreshAll()
        }
        findViewById<View>(R.id.btnWifi).setOnClickListener { UI.openWifiSettings(this) }
        findViewById<View>(R.id.btnAi).setOnClickListener {
            startActivity(Intent(this, AgentActivity::class.java))
        }
        findViewById<View>(R.id.btnTerminal).setOnClickListener {
            startActivity(Intent(this, TerminalActivity::class.java))
        }
        btnLogin.setOnClickListener { showLoginDialog() }
        findViewById<View>(R.id.btnWeb).setOnClickListener { openRouterWeb() }
        btnSpeed.setOnClickListener { runSpeedTest() }
        btnScan.setOnClickListener { scanChannels() }

        ensurePermissions()
        updateSpeedUi()
    }

    override fun onResume() {
        super.onResume()
        refreshAll()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun ensurePermissions() {
        val wanted = ArrayList<String>()
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            wanted.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED
        ) {
            wanted.add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }
        if (wanted.isNotEmpty()) {
            requestPermissions(wanted.toTypedArray(), 100)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 100) refreshAll()
        if (requestCode == 101 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            scanChannels()
        }
    }

    private fun refreshAll() {
        if (busy) return
        busy = true
        showLoading("Membaca jaringan…")

        scope.launch {
            try {
                val snap = withContext(Dispatchers.IO) { Net.snapshot(this@MainActivity) }
                snapshot = snap
                updateWifiUi(snap)

                if (!snap.connected) {
                    routerInfo = null
                    hideRouterCards()
                    val latency = withContext(Dispatchers.IO) { Net.latency() }
                    updateLatency(latency)
                    return@launch
                }

                showRouterCards()

                val gateway = withContext(Dispatchers.IO) {
                    Net.discoverGateway(this@MainActivity, snap.gateway)
                }

                val latency = withContext(Dispatchers.IO) { Net.latency() }
                updateLatency(latency)

                if (gateway.isNotBlank()) {
                    loadingText.text = "Mendeteksi router…"
                    val info = withContext(Dispatchers.IO) { probe.probe(gateway) }
                    routerInfo = info
                    updateRouterUi(info, gateway)

                    if (!autoStatusTried && prefs.hasSavedLogin) {
                        autoStatusTried = true
                        loadingText.text = "Membaca status router…"
                        val status = withContext(Dispatchers.IO) {
                            val login = probe.login(
                                prefs.routerUrl,
                                prefs.routerUser,
                                prefs.routerPassword
                            )
                            if (login.ok) probe.status(prefs.routerUrl) else null
                        }
                        if (status != null && status.ok) applyStatus(status)
                    }
                } else {
                    routerInfo = null
                    updateRouterEmpty()
                }
            } catch (e: Exception) {
                UI.toast(this@MainActivity, "Gagal membaca jaringan: ${e.message ?: "tidak diketahui"}")
            } finally {
                hideLoading()
                busy = false
            }
        }
    }

    private fun updateWifiUi(wifi: WifiInfoData) {
        if (wifi.connected) {
            heroSsid.text = if (wifi.hasIdentity) wifi.ssid else "Wi-Fi rumah"
            val channel = if (wifi.channel > 0) "channel ${wifi.channel}" else "channel -"
            heroMeta.text = "${wifi.band} · $channel · ${wifi.rssi} dBm (${wifi.signalLabel})"
            dotNet.setBackgroundResource(R.drawable.bg_dot_ok)
            txtNet.text = "Wi-Fi aktif"
            txtNet.setTextColor(getColor(R.color.ok))
            chipInternet.setBackgroundResource(R.drawable.bg_chip)
        } else {
            heroSsid.text = "Belum tersambung"
            heroMeta.text = "Sambungkan ke Wi-Fi rumah untuk mulai"
            dotNet.setBackgroundResource(R.drawable.bg_dot_warn)
            txtNet.text = "Wi-Fi mati"
            txtNet.setTextColor(getColor(R.color.warn))
            chipInternet.text = "Internet · tidak aktif"
            chipInternet.setBackgroundResource(R.drawable.bg_chip_warn)
            chipInternet.setTextColor(getColor(R.color.warn))
        }

        valIp.text = wifi.ip.ifBlank { "—" }
        valGateway.text = wifi.gateway.ifBlank { "—" }
        if (!wifi.connected) valLatency.text = "—"
        cardOffline.visibility = if (wifi.connected) View.GONE else View.VISIBLE
    }

    private fun updateLatency(latency: Long) {
        val connected = snapshot?.connected == true
        if (latency >= 0) {
            valLatency.text = "$latency ms"
            if (connected) {
                chipInternet.text = "Internet · ${latency} ms"
                chipInternet.setBackgroundResource(R.drawable.bg_chip_ok)
                chipInternet.setTextColor(getColor(R.color.ok))
            }
        } else {
            valLatency.text = "—"
            if (connected) {
                chipInternet.text = "Internet · lambat"
                chipInternet.setBackgroundResource(R.drawable.bg_chip_warn)
                chipInternet.setTextColor(getColor(R.color.warn))
            }
        }
    }

    private fun showRouterCards() {
        cardRouter.visibility = View.VISIBLE
        cardChannel.visibility = View.VISIBLE
        cardDevices.visibility = View.VISIBLE
    }

    private fun hideRouterCards() {
        cardRouter.visibility = View.GONE
        cardChannel.visibility = View.GONE
        cardDevices.visibility = View.GONE
    }

    private fun updateRouterUi(info: RouterProbe.Info, gateway: String) {
        if (!info.reachable) {
            routerName.text = "Router tidak merespons"
            routerUrl.text = "http://$gateway"
            routerHint.text = info.hint
            return
        }

        val brand = if (info.brand == "Generic") "" else info.brand
        val name = listOf(brand, info.model).filter { it.isNotBlank() }.joinToString(" ")
        routerName.text = name.ifBlank { "Router lokal" }
        routerUrl.text = info.url
        routerHint.text = if (prefs.hasSavedLogin) {
            "Password tersimpan terenkripsi. Ketuk Masuk ulang untuk membuka sesi baru."
        } else {
            info.hint
        }
        btnLogin.text = if (prefs.hasSavedLogin) "Masuk ulang" else "Masuk"
    }

    private fun updateRouterEmpty() {
        routerName.text = "Menunggu Wi-Fi"
        routerUrl.text = "—"
        routerHint.text = "Sambungkan HP ke Wi-Fi rumah, lalu deteksi ulang."
    }

    private fun applyStatus(status: RouterProbe.Status) {
        devices = status.devices
        prefs.lastRouterDevices = status.devices.size
        renderDevices(status.devices)

        val parts = ArrayList<String>()
        parts.add("Sesi aktif")
        if (status.devices.isNotEmpty()) parts.add("${status.devices.size} perangkat")
        status.fields["channel"]?.let { parts.add("channel $it") }
        status.fields["dns"]?.let { parts.add("DNS $it") }
        routerHint.text = parts.joinToString(" · ")

        val channel = status.fields["channel"]
        if (advice == null && channel != null) {
            channelTitle.text = "Router memakai channel $channel"
            channelChip.text = "Router"
            channelChip.setBackgroundResource(R.drawable.bg_chip)
            channelChip.setTextColor(getColor(R.color.accent))
            channelText.text = "Pindai channel untuk membandingkan dengan Wi-Fi sekitar."
        }
    }

    private fun renderDevices(list: List<RouterProbe.RouterDevice>) {
        deviceList.removeAllViews()
        deviceChip.text = if (list.isEmpty()) "—" else list.size.toString()
        deviceChip.setBackgroundResource(
            if (list.isEmpty()) R.drawable.bg_chip_muted else R.drawable.bg_chip_ok
        )
        deviceChip.setTextColor(
            if (list.isEmpty()) getColor(R.color.muted) else getColor(R.color.ok)
        )
        deviceEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE

        list.take(8).forEach { device ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(7), 0, dp(7))
            }

            val dot = View(this).apply { setBackgroundResource(R.drawable.bg_dot_ok) }
            row.addView(dot, LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginEnd = dp(10) })

            val label = TextView(this).apply {
                text = device.ip.ifBlank { "Perangkat" }
                setTextColor(getColor(R.color.text))
                textSize = 13f
            }
            row.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val mac = TextView(this).apply {
                text = device.mac
                setTextColor(getColor(R.color.muted))
                textSize = 10f
                typeface = Typeface.MONOSPACE
            }
            row.addView(mac)

            deviceList.addView(row)
        }

        if (list.size > 8) {
            val more = TextView(this).apply {
                text = "+${list.size - 8} perangkat lain"
                setTextColor(getColor(R.color.muted))
                textSize = 11f
                setPadding(0, dp(6), 0, 0)
            }
            deviceList.addView(more)
        }
    }

    private fun updateSpeedUi() {
        val at = prefs.lastSpeedAt
        if (at <= 0L) {
            speedDown.text = "—"
            speedUp.text = "↑ — Mbps"
            speedPing.text = "— ms"
            speedChip.text = "Belum tes"
            speedChip.setBackgroundResource(R.drawable.bg_chip)
            speedChip.setTextColor(getColor(R.color.accent))
            speedMeta.text = "Jalankan tes untuk melihat kecepatan nyata di HP ini."
            return
        }

        speedDown.text = UI.mbps(prefs.lastDown)
        speedUp.text = "↑ ${UI.mbps(prefs.lastUp)} Mbps"
        speedPing.text = "${prefs.lastPing} ms"
        speedChip.text = UI.clock(at)
        speedChip.setBackgroundResource(R.drawable.bg_chip_ok)
        speedChip.setTextColor(getColor(R.color.ok))

        val before = prefs.lastBeforeDown
        speedMeta.text = if (before > 0 && prefs.lastDown > 0) {
            "Sebelum ${UI.mbps(before)} → sekarang ${UI.mbps(prefs.lastDown)} Mbps " +
                "(${UI.pct(before, prefs.lastDown)}) · ${UI.dateTime(at)}"
        } else {
            "Tes ${UI.dateTime(at)} · hasil berikutnya dibandingkan otomatis."
        }
    }

    private fun runSpeedTest() {
        if (busy) return
        busy = true
        btnSpeed.isEnabled = false
        showLoading("Mengukur ping…")

        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    SpeedTest().run { message ->
                        runOnUiThread { loadingText.text = message }
                    }
                }
                prefs.saveSpeed(result)
                updateSpeedUi()
                if (result.downMbps <= 0.0 && result.upMbps <= 0.0) {
                    UI.toast(this@MainActivity, "Tes gagal. Periksa koneksi lalu coba lagi.")
                } else {
                    UI.toast(this@MainActivity, "Tes selesai: ${UI.mbps(result.downMbps)} Mbps")
                }
            } catch (e: Exception) {
                UI.toast(this@MainActivity, "Tes gagal: ${e.message ?: "tidak diketahui"}")
            } finally {
                btnSpeed.isEnabled = true
                hideLoading()
                busy = false
            }
        }
    }

    private fun scanChannels() {
        if (busy) return
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 101)
            UI.toast(this, "Izin lokasi dibutuhkan untuk memindai Wi-Fi sekitar")
            return
        }

        busy = true
        btnScan.isEnabled = false
        showLoading("Memindai Wi-Fi sekitar…")

        scope.launch {
            try {
                val wifi = snapshot ?: withContext(Dispatchers.IO) { Net.snapshot(this@MainActivity) }
                val aps = withContext(Dispatchers.IO) { Net.scanWifi(this@MainActivity) }
                if (aps.isEmpty()) {
                    channelChip.text = "Kosong"
                    channelChip.setBackgroundResource(R.drawable.bg_chip_warn)
                    channelChip.setTextColor(getColor(R.color.warn))
                    channelTitle.text = "Scan tidak menemukan jaringan"
                    channelText.text = "Pastikan izin lokasi aktif, lalu coba lagi. Beberapa HP membatasi scan saat layar baru dibuka."
                    return@launch
                }

                val result = Net.channelAdvice(aps, wifi.channel, wifi.band, wifi.ssid)
                advice = result
                channelChip.text = "${result.neighborCount} AP"
                channelChip.setBackgroundResource(
                    if (result.congested) R.drawable.bg_chip_warn else R.drawable.bg_chip_ok
                )
                channelChip.setTextColor(
                    if (result.congested) getColor(R.color.warn) else getColor(R.color.ok)
                )
                channelTitle.text = result.summary
                channelText.text = result.detail
            } catch (e: Exception) {
                UI.toast(this@MainActivity, "Scan gagal: ${e.message ?: "tidak diketahui"}")
            } finally {
                btnScan.isEnabled = true
                hideLoading()
                busy = false
            }
        }
    }

    private fun showLoginDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(R.layout.dialog_login)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92).roundToInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        val sub = dialog.findViewById<TextView>(R.id.loginSub)
        val userBlock = dialog.findViewById<View>(R.id.loginUserBlock)
        val userField = dialog.findViewById<EditText>(R.id.loginUser)
        val passField = dialog.findViewById<EditText>(R.id.loginPass)
        val error = dialog.findViewById<TextView>(R.id.loginError)
        val btn = dialog.findViewById<Button>(R.id.btnDoLogin)

        val url = prefs.routerUrl.ifBlank {
            routerInfo?.url ?: snapshot?.gateway?.takeIf { it.isNotBlank() }?.let { "http://$it" } ?: ""
        }
        val passwordOnly = routerInfo?.passwordOnly == true

        userBlock.visibility = if (passwordOnly) View.GONE else View.VISIBLE
        sub.text = when {
            url.isBlank() ->
                "Alamat router belum ditemukan. Sambungkan Wi-Fi lalu deteksi ulang."
            passwordOnly ->
                "Router: $url\nHanya password admin yang diperlukan."
            else ->
                "Router: $url"
        }
        userField.setText(prefs.routerUser.ifBlank { "admin" })
        if (prefs.hasSavedLogin) passField.setText(prefs.routerPassword)

        dialog.findViewById<Button>(R.id.btnCancel).setOnClickListener { dialog.dismiss() }
        btn.setOnClickListener {
            val user = userField.text.toString().trim().ifBlank { "admin" }
            val pass = passField.text.toString()
            if (url.isBlank()) {
                error.visibility = View.VISIBLE
                error.setTextColor(getColor(R.color.danger))
                error.text = "Alamat router belum diketahui."
                return@setOnClickListener
            }
            if (pass.isBlank()) {
                error.visibility = View.VISIBLE
                error.setTextColor(getColor(R.color.danger))
                error.text = "Password tidak boleh kosong."
                return@setOnClickListener
            }

            btn.isEnabled = false
            error.visibility = View.VISIBLE
            error.setTextColor(getColor(R.color.muted))
            error.text = "Menghubungkan…"

            scope.launch {
                val result = withContext(Dispatchers.IO) { probe.login(url, user, pass) }
                if (result.ok) {
                    prefs.saveRouter(
                        url = url,
                        brand = routerInfo?.brand ?: prefs.routerBrand,
                        user = user,
                        password = pass
                    )
                    dialog.dismiss()
                    UI.toast(this@MainActivity, "Sesi router terbuka")
                    loadStatus(url)
                } else {
                    btn.isEnabled = true
                    error.setTextColor(getColor(R.color.danger))
                    val trace = result.trace.trim().lines().take(8)
                        .filter { it.isNotBlank() }
                        .joinToString("\n")
                    error.text = buildString {
                        append(result.message)
                        if (trace.isNotBlank()) {
                            append("\n\nJejak login:\n")
                            append(trace)
                        }
                        append("\n\nPastikan ini password admin router, bukan password Wi-Fi.")
                        append("\nCoba tombol Buka admin untuk login manual.")
                    }
                }
            }
        }

        dialog.show()
    }

    private fun loadStatus(url: String) {
        if (busy) return
        busy = true
        showLoading("Membaca status router…")

        scope.launch {
            try {
                val status = withContext(Dispatchers.IO) { probe.status(url) }
                if (status.ok) {
                    applyStatus(status)
                    UI.toast(this@MainActivity, "Status router terbaca")
                } else {
                    UI.toast(this@MainActivity, status.message)
                }
            } catch (e: Exception) {
                UI.toast(this@MainActivity, "Gagal membaca status: ${e.message ?: "tidak diketahui"}")
            } finally {
                hideLoading()
                busy = false
            }
        }
    }

    private fun openRouterWeb() {
        val url = prefs.routerUrl.ifBlank {
            routerInfo?.url ?: snapshot?.gateway?.takeIf { it.isNotBlank() }?.let { "http://$it" } ?: ""
        }
        if (url.isBlank()) {
            UI.toast(this, "Alamat router belum ditemukan")
            return
        }
        startActivity(Intent(this, RouterWebActivity::class.java).putExtra("url", url))
    }

    private fun showLoading(message: String) {
        loadingText.text = message
        loading.visibility = View.VISIBLE
    }

    private fun hideLoading() {
        loading.visibility = View.GONE
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
}
