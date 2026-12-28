package com.netfocus.bgmi

import android.Manifest
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class AppWhitelistActivity : AppCompatActivity() {

    private data class AppEntry(
        val packageName: String,
        val label: String,
        val icon: Drawable,
        val isLockedGame: Boolean,
        val isSafeCore: Boolean,
        val isSquadVoice: Boolean,
        val isSystemApp: Boolean
    )

    private enum class FilterMode { ALL, ALLOWED, BLOCKED }

    private lateinit var appCountSummary: TextView
    private lateinit var loadingBar: ProgressBar
    private lateinit var recyclerView: RecyclerView
    private lateinit var searchInput: EditText
    private lateinit var filterAll: TextView
    private lateinit var filterAllowed: TextView
    private lateinit var filterBlocked: TextView

    private val mainHandler = Handler(Looper.getMainLooper())
    private val allApps = mutableListOf<AppEntry>()
    private val visibleApps = mutableListOf<AppEntry>()
    private var filterMode = FilterMode.ALL
    private var searchQuery = ""

    private lateinit var adapter: AppRowAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_app_whitelist)

        appCountSummary = findViewById(R.id.appCountSummary)
        loadingBar = findViewById(R.id.appsLoadingBar)
        recyclerView = findViewById(R.id.appsRecyclerView)
        searchInput = findViewById(R.id.searchAppsInput)
        filterAll = findViewById(R.id.filterAll)
        filterAllowed = findViewById(R.id.filterAllowed)
        filterBlocked = findViewById(R.id.filterBlocked)

        findViewById<ImageButton>(R.id.btnBackApps).setOnClickListener { finish() }

        adapter = AppRowAdapter()
        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.adapter = adapter

        filterAll.setOnClickListener { setFilter(FilterMode.ALL) }
        filterAllowed.setOnClickListener { setFilter(FilterMode.ALLOWED) }
        filterBlocked.setOnClickListener { setFilter(FilterMode.BLOCKED) }

        findViewById<TextView>(R.id.btnPresetStrict).setOnClickListener {
            FocusPrefs.setSquadVoiceEnabled(this, false)
            FocusPrefs.setUserAllowedPackages(this, emptySet())
            FocusPrefs.setSafeCoreEnabled(this, true)
            BgmiFocusVpnService.reapply(this)
            applyFilterAndRefresh()
            Toast.makeText(this, "Strict BGMI mode applied.", Toast.LENGTH_SHORT).show()
        }

        findViewById<TextView>(R.id.btnPresetSquad).setOnClickListener {
            FocusPrefs.setSquadVoiceEnabled(this, true)
            FocusPrefs.setSafeCoreEnabled(this, true)
            BgmiFocusVpnService.reapply(this)
            applyFilterAndRefresh()
            Toast.makeText(this, "Squad mode: Discord & WhatsApp allowed.", Toast.LENGTH_SHORT).show()
        }

        findViewById<TextView>(R.id.btnPresetReset).setOnClickListener {
            FocusPrefs.setUserAllowedPackages(this, emptySet())
            BgmiFocusVpnService.reapply(this)
            applyFilterAndRefresh()
            Toast.makeText(this, "Custom app rules cleared.", Toast.LENGTH_SHORT).show()
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString()?.trim()?.lowercase() ?: ""
                applyFilterAndRefresh()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        loadInstalledInternetApps()
    }

    private fun setFilter(mode: FilterMode) {
        filterMode = mode
        updateChipStyle(filterAll, mode == FilterMode.ALL)
        updateChipStyle(filterAllowed, mode == FilterMode.ALLOWED)
        updateChipStyle(filterBlocked, mode == FilterMode.BLOCKED)
        applyFilterAndRefresh()
    }

    private fun updateChipStyle(chip: TextView, selected: Boolean) {
        if (selected) {
            chip.setBackgroundResource(R.drawable.bg_chip_selected)
            chip.setTextColor(ContextCompat.getColor(this, R.color.accent_cyan))
        } else {
            chip.setBackgroundResource(R.drawable.bg_chip)
            chip.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
        }
    }

    private fun isEffectivelyAllowed(entry: AppEntry): Boolean {
        if (entry.isLockedGame) return true
        if (entry.isSafeCore && FocusPrefs.isSafeCoreEnabled(this)) return true
        if (entry.isSquadVoice && FocusPrefs.isSquadVoiceEnabled(this)) return true
        return FocusPrefs.getUserAllowedPackages(this).contains(entry.packageName)
    }

    private fun loadInstalledInternetApps() {
        loadingBar.visibility = View.VISIBLE
        Thread {
            val pm = packageManager
            val targetPkg = FocusPrefs.getTargetPackage(this)
            val packages = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
                }
            } catch (_: Exception) {
                emptyList()
            }

            val loaded = mutableListOf<AppEntry>()
            for (pkgInfo in packages) {
                val pkg = pkgInfo.packageName ?: continue
                if (pkg == packageName) continue

                val hasInternet = pkgInfo.requestedPermissions?.contains(Manifest.permission.INTERNET) == true
                if (!hasInternet && pkg != targetPkg) continue

                val appInfo = pkgInfo.applicationInfo ?: continue
                val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val isSafeCore = FocusPrefs.SAFE_CORE_PACKAGES.contains(pkg)
                val isSquad = FocusPrefs.SQUAD_VOICE_PACKAGES.contains(pkg)
                val isTarget = pkg == targetPkg
                val hasLauncher = pm.getLaunchIntentForPackage(pkg) != null

                // Hide obscure system background services unless they are Safe Core or user-facing
                if (isSystem && !isSafeCore && !isSquad && !isTarget && !hasLauncher) {
                    continue
                }

                val label = try {
                    pm.getApplicationLabel(appInfo).toString()
                } catch (_: Exception) {
                    pkg
                }
                val icon = try {
                    pm.getApplicationIcon(appInfo)
                } catch (_: Exception) {
                    ContextCompat.getDrawable(this, R.drawable.ic_game_fallback)!!
                }

                loaded.add(
                    AppEntry(
                        packageName = pkg,
                        label = label,
                        icon = icon,
                        isLockedGame = isTarget,
                        isSafeCore = isSafeCore,
                        isSquadVoice = isSquad,
                        isSystemApp = isSystem
                    )
                )
            }

            loaded.sortWith(
                compareByDescending<AppEntry> { it.isLockedGame }
                    .thenByDescending { it.isSquadVoice }
                    .thenByDescending { it.isSafeCore }
                    .thenByDescending { FocusPrefs.getUserAllowedPackages(this).contains(it.packageName) }
                    .thenBy { it.label.lowercase() }
            )

            mainHandler.post {
                loadingBar.visibility = View.GONE
                allApps.clear()
                allApps.addAll(loaded)
                applyFilterAndRefresh()
            }
        }.start()
    }

    private fun applyFilterAndRefresh() {
        visibleApps.clear()
        var allowedCount = 0
        var blockedCount = 0

        for (entry in allApps) {
            val allowed = isEffectivelyAllowed(entry)
            if (allowed) allowedCount++ else blockedCount++

            if (searchQuery.isNotEmpty() &&
                !entry.label.lowercase().contains(searchQuery) &&
                !entry.packageName.lowercase().contains(searchQuery)
            ) {
                continue
            }

            val matchesFilter = when (filterMode) {
                FilterMode.ALL -> true
                FilterMode.ALLOWED -> allowed
                FilterMode.BLOCKED -> !allowed
            }
            if (matchesFilter) {
                visibleApps.add(entry)
            }
        }

        appCountSummary.text = "$allowedCount allowed • $blockedCount blocked"
        adapter.notifyDataSetChanged()
    }

    private inner class AppRowAdapter : RecyclerView.Adapter<AppRowAdapter.AppVH>() {

        inner class AppVH(view: View) : RecyclerView.ViewHolder(view) {
            val icon: ImageView = view.findViewById(R.id.rowAppIcon)
            val name: TextView = view.findViewById(R.id.rowAppName)
            val pkg: TextView = view.findViewById(R.id.rowAppPkg)
            val tag: TextView = view.findViewById(R.id.rowAppTag)
            val toggle: SwitchCompat = view.findViewById(R.id.rowAppSwitch)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppVH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_app_row, parent, false)
            return AppVH(v)
        }

        override fun getItemCount(): Int = visibleApps.size

        override fun onBindViewHolder(holder: AppVH, position: Int) {
            val entry = visibleApps[position]
            val ctx = holder.itemView.context

            holder.icon.setImageDrawable(entry.icon)
            holder.name.text = entry.label
            holder.pkg.text = entry.packageName

            val safeCoreActive = entry.isSafeCore && FocusPrefs.isSafeCoreEnabled(ctx)
            val squadActive = entry.isSquadVoice && FocusPrefs.isSquadVoiceEnabled(ctx)
            val allowed = isEffectivelyAllowed(entry)

            when {
                entry.isLockedGame -> {
                    holder.tag.text = "GAME • DIRECT (ALWAYS ALLOWED)"
                    holder.tag.setTextColor(ContextCompat.getColor(ctx, R.color.accent_emerald))
                }
                safeCoreActive -> {
                    holder.tag.text = "SAFE CORE • ALLOWED"
                    holder.tag.setTextColor(ContextCompat.getColor(ctx, R.color.accent_cyan))
                }
                squadActive -> {
                    holder.tag.text = "SQUAD VOICE • ALLOWED"
                    holder.tag.setTextColor(ContextCompat.getColor(ctx, R.color.accent_cyan))
                }
                allowed -> {
                    holder.tag.text = "ALLOWED (BYPASSES FIREWALL)"
                    holder.tag.setTextColor(ContextCompat.getColor(ctx, R.color.accent_emerald))
                }
                else -> {
                    holder.tag.text = "BLOCKED DURING BGMI"
                    holder.tag.setTextColor(ContextCompat.getColor(ctx, R.color.accent_crimson))
                }
            }

            holder.toggle.setOnCheckedChangeListener(null)
            holder.toggle.isChecked = allowed
            holder.toggle.isEnabled = !entry.isLockedGame

            holder.toggle.setOnCheckedChangeListener { _, checked ->
                if (entry.isLockedGame) return@setOnCheckedChangeListener
                if (safeCoreActive && !checked) {
                    Toast.makeText(
                        ctx,
                        "Managed by Safe Core Bypass in Settings.",
                        Toast.LENGTH_SHORT
                    ).show()
                    holder.toggle.setOnCheckedChangeListener(null)
                    holder.toggle.isChecked = true
                    return@setOnCheckedChangeListener
                }
                if (squadActive && !checked) {
                    Toast.makeText(
                        ctx,
                        "Turn off Squad Voice Bypass on Home to block this app.",
                        Toast.LENGTH_SHORT
                    ).show()
                    holder.toggle.setOnCheckedChangeListener(null)
                    holder.toggle.isChecked = true
                    return@setOnCheckedChangeListener
                }
                FocusPrefs.setPackageAllowed(ctx, entry.packageName, checked)
                BgmiFocusVpnService.reapply(ctx)
                applyFilterAndRefresh()
            }
        }
    }
}
