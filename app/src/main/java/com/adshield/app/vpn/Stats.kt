package com.adshield.app.vpn

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicLong

data class LogEntry(val time: Long, val domain: String, val blocked: Boolean)

/** In-memory counters and a recent-activity log shared between the VPN service and the UI. */
object Stats {
    private const val MAX_LOG = 300
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val log = ArrayDeque<LogEntry>()
    @Volatile private var notifyPending = false

    val blockedThisSession = AtomicLong()
    val queriesThisSession = AtomicLong()
    @Volatile var running = false
        private set

    /** All-time blocked count as of the start of this session (persisted in Prefs). */
    @Volatile var lifetimeBase = 0L

    val lifetimeBlocked: Long get() = lifetimeBase + blockedThisSession.get()

    fun setRunning(value: Boolean) {
        running = value
        if (value) {
            blockedThisSession.set(0)
            queriesThisSession.set(0)
        }
        notifyChanged()
    }

    fun record(domain: String, blocked: Boolean) {
        queriesThisSession.incrementAndGet()
        if (blocked) blockedThisSession.incrementAndGet()
        synchronized(log) {
            log.addFirst(LogEntry(System.currentTimeMillis(), domain, blocked))
            while (log.size > MAX_LOG) log.removeLast()
        }
        notifyChanged()
    }

    fun recent(): List<LogEntry> = synchronized(log) { log.toList() }

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    /** Coalesces bursts of DNS traffic into at most a few UI refreshes per second. */
    private fun notifyChanged() {
        if (notifyPending) return
        notifyPending = true
        main.postDelayed({
            notifyPending = false
            listeners.forEach { it() }
        }, 250)
    }
}
