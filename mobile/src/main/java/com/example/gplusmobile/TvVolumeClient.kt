package com.example.gplusmobile

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal data class TvConnection(val host: String, val code: String)

internal data class VolumeResponse(val volume: TvVolume, val changedElsewhere: Boolean)

internal class VolumeRequestException(message: String) : IOException(message)

internal object TvVolumeClient {
    fun request(tv: TvConnection, target: Int? = null, expected: Int? = null): VolumeResponse {
        val path = if (target == null) "/volume" else "/volume/set/$target"
        val connection = URL("http", tv.host, 8765, path).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 2_500
            connection.readTimeout = 2_500
            connection.setRequestProperty("X-Bridge-Code", tv.code)
            if (target != null) connection.requestMethod = "POST"
            if (expected != null) connection.setRequestProperty("X-Expected-Volume", expected.toString())
            val status = connection.responseCode
            when (status) {
                200, 412 -> {
                    val stream = if (status == 200) connection.inputStream else connection.errorStream
                    val bytes = ByteArray(97)
                    val size = stream?.use {
                        var count = 0
                        while (count < bytes.size) {
                            val read = it.read(bytes, count, bytes.size - count)
                            if (read < 0) break
                            count += read
                        }
                        count
                    } ?: 0
                    if (size == bytes.size) throw VolumeRequestException("Invalid volume response from TV.")
                    return VolumeResponse(parse(String(bytes, 0, size, Charsets.UTF_8)), status == 412)
                }
                403 -> throw VolumeRequestException("Check the eight-digit code shown on the TV.")
                404 -> throw VolumeRequestException("Update GPlus TV Agent to use Sound Settings.")
                409 -> throw VolumeRequestException("The TV cannot apply this media volume.")
                else -> throw VolumeRequestException("TV volume request returned HTTP $status.")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun parse(body: String): TvVolume {
        val fields = body.split(',')
        if (fields.size == 4) {
            val level = fields[0].toIntOrNull()
            val min = fields[1].toIntOrNull()
            val max = fields[2].toIntOrNull()
            val adjustable = fields[3].toBooleanStrictOrNull()
            if (level != null && min != null && max != null && min >= 0 && level in min..max && adjustable != null) {
                return TvVolume(level, min, max, adjustable)
            }
        }
        throw VolumeRequestException("Invalid volume response from TV.")
    }
}
