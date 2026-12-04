package com.adshield.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.text.format.DateFormat
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.adshield.app.Prefs
import com.adshield.app.R
import com.adshield.app.databinding.ItemLogBinding
import com.adshield.app.filter.Blocklist
import com.adshield.app.vpn.AdBlockVpnService
import com.adshield.app.vpn.LogEntry
import com.adshield.app.vpn.Stats
import kotlin.concurrent.thread

/** Live list of recent DNS lookups. Tap one to always allow or always block it. */
class LogActivity : AppCompatActivity() {
    private var onlyBlocked = false
    private var rows: List<LogEntry> = emptyList()
    private lateinit var empty: TextView
    private val adapter = Adapter()
    private val refresher: () -> Unit = { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.log_title)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        val list = ListView(this)
        empty = TextView(this).apply {
            setText(R.string.log_empty)
            setPadding(48, 48, 48, 48)
        }
        val root = android.widget.FrameLayout(this)
        root.addView(list)
        root.addView(empty)
        list.emptyView = empty
        list.adapter = adapter
        setContentView(root)
        list.setOnItemClickListener { _, _, pos, _ -> showActions(rows[pos]) }
    }

    override fun onStart() {
        super.onStart()
        Stats.addListener(refresher)
        refresh()
    }

    override fun onStop() {
        Stats.removeListener(refresher)
        super.onStop()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, R.string.only_blocked).isCheckable = true
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> finish()
            1 -> { onlyBlocked = !item.isChecked; item.isChecked = onlyBlocked; refresh() }
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    private fun refresh() {
        val all = Stats.recent()
        rows = if (onlyBlocked) all.filter { it.blocked } else all
        adapter.notifyDataSetChanged()
    }

    private fun showActions(entry: LogEntry) {
        val prefs = Prefs(this)
        val options = arrayOf(
            getString(R.string.allow_domain),
            getString(R.string.block_domain),
            getString(R.string.copy_domain),
        )
        AlertDialog.Builder(this)
            .setTitle(entry.domain)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> { prefs.allowlist += entry.domain; prefs.customBlocked -= entry.domain; applyRules() }
                    1 -> { prefs.customBlocked += entry.domain; prefs.allowlist -= entry.domain; applyRules() }
                    2 -> getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("domain", entry.domain))
                }
            }
            .show()
    }

    private fun applyRules() {
        thread {
            Blocklist.load(applicationContext)
            runOnUiThread { AdBlockVpnService.reloadIfRunning(this) }
        }
    }

    private inner class Adapter : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val vb = convertView?.tag as? ItemLogBinding
                ?: ItemLogBinding.inflate(layoutInflater, parent, false).also { it.root.tag = it }
            val e = rows[position]
            vb.domain.text = e.domain
            vb.domain.setTextColor(getColor(if (e.blocked) R.color.blocked else R.color.allowed))
            val time = DateFormat.getTimeFormat(this@LogActivity).format(e.time)
            vb.detail.text = "${getString(if (e.blocked) R.string.log_blocked else R.string.log_allowed)} · $time"
            return vb.root
        }
    }
}
