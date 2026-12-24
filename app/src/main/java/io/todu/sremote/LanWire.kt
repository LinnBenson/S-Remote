package io.todu.sremote

import java.io.*
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64

/** 只提供内置页面与同源 WebSocket。限制首部、帧长和协议种类，不解析文件路径。 */
internal class LanWire(socket: Socket) {
    private val secure = socket is javax.net.ssl.SSLSocket
    private val input = DataInputStream(socket.getInputStream().buffered())
    private val mask = ByteArray(4)
    private val output = socket.getOutputStream().buffered()
    private var remaining = 12288

    private fun line(): String = buildString {
        while (true) {
            require(--remaining > 0)
            val b = input.read()
            if (b == 13) {
                require(input.read() == 10)
                break
            }
            require(b in 32..126)
            append(b.toChar())
        }
    }

    fun open(host: String, assets: Map<String, ByteArray>): Boolean {
        val scheme = if (secure) "https" else "http"
        val ws = if (secure) "wss" else "ws"
        val request = line().split(' ')
        require(request.size == 3 && request[0] == "GET" && request[2] == "HTTP/1.1")
        val headers = mutableMapOf<String, String>()
        while (true) {
            val h = line()
            if (h.isEmpty()) break
            val name = h.substringBefore(':').lowercase()
            require(headers.put(name, h.substringAfter(':').trim()) == null)
        }
        require(headers["host"] == host)
        val path = request[1]
        if (path != "/input") {
            val body = assets[path] ?: byteArrayOf()
            val status = if (body.isEmpty()) "404 Not Found" else "200 OK"
            val type = when (path) {
                "/deck.js", "/sounds.js" -> "text/javascript"
                "/deck.css" -> "text/css"
                "/manifest.webmanifest" -> "application/manifest+json"
                "/icon-180.png", "/icon-192.png", "/icon-512.png" -> "image/png"
                else -> if (path.endsWith(".wav")) "audio/wav" else "text/html"
            }
            val policy = "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; " +
                "manifest-src 'self'; img-src 'self'; " +
                "connect-src 'self' $ws://$host; frame-ancestors 'none'; base-uri 'none'; form-action 'none'"
            output.write(("HTTP/1.1 $status\r\nContent-Type: $type; charset=utf-8\r\n" +
                "Cache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nContent-Security-Policy: $policy\r\n" +
                "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray())
            output.write(body)
            output.flush()
            return false
        }
        require(headers["origin"] == "$scheme://$host" && headers["upgrade"].equals("websocket", true))
        require(headers["connection"]?.split(',')?.any { it.trim().equals("upgrade", true) } == true)
        require(headers["sec-websocket-version"] == "13")
        val key = requireNotNull(headers["sec-websocket-key"])
        require(Base64.getDecoder().decode(key).size == 16)
        val nonce = key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        val accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest(nonce.toByteArray()))
        output.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\n" +
            "Connection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n").toByteArray())
        output.flush()
        return true
    }

    private fun byte(): Int = input.read().also { if (it == -1) throw EOFException() }

    /** 浏览器发来的帧必须带掩码，输入事件不接受分片或压缩。 */
    fun read(limit: Int): Pair<Int, ByteArray> {
        val first = byte()
        require(first in 129..130 || first in 136..138)
        val head = byte()
        require(head in 128..254)
        val n = if (head == 254) byte() * 256 + byte() else head and 127
        require(n <= limit && (first < 136 || n <= 125))
        // 每个连接只有一个读取协程。按帧读满再解掩码，避免逐字节访问缓冲流。
        input.readFully(mask)
        val payload = ByteArray(n)
        input.readFully(payload)
        for (i in payload.indices) {
            payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
        }
        return (first and 15) to payload
    }

    @Synchronized
    fun write(bytes: ByteArray, opcode: Int = 1) {
        require(bytes.size <= 65535)
        output.write(128 or opcode)
        if (bytes.size >= 126) {
            output.write(126)
            output.write(bytes.size shr 8)
        }
        output.write(bytes.size)
        output.write(bytes)
        output.flush()
    }
}
