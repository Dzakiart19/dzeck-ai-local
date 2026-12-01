package com.dzeck.ailocal.inference

import android.content.Context
import android.os.StatFs
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Downloads GGUF files from Hugging Face into the app-private models
 * directory (files/models) with honest, throttled progress reporting.
 *
 * The downloader owns its [OkHttpClient]: downloads are long-lived calls
 * that must not inherit the search client's 30-second call timeout.
 */
class ModelDownloader(private val context: Context) {

    /** Snapshot of one download's progress. [totalBytes] is the real
     * Content-Length from the response, or 0 when the server did not
     * provide one. */
    data class DownloadProgress(
        val downloadedBytes: Long,
        val totalBytes: Long,
        val bytesPerSecond: Long
    )

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    /**
     * Downloads [url] to the app's models directory as `<fileName>` and
     * returns the finished file. Data is streamed to `<fileName>.part`
     * through a 64 KB buffer and renamed only after the copy completed, so
     * a complete file on disk always means a finished download.
     *
     * [contentLengthHint] (the catalog's authoritative size) drives the
     * free-disk-space pre-check; [onProgress] is throttled by the
     * downloader itself and may be called from the IO thread. On any
     * failure - including coroutine cancellation - the partial file is
     * deleted before the exception is rethrown. No checksum verification
     * is performed.
     */
    suspend fun download(
        url: String,
        fileName: String,
        contentLengthHint: Long,
        onProgress: (DownloadProgress) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val safeFileName = fileName.substringAfterLast('/')
        val targetDir = modelsDir(context)
        if (!targetDir.isDirectory) targetDir.mkdirs()

        val freeBytes = StatFs(targetDir.absolutePath).availableBytes
        val requiredBytes = contentLengthHint + MIN_FREE_SPACE_BYTES
        if (freeBytes < requiredBytes) {
            throw IllegalStateException(
                "Ruang penyimpanan tidak cukup. Dibutuhkan sekitar " +
                    "${String.format("%.1f GB", requiredBytes / 1e9)}, tersedia " +
                    "${String.format("%.1f GB", freeBytes / 1e9)}."
            )
        }

        val partFile = File(targetDir, "$safeFileName.part")
        try {
            val request = Request.Builder().url(url).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException(
                        "Server merespons HTTP ${response.code} saat mengunduh model."
                    )
                }
                val body = response.body
                    ?: throw IOException("Server mengirim respons kosong saat mengunduh model.")
                val totalBytes = body.contentLength().takeIf { it > 0 } ?: 0L

                var downloadedBytes = 0L
                var lastEmitElapsedMs = SystemClock.elapsedRealtime()
                var lastEmittedPercent = -1
                // Two-second sliding window of (elapsedMs, cumulative bytes)
                // used to derive the current transfer speed.
                val speedWindow = ArrayDeque<Pair<Long, Long>>()

                onProgress(DownloadProgress(downloadedBytes = 0L, totalBytes = totalBytes, bytesPerSecond = 0L))

                val buffer = ByteArray(BUFFER_SIZE_BYTES)
                val input = body.byteStream()
                FileOutputStream(partFile).use { output ->
                    while (true) {
                        // Cooperate with cancellation between blocking reads.
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloadedBytes += read

                        val now = SystemClock.elapsedRealtime()
                        speedWindow.addLast(now to downloadedBytes)
                        while (speedWindow.size > 1 &&
                            now - speedWindow.first().first > SPEED_WINDOW_MS
                        ) {
                            speedWindow.removeFirst()
                        }
                        val bytesPerSecond = if (speedWindow.size >= 2) {
                            val oldest = speedWindow.first()
                            val elapsedMs = now - oldest.first
                            if (elapsedMs > 0L) {
                                (downloadedBytes - oldest.second) * 1000L / elapsedMs
                            } else {
                                0L
                            }
                        } else {
                            0L
                        }

                        val percent = if (totalBytes > 0L) {
                            ((downloadedBytes * 100L) / totalBytes).toInt()
                        } else {
                            -1
                        }

                        // Emit at most every EMIT_INTERVAL_MS, or as soon as
                        // a full extra percent has arrived - whichever first.
                        if (now - lastEmitElapsedMs >= EMIT_INTERVAL_MS ||
                            percent > lastEmittedPercent
                        ) {
                            onProgress(
                                DownloadProgress(
                                    downloadedBytes = downloadedBytes,
                                    totalBytes = totalBytes,
                                    bytesPerSecond = bytesPerSecond
                                )
                            )
                            lastEmitElapsedMs = now
                            lastEmittedPercent = percent
                        }
                    }
                    output.flush()
                }

                if (totalBytes > 0L && downloadedBytes != totalBytes) {
                    throw IOException(
                        "Unduhan terputus sebelum selesai: " +
                            "${String.format("%.0f MB", downloadedBytes / 1e6)} dari " +
                            "${String.format("%.0f MB", totalBytes / 1e6)} diterima."
                    )
                }
                if (partFile.length() <= 0L) {
                    throw IOException("File hasil unduhan kosong.")
                }
            }

            val finalFile = File(targetDir, safeFileName)
            if (!partFile.renameTo(finalFile)) {
                throw IOException("Gagal memindahkan unduhan ke penyimpanan final.")
            }
            finalFile
        } catch (throwable: Throwable) {
            // Never leave a partial file behind - not even on cancellation,
            // which is why the cleanup runs in NonCancellable context.
            withContext(NonCancellable) {
                runCatching { partFile.delete() }
            }
            throw throwable
        }
    }

    companion object {
        /** App-private directory every downloaded model is stored in. */
        fun modelsDir(context: Context): File = File(context.filesDir, MODELS_DIR_NAME)

        private const val MODELS_DIR_NAME = "models"
        private const val BUFFER_SIZE_BYTES = 64 * 1024
        private const val MIN_FREE_SPACE_BYTES = 512L * 1024 * 1024
        private const val EMIT_INTERVAL_MS = 400L
        private const val SPEED_WINDOW_MS = 2_000L
    }
}
