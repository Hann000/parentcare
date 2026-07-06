package com.haruu.parentguard.ui

import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SearchView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.materialswitch.MaterialSwitch
import com.haruu.parentguard.R
import com.haruu.parentguard.data.PrefsManager
import com.haruu.parentguard.databinding.ActivityAppListBinding

data class AppEntry(
    val packageName: String,
    val label: String,
    val icon: android.graphics.drawable.Drawable?,
    val isLocked: Boolean,
)

class AppListActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAppListBinding
    private lateinit var prefs: PrefsManager
    private lateinit var adapter: AppListAdapter
    private var allApps: List<AppEntry> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAppListBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = PrefsManager.from(this)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        title = getString(R.string.app_list_title)

        adapter = AppListAdapter { entry, locked ->
            val current = prefs.lockedPackages.toMutableSet()
            if (locked) current.add(entry.packageName) else current.remove(entry.packageName)
            prefs.lockedPackages = current
            updateCount()
        }

        binding.recyclerApps.layoutManager = LinearLayoutManager(this)
        binding.recyclerApps.adapter = adapter

        binding.searchApps.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?) = false
            override fun onQueryTextChange(newText: String?): Boolean {
                filterApps(newText.orEmpty())
                return true
            }
        })

        loadApps()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun loadApps() {
        val pm = packageManager
        val locked = prefs.lockedPackages
        val launcherIntent = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
            addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        }

        allApps = pm.queryIntentActivities(launcherIntent, 0)
            .mapNotNull { resolve ->
                val pkg = resolve.activityInfo.packageName
                if (pkg == packageName) return@mapNotNull null
                val appInfo = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return@mapNotNull null
                if (appInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0 &&
                    !locked.contains(pkg) &&
                    pkg.startsWith("com.android.")
                ) {
                    return@mapNotNull null
                }
                AppEntry(
                    packageName = pkg,
                    label = pm.getApplicationLabel(appInfo).toString(),
                    icon = runCatching { pm.getApplicationIcon(appInfo) }.getOrNull(),
                    isLocked = locked.contains(pkg),
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }

        adapter.submit(allApps)
        updateCount()
    }

    private fun filterApps(query: String) {
        val q = query.trim().lowercase()
        val filtered = if (q.isBlank()) allApps else {
            allApps.filter {
                it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
            }
        }
        adapter.submit(filtered)
    }

    private fun updateCount() {
        binding.appLockCount.text = getString(R.string.app_list_count, prefs.lockedPackages.size)
    }
}

class AppListAdapter(
    private val onToggle: (AppEntry, Boolean) -> Unit,
) : RecyclerView.Adapter<AppListAdapter.ViewHolder>() {

    private var items: List<AppEntry> = emptyList()

    fun submit(list: List<AppEntry>) {
        items = list
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_app_lock, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position], onToggle)
    }

    override fun getItemCount() = items.size

    class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val icon: ImageView = itemView.findViewById(R.id.app_icon)
        private val name: TextView = itemView.findViewById(R.id.app_name)
        private val pkg: TextView = itemView.findViewById(R.id.app_package)
        private val toggle: MaterialSwitch = itemView.findViewById(R.id.app_lock_switch)

        fun bind(entry: AppEntry, onToggle: (AppEntry, Boolean) -> Unit) {
            name.text = entry.label
            pkg.text = entry.packageName
            icon.setImageDrawable(entry.icon)
            toggle.setOnCheckedChangeListener(null)
            toggle.isChecked = entry.isLocked
            toggle.setOnCheckedChangeListener { _, checked ->
                onToggle(entry, checked)
            }
        }
    }
}
