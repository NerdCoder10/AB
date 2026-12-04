package com.adshield.app.ui

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.FrameLayout
import android.view.Gravity
import androidx.appcompat.app.AppCompatActivity
import com.adshield.app.Prefs
import com.adshield.app.R
import com.adshield.app.databinding.ItemAppBinding
import com.adshield.app.vpn.AdBlockVpnService
import kotlin.concurrent.thread

/** Lets the user pick which apps get filtered. Games and streaming apps are listed first. */
class AppsActivity : AppCompatActivity() {

    enum class Kind { GAME, STREAMING, OTHER }

    data class AppRow(val pkg: String, val label: String, val kind: Kind, val icon: Drawable)

    private lateinit var prefs: Prefs
    private val selected = HashSet<String>()
    private var allApps: List<AppRow> = emptyList()
    private var showAll = false
    private var changed = false
    private lateinit var list: ListView
    private val adapter = Adapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.apps_title)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        prefs = Prefs(this)
        selected += prefs.selectedApps

        val root = FrameLayout(this)
        list = ListView(this).apply { adapter = this@AppsActivity.adapter }
        val progress = ProgressBar(this)
        root.addView(list)
        root.addView(progress, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER,
        ))
        setContentView(root)

        list.setOnItemClickListener { _, _, position, _ ->
            val row = adapter.getItem(position)
            if (!selected.remove(row.pkg)) selected += row.pkg
            changed = true
            adapter.notifyDataSetChanged()
        }

        thread {
            val apps = loadApps()
            runOnUiThread {
                allApps = apps
                // First visit: pre-select every detected game and streaming app.
                if (prefs.selectedApps.isEmpty()) {
                    apps.filter { it.kind != Kind.OTHER }.mapTo(selected) { it.pkg }
                    changed = true
                }
                progress.visibility = View.GONE
                adapter.notifyDataSetChanged()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (changed) {
            prefs.selectedApps = selected.toSet()
            changed = false
            if (prefs.onlySelectedApps) AdBlockVpnService.reloadIfRunning(this)
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, R.string.select_suggested)
        menu.add(0, 2, 0, R.string.select_none)
        menu.add(0, 3, 0, R.string.show_all_apps).isCheckable = true
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> finish()
            1 -> { allApps.filter { it.kind != Kind.OTHER }.mapTo(selected) { it.pkg }; changed = true }
            2 -> { selected.clear(); changed = true }
            3 -> { showAll = !item.isChecked; item.isChecked = showAll }
            else -> return super.onOptionsItemSelected(item)
        }
        adapter.notifyDataSetChanged()
        return true
    }

    private fun visibleApps(): List<AppRow> =
        if (showAll) allApps else allApps.filter { it.kind != Kind.OTHER || it.pkg in selected }

    private fun loadApps(): List<AppRow> {
        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != packageName }
            .map { ai ->
                AppRow(ai.packageName, pm.getApplicationLabel(ai).toString(), classify(ai), pm.getApplicationIcon(ai))
            }
            .sortedWith(compareBy<AppRow> { it.kind.ordinal }.thenBy { it.label.lowercase() })
    }

    private fun classify(ai: ApplicationInfo): Kind {
        @Suppress("DEPRECATION")
        if (ai.category == ApplicationInfo.CATEGORY_GAME || ai.flags and ApplicationInfo.FLAG_IS_GAME != 0) {
            return Kind.GAME
        }
        if (ai.packageName in KNOWN_STREAMING ||
            ai.category == ApplicationInfo.CATEGORY_VIDEO ||
            ai.category == ApplicationInfo.CATEGORY_AUDIO
        ) {
            return Kind.STREAMING
        }
        return Kind.OTHER
    }

    private inner class Adapter : BaseAdapter() {
        private var rows: List<AppRow> = emptyList()

        override fun notifyDataSetChanged() {
            rows = visibleApps()
            super.notifyDataSetChanged()
        }

        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val vb = convertView?.tag as? ItemAppBinding
                ?: ItemAppBinding.inflate(layoutInflater, parent, false).also { it.root.tag = it }
            val row = rows[position]
            vb.icon.setImageDrawable(row.icon)
            vb.label.text = row.label
            vb.tag.visibility = if (row.kind == Kind.OTHER) View.GONE else View.VISIBLE
            vb.tag.setText(if (row.kind == Kind.GAME) R.string.tag_game else R.string.tag_streaming)
            vb.check.isChecked = row.pkg in selected
            return vb.root
        }
    }

    companion object {
        /** Popular streaming apps that don't always declare a video/audio category. */
        val KNOWN_STREAMING = setOf(
            "com.google.android.youtube",
            "com.google.android.apps.youtube.music",
            "com.google.android.apps.youtube.kids",
            "com.netflix.mediaclient",
            "com.hulu.plus",
            "com.disney.disneyplus",
            "com.amazon.avod.thirdpartyclient",
            "com.wbd.stream",
            "com.hbo.hbonow",
            "com.cbs.app",
            "com.peacocktv.peacockandroid",
            "tv.pluto.android",
            "com.tubitv",
            "com.crunchyroll.crunchyroid",
            "tv.twitch.android.app",
            "com.spotify.music",
            "com.pandora.android",
            "com.soundcloud.android",
            "com.plexapp.android",
            "com.sling",
            "com.roku.web.trc",
            "com.samsung.android.tvplus",
            "com.vudu.android.app",
            "com.philo.philo.google",
            "com.iheartradio.android",
            "com.dailymotion.dailymotion",
            "com.vimeo.android.videoapp",
            "com.kick.mobile",
        )
    }
}
