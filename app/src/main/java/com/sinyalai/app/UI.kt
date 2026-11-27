package com.sinyalai.app

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

object UI {

    fun toast(context: Context, message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    fun dialog(
        context: Context,
        title: String,
        message: String,
        actionLabel: String? = null,
        action: (() -> Unit)? = null
    ) {
        val builder = AlertDialog.Builder(context, R.style.DialogSinyal)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(if (actionLabel != null) actionLabel else "Tutup") { d, _ ->
                d.dismiss()
                action?.invoke()
            }
        builder.show()
    }

    fun confirm(
        context: Context,
        title: String,
        message: String,
        confirmLabel: String,
        onConfirm: () -> Unit
    ) {
        AlertDialog.Builder(context, R.style.DialogSinyal)
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton("Batal") { d, _ -> d.dismiss() }
            .setPositiveButton(confirmLabel) { _, _ -> onConfirm() }
            .show()
    }

    fun copy(context: Context, label: String, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
        toast(context, "Disalin")
    }

    fun openWifiSettings(context: Context) {
        try {
            context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
        } catch (_: Exception) {
            toast(context, "Tidak bisa membuka pengaturan Wi-Fi")
        }
    }

    fun mbps(value: Double): String {
        if (value <= 0.0) return "—"
        return if (value >= 100) value.roundToInt().toString()
        else String.format(Locale.US, "%.1f", value)
    }

    fun clock(ms: Long): String {
        if (ms <= 0) return "—"
        return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))
    }

    fun dateTime(ms: Long): String {
        if (ms <= 0) return "—"
        return SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date(ms))
    }

    fun pct(before: Double, now: Double): String {
        if (before <= 0.0) return ""
        val diff = (now - before) / before * 100
        val arrow = if (diff >= 0) "▲" else "▼"
        return String.format(Locale.US, "%s %.0f%%", arrow, kotlin.math.abs(diff))
    }
}
