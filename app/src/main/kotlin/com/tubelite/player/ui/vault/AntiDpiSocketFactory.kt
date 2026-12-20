package com.tubelite.player.ui.vault

import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.Socket
import java.net.SocketAddress
import javax.net.SocketFactory

/**
 * RFC-compliant TCP ClientHello fragmenting SocketFactory (GoodbyeDPI / ByeDPI technique):
 * Splits the very first TLS ClientHello handshake packet (0x16 0x03 ...) into tiny TCP segments
 * with TCP_NODELAY enabled so stateless ISP TLS-SNI Deep Packet Inspection (VNPT/Viettel/FPT)
 * cannot match the blocked hostname, while legitimate HTTPS servers reassemble the TCP stream
 * transparently at full line speed with zero overhead after the handshake.
 */
class AntiDpiSocketFactory(
    private val isEnabled: () -> Boolean = { true }
) : SocketFactory() {

    private val delegate: SocketFactory = getDefault()

    override fun createSocket(): Socket = wrap(delegate.createSocket())

    override fun createSocket(host: String, port: Int): Socket =
        wrap(delegate.createSocket(host, port))

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        wrap(delegate.createSocket(host, port, localHost, localPort))

    override fun createSocket(host: InetAddress, port: Int): Socket =
        wrap(delegate.createSocket(host, port))

    override fun createSocket(
        address: InetAddress,
        port: Int,
        localAddress: InetAddress,
        localPort: Int
    ): Socket = wrap(delegate.createSocket(address, port, localAddress, localPort))

    private fun wrap(raw: Socket): Socket {
        return if (isEnabled()) FragmentingTlsSocket(raw) else raw
    }

    private class FragmentingTlsSocket(private val raw: Socket) : Socket() {

        @Volatile
        private var wrappedOut: OutputStream? = null

        override fun connect(endpoint: SocketAddress?) {
            raw.connect(endpoint)
        }

        override fun connect(endpoint: SocketAddress?, timeout: Int) {
            raw.connect(endpoint, timeout)
        }

        override fun bind(bindpoint: SocketAddress?) {
            raw.bind(bindpoint)
        }

        override fun getInetAddress(): InetAddress? = raw.inetAddress
        override fun getLocalAddress(): InetAddress = raw.localAddress
        override fun getPort(): Int = raw.port
        override fun getLocalPort(): Int = raw.localPort
        override fun getRemoteSocketAddress(): SocketAddress? = raw.remoteSocketAddress
        override fun getLocalSocketAddress(): SocketAddress? = raw.localSocketAddress
        override fun getInputStream(): InputStream = raw.getInputStream()

        override fun getOutputStream(): OutputStream {
            wrappedOut?.let { return it }
            val out = ClientHelloFragmentOutputStream(raw, raw.getOutputStream())
            wrappedOut = out
            return out
        }

        override fun setTcpNoDelay(on: Boolean) {
            raw.tcpNoDelay = on
        }

        override fun getTcpNoDelay(): Boolean = raw.tcpNoDelay
        override fun setSoLinger(on: Boolean, linger: Int) = raw.setSoLinger(on, linger)
        override fun getSoLinger(): Int = raw.soLinger
        override fun setSoTimeout(timeout: Int) {
            raw.soTimeout = timeout
        }

        override fun getSoTimeout(): Int = raw.soTimeout
        override fun setSendBufferSize(size: Int) {
            raw.sendBufferSize = size
        }

        override fun getSendBufferSize(): Int = raw.sendBufferSize
        override fun setReceiveBufferSize(size: Int) {
            raw.receiveBufferSize = size
        }

        override fun getReceiveBufferSize(): Int = raw.receiveBufferSize
        override fun setKeepAlive(on: Boolean) {
            raw.keepAlive = on
        }

        override fun getKeepAlive(): Boolean = raw.keepAlive
        override fun setTrafficClass(tc: Int) {
            raw.trafficClass = tc
        }

        override fun getTrafficClass(): Int = raw.trafficClass
        override fun setReuseAddress(on: Boolean) {
            raw.reuseAddress = on
        }

        override fun getReuseAddress(): Boolean = raw.reuseAddress
        override fun close() = raw.close()
        override fun shutdownInput() = raw.shutdownInput()
        override fun shutdownOutput() = raw.shutdownOutput()
        override fun isConnected(): Boolean = raw.isConnected
        override fun isBound(): Boolean = raw.isBound
        override fun isClosed(): Boolean = raw.isClosed
        override fun isInputShutdown(): Boolean = raw.isInputShutdown
        override fun isOutputShutdown(): Boolean = raw.isOutputShutdown
    }

    private class ClientHelloFragmentOutputStream(
        private val socket: Socket,
        out: OutputStream
    ) : FilterOutputStream(out) {

        @Volatile
        private var handshakeProcessed = false

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (!handshakeProcessed && isTlsClientHello(b, off, len)) {
                handshakeProcessed = true
                runCatching { socket.tcpNoDelay = true }
                val slices = computeClientHelloSlices(len)
                var cursor = off
                for (idx in slices.indices) {
                    val sliceLen = slices[idx]
                    out.write(b, cursor, sliceLen)
                    out.flush()
                    cursor += sliceLen
                    // Short 2ms pacing on the initial slices prevents kernel TCP coalescing
                    if (idx < 3) {
                        runCatching { Thread.sleep(2) }
                    }
                }
                return
            }
            handshakeProcessed = true
            out.write(b, off, len)
        }

        override fun write(b: Int) {
            handshakeProcessed = true
            out.write(b)
        }
    }

    companion object {
        fun isTlsClientHello(bytes: ByteArray, offset: Int, length: Int): Boolean {
            if (length < 40 || offset + 5 >= bytes.size) return false
            // TLS Record Header: ContentType=0x16 (Handshake), MajorVersion=0x03, HandshakeType=0x01 (ClientHello)
            return bytes[offset] == 0x16.toByte() &&
                bytes[offset + 1] == 0x03.toByte() &&
                bytes[offset + 5] == 0x01.toByte()
        }

        /**
         * Splits a TLS ClientHello into small initial TCP segments (2 bytes + 16-byte slices across SNI)
         * then flushes the remainder cleanly so DPI cannot assemble the SNI from a single packet.
         */
        fun computeClientHelloSlices(totalLength: Int): List<Int> {
            if (totalLength <= 8) return listOf(totalLength)
            val result = ArrayList<Int>()
            var remaining = totalLength

            // Slice 1: split inside TLS record header (first 2 bytes)
            val first = minOf(2, remaining)
            result.add(first)
            remaining -= first

            // Next 8 slices of 20 bytes each (160 bytes covers the entire SNI extension!)
            var count = 0
            while (remaining > 0 && count < 8) {
                val chunk = minOf(20, remaining)
                result.add(chunk)
                remaining -= chunk
                count++
            }

            if (remaining > 0) {
                result.add(remaining)
            }
            return result
        }
    }
}
