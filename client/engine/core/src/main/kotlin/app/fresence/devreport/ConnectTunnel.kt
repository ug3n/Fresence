package app.fresence.devreport

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import javax.net.SocketFactory

private const val TUNNEL_OK = "200"
private const val HEADER_END = "\r\n\r\n"

// The dev relay behind adb reverse answers only HTTP CONNECT, and OkHttp tunnels plain HTTP/1.1 requests never.
class ConnectTunnel(private val relay: InetSocketAddress) : SocketFactory() {
    override fun createSocket(): Socket = object : Socket() {
        override fun connect(endpoint: SocketAddress, timeout: Int) {
            super.connect(relay, timeout)
            val target = endpoint as InetSocketAddress
            val authority = "${target.hostString}:${target.port}"
            getOutputStream().apply {
                write("CONNECT $authority HTTP/1.1\r\nHost: $authority\r\n\r\n".toByteArray())
                flush()
            }
            val answer = readHeader(this)
            if (answer.substringBefore("\r\n").split(' ').getOrNull(1) != TUNNEL_OK) {
                close()
                throw IOException("relay_connect_refused")
            }
        }
    }

    override fun createSocket(host: String, port: Int): Socket = createSocket().also { it.connect(InetSocketAddress(host, port)) }

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket = unsupported()

    override fun createSocket(host: InetAddress, port: Int): Socket = createSocket().also { it.connect(InetSocketAddress(host, port)) }

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket = unsupported()

    private fun unsupported(): Nothing = throw UnsupportedOperationException("relay_bind_unsupported")
}

private fun readHeader(socket: Socket): String {
    val input = socket.getInputStream()
    val read = StringBuilder()
    while (!read.endsWith(HEADER_END)) {
        val next = input.read()
        if (next < 0) throw IOException("relay_closed")
        read.append(next.toChar())
    }
    return read.toString()
}
