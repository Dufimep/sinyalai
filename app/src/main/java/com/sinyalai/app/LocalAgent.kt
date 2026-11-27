package com.sinyalai.app

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AgentContext(
    val wifi: WifiInfoData? = null,
    val advice: ChannelAdvice? = null,
    val speed: SpeedTest.Result? = null,
    val brand: String = "",
    val routerUrl: String = "",
    val devices: Int = -1,
    val internetOk: Boolean = false
)

object LocalAgent {

    fun greeting(): String {
        return "Halo! Saya SinyalAI. Saya bisa bantu membaca kondisi Wi-Fi rumah, menyarankan channel, " +
            "menjelaskan DNS, dan mengecek perangkat yang terhubung.\n\n" +
            "Coba tanya: “kenapa lemot?”, “saran channel”, atau “cek perangkat”."
    }

    fun reply(input: String, ctx: AgentContext): String {
        val text = input.lowercase(Locale.ROOT)

        return when {
            containsAny(text, "halo", "hai", "hello", "hi ", "pagi", "siang", "malam") ->
                greeting()

            containsAny(text, "lemot", "lambat", "kencang", "cepat", "lag", "buffering", "lola") ->
                speedAdvice(ctx)

            containsAny(text, "channel", "frekuensi", "2.4", "2,4", "5g", "5 ghz", "band") ->
                channelAdvice(ctx)

            containsAny(text, "perangkat", "device", "terhubung", "tv", "hp siapa", "siapa saja") ->
                deviceAdvice(ctx)

            containsAny(text, "dns", "adguard", "cloudflare", "1.1.1.1") ->
                dnsAdvice(ctx)

            containsAny(text, "speed", "kecepatan", "mbps", "tes", "test", "unduh", "upload") ->
                speedStatus(ctx)

            containsAny(text, "router", "merek", "model", "password", "login", "admin", "192.168") ->
                routerAdvice(ctx)

            containsAny(text, "baterai", "sinyal", "rssi", "dbm", "jauh") ->
                signalAdvice(ctx)

            else -> capabilities(ctx)
        }
    }

    private fun containsAny(text: String, vararg words: String): Boolean {
        return words.any { text.contains(it) }
    }

