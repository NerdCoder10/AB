package com.adshield.app

import android.content.Context
import android.content.SharedPreferences

/** All user settings, stored in SharedPreferences. */
class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("adshield", Context.MODE_PRIVATE)

    /** Whether the user wants protection on (used to auto-start after reboot). */
    var enabled: Boolean
        get() = sp.getBoolean("enabled", false)
        set(v) = sp.edit().putBoolean("enabled", v).apply()

    /** true = filter only the apps in [selectedApps]; false = filter every app. */
    var onlySelectedApps: Boolean
        get() = sp.getBoolean("only_selected", false)
        set(v) = sp.edit().putBoolean("only_selected", v).apply()

    var selectedApps: Set<String>
        get() = sp.getStringSet("selected_apps", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("selected_apps", v).apply()

    /** Domains the user explicitly allowed (never blocked). */
    var allowlist: Set<String>
        get() = sp.getStringSet("allowlist", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("allowlist", v).apply()

    /** Domains the user explicitly blocked in addition to the lists. */
    var customBlocked: Set<String>
        get() = sp.getStringSet("custom_blocked", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("custom_blocked", v).apply()

    /** Whether to also use the large downloaded community lists. */
    var useExtendedLists: Boolean
        get() = sp.getBoolean("extended_lists", false)
        set(v) = sp.edit().putBoolean("extended_lists", v).apply()

    var upstreamDns: String
        get() = sp.getString("upstream_dns", DEFAULT_DNS)!!
        set(v) = sp.edit().putString("upstream_dns", v).apply()

    var lifetimeBlocked: Long
        get() = sp.getLong("lifetime_blocked", 0)
        set(v) = sp.edit().putLong("lifetime_blocked", v).apply()

    var listsUpdatedAt: Long
        get() = sp.getLong("lists_updated_at", 0)
        set(v) = sp.edit().putLong("lists_updated_at", v).apply()

    companion object {
        const val DEFAULT_DNS = "1.1.1.1"
        val DNS_CHOICES = linkedMapOf(
            "1.1.1.1" to "Cloudflare (1.1.1.1)",
            "8.8.8.8" to "Google (8.8.8.8)",
            "9.9.9.9" to "Quad9 (9.9.9.9)",
            "94.140.14.14" to "AdGuard DNS (extra ad blocking)",
        )
    }
}
