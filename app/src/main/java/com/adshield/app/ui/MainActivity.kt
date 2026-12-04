package com.adshield.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.text.format.DateUtils
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.adshield.app.Prefs
import com.adshield.app.R
import com.adshield.app.databinding.ActivityMainBinding
import com.adshield.app.filter.Blocklist
import com.adshield.app.filter.DomainMatcher
import com.adshield.app.filter.HostsParser
import com.adshield.app.vpn.AdBlockVpnService
import com.adshield.app.vpn.Stats
import java.text.NumberFormat
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {
    private lateinit var b: ActivityMainBinding
    private lateinit var prefs: Prefs
    private val refresher: () -> Unit = { render() }

    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (VpnService.prepare(this) == null) {
            AdBlockVpnService.start(this)
        } else {
            Toast.makeText(this, R.string.vpn_denied, Toast.LENGTH_LONG).show()
        }
    }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        prefs = Prefs(this)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        b.toggle.setOnClickListener {
            if (Stats.running) AdBlockVpnService.stop(this) else turnOn()
        }

        b.modeGroup.check(if (prefs.onlySelectedApps) R.id.modeSelected else R.id.modeAll)
        b.modeGroup.setOnCheckedChangeListener { _, id ->
            val onlySelected = id == R.id.modeSelected
            if (onlySelected == prefs.onlySelectedApps) return@setOnCheckedChangeListener
            prefs.onlySelectedApps = onlySelected
            if (onlySelected && prefs.selectedApps.isEmpty()) {
                startActivity(Intent(this, AppsActivity::class.java))
            } else {
                AdBlockVpnService.reloadIfRunning(this)
            }
            render()
        }
        b.chooseApps.setOnClickListener { startActivity(Intent(this, AppsActivity::class.java)) }
        b.openLog.setOnClickListener { startActivity(Intent(this, LogActivity::class.java)) }
        b.manageRules.setOnClickListener { showRules() }
        b.dnsButton.setOnClickListener { chooseDns() }

        b.extendedSwitch.isChecked = prefs.useExtendedLists
        b.extendedSwitch.setOnCheckedChangeListener { _, checked ->
            prefs.useExtendedLists = checked
            if (checked && Blocklist.downloadedListCount(this) == 0) updateLists() else reloadRules()
        }
        b.updateLists.setOnClickListener { updateLists() }

        reloadRules(restartVpn = false)
    }

    override fun onStart() {
        super.onStart()
        Stats.addListener(refresher)
        render()
    }

    override fun onStop() {
        Stats.removeListener(refresher)
        super.onStop()
    }

    private fun turnOn() {
        if (prefs.onlySelectedApps && prefs.selectedApps.isEmpty()) {
            Toast.makeText(this, R.string.select_some_apps, Toast.LENGTH_SHORT).show()
            startActivity(Intent(this, AppsActivity::class.java))
            return
        }
        val intent = VpnService.prepare(this)
        if (intent != null) vpnPermission.launch(intent) else AdBlockVpnService.start(this)
    }

    private fun render() {
        val nf = NumberFormat.getIntegerInstance()
        val on = Stats.running
        b.toggle.setText(if (on) R.string.turn_off else R.string.turn_on)
        b.status.setText(if (on) R.string.status_on else R.string.status_off)
        b.statusDetail.text = when {
            !on -> getString(R.string.status_detail_off)
            prefs.onlySelectedApps -> getString(R.string.status_detail_selected, prefs.selectedApps.size)
            else -> getString(R.string.status_detail_all)
        }
        b.statSession.text = nf.format(Stats.blockedThisSession.get())
        b.statLifetime.text = nf.format(if (on) Stats.lifetimeBlocked else prefs.lifetimeBlocked)
        b.statRules.text = nf.format(Blocklist.matcher.size)
        b.chooseApps.isEnabled = prefs.onlySelectedApps

        val count = Blocklist.downloadedListCount(this)
        val listState = if (count == 0) {
            getString(R.string.lists_none)
        } else {
            getString(
                R.string.lists_downloaded, count,
                DateUtils.getRelativeTimeSpanString(prefs.listsUpdatedAt),
            )
        }
        b.listsInfo.text = getString(R.string.lists_info, listState)
        b.dnsButton.text = getString(
            R.string.dns_button,
            Prefs.DNS_CHOICES[prefs.upstreamDns] ?: prefs.upstreamDns,
        )
    }

    /** Loads rules for the counter here, and tells a running VPN to pick up the change. */
    private fun reloadRules(restartVpn: Boolean = true) {
        thread {
            Blocklist.load(applicationContext)
            runOnUiThread {
                if (restartVpn) AdBlockVpnService.reloadIfRunning(this)
                render()
            }
        }
    }

    private fun updateLists() {
        b.updateLists.isEnabled = false
        b.updateLists.setText(R.string.updating_lists)
        thread {
            val ok = Blocklist.downloadExtendedLists(applicationContext)
            runOnUiThread {
                b.updateLists.isEnabled = true
                b.updateLists.setText(R.string.update_lists)
                val msg = if (ok > 0) getString(R.string.lists_updated, ok) else getString(R.string.lists_failed)
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                reloadRules()
            }
        }
    }

    private fun chooseDns() {
        val keys = Prefs.DNS_CHOICES.keys.toList()
        val labels = Prefs.DNS_CHOICES.values.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.choose_dns)
            .setSingleChoiceItems(labels, keys.indexOf(prefs.upstreamDns)) { d, which ->
                prefs.upstreamDns = keys[which]
                AdBlockVpnService.reloadIfRunning(this)
                render()
                d.dismiss()
            }
            .show()
    }

    private fun showRules() {
        val rules = prefs.allowlist.sorted().map { true to it } + prefs.customBlocked.sorted().map { false to it }
        val labels = rules.map { (allowed, d) ->
            getString(if (allowed) R.string.rule_allowed else R.string.rule_blocked, d)
        }.toTypedArray()
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.rules_title)
            .setNeutralButton(R.string.add_block_rule) { _, _ -> addBlockRule() }
            .setNegativeButton(R.string.cancel, null)
        if (labels.isEmpty()) {
            dialog.setMessage(R.string.rules_empty)
        } else {
            dialog.setItems(labels) { _, which ->
                val (allowed, domain) = rules[which]
                AlertDialog.Builder(this)
                    .setTitle(R.string.remove_rule)
                    .setMessage(domain)
                    .setPositiveButton(R.string.remove) { _, _ ->
                        if (allowed) prefs.allowlist -= domain else prefs.customBlocked -= domain
                        reloadRules()
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
        }
        dialog.show()
    }

    private fun addBlockRule() {
        val input = EditText(this).apply { setHint(R.string.domain_hint); isSingleLine = true }
        AlertDialog.Builder(this)
            .setTitle(R.string.add_block_rule)
            .setView(input)
            .setPositiveButton(R.string.add) { _, _ ->
                val domain = HostsParser.parseLine(input.text.toString())
                    ?.let { DomainMatcher.normalize(it) } ?: return@setPositiveButton
                prefs.customBlocked += domain
                prefs.allowlist -= domain
                reloadRules()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
