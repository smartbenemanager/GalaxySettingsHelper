// Adapted from RikkaApps/Shizuku v13.6.0 (Apache-2.0). See THIRD_PARTY_NOTICES.md.
package local.goodlock.updatecontrol.adb

import local.goodlock.updatecontrol.adb.AdbProtocol.A_CLSE
import local.goodlock.updatecontrol.adb.AdbProtocol.A_CNXN
import local.goodlock.updatecontrol.adb.AdbProtocol.A_MAXDATA
import local.goodlock.updatecontrol.adb.AdbProtocol.A_OKAY
import local.goodlock.updatecontrol.adb.AdbProtocol.A_OPEN
import local.goodlock.updatecontrol.adb.AdbProtocol.A_STLS
import local.goodlock.updatecontrol.adb.AdbProtocol.A_STLS_VERSION
import local.goodlock.updatecontrol.adb.AdbProtocol.A_VERSION
import local.goodlock.updatecontrol.adb.AdbProtocol.A_WRTE
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket

internal const val LOOPBACK = "127.0.0.1"
internal const val SOCKET_TIMEOUT_MS = 8_000

internal class AdbClient(private val port: Int, private val key: AdbKey) : Closeable {

    private lateinit var socket: Socket
    private lateinit var plainInputStream: DataInputStream
    private lateinit var plainOutputStream: DataOutputStream

    private var useTls = false

    private lateinit var tlsSocket: SSLSocket
    private lateinit var tlsInputStream: DataInputStream
    private lateinit var tlsOutputStream: DataOutputStream

    private val inputStream get() = if (useTls) tlsInputStream else plainInputStream
    private val outputStream get() = if (useTls) tlsOutputStream else plainOutputStream

    fun connect() {
        socket = Socket()
        socket.connect(InetSocketAddress(LOOPBACK, port), SOCKET_TIMEOUT_MS)
        socket.soTimeout = SOCKET_TIMEOUT_MS
        socket.tcpNoDelay = true
        plainInputStream = DataInputStream(socket.getInputStream())
        plainOutputStream = DataOutputStream(socket.getOutputStream())

        write(A_CNXN, A_VERSION, A_MAXDATA, "host::")

        check(read().command == A_STLS) { "무선 디버깅 TLS 연결이 필요합니다." }
        write(A_STLS, A_STLS_VERSION, 0)

        tlsSocket = key.sslContext.socketFactory.createSocket(socket, LOOPBACK, port, true) as SSLSocket
        tlsSocket.soTimeout = SOCKET_TIMEOUT_MS
        try {
            tlsSocket.startHandshake()
            tlsInputStream = DataInputStream(tlsSocket.inputStream)
            tlsOutputStream = DataOutputStream(tlsSocket.outputStream)
            useTls = true

            // A peer certificate alert can arrive with the first TLS read on TLS 1.3.
            check(read().command == A_CNXN) { "무선 디버깅 연결이 승인되지 않았습니다." }
        } catch (failure: SSLException) {
            throw AdbPairingRequiredException.fromTlsFailure(failure)
        }
    }

    fun shellCommand(command: String, listener: ((ByteArray) -> Unit)?) {
        val localId = 1
        write(A_OPEN, localId, 0, "shell:$command")

        var message = read()
        when (message.command) {
            A_OKAY -> {
                while (true) {
                    message = read()
                    val remoteId = message.arg0
                    if (message.command == A_WRTE) {
                        if (message.data_length > 0) {
                            listener?.invoke(message.data!!)
                        }
                        write(A_OKAY, localId, remoteId)
                    } else if (message.command == A_CLSE) {
                        write(A_CLSE, localId, remoteId)
                        break
                    } else {
                        error("not A_WRTE or A_CLSE")
                    }
                }
            }
            A_CLSE -> {
                val remoteId = message.arg0
                write(A_CLSE, localId, remoteId)
            }
            else -> {
                error("not A_OKAY or A_CLSE")
            }
        }
    }

    private fun write(command: Int, arg0: Int, arg1: Int, data: ByteArray? = null) = write(AdbMessage(command, arg0, arg1, data))

    private fun write(command: Int, arg0: Int, arg1: Int, data: String) = write(AdbMessage(command, arg0, arg1, data))

    private fun write(message: AdbMessage) {
        outputStream.write(message.toByteArray())
        outputStream.flush()
    }

    private fun read(): AdbMessage {
        val buffer = ByteBuffer.allocate(AdbMessage.HEADER_LENGTH).order(ByteOrder.LITTLE_ENDIAN)

        inputStream.readFully(buffer.array())

        val command = buffer.int
        val arg0 = buffer.int
        val arg1 = buffer.int
        val dataLength = buffer.int
        val checksum = buffer.int
        val magic = buffer.int
        require(dataLength in 0..A_MAXDATA) { "Invalid ADB payload length: $dataLength" }
        val data = ByteArray(dataLength)
        inputStream.readFully(data)
        val message = AdbMessage(command, arg0, arg1, dataLength, checksum, magic, data)
        message.validateOrThrow()
        return message
    }

    override fun close() {
        if (::tlsSocket.isInitialized) runCatching { tlsSocket.close() }
        if (::socket.isInitialized) runCatching { socket.close() }
    }
}
