package com.pocketpc.emu

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.pocketpc.emu.core.ArchiveInstaller
import com.pocketpc.emu.core.ContainerLauncher
import com.pocketpc.emu.core.DeviceProfiler
import com.pocketpc.emu.core.GameLibraryStore
import com.pocketpc.emu.core.PackProvisioner
import com.pocketpc.emu.model.GameEntry
import com.pocketpc.emu.model.PackInfo
import com.pocketpc.emu.ui.GameAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : AppCompatActivity() {

    private enum class Tab { RECENT, GAMES, SETTINGS }

    private var activeTab = Tab.GAMES
    private var games: MutableList<GameEntry> = mutableListOf()
    private var packs: List<PackInfo> = emptyList()

    private lateinit var adapter: GameAdapter
    private lateinit var tvDeviceSubtitle: TextView
    private lateinit var tvStoragePill: TextView
    private lateinit var tabRecent: TextView
    private lateinit var tabGames: TextView
    private lateinit var tabSettings: TextView
    private lateinit var panelLibrary: View
    private lateinit var panelSettings: View
    private lateinit var recyclerGames: RecyclerView
    private lateinit var emptyState: View
    private lateinit var tvEmptyTitle: TextView
    private lateinit var tvEmptySubtitle: TextView
    private lateinit var tvDeviceDetails: TextView
    private lateinit var containerPacksSummary: LinearLayout
    private lateinit var tvStorageDetails: TextView
    private lateinit var tvLastLog: TextView
    private lateinit var overlayProgress: View
    private lateinit var tvProgressTitle: TextView
    private lateinit var tvProgressDetail: TextView

    private val pickGameLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
                // Non-persistable providers still allow immediate openInputStream()
            }
            importArchive(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val contentRoot = findViewById<View>(R.id.mainContentRoot)
        ViewCompat.setOnApplyWindowInsetsListener(contentRoot) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        tvDeviceSubtitle = findViewById(R.id.tvDeviceSubtitle)
        tvStoragePill = findViewById(R.id.tvStoragePill)
        tabRecent = findViewById(R.id.tabRecent)
        tabGames = findViewById(R.id.tabGames)
        tabSettings = findViewById(R.id.tabSettings)
        panelLibrary = findViewById(R.id.panelLibrary)
        panelSettings = findViewById(R.id.panelSettings)
        recyclerGames = findViewById(R.id.recyclerGames)
        emptyState = findViewById(R.id.emptyState)
        tvEmptyTitle = findViewById(R.id.tvEmptyTitle)
        tvEmptySubtitle = findViewById(R.id.tvEmptySubtitle)
        tvDeviceDetails = findViewById(R.id.tvDeviceDetails)
        containerPacksSummary = findViewById(R.id.containerPacksSummary)
        tvStorageDetails = findViewById(R.id.tvStorageDetails)
        tvLastLog = findViewById(R.id.tvLastLog)
        overlayProgress = findViewById(R.id.overlayProgress)
        tvProgressTitle = findViewById(R.id.tvProgressTitle)
        tvProgressDetail = findViewById(R.id.tvProgressDetail)

        adapter = GameAdapter(
            onPlay = { game -> launchGame(game) },
            onPickExe = { game -> showExePicker(game) },
            onDelete = { game -> confirmDelete(game) }
        )
        recyclerGames.layoutManager = LinearLayoutManager(this)
        recyclerGames.adapter = adapter

        games = GameLibraryStore.load(this)

        findViewById<View>(R.id.btnAddGame).setOnClickListener { openFilePicker() }
        findViewById<View>(R.id.btnEmptyAdd).setOnClickListener { openFilePicker() }
        findViewById<View>(R.id.btnClearLibrary).setOnClickListener { confirmClearLibrary() }

        tabRecent.setOnClickListener { selectTab(Tab.RECENT) }
        tabGames.setOnClickListener { selectTab(Tab.GAMES) }
        tabSettings.setOnClickListener { selectTab(Tab.SETTINGS) }

        selectTab(Tab.GAMES)
        refreshDeviceAndStorage()
        autoProvisionPacks()
    }

    override fun onResume() {
        super.onResume()
        refreshDeviceAndStorage()
    }

    private fun openFilePicker() {
        pickGameLauncher.launch(arrayOf("*/*"))
    }

    private fun autoProvisionPacks() {
        lifecycleScope.launch {
            showProgress("Initializing PocketPC Emu", "Checking pre-installed runtime packs...")
            val resolved = withContext(Dispatchers.IO) {
                PackProvisioner.provisionIfNeeded(this@MainActivity) { title, detail ->
                    runOnUiThread {
                        tvProgressTitle.text = title
                        tvProgressDetail.text = detail
                    }
                }
            }
            packs = resolved
            hideProgress()
            renderPacksSummary()
            refreshDeviceAndStorage()
        }
    }

    private fun importArchive(uri: Uri) {
        lifecycleScope.launch {
            showProgress("Extracting game", "Inspecting archive...")
            val result = withContext(Dispatchers.IO) {
                ArchiveInstaller.importFromUri(this@MainActivity, uri) { title, detail ->
                    runOnUiThread {
                        tvProgressTitle.text = title
                        tvProgressDetail.text = detail
                    }
                }
            }
            hideProgress()

            if (result.entry != null) {
                games.add(0, result.entry)
                GameLibraryStore.save(this@MainActivity, games)
                tvLastLog.text = "SUCCESS: ${result.entry.title} (${result.entry.platform.label}) — ${DeviceProfiler.formatBytes(result.entry.sizeBytes)}"
                Toast.makeText(this@MainActivity, "Imported ${result.entry.title}", Toast.LENGTH_SHORT).show()
                selectTab(Tab.GAMES)
                refreshDeviceAndStorage()
            } else {
                val err = result.errorMessage ?: "Unknown error"
                tvLastLog.text = "FAILED: $err"
                if (!isFinishing && !isDestroyed) {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Game Import Failed")
                        .setMessage(err)
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
        }
    }

    private fun launchGame(game: GameEntry) {
        ContainerLauncher.launch(this, game) {
            val idx = games.indexOfFirst { it.id == game.id }
            if (idx >= 0) {
                games[idx] = games[idx].copy(lastPlayedAtMs = System.currentTimeMillis())
                GameLibraryStore.save(this, games)
                renderCurrentList()
            }
        }
    }

    private fun showExePicker(game: GameEntry) {
        val options = game.candidateExes.toTypedArray()
        val checked = options.indexOf(game.entryExe).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Select launch executable")
            .setSingleChoiceItems(options, checked) { dialog, which ->
                val idx = games.indexOfFirst { it.id == game.id }
                if (idx >= 0) {
                    games[idx] = games[idx].copy(entryExe = options[which])
                    GameLibraryStore.save(this, games)
                    renderCurrentList()
                }
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmDelete(game: GameEntry) {
        AlertDialog.Builder(this)
            .setTitle("Remove ${game.title}?")
            .setMessage("This deletes extracted files (${DeviceProfiler.formatBytes(game.sizeBytes)}) from PocketPC Emu storage.")
            .setPositiveButton("Remove") { _, _ ->
                File(game.folderPath).deleteRecursively()
                File(filesDir, "dos_bundles/${game.id}.jsdos").delete()
                games.removeAll { it.id == game.id }
                GameLibraryStore.save(this, games)
                renderCurrentList()
                refreshDeviceAndStorage()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmClearLibrary() {
        AlertDialog.Builder(this)
            .setTitle("Clear all imported games?")
            .setMessage("Removes every extracted game folder inside app storage.")
            .setPositiveButton("Clear") { _, _ ->
                File(filesDir, "games").deleteRecursively()
                File(filesDir, "dos_bundles").deleteRecursively()
                games.clear()
                GameLibraryStore.save(this, games)
                renderCurrentList()
                refreshDeviceAndStorage()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun selectTab(tab: Tab) {
        activeTab = tab
        updateTabStyle(tabRecent, tab == Tab.RECENT)
        updateTabStyle(tabGames, tab == Tab.GAMES)
        updateTabStyle(tabSettings, tab == Tab.SETTINGS)

        panelLibrary.visibility = if (tab == Tab.SETTINGS) View.GONE else View.VISIBLE
        panelSettings.visibility = if (tab == Tab.SETTINGS) View.VISIBLE else View.GONE
        renderCurrentList()
    }

    private fun updateTabStyle(view: TextView, selected: Boolean) {
        if (selected) {
            view.setBackgroundResource(R.drawable.bg_tab_selected)
            view.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
        } else {
            view.background = null
            view.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
        }
    }

    private fun renderCurrentList() {
        val displayList = when (activeTab) {
            Tab.RECENT -> games.filter { it.lastPlayedAtMs > 0L }.sortedByDescending { it.lastPlayedAtMs }
            Tab.GAMES -> games
            Tab.SETTINGS -> emptyList()
        }
        if (activeTab == Tab.SETTINGS) return

        adapter.submit(displayList)
        val isEmpty = displayList.isEmpty()
        emptyState.visibility = if (isEmpty) View.VISIBLE else View.GONE
        recyclerGames.visibility = if (isEmpty) View.GONE else View.VISIBLE

        if (activeTab == Tab.RECENT) {
            tvEmptyTitle.setText(R.string.empty_recent_title)
            tvEmptySubtitle.setText(R.string.empty_recent_subtitle)
        } else {
            tvEmptyTitle.setText(R.string.empty_games_title)
            tvEmptySubtitle.setText(R.string.empty_games_subtitle)
        }
    }

    private fun refreshDeviceAndStorage() {
        val gpu = DeviceProfiler.inspect(this)
        val libBytes = GameLibraryStore.totalLibrarySize(games)
        tvDeviceSubtitle.text = "${gpu.model} · ${gpu.androidVersion}"
        tvStoragePill.text = "Free ${DeviceProfiler.formatBytes(gpu.freeBytes)} · Lib ${DeviceProfiler.formatBytes(libBytes)}"

        tvDeviceDetails.text = buildString {
            appendLine("Device: ${gpu.model} (${gpu.androidVersion}, ${gpu.abi})")
            appendLine("Vulkan Support: ${if (gpu.hasVulkan) "Yes" else "No"}")
            appendLine("Selected Driver: ${gpu.recommendedDriver}")
            append("DX Wrapper: ${gpu.recommendedDxWrapper}")
        }
        tvStorageDetails.text = "Imported games: ${games.size} (${DeviceProfiler.formatBytes(libBytes)})\nFree storage: ${DeviceProfiler.formatBytes(gpu.freeBytes)}"
    }

    private fun renderPacksSummary() {
        containerPacksSummary.removeAllViews()
        if (packs.isEmpty()) {
            val tv = TextView(this).apply {
                text = "Manifest empty — build with scripts/fetch_runtime_packs.sh via GitHub Actions."
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                textSize = 12f
            }
            containerPacksSummary.addView(tv)
            return
        }

        for (p in packs) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 12, 0, 12)
            }
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val nameTv = TextView(this).apply {
                text = p.name
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                textSize = 13f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val statusTv = TextView(this).apply {
                text = p.status
                textSize = 10f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(16, 6, 16, 6)
                if (p.runnableInApp) {
                    setBackgroundResource(R.drawable.bg_badge_ready)
                    setTextColor(ContextCompat.getColor(context, R.color.badge_ready_fg))
                } else {
                    setBackgroundResource(R.drawable.bg_badge_win)
                    setTextColor(ContextCompat.getColor(context, R.color.badge_win_fg))
                }
            }
            top.addView(nameTv)
            top.addView(statusTv)

            val metaTv = TextView(this).apply {
                val sz = if (p.sizeBytes > 0L) DeviceProfiler.formatBytes(p.sizeBytes) else "manifest"
                text = "${p.category} · ${p.version} · $sz\n${p.notes}"
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                textSize = 11f
                setPadding(0, 4, 0, 0)
            }
            row.addView(top)
            row.addView(metaTv)
            containerPacksSummary.addView(row)

            val divider = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
                setBackgroundColor(ContextCompat.getColor(context, R.color.divider))
            }
            containerPacksSummary.addView(divider)
        }
    }

    private fun showProgress(title: String, detail: String) {
        tvProgressTitle.text = title
        tvProgressDetail.text = detail
        overlayProgress.visibility = View.VISIBLE
    }

    private fun hideProgress() {
        overlayProgress.visibility = View.GONE
    }
}