    private fun speedAdvice(ctx: AgentContext): String {
        val wifi = ctx.wifi
        val lines = ArrayList<String>()

        lines.add("Analisis singkat:")
        if (wifi == null || !wifi.connected) {
            lines.add("• HP belum tersambung ke Wi-Fi rumah, jadi belum bisa dianalisis.")
        } else {
            val band = wifi.band
            val channel = if (wifi.channel > 0) "channel ${wifi.channel}" else "channel belum terbaca"
            lines.add("• Sinyal ${wifi.rssi} dBm (${wifi.signalLabel}) · $band · $channel")
            lines.add("• Gateway ${wifi.gateway.ifBlank { "belum ditemukan" }} · DNS ${Net.dnsLabel(wifi.dns)}")
        }

        ctx.advice?.let {
            lines.add("• ${it.summary} (${it.currentCount} jaringan berdekatan)")
        }

        if (ctx.devices >= 0) {
            lines.add("• Perangkat terbaca di router: ${ctx.devices}")
        }

        ctx.speed?.let {
            val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it.at))
            lines.add("• Tes terakhir $time: ${it.downMbps} Mbps unduh · ${it.upMbps} Mbps unggah · ${it.pingMs} ms")
        }

        lines.add("")
        lines.add("Langkah yang paling berdampak:")
        var step = 1
        if (wifi != null && wifi.frequency in 2400..2500) {
            lines.add("$step. Pindah ke Wi-Fi 5 GHz kalau router dan HP mendukung. 2.4 GHz lebih mudah padat.")
            step++
        }
        ctx.advice?.let {
            if (it.currentChannel != it.recommendedChannel) {
                lines.add("$step. Ganti channel ${it.band} ke ${it.recommendedChannel} — paling sepi saat ini.")
                step++
            }
        }
        lines.add("$step. Dekatkan HP ke router dan hindari tembok beton atau microwave.")
        step++
        lines.add("$step. Ganti DNS ke 1.1.1.1 (Cloudflare) atau 94.140.14.14 (AdGuard) untuk respons lebih cepat.")
        step++
        lines.add("$step. Batasi unduhan/streaming bersamaan, lalu tes ulang kecepatan.")

        lines.add("")
        lines.add("Catatan jujur: kecepatan tidak bisa melebihi paket ISP. Perubahan channel/DNS bisa dilakukan lewat Terminal dengan konfirmasi dan rollback.")

        return lines.joinToString("\n")
    }

    private fun channelAdvice(ctx: AgentContext): String {
        val advice = ctx.advice
        val wifi = ctx.wifi

        if (advice == null) {
            val current = wifi?.let {
                if (it.channel > 0) "Saat ini: ${it.band} · channel ${it.channel} · ${it.rssi} dBm." else ""
            } ?: ""
            return "$current\n\nSaya belum punya hasil pindai channel. Buka dashboard lalu tekan “Pindai channel” supaya saya bisa membandingkan channel 1, 6, dan 11 (atau channel 5 GHz)."
        }

        return buildString {
            append(advice.summary)
            append("\n\n")
            append(advice.detail)
            append("\n\n")
            append("Cara cepat di SinyalAI: buka Terminal lalu jalankan `set channel ${advice.recommendedChannel}`. ")
            append("Aplikasi menyimpan backup dulu dan meminta konfirmasi sebelum mengubah.")
        }
    }

    private fun deviceAdvice(ctx: AgentContext): String {
        return when {
            ctx.devices > 0 -> "Router membaca ${ctx.devices} perangkat terhubung.\n\n" +
                "Kalau ada yang tidak dikenal: cek daftar di dashboard, lalu ganti password Wi-Fi. " +
                "Perangkat tamu sebaiknya dipisah ke guest network."
            ctx.devices == 0 -> "Belum ada perangkat yang terbaca dari router.\n\n" +
                "Masuk ke router lewat tombol Masuk supaya daftar perangkat bisa dibaca."
            else -> "Saya belum bisa membaca daftar perangkat.\n\n" +
                "Masuk ke router dulu di dashboard. Kalau router memakai halaman khusus, pakai Buka admin."
        }
    }

    private fun dnsAdvice(ctx: AgentContext): String {
        val current = ctx.wifi?.dns?.takeIf { it.isNotEmpty() }?.joinToString(" · ") ?: "otomatis dari ISP"
        return "DNS sekarang: $current.\n\n" +
            "DNS tidak menambah bandwidth, tapi bisa mempercepat respons awal dan memblokir iklan.\n" +
            "• Cloudflare 1.1.1.1 — cepat dan umum.\n" +
            "• AdGuard 94.140.14.14 — memblokir iklan/tracker.\n\n" +
            "Ubah lewat Terminal: `set dns 1.1.1.1 1.0.0.1` (dengan konfirmasi), " +
            "atau di menu Internet/WAN/DHCP router / Private DNS Android."
    }

    private fun speedStatus(ctx: AgentContext): String {
        val speed = ctx.speed
        if (speed == null) {
            return "Belum ada hasil tes kecepatan.\n\n" +
                "Tekan “Tes kecepatan sekarang” di dashboard. Tes mengukur unduh, unggah, dan ping dari HP ini — " +
                "hasilnya bisa lebih rendah dari paket ISP kalau Wi-Fi atau HP-nya terbatas."
        }
        val time = SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date(speed.at))
        return "Hasil tes $time:\n" +
            "• Unduh: ${speed.downMbps} Mbps\n" +
            "• Unggah: ${speed.upMbps} Mbps\n" +
            "• Ping: ${speed.pingMs} ms · jitter ${speed.jitterMs} ms\n\n" +
            "Tes berikutnya akan dibandingkan otomatis dengan hasil ini."
    }

    private fun routerAdvice(ctx: AgentContext): String {
        val brand = ctx.brand.ifBlank { "belum terdeteksi" }
        val url = ctx.routerUrl.ifBlank { "belum ditemukan" }
        return "Router: $brand\nAlamat admin: $url\n\n" +
            "Password admin disimpan terenkripsi di HP dan tidak dikirim ke AI cloud. " +
            "Kalau login otomatis gagal, tombol Buka admin membuka halaman asli router untuk login manual.\n\n" +
            "Sebagian router IndiHome mengunci menu channel/DNS. Kalau menunya abu-abu, itu batasan ISP — bukan aplikasi."
    }

    private fun signalAdvice(ctx: AgentContext): String {
        val wifi = ctx.wifi
        if (wifi == null || !wifi.connected) {
            return "HP belum tersambung ke Wi-Fi rumah. Sambungkan dulu, lalu saya bisa membaca sinyal dan channel."
        }
        val tips = when {
            wifi.rssi >= -60 -> "Sinyal ${wifi.rssi} dBm (${wifi.signalLabel}). Kualitas sinyal sudah bagus; kalau masih lambat, penyebabnya kemungkinan channel padat, DNS, atau paket ISP."
            wifi.rssi >= -70 -> "Sinyal ${wifi.rssi} dBm (${wifi.signalLabel}). Cukup, tapi bisa lebih stabil kalau lebih dekat ke router."
            else -> "Sinyal ${wifi.rssi} dBm (${wifi.signalLabel}). Ini penyebab utama lambat. Dekatkan HP ke router atau tambah mesh/extender."
        }
        return "$tips\n\nBand: ${wifi.band} · channel ${if (wifi.channel > 0) wifi.channel else "-"} · link ${wifi.linkSpeed} Mbps."
    }

    private fun capabilities(ctx: AgentContext): String {
        val status = ctx.wifi?.let {
            if (it.connected) "Saat ini: ${it.band} · channel ${if (it.channel > 0) it.channel else "-"} · ${it.rssi} dBm."
            else "Saat ini belum tersambung ke Wi-Fi."
        } ?: "Saat ini belum tersambung ke Wi-Fi."

        return "$status\n\nSaya bisa bantu:\n" +
            "• “kenapa lemot?” — analisis sinyal, channel, dan kecepatan\n" +
            "• “saran channel” — channel paling sepi\n" +
            "• “cek perangkat” — jumlah device di router\n" +
            "• “dns” — penjelasan dan pilihan DNS\n" +
            "• “tes kecepatan” — hasil tes terakhir\n" +
            "• “router” — merek dan alamat admin\n\n" +
            "Untuk mengubah setting, buka Terminal dan ketik `help`. " +
            "Tulis pertanyaan dengan bahasa biasa saja."
    }
}
