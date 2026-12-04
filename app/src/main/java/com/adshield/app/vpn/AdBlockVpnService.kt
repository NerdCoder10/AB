package com.adshield.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import com.adshield.app.Prefs
import com.adshield.app.R
import com.adshield.app.dns.DnsPacket
import com.adshield.app.dns.DnsQuery
import com.adshield.app.filter.Blocklist
import com.adshield.app.ui.MainActivity
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * A local, on-device VPN that only captures DNS traffic. Every domain lookup made by
 * the filtered apps is checked against the blocklist: ad and tracking domains get an
 * NXDOMAIN answer (so the ad never loads), everything else is forwarded to a normal
 * DNS server. No other traffic passes through the app and nothing leaves the device
 * except the forwarded DNS lookups.
 */
class AdBlockVpnService : VpnService() {

    private var worker: Thread? = null
    private var stopSignal: FileDescriptor? = null
    private var pool: ExecutorService? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                Prefs(this).enabled = false
                shutdown()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                // ACTION_START, ACTION_RELOAD, or a system restart of the service (null intent).
                startForegroundCompat()
                restartWorker()
            }
        }
        return START_STICKY
    }

    override fun onRevoke() {
        // Another VPN was turned on or the user revoked permission in system settings.
        Prefs(this).enabled = false
        shutdown()
        super.onRevoke()
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    private fun shutdown() {
        stopWorker()
        persistLifetime()
        Stats.setRunning(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun persistLifetime() {
        if (Stats.running) Prefs(this).lifetimeBlocked = Stats.lifetimeBlocked
    }

    @Synchronized
    private fun restartWorker() {
        stopWorker()
        val (readEnd, writeEnd) = Os.pipe()
        stopSignal = writeEnd
        val executor = Executors.newFixedThreadPool(8)
        pool = executor
        worker = Thread({ runVpn(readEnd, executor) }, "AdShield-VPN").apply { start() }
    }

    @Synchronized
    private fun stopWorker() {
        stopSignal?.let { closeQuietly(it) } // wakes up poll() in the worker
        stopSignal = null
        pool?.shutdownNow()
        pool = null
        worker = null
    }

    private fun runVpn(stopFd: FileDescriptor, executor: ExecutorService) {
        var tun: ParcelFileDescriptor? = null
        try {
            Blocklist.load(this)
            tun = buildTunnel() ?: run {
                // VPN permission was revoked (e.g. another VPN app took over).
                Prefs(this).enabled = false
                stopSelf()
                return
            }
            if (!Stats.running) {
                Stats.lifetimeBase = Prefs(this).lifetimeBlocked
                Stats.setRunning(true)
            }
            val upstream = InetAddress.getByName(Prefs(this).upstreamDns)
            val input = FileInputStream(tun.fileDescriptor)
            val output = FileOutputStream(tun.fileDescriptor)
            val buf = ByteArray(MTU)

            while (true) {
                val tunPoll = StructPollfd().apply { fd = tun.fileDescriptor; events = OsConstants.POLLIN.toShort() }
                val stopPoll = StructPollfd().apply { fd = stopFd; events = OsConstants.POLLIN.toShort() }
                try {
                    Os.poll(arrayOf(tunPoll, stopPoll), -1)
                } catch (e: ErrnoException) {
                    if (e.errno == OsConstants.EINTR) continue
                    throw e
                }
                if (stopPoll.revents.toInt() != 0) break
                if (tunPoll.revents.toInt() and OsConstants.POLLIN == 0) continue
                val n = input.read(buf)
                if (n <= 0) continue
                val query = DnsPacket.parseQuery(buf, n) ?: continue
                handleQuery(query, output, upstream, executor)
            }
        } catch (e: Exception) {
            Log.w(TAG, "VPN loop ended", e)
        } finally {
            closeQuietly(stopFd)
            try { tun?.close() } catch (_: IOException) {}
        }
    }

    private fun buildTunnel(): ParcelFileDescriptor? {
        val prefs = Prefs(this)
        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .setMtu(MTU)
            .addAddress(VPN_ADDRESS, 32)
            .addDnsServer(VIRTUAL_DNS)
            .addRoute(VIRTUAL_DNS, 32) // only DNS to our virtual server enters the tunnel
            .setConfigureIntent(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)

        val selected = prefs.selectedApps
        if (prefs.onlySelectedApps && selected.isNotEmpty()) {
            var added = 0
            for (pkg in selected) {
                try {
                    builder.addAllowedApplication(pkg); added++
                } catch (_: PackageManager.NameNotFoundException) {
                    // App was uninstalled; skip it.
                }
            }
            if (added == 0) builder.addDisallowedApplication(packageName)
        } else {
            // Filter everything except ourselves (our own list downloads use normal DNS).
            builder.addDisallowedApplication(packageName)
        }
        return builder.establish()
    }

    private fun handleQuery(q: DnsQuery, out: FileOutputStream, upstream: InetAddress, executor: ExecutorService) {
        val blocked = Blocklist.matcher.isBlocked(q.name)
        Stats.record(q.name, blocked)
        if (blocked) {
            write(out, DnsPacket.buildResponsePacket(q, DnsPacket.buildBlockedResponse(q)))
            if (Stats.blockedThisSession.get() % 25 == 0L) persistLifetime()
            return
        }
        try {
            executor.execute { forward(q, out, upstream) }
        } catch (_: Exception) {
            // Executor shut down while stopping.
        }
    }

    private fun forward(q: DnsQuery, out: FileOutputStream, upstream: InetAddress) {
        try {
            DatagramSocket().use { socket ->
                protect(socket) // keep our own upstream query out of the tunnel
                socket.soTimeout = 5000
                socket.send(DatagramPacket(q.dns, q.dns.size, upstream, 53))
                val resp = ByteArray(MAX_DNS_RESPONSE)
                val packet = DatagramPacket(resp, resp.size)
                socket.receive(packet)
                write(out, DnsPacket.buildResponsePacket(q, resp, packet.length))
            }
        } catch (_: IOException) {
            // Timeout or network change: the app's resolver will retry.
        }
    }

    private fun write(out: FileOutputStream, packet: ByteArray) {
        synchronized(out) {
            try { out.write(packet) } catch (_: IOException) {}
        }
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, AdBlockVpnService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.stop), stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun closeQuietly(fd: FileDescriptor) {
        try { Os.close(fd) } catch (_: ErrnoException) {}
    }

    companion object {
        private const val TAG = "AdShield"
        private const val CHANNEL = "protection"
        private const val NOTIF_ID = 1
        private const val MTU = 4500
        private const val MAX_DNS_RESPONSE = 4096
        const val VPN_ADDRESS = "10.111.222.2"
        const val VIRTUAL_DNS = "10.111.222.1"

        const val ACTION_START = "com.adshield.app.START"
        const val ACTION_STOP = "com.adshield.app.STOP"
        const val ACTION_RELOAD = "com.adshield.app.RELOAD"

        fun start(context: Context) {
            Prefs(context).enabled = true
            context.startForegroundService(Intent(context, AdBlockVpnService::class.java).setAction(ACTION_START))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, AdBlockVpnService::class.java).setAction(ACTION_STOP))
        }

        /** Re-reads settings and blocklists (e.g. after the user changed the app selection). */
        fun reloadIfRunning(context: Context) {
            if (Stats.running) {
                context.startForegroundService(Intent(context, AdBlockVpnService::class.java).setAction(ACTION_RELOAD))
            }
        }
    }
}
