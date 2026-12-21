package com.example.core.ssh

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Raw TCP Telnet client with RFC 854 IAC option negotiation (refusing unsupported options cleanly
 * while streaming printable ANSI/VT100 terminal output).
 */
class TelnetConnection(
    private val socket: Socket
) {
    private val rawIn: InputStream = socket.getInputStream()
    private val rawOut: OutputStream = socket.getOutputStream()

    val isConnected: Boolean get() = socket.isConnected && !socket.isClosed

    fun readFiltered(buffer: ByteArray): Int {
        val n = rawIn.read(buffer)
        if (n <= 0) return n
        val cleaned = ByteArrayOutputStream(n)
        var i = 0
        while (i < n) {
            val b = buffer[i].toInt() and 0xFF
            if (b == IAC && i + 1 < n) {
                val cmd = buffer[i + 1].toInt() and 0xFF
                when {
                    cmd == IAC -> {
                        cleaned.write(IAC)
                        i += 2
                    }
                    cmd in listOf(DO, DONT, WILL, WONT) && i + 2 < n -> {
                        val opt = buffer[i + 2].toInt() and 0xFF
                        respondNegotiation(cmd, opt)
                        i += 3
                    }
                    cmd == SB -> {
                        // Skip subnegotiation until IAC SE
                        i += 2
                        while (i + 1 < n) {
                            if ((buffer[i].toInt() and 0xFF) == IAC && (buffer[i + 1].toInt() and 0xFF) == SE) {
                                i += 2
                                break
                            }
                            i++
                        }
                    }
                    else -> i += 2
                }
            } else {
                cleaned.write(b)
                i++
            }
        }
        val outBytes = cleaned.toByteArray()
        System.arraycopy(outBytes, 0, buffer, 0, outBytes.size)
        return outBytes.size
    }

    fun write(data: ByteArray) {
        if (!isConnected) return
        synchronized(rawOut) {
            rawOut.write(data)
            rawOut.flush()
        }
    }

    fun close() {
        runCatching { socket.close() }
    }

    private fun respondNegotiation(cmd: Int, opt: Int) {
        val replyCmd = when (cmd) {
            DO -> WONT
            WILL -> DONT
            else -> return
        }
        runCatching {
            synchronized(rawOut) {
                rawOut.write(byteArrayOf(IAC.toByte(), replyCmd.toByte(), opt.toByte()))
                rawOut.flush()
            }
        }
    }

    companion object {
        private const val IAC = 255
        private const val DONT = 254
        private const val DO = 253
        private const val WONT = 252
        private const val WILL = 251
        private const val SB = 250
        private const val SE = 240

        suspend fun connect(host: String, port: Int, timeoutMs: Int = 10_000): TelnetConnection =
            withContext(Dispatchers.IO) {
                val socket = Socket()
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                socket.tcpNoDelay = true
                TelnetConnection(socket)
            }
    }
}
