package ao.sampaio.vpn

import android.content.SharedPreferences
import android.util.Base64
import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Proxy
import com.jcraft.jsch.Session
import com.jcraft.jsch.SocketFactory
import com.jcraft.jsch.UserInfo
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.concurrent.thread

/** Liga por SSH (direto ou dentro de SSL) e oferece um proxy SOCKS5 local com palavra-passe. */
class SshTunnel(private val profile: Profile, private val hostKeys: SharedPreferences) {
    private var session: Session? = null
    private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()

    fun start(): XrayConfig.Socks {
        connect()
        val s = ServerSocket(0, 100, InetAddress.getByName("127.0.0.1"))
        server = s
        val socks = XrayConfig.Socks(s.localPort, "sampaio", UUID.randomUUID().toString())
        thread {
            while (!s.isClosed) {
                val client = runCatching { s.accept() }.getOrNull() ?: break
                pool.execute { runCatching { serve(client, socks) }; runCatching { client.close() } }
            }
        }
        return socks
    }

    fun stop() {
        runCatching { server?.close() }
        runCatching { session?.disconnect() }
        pool.shutdownNow()
    }

    @Synchronized
    private fun connect(): Session {
        session?.takeIf { it.isConnected }?.let { return it }
        // Curvas modernas em Android através do BouncyCastle
        JSch.setConfig("ssh-ed25519", "com.jcraft.jsch.bc.SignatureEd25519")
        JSch.setConfig("xdh", "com.jcraft.jsch.bc.XDH")
        val jsch = JSch()
        jsch.hostKeyRepository = Remember(hostKeys, "${profile.host}:${profile.port}")
        val s = jsch.getSession(profile.user, profile.host, profile.port)
        s.setPassword(profile.secret)
        s.setConfig("StrictHostKeyChecking", "yes")
        s.setConfig("PreferredAuthentications", "password,keyboard-interactive")
        s.serverAliveInterval = 20_000
        if (profile.type == Type.SSH_SSL) s.setProxy(Tls())
        s.connect(20_000)
        session = s
        return s
    }

    private fun serve(client: Socket, socks: XrayConfig.Socks) {
        val input = DataInputStream(client.getInputStream())
        val out = client.getOutputStream()
        fun bytes(n: Int) = ByteArray(n).also { input.readFully(it) }
        fun text() = String(bytes(input.readUnsignedByte()))

        if (input.readUnsignedByte() != 5) return
        bytes(input.readUnsignedByte())
        out.write(byteArrayOf(5, 2)); out.flush()
        input.readUnsignedByte()
        val ok = text() == socks.user && text() == socks.pass
        out.write(byteArrayOf(1, if (ok) 0 else 1)); out.flush()
        if (!ok) return

        val request = bytes(4)
        if (request[1].toInt() != 1) return
        val host = when (request[3].toInt()) {
            1 -> InetAddress.getByAddress(bytes(4)).hostAddress!!
            3 -> text()
            4 -> InetAddress.getByAddress(bytes(16)).hostAddress!!
            else -> return
        }
        val port = input.readUnsignedShort()

        val channel = connect().openChannel("direct-tcpip") as ChannelDirectTCPIP
        channel.setHost(host)
        channel.setPort(port)
        val fromServer = channel.inputStream
        val toServer = channel.outputStream
        try {
            channel.connect(15_000)
            out.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0)); out.flush()
            pool.execute { copy(input, toServer); runCatching { toServer.close() } }
            copy(fromServer, out)
        } finally {
            channel.disconnect()
        }
    }

    private fun copy(from: InputStream, to: OutputStream) {
        val buffer = ByteArray(16 * 1024)
        runCatching {
            while (true) {
                val n = from.read(buffer)
                if (n < 0) break
                to.write(buffer, 0, n)
                to.flush()
            }
        }
    }

    /** SSH dentro de SSL, com o certificado verificado. */
    private class Tls : Proxy {
        private var socket: SSLSocket? = null
        override fun connect(factory: SocketFactory?, host: String, port: Int, timeout: Int) {
            val plain = Socket()
            plain.connect(InetSocketAddress(host, port), timeout)
            val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, host, port, true) as SSLSocket
            tls.soTimeout = timeout
            tls.startHandshake()
            require(HttpsURLConnection.getDefaultHostnameVerifier().verify(host, tls.session)) {
                "O certificado SSL não corresponde a $host"
            }
            tls.soTimeout = 0
            socket = tls
        }
        override fun getInputStream(): InputStream = socket!!.inputStream
        override fun getOutputStream(): OutputStream = socket!!.outputStream
        override fun getSocket(): Socket? = socket
        override fun close() { runCatching { socket?.close() } }
    }

    /** Guarda a chave do servidor na primeira ligação e recusa se mudar. */
    private class Remember(private val store: SharedPreferences, private val id: String) : HostKeyRepository {
        override fun check(host: String?, key: ByteArray): Int {
            val now = Base64.encodeToString(key, Base64.NO_WRAP)
            val saved = store.getString(id, null)
            if (saved == null) store.edit().putString(id, now).apply()
            return if (saved == null || saved == now) HostKeyRepository.OK else HostKeyRepository.CHANGED
        }
        override fun add(hostkey: HostKey?, ui: UserInfo?) {}
        override fun remove(host: String?, type: String?) {}
        override fun remove(host: String?, type: String?, key: ByteArray?) {}
        override fun getKnownHostsRepositoryID() = "sampaio"
        override fun getHostKey(): Array<HostKey> = emptyArray()
        override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
    }
}
