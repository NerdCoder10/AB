package com.adshield.app.filter

import android.content.Context
import com.adshield.app.Prefs
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Loads the built-in and downloaded blocklists into a [DomainMatcher]. */
object Blocklist {
    /** Large community-maintained lists the user can opt into. */
    val EXTENDED_LISTS = listOf(
        "stevenblack.txt" to "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts",
        "adaway.txt" to "https://adaway.org/hosts.txt",
    )

    @Volatile
    var matcher: DomainMatcher = DomainMatcher(emptySet())
        private set

    private fun listsDir(context: Context) = File(context.filesDir, "lists").apply { mkdirs() }

    /** Reloads all rules. Safe to call from any thread; swaps the matcher atomically. */
    fun load(context: Context) {
        val prefs = Prefs(context)
        val blocked = HashSet<String>(4096)
        context.assets.open("blocklist.txt").bufferedReader().useLines { HostsParser.parse(it, blocked) }
        if (prefs.useExtendedLists) {
            listsDir(context).listFiles()?.forEach { f ->
                f.bufferedReader().useLines { HostsParser.parse(it, blocked) }
            }
        }
        prefs.customBlocked.mapNotNullTo(blocked) { DomainMatcher.normalize(it) }
        val allowed = prefs.allowlist.mapNotNullTo(HashSet()) { DomainMatcher.normalize(it) }
        matcher = DomainMatcher(blocked, allowed)
    }

    fun downloadedListCount(context: Context): Int = listsDir(context).listFiles()?.size ?: 0

    /**
     * Downloads the extended lists. Blocking; call off the main thread.
     * Returns the number of lists that were downloaded successfully.
     */
    fun downloadExtendedLists(context: Context): Int {
        var ok = 0
        for ((file, url) in EXTENDED_LISTS) {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.setRequestProperty("User-Agent", "AdShield")
                if (conn.responseCode != 200) continue
                val tmp = File(listsDir(context), "$file.tmp")
                conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                // Sanity-check that the file parses to something before replacing the old copy.
                val count = tmp.bufferedReader().useLines { HostsParser.parse(it).size }
                if (count > 100 && tmp.renameTo(File(listsDir(context), file))) ok++ else tmp.delete()
            } catch (_: Exception) {
            }
        }
        if (ok > 0) Prefs(context).listsUpdatedAt = System.currentTimeMillis()
        return ok
    }
}
