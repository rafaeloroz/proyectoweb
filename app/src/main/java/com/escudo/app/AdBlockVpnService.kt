package com.escudo.app

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * VPN local que solo intercepta el tráfico DNS. El resto del tráfico no pasa por aquí.
 * Los dominios de anuncios se responden con 0.0.0.0; los demás se reenvían a un DNS público.
 */
class AdBlockVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.escudo.app.START"
        const val ACTION_STOP = "com.escudo.app.STOP"
        private const val VIRTUAL_DNS = "10.111.222.3"
        private const val NOTIF_ID = 1
        private val UPSTREAM = listOf("1.1.1.1", "8.8.8.8")

        @Volatile var isRunning = false
            private set
        val blockedCount = AtomicLong(0)
        val queryCount = AtomicLong(0)
        private val recent = ArrayDeque<String>()

        private fun addRecent(d: String) = synchronized(recent) {
            recent.remove(d)
            recent.addFirst(d)
            while (recent.size > 30) recent.removeLast()
        }

        fun recentBlocked(): List<String> = synchronized(recent) { recent.toList() }
    }

    private var tun: ParcelFileDescriptor? = null
    private var worker: Thread? = null
    private var executor: ExecutorService? = null
    @Volatile private var running = false
    private val upstreamAddrs by lazy { UPSTREAM.map { InetAddress.getByName(it) } }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopVpn()
            return START_NOT_STICKY
        }
        startForegroundCompat()
        if (tun == null) startVpn()
        BootReceiver.scheduleWatchdog(this)
        return START_STICKY
    }

    private fun startForegroundCompat() {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, AdBlockVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, EscudoApp.CH_SERVICE)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle("Bloqueador de anuncios activo")
            .setContentText("Filtrando anuncios y rastreadores")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_shield), "Detener", stop
                ).build()
            )
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun startVpn() {
        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .addAddress("10.111.222.2", 32)
            .addDnsServer(VIRTUAL_DNS)
            .addRoute(VIRTUAL_DNS, 32)
            .setConfigureIntent(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
                )
            )
        try {
            // Nuestra propia app (descarga de listas, reenvío DNS) no pasa por la VPN.
            builder.addDisallowedApplication(packageName)
        } catch (_: Exception) {
        }
        val iface = try { builder.establish() } catch (_: Exception) { null }
        if (iface == null) {
            stopVpn()
            return
        }
        tun = iface
        running = true
        isRunning = true
        executor = Executors.newFixedThreadPool(8)
        worker = Thread({ loop(iface) }, "escudo-dns").also { it.start() }
    }

    private fun loop(iface: ParcelFileDescriptor) {
        if (!Blocklist.loaded) {
            try { Blocklist.load(applicationContext) } catch (_: Exception) { }
        }
        val input = FileInputStream(iface.fileDescriptor)
        val output = FileOutputStream(iface.fileDescriptor)
        val buf = ByteArray(32767)
        val pfd = StructPollfd().apply {
            fd = iface.fileDescriptor
            events = OsConstants.POLLIN.toShort()
        }
        while (running) {
            try {
                if (Os.poll(arrayOf(pfd), 1000) <= 0) continue
            } catch (e: ErrnoException) {
                if (e.errno == OsConstants.EINTR) continue
                break
            }
            if ((pfd.revents.toInt() and OsConstants.POLLIN) == 0) {
                if ((pfd.revents.toInt() and (OsConstants.POLLERR or OsConstants.POLLHUP or OsConstants.POLLNVAL)) != 0) break
                continue
            }
            val n = try { input.read(buf) } catch (_: IOException) { if (running) continue else break }
            if (n <= 0) continue
            try {
                handlePacket(buf.copyOf(n), output)
            } catch (_: Exception) {
            }
        }
    }

    private fun handlePacket(p: ByteArray, out: FileOutputStream) {
        if (p.size < 28 || (p[0].toInt() shr 4) != 4) return
        val ihl = (p[0].toInt() and 0x0F) * 4
        if (p[9].toInt() != 17) return
        val totalLen = minOf(u16(p, 2), p.size)
        if (totalLen < ihl + 8) return
        val srcIp = p.copyOfRange(12, 16)
        val dstIp = p.copyOfRange(16, 20)
        val srcPort = u16(p, ihl)
        val dstPort = u16(p, ihl + 2)
        if (dstPort != 53) return
        val dns = p.copyOfRange(ihl + 8, totalLen)
        queryCount.incrementAndGet()
        val q = DnsPacket.parseQuestion(dns)
        if (q != null && Blocklist.isBlocked(q.name)) {
            blockedCount.incrementAndGet()
            addRecent(q.name)
            write(out, IpPacket.buildUdp(dstIp, srcIp, 53, srcPort, DnsPacket.blockedResponse(dns, q)))
            return
        }
        executor?.execute { forward(dns, srcIp, dstIp, srcPort, out) }
    }

    private fun forward(dns: ByteArray, clientIp: ByteArray, dnsIp: ByteArray, clientPort: Int, out: FileOutputStream) {
        for (addr in upstreamAddrs) {
            try {
                DatagramSocket().use { s ->
                    protect(s)
                    s.soTimeout = 4000
                    s.send(DatagramPacket(dns, dns.size, addr, 53))
                    val rb = ByteArray(4096)
                    val resp = DatagramPacket(rb, rb.size)
                    s.receive(resp)
                    val payload = rb.copyOf(resp.length)
                    write(out, IpPacket.buildUdp(dnsIp, clientIp, 53, clientPort, payload))
                }
                return
            } catch (_: Exception) {
                if (!running) return
            }
        }
    }

    private fun write(out: FileOutputStream, pkt: ByteArray) {
        if (!running) return
        synchronized(out) {
            try { out.write(pkt) } catch (_: IOException) { }
        }
    }

    private fun stopVpn() {
        running = false
        isRunning = false
        worker?.let {
            it.interrupt()
            try { it.join(1500) } catch (_: InterruptedException) { }
        }
        worker = null
        executor?.shutdownNow()
        executor = null
        try { tun?.close() } catch (_: Exception) { }
        tun = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() {
        Prefs.setVpnEnabled(this, false)
        stopVpn()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Al "cerrar todo" algunos teléfonos matan el servicio: programamos volver en 2 s.
        BootReceiver.schedule(this, 2000)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        if (running) stopVpn()
        super.onDestroy()
    }
}
