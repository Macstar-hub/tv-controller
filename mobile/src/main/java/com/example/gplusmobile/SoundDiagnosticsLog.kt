package com.example.gplusmobile

import android.content.ContentResolver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

internal data class SoundLogEntry(
    val timeMs: Long,
    val event: String,
    val mode: String,
    val state: String,
    val rawDb: Double?,
    val fastDb: Double?,
    val slowDb: Double?,
    val baselineDb: Double?,
    val fastDelta: Double?,
    val slowDelta: Double?,
    val increaseThreshold: Double?,
    val tvVolume: Int?,
    val tvMinimum: Int?,
    val tvMaximum: Int?,
    val tvReadbackAgeMs: Long?,
    val target: Int?,
    val increaseCooldownMs: Long,
    val decreaseCooldownMs: Long,
    val detail: String,
) {
    fun csv(timestamp: String) = listOf(
        timestamp, event, mode, state, db(rawDb), db(fastDb), db(slowDb), db(baselineDb),
        db(fastDelta), db(slowDelta), db(increaseThreshold), tvVolume, tvMinimum, tvMaximum,
        tvReadbackAgeMs, target, increaseCooldownMs, decreaseCooldownMs, detail,
    ).joinToString(",") { value ->
        val text = value?.toString().orEmpty()
        if (text.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"${text.replace("\"", "\"\"")}\""
        } else text
    }

    private fun db(value: Double?) = value?.let { String.format(Locale.US, "%.2f", it) }
}

internal class SoundDiagnosticsLog(directory: File) {
    private val current = File(directory, "adaptive-current.csv")
    private val previous = File(directory, "adaptive-previous.csv")
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val clock = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)
    @Volatile var writeFailed = false
        private set

    fun append(entry: SoundLogEntry) {
        worker.execute {
            writeFailed = try {
                if (current.length() >= FILE_LIMIT_BYTES) {
                    if (previous.exists() && !previous.delete()) throw IOException("Could not rotate old log")
                    if (!current.renameTo(previous)) throw IOException("Could not rotate current log")
                }
                current.appendText(entry.csv(clock.format(Date(entry.timeMs))) + "\n")
                false
            } catch (_: IOException) {
                true
            }
        }
    }

    fun export(resolver: ContentResolver, destination: Uri, onComplete: (Boolean) -> Unit) {
        worker.execute {
            val result = try {
                val stream = resolver.openOutputStream(destination, "wt") ?: throw IOException("Cannot open destination")
                stream.buffered().use { output ->
                    output.write((HEADER + "\n").toByteArray())
                    for (file in listOf(previous, current)) {
                        if (file.isFile) file.inputStream().use { it.copyTo(output) }
                    }
                }
                true
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
            main.post { onComplete(result) }
        }
    }

    companion object {
        private const val FILE_LIMIT_BYTES = 512 * 1024L
        internal const val HEADER = "timestamp,event,mode,state,raw_dbfs,fast_ema_dbfs,slow_ema_dbfs,baseline_dbfs," +
            "fast_delta_db,slow_delta_db,increase_threshold_db,tv_volume,tv_min,tv_max,tv_readback_age_ms," +
            "requested_tv_volume,increase_cooldown_ms,decrease_cooldown_ms,detail"
    }
}
