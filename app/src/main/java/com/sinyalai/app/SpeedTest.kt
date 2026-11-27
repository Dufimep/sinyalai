package com.sinyalai.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

class SpeedTest {

    data class Result(
        val downMbps: Double,
        val upMbps: Double,
        val pingMs: Long,
        val jitterMs: Long,
        val at: Long = System.currentTimeMillis()
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun run(onProgress: (String) -> Unit = {}): Result = withContext(Dispatchers.IO) {
        onProgress("Mengukur ping…")
        val (ping, jitter) = ping()

        onProgress("Mengukur unduh…")
        val down = download()

        onProgress("Mengukur unggah…")
        val up = upload()

        Result(
            downMbps = round2(down),
            upMbps = round2(up),
            pingMs = ping,
            jitterMs = jitter
        )
    }

    private fun ping(): Pair<Long, Long> {
        val url = "https://speed.cloudflare.com/__down?bytes=0"
        val samples = ArrayList<Long>()
        repeat(4) {
            try {
                val start = System.nanoTime()
                val request = Request.Builder()
                    .url(url)
                    .header("Cache-Control", "no-store")
                    .build()
                client.newCall(request).execute().use { response ->
                    response.body?.close()
                }
                samples.add((System.nanoTime() - start) / 1_000_000)
            } catch (_: Exception) {
            }
        }
        if (samples.isEmpty()) return 0L to 0L
        val min = samples.min()
        val max = samples.max()
        return min to (max - min)
    }

    private suspend fun download(): Double = coroutineScope {
        val started = System.currentTimeMillis()
        val deadline = started + 7000
        val bytes = AtomicLong(0)

        val jobs = (1..2).map {
            async(Dispatchers.IO) {
                try {
                    val request = Request.Builder()
                        .url("https://speed.cloudflare.com/__down?bytes=12000000")
                        .header("Cache-Control", "no-store")
                        .build()
                    client.newCall(request).execute().use { response ->
                        val body = response.body ?: return@use
                        body.byteStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (System.currentTimeMillis() < deadline) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                bytes.addAndGet(read.toLong())
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }
        jobs.awaitAll()

        val seconds = ((System.currentTimeMillis() - started).coerceAtLeast(300)) / 1000.0
        (bytes.get() * 8.0) / 1_000_000.0 / seconds
    }

    private fun upload(): Double {
        val payload = ByteArray(4 * 1024 * 1024)
        return try {
            val request = Request.Builder()
                .url("https://speed.cloudflare.com/__up")
                .post(payload.toRequestBody("application/octet-stream".toMediaType()))
                .build()
            val started = System.currentTimeMillis()
            client.newCall(request).execute().use { response ->
                response.body?.close()
            }
            val seconds = ((System.currentTimeMillis() - started).coerceAtLeast(250)) / 1000.0
            (payload.size * 8.0) / 1_000_000.0 / seconds
        } catch (_: Exception) {
            0.0
        }
    }

    private fun round2(value: Double): Double {
        return (value * 100).roundToInt() / 100.0
    }
}
