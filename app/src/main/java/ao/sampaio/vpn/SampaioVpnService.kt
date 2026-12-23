package ao.sampaio.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import go.Seq
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray
import java.util.concurrent.Executors

class SampaioVpnService : VpnService() {
    enum class State { OFF, CONNECTING, ON }

    companion object {
        const val STOP = "ao.sampaio.vpn.STOP"
        @Volatile var state = State.OFF
        @Volatile var error: String? = null
        @Volatile var sent = 0L
        @Volatile var received = 0L
    }

    private val worker = Executors.newSingleThreadExecutor()
    private var tun: ParcelFileDescriptor? = null
    private var core: CoreController? = null
    private var ssh: SshTunnel? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            worker.execute { shutdown(); stopSelf() }
        } else {
            startForeground(1, notification())
            state = State.CONNECTING
            error = null
            worker.execute {
                try {
                    connect()
                    state = State.ON
                } catch (e: Throwable) {
                    error = e.message ?: e.toString()
                    shutdown()
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun connect() {
        release()
        sent = 0
        received = 0
        val store = Store(this)
        val profile = requireNotNull(store.selected()) { "Escolhe um servidor" }
        profile.problem()?.let { throw IllegalArgumentException(it) }

        var socks: XrayConfig.Socks? = null
        if (profile.type == Type.SSH || profile.type == Type.SSH_SSL) {
            val tunnel = SshTunnel(profile, getSharedPreferences("hostkeys", MODE_PRIVATE))
            ssh = tunnel
            socks = tunnel.start()
        }

        val builder = Builder().setSession("Sampaio VPN").setMtu(1500).addAddress("10.10.10.2", 30)
        val wg = if (profile.type == Type.WIREGUARD) WireGuardConf.parse(profile.wireguard) else null
        if (wg != null && !wg.fullTunnel) {
            // Configuração parcial: só as redes indicadas passam pela VPN
            for (cidr in wg.allowedIps) {
                val address = cidr.substringBefore('/')
                val bits = cidr.substringAfter('/', if (':' in address) "128" else "32").toInt()
                if (':' in address) builder.addAddress("fd00::2", 126)
                builder.addRoute(address, bits)
            }
        } else {
            builder.addRoute("0.0.0.0", 0).addAddress("fd00::2", 126).addRoute("::", 0).addDnsServer("10.10.10.1")
        }
        // A própria app fica fora do túnel, para o motor conseguir chegar ao servidor
        // Com apps escolhidas, só essas entram (e a Sampaio VPN já fica de fora)
        if (store.apps.isEmpty()) {
            builder.addDisallowedApplication(packageName)
        } else {
            val added = store.apps.count { runCatching { builder.addAllowedApplication(it) }.isSuccess }
            require(added > 0) { "A app escolhida não está instalada" }
        }
        val descriptor = requireNotNull(builder.establish()) { "O Android não autorizou a VPN" }
        tun = descriptor

        Seq.setContext(applicationContext)
        Libv2ray.initCoreEnv(filesDir.absolutePath, "")
        val controller = Libv2ray.newCoreController(object : CoreCallbackHandler {
            override fun startup(): Long = 0
            override fun shutdown(): Long = 0
            override fun onEmitStatus(code: Long, message: String?): Long = 0
        })
        core = controller
        controller.startLoop(XrayConfig.build(profile, store.dns, socks), descriptor.fd)
    }

    /** Soma ao total o tráfego desde a última leitura. */
    fun readStats() {
        val text = core?.queryAllOutboundTrafficStats() ?: return
        for (entry in text.split(';')) {
            val parts = entry.split(',')
            if (parts.size != 3 || parts[0] != "proxy") continue
            val value = parts[2].toLongOrNull() ?: continue
            if (parts[1] == "uplink") sent += value else received += value
        }
    }

    private val ticker = android.os.Handler(android.os.Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            if (state == State.ON) worker.execute { runCatching { readStats() } }
            ticker.postDelayed(this, 1000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        ticker.post(tick)
    }

    private fun release() {
        runCatching { core?.stopLoop() }
        runCatching { ssh?.stop() }
        runCatching { tun?.close() }
        core = null
        ssh = null
        tun = null
    }

    private fun shutdown() {
        release()
        state = State.OFF
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onRevoke() {
        worker.execute { shutdown(); stopSelf() }
    }

    override fun onDestroy() {
        ticker.removeCallbacks(tick)
        worker.execute { release(); state = State.OFF }
        worker.shutdown()
        super.onDestroy()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("vpn", "VPN", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, SampaioVpnService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, "vpn")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Sampaio VPN")
            .setContentText("Serviço VPN ativo")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Desligar", stop).build())
            .build()
    }
}
