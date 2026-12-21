package com.example.core.ssh

import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.Session
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * RFC 1928 SOCKS5 proxy server bound locally (e.g., 127.0.0.1:1080) that tunnels
 * CONNECT requests through an active SSH session via ChannelDirectTCPIP (ssh -D).
 */
class DynamicSocksProxyServer(
    private val bindAddress: String,
    private val localPort: Int,
    private val sshSession: Session
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    fun start() {
        val addr = InetAddress.getByName(bindAddress.ifBlank { "127.0.0.1" })
        val socket = ServerSocket(localPort, 50, addr)
        serverSocket = socket

        acceptJob = scope.launch {
            while (isActive && !socket.isClosed && sshSession.isConnected) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                launch { handleClient(client) }
            }
        }
    }

    fun stop() {
        runCatching { serverSocket?.close() }
        acceptJob?.cancel()
        scope.cancel()
    }

    private fun handleClient(client: Socket) {
        var channel: ChannelDirectTCPIP? = null
        try {
            client.soTimeout = 30_000
            val input = DataInputStream(client.getInputStream())
            val output = client.getOutputStream()

            val version = input.readUnsignedByte()
            if (version != 0x05) return
            val nMethods = input.readUnsignedByte()
            val methods = ByteArray(nMethods)
            input.readFully(methods)
            // Select NO AUTHENTICATION REQUIRED (0x00)
            output.write(byteArrayOf(0x05, 0x00))
            output.flush()

            val reqVer = input.readUnsignedByte()
            val cmd = input.readUnsignedByte()
            input.readUnsignedByte() // RSV
            val atyp = input.readUnsignedByte()
            if (reqVer != 0x05 || cmd != 0x01) {
                output.write(byteArrayOf(0x05, 0x07, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
                output.flush()
                return
            }

            val targetHost = when (atyp) {
                0x01 -> {
                    val ipv4 = ByteArray(4).also { input.readFully(it) }
                    InetAddress.getByAddress(ipv4).hostAddress ?: return
                }
                0x03 -> {
                    val len = input.readUnsignedByte()
                    val domain = ByteArray(len).also { input.readFully(it) }
                    String(domain, Charsets.US_ASCII)
                }
                0x04 -> {
                    val ipv6 = ByteArray(16).also { input.readFully(it) }
                    InetAddress.getByAddress(ipv6).hostAddress ?: return
                }
                else -> return
            }
            val targetPort = input.readUnsignedShort()

            channel = sshSession.openChannel("direct-tcpip") as ChannelDirectTCPIP
            channel.setHost(targetHost)
            channel.setPort(targetPort)
            val chIn = channel.inputStream
            val chOut = channel.outputStream
            channel.connect(15_000)

            // Reply succeeded
            output.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            output.flush()
            client.soTimeout = 0

            val t1 = scope.launch { pipe(input, chOut) }
            val t2 = scope.launch { pipe(chIn, output) }
            while (t1.isActive && t2.isActive && !client.isClosed && channel.isConnected) {
                Thread.sleep(50)
            }
            t1.cancel()
            t2.cancel()
        } catch (_: Throwable) {
            runCatching {
                client.getOutputStream().write(byteArrayOf(0x05, 0x04, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            }
        } finally {
            runCatching { channel?.disconnect() }
            runCatching { client.close() }
        }
    }

    private fun pipe(src: InputStream, dst: OutputStream) {
        val buf = ByteArray(8192)
        try {
            while (true) {
                val n = src.read(buf)
                if (n <= 0) break
                dst.write(buf, 0, n)
                dst.flush()
            }
        } catch (_: Throwable) {
        }
    }
}
