package com.sinyalai.app

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Terminal lokal untuk membaca dan mengubah setting router.
 * Semua aksi tulis meminta konfirmasi. Password tidak pernah dikirim ke AI cloud.
 */
class TerminalActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var writer: RouterWriter
    private val probe = RouterProbe()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var outputView: TextView
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var btnRun: ImageButton
    private lateinit var sessionView: TextView
    private lateinit var sessionChip: TextView

    private val output = SpannableStringBuilder()
    private var busy = false
    private var pending: Pending? = null
    private var pendingScan = false
    private var lastLoginTrace = ""

    private data class Pending(
        val label: String,
        val token: String,
        val action: suspend () -> RouterWriter.ActionResult
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        writer = RouterWriter(prefs)
        setContentView(R.layout.activity_terminal)

        outputView = findViewById(R.id.terminalOutput)
        scroll = findViewById(R.id.terminalScroll)
        input = findViewById(R.id.cmdInput)
        btnRun = findViewById(R.id.btnRun)
        sessionView = findViewById(R.id.terminalSession)
        sessionChip = findViewById(R.id.terminalChip)

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }
        btnRun.setOnClickListener { runCommand() }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                runCommand()
                true
            } else {
                false
            }
        }

        bindChip(R.id.chipHelp, "help")
        bindChip(R.id.chipStatus, "status")
        bindChip(R.id.chipScan, "scan")
        bindChip(R.id.chipDevices, "devices")
        bindChip(R.id.chipSpeed, "speedtest")

        banner()
        updateSession()
    }

    override fun onResume() {
        super.onResume()
        updateSession()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun bindChip(id: Int, command: String) {
        findViewById<TextView>(id).setOnClickListener { submit(command) }
    }

    private fun banner() {
        append(("SinyalAI Terminal 1.1" to color(R.color.accent)))
        append(("Ketik `help` untuk daftar perintah. Aksi router selalu minta konfirmasi." to color(R.color.muted)))
        append(("" to color(R.color.muted)))
    }

    private fun runCommand() {
        val raw = input.text.toString().trim()
        if (raw.isBlank()) return
        input.setText("")
        submit(raw)
    }

    private fun submit(raw: String) {
        if (busy) {
            append(("… masih memproses perintah sebelumnya." to color(R.color.warn)))
            return
        }
        append(("❯ " to color(R.color.accent)), (redact(raw) to color(R.color.text)))
        handle(raw)
    }

    private fun handle(raw: String) {
        val waiting = pending
        if (waiting != null) {
            when {
                raw.equals(waiting.token, true) -> {
                    pending = null
                    runPending(waiting)
                }
                raw.equals("batal", true) || raw.equals("cancel", true) -> {
                    pending = null
                    append(("Dibatalkan. Tidak ada perubahan." to color(R.color.warn)))
                }
                else -> append(
                    ("Menunggu konfirmasi: ketik `${waiting.token}` atau `batal`." to color(R.color.warn))
                )
            }
            return
        }

        if (raw.equals("ya", true) || raw.equals("batal", true) || raw.equals("cancel", true)) {
            append(("Tidak ada aksi yang menunggu konfirmasi." to color(R.color.muted)))
            return
        }

        val parts = raw.split(Regex("\\s+"))
        val command = parts[0].lowercase(Locale.ROOT)

        when (command) {
            "help", "?", "bantuan" -> help()
            "clear", "cls", "bersihkan" -> clearScreen()
            "status", "info" -> launchTask { doStatus() }
            "scan", "pindai" -> launchTask { doScan() }
            "devices", "perangkat", "clients" -> launchTask { doDevices() }
            "speedtest", "speed", "tes", "kecepatan" -> launchTask { doSpeed() }
            "login", "masuk" -> {
                val pass = parts.drop(1).joinToString(" ").ifBlank { null }
                launchTask { doLogin(pass) }
            }
            "debug", "diagnosa" -> launchTask { doDebug() }
            "set", "ubah" -> doSet(parts)
            "backup", "simpan" -> launchTask { doBackup() }
            "rollback", "kembalikan" -> proposeRollback(parts)
            "reboot", "restart" -> proposeReboot()
            "ai", "tanya", "ask" -> {
                val question = parts.drop(1).joinToString(" ")
                launchTask { doAsk(question, unknown = false) }
            }
            else -> {
                val natural = detectNaturalAction(raw)
                if (natural != null) {
                    append(("Maksudmu: ${natural.label}" to color(R.color.accent)))
                    propose(natural)
                } else {
                    launchTask { doAsk(raw, unknown = true) }
                }
            }
        }
    }

    /**
     * Deteksi sederhana untuk kalimat seperti "ganti channel ke 6" atau "dns 1.1.1.1".
     * Tetap lewat konfirmasi; tidak ada aksi diam-diam.
     */
    private fun detectNaturalAction(raw: String): Pending? {
        val text = raw.lowercase(Locale.ROOT)

        if (text.contains("channel") || text.contains("kanal")) {
            val channel = Regex("(?:channel|kanal)\\s*(?:ke|jadi|to)?\\s*(\\d{1,3})")
                .find(text)?.groupValues?.get(1)?.toIntOrNull()
            if (channel != null) {
                val band = if (channel >= 36) "5 GHz" else "2.4 GHz"
                return Pending("Channel $band → $channel", "ya") { writer.setChannel(channel) }
            }
        }

        if (text.contains("dns")) {
            val ips = Regex("(\\d{1,3}(?:\\.\\d{1,3}){3})")
                .findAll(text)
                .map { it.value }
                .toList()
            if (ips.isNotEmpty()) {
                val secondary = ips.getOrElse(1) { "" }
                val label = "DNS → ${ips[0]}" + if (secondary.isNotBlank()) " · $secondary" else ""
                return Pending(label, "ya") { writer.setDns(ips[0], secondary) }
            }
        }

        return null
    }

    private fun doSet(parts: List<String>) {
        when (parts.getOrNull(1)?.lowercase(Locale.ROOT)) {
            "channel", "ch" -> {
                val channel = parts.getOrNull(2)?.toIntOrNull()
                if (channel == null) {
                    append(("Pakai: `set channel 6` (2.4 GHz) atau `set channel 36` (5 GHz)." to color(R.color.warn)))
                    return
                }
                val band = if (channel >= 36) "5 GHz" else "2.4 GHz"
                propose(Pending("Channel $band → $channel", "ya") { writer.setChannel(channel) })
            }
            "dns" -> {
                val primary = parts.getOrNull(2)
                val secondary = parts.getOrNull(3) ?: ""
                if (primary == null) {
                    append(("Pakai: `set dns 1.1.1.1 1.0.0.1` (DNS kedua opsional)." to color(R.color.warn)))
                    return
                }
                val label = "DNS → $primary" + if (secondary.isNotBlank()) " · $secondary" else ""
                propose(Pending(label, "ya") { writer.setDns(primary, secondary) })
            }
            "password", "wifi", "psk" -> {
                val newPass = parts.drop(2).joinToString(" ")
                if (newPass.length < 8) {
                    append(("Password minimal 8 karakter. Pakai: `set password <baru>`." to color(R.color.warn)))
                    return
                }
                propose(
                    Pending("Password Wi-Fi → ${mask(newPass)}", "UBAH") {
                        writer.changeWifiPassword(newPass)
                    }
                )
            }
            else -> append(
                ("Set yang didukung: `set channel <n>`, `set dns <utama> [kedua]`, `set password <baru>`." to color(R.color.warn))
            )
        }
    }

    private fun proposeReboot() {
        propose(Pending("Restart router", "ya") { writer.reboot() })
    }

    private fun proposeRollback(parts: List<String>) {
        val password = parts.drop(1).any {
            it.equals("password", true) || it.equals("psk", true) || it.equals("wifi", true)
        }
        if (password) {
            propose(Pending("Rollback password Wi-Fi", "ya") { writer.rollbackPassword() })
        } else {
            propose(Pending("Rollback channel & DNS dari backup", "ya") { writer.rollback() })
        }
    }

    private fun propose(action: Pending) {
        pending = action
        append(("⚠ ${action.label}" to color(R.color.warn)))
        append(("  Ketik `${action.token}` untuk melanjutkan, atau `batal`." to color(R.color.muted)))
        if (action.token == "UBAH") {
            append(("  Semua perangkat akan terputus dan harus reconnect dengan password baru." to color(R.color.muted)))
        }
    }

    private fun runPending(action: Pending) {
        launchTask {
            append(("Menjalankan: ${action.label}…" to color(R.color.muted)))
            val result = action.action()
            if (result.ok) {
                append(("✔ ${result.message}" to color(R.color.ok)))
            } else {
                append(("✖ ${result.message}" to color(R.color.danger)))
            }
            if (result.detail.isNotBlank()) {
                append((result.detail to color(R.color.muted)))
            }
        }
    }

    private suspend fun doLogin(password: String?) {
        val url = resolveUrl()
        if (url.isBlank()) {
            append(("Belum menemukan router. Sambungkan HP ke Wi-Fi rumah lalu coba lagi." to color(R.color.warn)))
            return
        }

        if (password == null) {
            if (!prefs.hasSavedLogin) {
                append(("Pakai: `login <password admin>` untuk menyimpan sesi." to color(R.color.warn)))
                return
            }
            val result = probe.login(url, prefs.routerUser, prefs.routerPassword)
            lastLoginTrace = result.trace
            if (result.ok) {
                append(("✔ Sesi tersambung ulang (${result.method.ifBlank { "form" }})." to color(R.color.ok)))
            } else {
                append(("✖ ${result.message}" to color(R.color.danger)))
                appendTrace(result.trace)
            }
            return
        }

        append(("Menghubungkan ke $url…" to color(R.color.muted)))
        val result = probe.login(url, prefs.routerUser, password)
        lastLoginTrace = result.trace
        if (result.ok) {
            prefs.saveRouter(
                url = url,
                brand = prefs.routerBrand.ifBlank { "Router" },
                user = prefs.routerUser.ifBlank { "admin" },
                password = password
            )
            append(("✔ Login berhasil (${result.method.ifBlank { "form" }})." to color(R.color.ok)))
            append(("Password admin disimpan terenkripsi di HP, tidak dikirim ke AI cloud." to color(R.color.muted)))
            if (result.stok.isBlank()) {
                append(("Catatan: token admin tidak ditemukan. Aksi tulis mungkin tidak tersedia di model ini." to color(R.color.warn)))
            }
        } else {
            append(("✖ ${result.message}" to color(R.color.danger)))
            append(("Pastikan yang dimasukkan adalah password admin router, bukan password Wi-Fi." to color(R.color.muted)))
            appendTrace(result.trace)
        }
    }

    private fun appendTrace(trace: String) {
        if (trace.isBlank()) return
        append(("Jejak login" to color(R.color.accent)))
        trace.trim().lines().take(24).forEach { line ->
            if (line.isNotBlank()) append(("  $line" to color(R.color.muted)))
        }
        append(("Ketik `debug` untuk detail lagi, atau `Buka admin` untuk login manual." to color(R.color.muted)))
    }

    private suspend fun doDebug() {
        val url = resolveUrl()
        if (url.isBlank()) {
            append(("Belum menemukan router. Sambungkan HP ke Wi-Fi rumah lalu coba lagi." to color(R.color.warn)))
            return
        }

        val info = withContext(Dispatchers.IO) { probe.probe(url.removePrefix("http://").removePrefix("https://")) }
        append(("Diagnosa router" to color(R.color.accent)))
        append(("  URL        : $url" to color(R.color.text)))
        append(("  Merek      : ${info.brand.ifBlank { "tidak dikenali" }}" to color(R.color.text)))
        append(("  Model      : ${info.model.ifBlank { "-" }}" to color(R.color.text)))
        append(("  Judul      : ${info.title.ifBlank { "-" }}" to color(R.color.text)))
        append(("  Server     : ${info.server.ifBlank { "-" }}" to color(R.color.text)))
        append(("  Terjangkau : ${if (info.reachable) "ya" else "tidak"}" to color(R.color.text)))
        append(("  Login      : ${if (prefs.hasSavedLogin) "tersimpan" else "belum"}" to color(R.color.text)))

        if (lastLoginTrace.isBlank()) {
            append(("Belum ada jejak login. Jalankan `login <password admin>` dulu." to color(R.color.muted)))
        } else {
            append(("Jejak login terakhir" to color(R.color.accent)))
            lastLoginTrace.trim().lines().forEach { line ->
                if (line.isNotBlank()) append(("  $line" to color(R.color.muted)))
            }
        }
    }

    private suspend fun doStatus() {
        val url = requireSession() ?: return
        val login = probe.login(url, prefs.routerUser, prefs.routerPassword)
        if (!login.ok) {
            append(("✖ ${login.message}" to color(R.color.danger)))
            return
        }

        val status = probe.status(url)
        if (!status.ok) {
            append(("✖ ${status.message}" to color(R.color.danger)))
            return
        }

        prefs.lastRouterDevices = status.devices.size
        append(("● Sesi router aktif (${login.method.ifBlank { "form" }})" to color(R.color.ok)))
        append(("  URL       : $url" to color(R.color.muted)))
        status.fields["ssid"]?.let { append(("  SSID      : $it" to color(R.color.text))) }
        status.fields["channel"]?.let { append(("  Channel   : $it" to color(R.color.text))) }
        status.fields["dns"]?.let { append(("  DNS       : $it" to color(R.color.text))) }
        status.fields["wan_ip"]?.let { append(("  WAN IP    : $it" to color(R.color.text))) }
        status.fields["uptime"]?.let { append(("  Uptime    : $it" to color(R.color.text))) }
        append(("  Perangkat : ${status.devices.size}" to color(R.color.text)))
        renderDevices(status.devices)
    }

    private suspend fun doDevices() {
        val url = requireSession() ?: return
        val login = probe.login(url, prefs.routerUser, prefs.routerPassword)
        if (!login.ok) {
            append(("✖ ${login.message}" to color(R.color.danger)))
            return
        }

        val status = probe.status(url)
        if (!status.ok) {
            append(("✖ ${status.message}" to color(R.color.danger)))
            return
        }

        prefs.lastRouterDevices = status.devices.size
        append(("● ${status.devices.size} perangkat terbaca" to color(R.color.ok)))
        renderDevices(status.devices)
    }

    private fun renderDevices(devices: List<RouterProbe.RouterDevice>) {
        if (devices.isEmpty()) {
            append(("  Belum ada perangkat yang bisa dibaca dari halaman ini." to color(R.color.muted)))
            return
        }
        devices.take(12).forEach { device ->
            val ip = device.ip.ifBlank { "?" }
            val name = device.name.ifBlank { "" }
            val suffix = if (name.isNotBlank()) "  $name" else ""
            append(("  • $ip  ${device.mac}$suffix" to color(R.color.muted)))
        }
        if (devices.size > 12) {
            append(("  +${devices.size - 12} perangkat lain" to color(R.color.muted)))
        }
    }

    private suspend fun doScan() {
        if (!hasScanPermission()) {
            pendingScan = true
            requestScanPermission()
            append(("Izin lokasi dibutuhkan untuk memindai Wi-Fi sekitar." to color(R.color.warn)))
            return
        }

        append(("Memindai Wi-Fi sekitar…" to color(R.color.muted)))
        val wifi = withContext(Dispatchers.IO) { Net.snapshot(this@TerminalActivity) }
        val aps = withContext(Dispatchers.IO) { Net.scanWifi(this@TerminalActivity) }
        if (aps.isEmpty()) {
            append(("Scan tidak menemukan jaringan. Pastikan izin lokasi aktif lalu coba lagi." to color(R.color.warn)))
            return
        }

        val advice = Net.channelAdvice(aps, wifi.channel, wifi.band, wifi.ssid)
        val tone = if (advice.congested) R.color.warn else R.color.ok
        append(("● ${advice.summary}" to color(tone)))
        append(("  ${advice.detail}" to color(R.color.muted)))
        if (advice.recommendedChannel > 0) {
            append(("  Saran perintah: `set channel ${advice.recommendedChannel}`" to color(R.color.accent)))
        }
    }

    private suspend fun doSpeed() {
        append(("Mengukur ping, unduh, dan unggah… (10-20 detik)" to color(R.color.muted)))
        val result = SpeedTest().run()
        prefs.saveSpeed(result)
        if (result.downMbps <= 0.0 && result.upMbps <= 0.0) {
            append(("✖ Tes gagal. Periksa koneksi lalu coba lagi." to color(R.color.danger)))
            return
        }

        append(
            ("● Unduh ${UI.mbps(result.downMbps)} Mbps · Unggah ${UI.mbps(result.upMbps)} Mbps · Ping ${result.pingMs} ms" to color(R.color.ok))
        )
        val before = prefs.lastBeforeDown
        if (before > 0 && result.downMbps > 0) {
            append(
                ("  Sebelumnya ${UI.mbps(before)} Mbps (${UI.pct(before, result.downMbps)})." to color(R.color.muted))
            )
        }
    }

    private suspend fun doBackup() {
        append(("Membaca konfigurasi router…" to color(R.color.muted)))
        val result = writer.backup()
        if (result.ok) {
            append(("✔ ${result.message}" to color(R.color.ok)))
        } else {
            append(("✖ ${result.message}" to color(R.color.danger)))
        }
        if (result.detail.isNotBlank()) {
            append((result.detail to color(R.color.muted)))
        }
    }

    private suspend fun doAsk(question: String, unknown: Boolean) {
        if (question.isBlank()) {
            append(("Pakai: `ai kenapa wifi lemot?`" to color(R.color.warn)))
            return
        }
        if (unknown) {
            append(("Perintah tidak dikenal. Mencoba menjawab sebagai pertanyaan…" to color(R.color.muted)))
        }

        val wifi = withContext(Dispatchers.IO) { Net.snapshot(this@TerminalActivity) }
        val speed = if (prefs.lastSpeedAt > 0) {
            SpeedTest.Result(prefs.lastDown, prefs.lastUp, prefs.lastPing, 0, prefs.lastSpeedAt)
        } else {
            null
        }
        val ctx = AgentContext(
            wifi = wifi,
            advice = null,
            speed = speed,
            brand = prefs.routerBrand,
            routerUrl = prefs.routerUrl,
            devices = prefs.lastRouterDevices,
            internetOk = wifi.validated
        )
        append((LocalAgent.reply(question, ctx) to color(R.color.text)))
    }

    private suspend fun requireSession(): String? {
        val url = resolveUrl()
        if (url.isBlank()) {
            append(("Belum menemukan router. Sambungkan HP ke Wi-Fi rumah lalu coba lagi." to color(R.color.warn)))
            return null
        }
        if (!prefs.hasSavedLogin) {
            append(("Belum login. Jalankan `login <password admin>` dulu." to color(R.color.warn)))
            return null
        }
        return url
    }

    private suspend fun resolveUrl(): String {
        val saved = prefs.routerUrl
        if (saved.isNotBlank()) {
            if (probe.reachable(saved)) return saved
            // Alamat lama tidak menjawab (pindah Wi-Fi / gateway berubah).
            prefs.routerUrl = ""
        }

        val snap = withContext(Dispatchers.IO) { Net.snapshot(this@TerminalActivity) }
        if (!snap.connected) return ""

        val gateway = withContext(Dispatchers.IO) {
            Net.discoverGateway(this@TerminalActivity, snap.gateway)
        }
        if (gateway.isBlank()) return ""

        val url = "http://$gateway"
        prefs.routerUrl = url
        if (prefs.routerBrand.isBlank()) {
            val info = withContext(Dispatchers.IO) { probe.probe(gateway) }
            if (info.brand.isNotBlank()) prefs.routerBrand = info.brand
        }
        return url
    }

    private fun launchTask(block: suspend () -> Unit) {
        busy = true
        btnRun.isEnabled = false
        scope.launch {
            try {
                block()
            } catch (e: Exception) {
                append(("✖ ${e.message ?: "Terjadi kesalahan."}" to color(R.color.danger)))
            } finally {
                busy = false
                btnRun.isEnabled = true
                updateSession()
            }
        }
    }

    private fun updateSession() {
        val url = prefs.routerUrl.ifBlank { "router belum terdeteksi" }
        sessionView.text = if (prefs.hasSavedLogin) {
            "$url · login tersimpan"
        } else {
            "$url · belum login"
        }

        if (prefs.hasSavedLogin) {
            sessionChip.text = "Sesi"
            sessionChip.setBackgroundResource(R.drawable.bg_chip_ok)
            sessionChip.setTextColor(color(R.color.ok))
        } else {
            sessionChip.text = "Admin"
            sessionChip.setBackgroundResource(R.drawable.bg_chip)
            sessionChip.setTextColor(color(R.color.accent))
        }
    }

    private fun help() {
        append(("Perintah yang tersedia" to color(R.color.accent)))
        append(("" to color(R.color.muted)))
        append(("  help                      daftar perintah" to color(R.color.text)))
        append(("  status                    sesi, channel, DNS, perangkat" to color(R.color.text)))
        append(("  scan                      pindai Wi-Fi sekitar + saran channel" to color(R.color.text)))
        append(("  devices                   daftar perangkat dari router" to color(R.color.text)))
        append(("  speedtest                 ukur unduh, unggah, ping" to color(R.color.text)))
        append(("  login <password>          simpan login router (terenkripsi)" to color(R.color.text)))
        append(("  set channel <n>           ubah channel (2.4: 1-13 · 5: 36-165)" to color(R.color.text)))
        append(("  set dns <utama> [kedua]   ubah DNS router" to color(R.color.text)))
        append(("  set password <baru>       ganti password Wi-Fi (konfirmasi UBAH)" to color(R.color.text)))
        append(("  backup                    simpan channel & DNS saat ini" to color(R.color.text)))
        append(("  rollback                  kembalikan channel & DNS dari backup" to color(R.color.text)))
        append(("  rollback password         kembalikan password Wi-Fi lama" to color(R.color.text)))
        append(("  reboot                    restart router" to color(R.color.text)))
        append(("  ai <pertanyaan>           tanya asisten lokal" to color(R.color.text)))
        append(("  debug                     diagnosa login & tampilkan jejak" to color(R.color.text)))
        append(("  clear                     bersihkan layar" to color(R.color.text)))
        append(("" to color(R.color.muted)))
        append(("Aksi tulis otomatis saat ini untuk TP-Link Archer. Merek lain mendapat panduan menu." to color(R.color.muted)))
        append(("Password tidak pernah dikirim ke AI cloud." to color(R.color.muted)))
    }

    private fun clearScreen() {
        output.clear()
        outputView.text = ""
        banner()
    }

    private fun hasScanPermission(): Boolean {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return true
    }

    private fun requestScanPermission() {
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
            requestPermissions(wanted.toTypedArray(), 200)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 200 && pendingScan) {
            pendingScan = false
            if (hasScanPermission()) {
                launchTask { doScan() }
            } else {
                append(("Izin ditolak. Scan channel tidak bisa dijalankan." to color(R.color.warn)))
            }
        }
    }

    private fun append(vararg parts: Pair<String, Int>) {
        if (output.isNotEmpty()) output.append("\n")
        for ((text, tone) in parts) {
            val start = output.length
            output.append(text)
            output.setSpan(
                ForegroundColorSpan(tone),
                start,
                output.length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        outputView.text = output
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun redact(raw: String): String {
        val lower = raw.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()
        return when {
            lower.startsWith("set password ") ||
                lower.startsWith("set wifi ") ||
                lower.startsWith("set psk ") -> "set password ••••••••"
            lower.startsWith("login ") || lower.startsWith("masuk ") -> "login ••••••••"
            else -> raw
        }
    }

    private fun mask(password: String): String {
        return "•".repeat(password.length.coerceIn(8, 12))
    }

    private fun color(id: Int): Int = getColor(id)
}
