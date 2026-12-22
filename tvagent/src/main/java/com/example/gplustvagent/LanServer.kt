package com.example.gplustvagent

import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

internal enum class NavigationAction { BACK, HOME, UP, DOWN, LEFT, RIGHT, OK }

internal enum class PlaybackCommand { STATUS, REQUEST, STOP }

internal enum class PointerAction { START, MOVE, CLICK, STOP }

internal enum class AppShortcut { YOUTUBE, ZARFILM, V2RAY }

internal enum class AppLaunchResult { OPENED, NOT_INSTALLED, FAILED }

internal enum class VpnCommandResult { SENT, NOT_INSTALLED, UNSUPPORTED, FAILED }

internal enum class VpnState { ON, OFF, UNKNOWN }

internal data class VolumeReply(val status: String, val body: String)

internal class LanServer(
    private val code: String,
    private val onListening: () -> Unit,
    private val onMessage: (String) -> Unit,
    private val onVolume: (Boolean) -> Boolean,
    private val mediaVolume: (target: Int?, expected: Int?) -> VolumeReply,
    private val onPlayback: (PlaybackCommand) -> String,
    private val playbackReference: (Long, Long) -> ByteArray,
    private val onPointer: (PointerAction, Int, Int) -> Boolean?,
    private val onNavigate: (NavigationAction) -> Boolean?,
    private val onAppLaunch: (AppShortcut) -> AppLaunchResult,
    private val onV2rayVpn: (Boolean) -> VpnCommandResult,
    private val vpnState: () -> VpnState,
    private val onError: (Exception) -> Unit,
    private val keyReport: () -> String? = { null },
) : AutoCloseable {
    private val server = ServerSocket().apply { reuseAddress = true }

    fun start() {
        thread(name = "tv-lan-server") {
            try {
                server.bind(InetSocketAddress(PORT))
                onListening()
                while (!server.isClosed) {
                    server.accept().use { socket ->
                        try {
                            handle(socket)
                        } catch (_: java.io.IOException) {
                            // A timed-out or disconnected client should not stop the listener.
                        }
                    }
                }
            } catch (error: Exception) {
                if (!server.isClosed) onError(error)
            }
        }
    }

    private fun handle(socket: Socket) {
        socket.soTimeout = 2_000
        val input = socket.getInputStream().buffered()
        val header = ByteArrayOutputStream()
        val delimiter = byteArrayOf(13, 10, 13, 10)
        val deadline = System.nanoTime() + 4_000_000_000L
        var matched = 0
        while (matched < delimiter.size) {
            if (header.size() >= 8192 || System.nanoTime() >= deadline) return
            val byte = input.read()
            if (byte == -1) return
            header.write(byte)
            matched = when (byte.toByte()) {
                delimiter[matched] -> matched + 1
                delimiter[0] -> 1
                else -> 0
            }
        }

        val lines = header.toString(Charsets.ISO_8859_1.name()).split("\r\n")
        val request = lines.first().split(' ')
        if (request.size != 3 || !request[2].startsWith("HTTP/1.")) {
            return reply(socket, "400 Bad Request", "Invalid request")
        }
        val route = request.take(2).joinToString(" ")
        if (route == "GET /health") return reply(socket, "200 OK", "OK")
        val navigationAction = NAVIGATION_ROUTES[route]
        val appShortcut = APP_ROUTES[route]
        val vpnStart = VPN_ROUTES[route]
        val playbackCommand = PLAYBACK_ROUTES[route]
        val reference = referenceRoute.matchEntire(route)
        val pointerMotion = pointerMotionRoute.matchEntire(route)
        val pointerAction = when {
            route == "POST /pointer/start" -> PointerAction.START
            route == "POST /pointer/stop" -> PointerAction.STOP
            pointerMotion?.groupValues?.get(1) == "click" -> PointerAction.CLICK
            pointerMotion != null -> PointerAction.MOVE
            else -> null
        }
        if (route !in CONTROL_ROUTES && navigationAction == null && appShortcut == null && vpnStart == null && pointerAction == null && playbackCommand == null &&
            reference == null && route != KEY_REPORT_ROUTE && !volumeSetRoute.matches(route)
        ) {
            return reply(socket, "404 Not Found", "Unknown command")
        }
        val headers = lines.drop(1).mapNotNull { line ->
            val colon = line.indexOf(':')
            if (colon < 1) null else line.substring(0, colon).lowercase() to line.substring(colon + 1).trim()
        }.toMap()
        if (headers["x-bridge-code"] != code) {
            return reply(socket, "403 Forbidden", "Check the connection code shown on the TV")
        }
        if (server.isClosed) return

        if (route == "GET /vpn/status") {
            return reply(socket, "200 OK", vpnState().name.lowercase())
        }

        if (reference != null) {
            val (capture, after) = reference.destructured
            return reply(socket, "200 OK", playbackReference(capture.toLong(), after.toLong()), "application/octet-stream")
        }
        if (playbackCommand != null) {
            return reply(socket, "200 OK", onPlayback(playbackCommand), "application/json")
        }
        if (pointerAction != null) {
            val x = pointerMotion?.groupValues?.get(2)?.toInt() ?: 0
            val y = pointerMotion?.groupValues?.get(3)?.toInt() ?: 0
            if (x !in -2048..2048 || y !in -2048..2048) {
                return reply(socket, "400 Bad Request", "Pointer movement is out of range")
            }
            return when (onPointer(pointerAction, x, y)) {
                true -> reply(socket, "204 No Content", "")
                false -> if (pointerAction == PointerAction.CLICK) {
                    reply(socket, "422 Unprocessable Content", "Could not click at the TV pointer")
                } else {
                    reply(socket, "409 Conflict", "The TV pointer is unavailable")
                }
                null -> reply(socket, "428 Precondition Required", "Enable the GPlus TV Navigation accessibility service")
            }
        }

        if (route == "GET /volume") {
            val result = mediaVolume(null, null)
            return reply(socket, result.status, result.body)
        }
        if (volumeSetRoute.matches(route)) {
            val target = route.substringAfterLast('/').toIntOrNull()
                ?: return reply(socket, "400 Bad Request", "Invalid volume")
            val expected = headers["x-expected-volume"]?.let {
                it.toIntOrNull() ?: return reply(socket, "400 Bad Request", "Invalid expected volume")
            }
            val result = mediaVolume(target, expected)
            return reply(socket, result.status, result.body)
        }

        if (route == KEY_REPORT_ROUTE) {
            val report = keyReport()
            if (report == null) reply(socket, "204 No Content", "")
            else reply(socket, "200 OK", report)
            return
        }

        if (navigationAction != null) {
            when (onNavigate(navigationAction)) {
                true -> reply(socket, "200 OK", "Navigation command sent")
                false -> reply(socket, "409 Conflict", "The TV did not perform this navigation action")
                null -> reply(socket, "428 Precondition Required", "Enable the GPlus TV Navigation accessibility service")
            }
            return
        }

        if (appShortcut != null) {
            return when (onAppLaunch(appShortcut)) {
                AppLaunchResult.OPENED -> reply(socket, "200 OK", "App opened")
                AppLaunchResult.NOT_INSTALLED -> reply(socket, "404 Not Found", "App not installed on TV")
                AppLaunchResult.FAILED -> reply(socket, "409 Conflict", "TV could not open app")
            }
        }
        if (vpnStart != null) {
            return when (onV2rayVpn(vpnStart)) {
                VpnCommandResult.SENT -> reply(socket, "202 Accepted", "VPN command sent to v2rayNG")
                VpnCommandResult.NOT_INSTALLED -> reply(socket, "404 Not Found", "v2rayNG is not installed")
                VpnCommandResult.UNSUPPORTED -> reply(socket, "409 Conflict", "This v2rayNG version has no Tasker receiver")
                VpnCommandResult.FAILED -> reply(socket, "500 Internal Server Error", "Could not send the VPN command")
            }
        }

        if (route == "POST /message") {
            val length = headers["content-length"]?.toIntOrNull()
            if (length == null || length < 0) return reply(socket, "400 Bad Request", "Invalid message length")
            if (length > 4096) return reply(socket, "413 Content Too Large", "Message is too long")
            val body = ByteArray(length)
            var offset = 0
            while (offset < length) {
                if (System.nanoTime() >= deadline) return
                val count = input.read(body, offset, length - offset)
                if (count < 0) return
                offset += count
            }
            if (server.isClosed) return
            val message = body.toString(Charsets.UTF_8).take(1000).ifBlank { "(empty message)" }
            onMessage(message)
            reply(socket, "200 OK", "Message sent")
        } else if (onVolume(route == "POST /volume/up")) {
            reply(socket, "200 OK", "Volume command sent")
        } else {
            reply(socket, "409 Conflict", "The TV does not allow this volume change")
        }
    }

    private fun reply(socket: Socket, status: String, message: String, contentType: String = "text/plain") {
        reply(socket, status, message.toByteArray(Charsets.UTF_8), "$contentType; charset=utf-8")
    }

    private fun reply(socket: Socket, status: String, body: ByteArray, contentType: String) {
        val header = if (status.startsWith("204 ")) {
            "HTTP/1.1 $status\r\nConnection: close\r\n\r\n"
        } else {
            "HTTP/1.1 $status\r\nContent-Type: $contentType\r\n" +
                "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        }
        socket.getOutputStream().apply {
            write(header.toByteArray(Charsets.US_ASCII))
            write(body)
            flush()
        }
    }

    override fun close() {
        server.close()
    }

    companion object {
        const val PORT = 8765
        private val referenceRoute = Regex("GET /playback/reference/([0-9]{1,18})/([0-9]{1,18})")
        private val pointerMotionRoute = Regex("POST /pointer/(move|click)/(-?[0-9]{1,4})/(-?[0-9]{1,4})")
        private val volumeSetRoute = Regex("POST /volume/set/[0-9]{1,10}")
        private const val KEY_REPORT_ROUTE = "GET /diagnostics/keys"
        private val CONTROL_ROUTES = setOf(
            "POST /message", "POST /volume/up", "POST /volume/down", "GET /volume", "GET /vpn/status",
        )
        private val PLAYBACK_ROUTES = mapOf(
            "GET /playback/status" to PlaybackCommand.STATUS,
            "POST /playback/start" to PlaybackCommand.REQUEST,
            "POST /playback/stop" to PlaybackCommand.STOP,
        )
        private val NAVIGATION_ROUTES = mapOf(
            "POST /navigation/back" to NavigationAction.BACK,
            "POST /navigation/home" to NavigationAction.HOME,
            "POST /navigation/up" to NavigationAction.UP,
            "POST /navigation/down" to NavigationAction.DOWN,
            "POST /navigation/left" to NavigationAction.LEFT,
            "POST /navigation/right" to NavigationAction.RIGHT,
            "POST /navigation/ok" to NavigationAction.OK,
        )
        private val APP_ROUTES = mapOf(
            "POST /apps/youtube" to AppShortcut.YOUTUBE,
            "POST /apps/zarfilm" to AppShortcut.ZARFILM,
            "POST /apps/v2ray" to AppShortcut.V2RAY,
        )
        private val VPN_ROUTES = mapOf(
            "POST /vpn/v2ray/start" to true,
            "POST /vpn/v2ray/stop" to false,
        )
    }
}
