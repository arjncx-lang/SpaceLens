package com.simple.storage

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.webkit.MimeTypeMap
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private enum class ScreenMode { DASHBOARD, TOOL }
    private enum class TabMode { FOLDERS, TYPES, LARGEST, DUPLICATES, CORPSES, CLEANER, CACHE, HIDDEN, APPS, RAM }
    private enum class AppFilter { ALL, USER, SYSTEM }

    private val executor = Executors.newSingleThreadExecutor()
    private val ramExecutor = Executors.newSingleThreadExecutor()
    private val ramHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var ramPollingActive = false
    private val searchDebounce = Runnable { renderCurrentList() }

    private lateinit var btnNavBack: TextView
    private lateinit var tvHeaderTitle: TextView
    private lateinit var btnSchedule: TextView
    private lateinit var btnLiveRam: TextView
    private lateinit var btnToggleHidden: TextView
    private lateinit var btnRescan: TextView

    private lateinit var ivHeroMascot: ImageView
    private lateinit var tvDeviceSummary: TextView
    private lateinit var tvFreeSpace: TextView
    private lateinit var pbStorageUsage: ProgressBar
    private lateinit var tvScanStats: TextView

    private lateinit var emptyStateLayout: LinearLayout
    private lateinit var ivEmptyMascot: ImageView
    private lateinit var tvEmptyTitle: TextView
    private lateinit var tvEmptySub: TextView
    private lateinit var sparkleBurstView: SparkleBurstView
    private var heroFloatAnim: ObjectAnimator? = null
    private var emptyFloatAnim: ObjectAnimator? = null

    private lateinit var dashboardScroll: ScrollView
    private lateinit var setupCard: LinearLayout
    private lateinit var rowPermFiles: LinearLayout
    private lateinit var rowPermUsage: LinearLayout
    private lateinit var rowPermNotif: LinearLayout
    private lateinit var btnGrantFiles: TextView
    private lateinit var btnGrantUsage: TextView
    private lateinit var btnGrantNotif: TextView

    private lateinit var tvCardAnalyzerSize: TextView
    private lateinit var tvCardCorpsesSize: TextView
    private lateinit var tvCardCleanerSize: TextView
    private lateinit var tvCardCacheSize: TextView
    private lateinit var tvCardDupSize: TextView
    private lateinit var tvCardAppsSize: TextView

    private lateinit var toolContainer: LinearLayout
    private lateinit var analyzerTabsScroll: HorizontalScrollView
    private lateinit var tabFolders: TextView
    private lateinit var tabTypes: TextView
    private lateinit var tabLargest: TextView
    private lateinit var tabHidden: TextView

    private lateinit var cacheActionBar: LinearLayout
    private lateinit var btnCleanExtCache: TextView
    private lateinit var btnShizukuClean: TextView
    private lateinit var btnAutoCleanCache: TextView

    private lateinit var appsFilterBar: LinearLayout
    private lateinit var filterAppsAll: TextView
    private lateinit var filterAppsUser: TextView
    private lateinit var filterAppsSystem: TextView

    private lateinit var ramStatusBar: LinearLayout
    private lateinit var tvRamSummary: TextView
    private lateinit var btnGrantShizukuRam: TextView
    private lateinit var pbRamUsage: ProgressBar
    private lateinit var tvRamSub: TextView

    private lateinit var etSearch: EditText
    private lateinit var breadcrumbBar: LinearLayout
    private lateinit var btnUp: TextView
    private lateinit var tvBreadcrumb: TextView
    private lateinit var btnSelectAllVisible: TextView
    private lateinit var selectionBar: LinearLayout
    private lateinit var tvSelectionSummary: TextView
    private lateinit var btnSelectAllBar: TextView
    private lateinit var btnCancelSelect: TextView
    private lateinit var btnDeleteSelected: TextView
    private lateinit var recyclerView: RecyclerView

    private lateinit var adapter: StorageAdapter

    private var scanResult: ScanResult? = null
    private var duplicateGroups: List<DuplicateGroup> = emptyList()
    private var corpseItems: List<CorpseItem> = emptyList()
    private var cleanerItems: List<SystemCleanerItem> = emptyList()
    private var extCacheItems: List<ExternalCacheItem> = emptyList()
    private var appItems: List<AppStorageItem> = emptyList()
    private var ramSnapshot: RamSnapshot? = null

    private var duplicatesComputed = false
    private var corpsesComputed = false
    private var cleanerComputed = false
    private var cacheComputed = false

    private var screenMode = ScreenMode.DASHBOARD
    private var currentTab = TabMode.FOLDERS
    private var currentFolder: StorageNode? = null
    private var selectedExtension: String? = null
    private var appFilter = AppFilter.ALL
    private var showHidden = true
    private var searchQuery = ""
    private var isBusy = false
    private var lastBackPressMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        val rootLayout: LinearLayout = findViewById(R.id.rootLayout)
        val baseHoriz = (14 * resources.displayMetrics.density).toInt()
        val baseTop = (8 * resources.displayMetrics.density).toInt()
        val baseBottom = (6 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(
                bars.left + baseHoriz,
                bars.top + baseTop,
                bars.right + baseHoriz,
                bars.bottom + baseBottom
            )
            insets
        }

        btnNavBack = findViewById(R.id.btnNavBack)
        tvHeaderTitle = findViewById(R.id.tvHeaderTitle)
        btnSchedule = findViewById(R.id.btnSchedule)
        btnLiveRam = findViewById(R.id.btnLiveRam)
        btnToggleHidden = findViewById(R.id.btnToggleHidden)
        btnRescan = findViewById(R.id.btnRescan)

        ivHeroMascot = findViewById(R.id.ivHeroMascot)
        tvDeviceSummary = findViewById(R.id.tvDeviceSummary)
        tvFreeSpace = findViewById(R.id.tvFreeSpace)
        pbStorageUsage = findViewById(R.id.pbStorageUsage)
        tvScanStats = findViewById(R.id.tvScanStats)

        emptyStateLayout = findViewById(R.id.emptyStateLayout)
        ivEmptyMascot = findViewById(R.id.ivEmptyMascot)
        tvEmptyTitle = findViewById(R.id.tvEmptyTitle)
        tvEmptySub = findViewById(R.id.tvEmptySub)
        sparkleBurstView = findViewById(R.id.sparkleBurstView)

        dashboardScroll = findViewById(R.id.dashboardScroll)
        setupCard = findViewById(R.id.setupCard)
        rowPermFiles = findViewById(R.id.rowPermFiles)
        rowPermUsage = findViewById(R.id.rowPermUsage)
        rowPermNotif = findViewById(R.id.rowPermNotif)
        btnGrantFiles = findViewById(R.id.btnGrantFiles)
        btnGrantUsage = findViewById(R.id.btnGrantUsage)
        btnGrantNotif = findViewById(R.id.btnGrantNotif)

        tvCardAnalyzerSize = findViewById(R.id.tvCardAnalyzerSize)
        tvCardCorpsesSize = findViewById(R.id.tvCardCorpsesSize)
        tvCardCleanerSize = findViewById(R.id.tvCardCleanerSize)
        tvCardCacheSize = findViewById(R.id.tvCardCacheSize)
        tvCardDupSize = findViewById(R.id.tvCardDupSize)
        tvCardAppsSize = findViewById(R.id.tvCardAppsSize)

        toolContainer = findViewById(R.id.toolContainer)
        analyzerTabsScroll = findViewById(R.id.analyzerTabsScroll)
        tabFolders = findViewById(R.id.tabFolders)
        tabTypes = findViewById(R.id.tabTypes)
        tabLargest = findViewById(R.id.tabLargest)
        tabHidden = findViewById(R.id.tabHidden)

        cacheActionBar = findViewById(R.id.cacheActionBar)
        btnCleanExtCache = findViewById(R.id.btnCleanExtCache)
        btnShizukuClean = findViewById(R.id.btnShizukuClean)
        btnAutoCleanCache = findViewById(R.id.btnAutoCleanCache)

        appsFilterBar = findViewById(R.id.appsFilterBar)
        filterAppsAll = findViewById(R.id.filterAppsAll)
        filterAppsUser = findViewById(R.id.filterAppsUser)
        filterAppsSystem = findViewById(R.id.filterAppsSystem)

        ramStatusBar = findViewById(R.id.ramStatusBar)
        tvRamSummary = findViewById(R.id.tvRamSummary)
        btnGrantShizukuRam = findViewById(R.id.btnGrantShizukuRam)
        pbRamUsage = findViewById(R.id.pbRamUsage)
        tvRamSub = findViewById(R.id.tvRamSub)

        etSearch = findViewById(R.id.etSearch)
        breadcrumbBar = findViewById(R.id.breadcrumbBar)
        btnUp = findViewById(R.id.btnUp)
        tvBreadcrumb = findViewById(R.id.tvBreadcrumb)
        btnSelectAllVisible = findViewById(R.id.btnSelectAllVisible)
        selectionBar = findViewById(R.id.selectionBar)
        tvSelectionSummary = findViewById(R.id.tvSelectionSummary)
        btnSelectAllBar = findViewById(R.id.btnSelectAllBar)
        btnCancelSelect = findViewById(R.id.btnCancelSelect)
        btnDeleteSelected = findViewById(R.id.btnDeleteSelected)
        recyclerView = findViewById(R.id.recyclerView)

        adapter = StorageAdapter(
            context = this,
            onRowClick = { row -> handleRowClick(row) },
            onRowLongClick = { row -> handleRowLongClick(row) },
            onSelectionChanged = { updateSelectionBar() }
        )
        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.itemAnimator = null
        recyclerView.setHasFixedSize(true)
        recyclerView.adapter = adapter

        val dashboardCards = listOf(
            findViewById<View>(R.id.cardAnalyzer) to TabMode.FOLDERS,
            findViewById<View>(R.id.cardCorpses) to TabMode.CORPSES,
            findViewById<View>(R.id.cardCleaner) to TabMode.CLEANER,
            findViewById<View>(R.id.cardCache) to TabMode.CACHE,
            findViewById<View>(R.id.cardDuplicates) to TabMode.DUPLICATES,
            findViewById<View>(R.id.cardApps) to TabMode.APPS
        )
        for ((card, mode) in dashboardCards) {
            attachSpringPress(card)
            card.setOnClickListener { openTool(mode) }
        }
        startHeroFloat(scanning = false)
        animateDashboardCards()

        btnNavBack.setOnClickListener { handleBackNavigation() }
        btnSchedule.setOnClickListener { showSchedulerDialog() }
        btnLiveRam.setOnClickListener { openTool(TabMode.RAM) }
        btnGrantShizukuRam.setOnClickListener {
            if (ShizukuHelper.isAvailable()) {
                ShizukuHelper.requestPermission()
            } else {
                Toast.makeText(this, "Open Shizuku app and start it first", Toast.LENGTH_SHORT).show()
            }
        }

        tabFolders.setOnClickListener { switchAnalyzerTab(TabMode.FOLDERS) }
        tabTypes.setOnClickListener { switchAnalyzerTab(TabMode.TYPES) }
        tabLargest.setOnClickListener { switchAnalyzerTab(TabMode.LARGEST) }
        tabHidden.setOnClickListener { switchAnalyzerTab(TabMode.HIDDEN) }

        filterAppsAll.setOnClickListener { setAppFilter(AppFilter.ALL) }
        filterAppsUser.setOnClickListener { setAppFilter(AppFilter.USER) }
        filterAppsSystem.setOnClickListener { setAppFilter(AppFilter.SYSTEM) }

        btnGrantFiles.setOnClickListener { requestAllFilesPermission() }
        btnGrantUsage.setOnClickListener { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        btnGrantNotif.setOnClickListener { requestNotificationPermission() }

        btnToggleHidden.setOnClickListener {
            showHidden = !showHidden
            btnToggleHidden.text = if (showHidden) "Hidden: ON" else "Hidden: OFF"
            btnToggleHidden.setTextColor(
                if (showHidden) Color.parseColor("#6D5BD0") else Color.parseColor("#64748B")
            )
            renderCurrentList()
        }

        btnRescan.setOnClickListener { startScan() }
        btnUp.setOnClickListener { navigateUpInTool() }
        btnSelectAllVisible.setOnClickListener {
            if (currentTab == TabMode.DUPLICATES) {
                selectAllDuplicateExtras()
            } else {
                adapter.selectAllSelectable()
            }
        }
        btnSelectAllBar.setOnClickListener { adapter.selectAllSelectable() }
        btnCancelSelect.setOnClickListener { adapter.setSelectionMode(false) }
        btnDeleteSelected.setOnClickListener { confirmBulkDelete() }

        btnCleanExtCache.setOnClickListener { cleanAllExternalCaches() }
        btnShizukuClean.setOnClickListener { handleShizukuTrim() }
        btnAutoCleanCache.setOnClickListener { handleAutoCleanInternalCaches() }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString()?.trim()?.lowercase(Locale.US).orEmpty()
                // Debounce so fast typing does not rebuild and diff the whole list on every keystroke.
                ramHandler.removeCallbacks(searchDebounce)
                ramHandler.postDelayed(searchDebounce, 140L)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackNavigation()
            }
        })

        updateScheduleButtonLabel()
        updateSetupCard()
        promptPermissionsOnFreshInstallIfNeeded()
        startScan()
    }

    override fun onResume() {
        super.onResume()
        updateSetupCard()
        updateCacheButtonsState()
        startHeroFloat(isBusy)
        if (awaitingAccessibilityEnable && CacheAccessibilityService.isEnabled(this)) {
            awaitingAccessibilityEnable = false
            if (screenMode != ScreenMode.TOOL || currentTab != TabMode.CACHE) openTool(TabMode.CACHE)
            // The service connects a moment after it is switched on.
            recyclerView.postDelayed({
                if (CacheAccessibilityService.isReady(this)) {
                    prepareAndConfirmAutoClean()
                } else {
                    recyclerView.postDelayed({
                        if (CacheAccessibilityService.isReady(this)) prepareAndConfirmAutoClean()
                        else Toast.makeText(this, "SpaceLens Cache Cleaner is on. Tap Auto-Clean All to start.", Toast.LENGTH_LONG).show()
                    }, 1200L)
                }
            }, 600L)
        }
        CacheAccessibilityService.lastSummary?.let { summary ->
            CacheAccessibilityService.lastSummary = null
            tvScanStats.text = summary.message()
            onAutoCleanFinished(summary.message())
        }
        if (screenMode == ScreenMode.TOOL && currentTab == TabMode.RAM) {
            startRamPolling()
        }
        if (screenMode == ScreenMode.TOOL && currentTab == TabMode.APPS && StorageScanner.hasUsageStatsPermission(this) && appItems.isEmpty()) {
            loadAppsStorage()
        }
    }

    override fun onPause() {
        stopRamPolling()
        heroFloatAnim?.cancel()
        stopEmptyFloat()
        sparkleBurstView.cancelBurst()
        super.onPause()
    }

    override fun onDestroy() {
        stopRamPolling()
        heroFloatAnim?.cancel()
        stopEmptyFloat()
        sparkleBurstView.cancelBurst()
        ramHandler.removeCallbacks(searchDebounce)
        super.onDestroy()
        executor.shutdownNow()
        ramExecutor.shutdownNow()
    }

    private fun handleBackNavigation() {
        when {
            adapter.selectionMode -> adapter.setSelectionMode(false)
            screenMode == ScreenMode.TOOL && currentTab == TabMode.TYPES && selectedExtension != null -> {
                selectedExtension = null
                renderCurrentList()
            }
            screenMode == ScreenMode.TOOL && currentTab == TabMode.FOLDERS && currentFolder?.parent != null -> {
                navigateUpInTool()
            }
            screenMode == ScreenMode.TOOL -> {
                showDashboard()
            }
            else -> {
                val now = System.currentTimeMillis()
                if (now - lastBackPressMs < 2000L) {
                    finish()
                } else {
                    lastBackPressMs = now
                    Toast.makeText(this, "Press Back again to exit", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showDashboard() {
        stopRamPolling()
        screenMode = ScreenMode.DASHBOARD
        adapter.setSelectionMode(false)
        etSearch.setText("")
        searchQuery = ""
        dashboardScroll.visibility = View.VISIBLE
        toolContainer.visibility = View.GONE
        emptyStateLayout.visibility = View.GONE
        stopEmptyFloat()
        btnNavBack.visibility = View.GONE
        btnToggleHidden.visibility = View.GONE
        btnSchedule.visibility = View.VISIBLE
        btnLiveRam.visibility = View.VISIBLE
        tvHeaderTitle.text = "SpaceLens"
        updateDashboardBadges()
        animateDashboardCards()
    }

    private fun openTool(mode: TabMode) {
        if (mode != TabMode.RAM) stopRamPolling()
        screenMode = ScreenMode.TOOL
        currentTab = mode
        selectedExtension = null
        adapter.setSelectionMode(false)
        etSearch.setText("")
        searchQuery = ""

        dashboardScroll.visibility = View.GONE
        toolContainer.visibility = View.VISIBLE
        btnNavBack.visibility = View.VISIBLE
        btnSchedule.visibility = View.GONE
        btnLiveRam.visibility = View.GONE

        val isAnalyzer = mode in setOf(TabMode.FOLDERS, TabMode.TYPES, TabMode.LARGEST, TabMode.HIDDEN)
        analyzerTabsScroll.visibility = if (isAnalyzer) View.VISIBLE else View.GONE
        btnToggleHidden.visibility = if (isAnalyzer || mode == TabMode.DUPLICATES) View.VISIBLE else View.GONE
        cacheActionBar.visibility = if (mode == TabMode.CACHE) View.VISIBLE else View.GONE
        appsFilterBar.visibility = if (mode == TabMode.APPS) View.VISIBLE else View.GONE
        ramStatusBar.visibility = if (mode == TabMode.RAM) View.VISIBLE else View.GONE

        tvHeaderTitle.text = when (mode) {
            TabMode.FOLDERS, TabMode.TYPES, TabMode.LARGEST, TabMode.HIDDEN -> "Browse Files"
            TabMode.CORPSES -> "Remove Leftovers"
            TabMode.CLEANER -> "Clean Junk"
            TabMode.CACHE -> "Clear Cache"
            TabMode.DUPLICATES -> "Delete Duplicates"
            TabMode.APPS -> "Manage Apps"
            TabMode.RAM -> "Live RAM"
        }

        if (isAnalyzer) {
            switchAnalyzerTab(mode)
        } else {
            updateCacheButtonsState()
            when (mode) {
                TabMode.DUPLICATES -> computeDuplicatesAsync()
                TabMode.CORPSES -> computeCorpsesAsync()
                TabMode.CLEANER -> computeCleanerAsync()
                TabMode.CACHE -> {
                    computeCacheAsync()
                    if (StorageScanner.hasUsageStatsPermission(this) && appItems.isEmpty()) {
                        loadAppsStorage()
                    }
                }
                TabMode.APPS -> {
                    if (StorageScanner.hasUsageStatsPermission(this) && appItems.isEmpty()) {
                        loadAppsStorage()
                    } else {
                        renderCurrentList()
                    }
                }
                TabMode.RAM -> {
                    startRamPolling()
                    renderCurrentList()
                }
                else -> renderCurrentList()
            }
        }
    }

    private fun switchAnalyzerTab(mode: TabMode) {
        currentTab = mode
        if (mode != TabMode.TYPES) selectedExtension = null
        adapter.setSelectionMode(false)

        val tabs = listOf(
            tabFolders to TabMode.FOLDERS,
            tabTypes to TabMode.TYPES,
            tabLargest to TabMode.LARGEST,
            tabHidden to TabMode.HIDDEN
        )
        for ((view, tabMode) in tabs) {
            val active = tabMode == mode
            view.setBackgroundResource(if (active) R.drawable.bg_pill_active else R.drawable.bg_pill_inactive)
            view.setTextColor(Color.parseColor(if (active) "#FFFFFF" else "#475569"))
        }
        renderCurrentList()
    }

    private fun hasAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager() else true

    private fun hasNotifPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true

    private fun requestAllFilesPermission() {
        startActivity(
            Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName")
            )
        )
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
        }
    }

    private fun promptPermissionsOnFreshInstallIfNeeded() {
        val prefs = getSharedPreferences("spacelens_prefs", Context.MODE_PRIVATE)
        if (prefs.getBoolean("asked_onboarding", false)) return
        prefs.edit().putBoolean("asked_onboarding", true).apply()

        val needFiles = !hasAllFilesAccess()
        val needUsage = !StorageScanner.hasUsageStatsPermission(this)
        if (!needFiles && !needUsage) return

        AlertDialog.Builder(this)
            .setTitle("Welcome to SpaceLens")
            .setMessage("To analyze hidden files, corpses, duplicates, and app caches, SpaceLens uses:\n\n1. All Files Access\n2. Usage Access\n\nYou can grant them from the Setup card anytime.")
            .setPositiveButton("Grant All Files") { _, _ ->
                if (needFiles) requestAllFilesPermission()
                else if (needUsage) startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun updateSetupCard() {
        val needFiles = !hasAllFilesAccess()
        val needUsage = !StorageScanner.hasUsageStatsPermission(this)
        val needNotif = !hasNotifPermission()

        rowPermFiles.visibility = if (needFiles) View.VISIBLE else View.GONE
        rowPermUsage.visibility = if (needUsage) View.VISIBLE else View.GONE
        rowPermNotif.visibility = if (needNotif) View.VISIBLE else View.GONE
        setupCard.visibility = if (needFiles || needUsage || needNotif) View.VISIBLE else View.GONE
    }

    private fun updateScheduleButtonLabel() {
        when (CleanSchedulerService.getMode(this)) {
            1 -> {
                btnSchedule.text = "Auto: Daily"
                btnSchedule.setTextColor(Color.parseColor("#6D5BD0"))
            }
            2 -> {
                btnSchedule.text = "Auto: Weekly"
                btnSchedule.setTextColor(Color.parseColor("#6D5BD0"))
            }
            else -> {
                btnSchedule.text = "Auto"
                btnSchedule.setTextColor(Color.parseColor("#475569"))
            }
        }
    }

    private fun showSchedulerDialog() {
        val current = CleanSchedulerService.getMode(this)
        val options = arrayOf(
            "Off",
            "Daily (External caches + silent trim if Shizuku is on)",
            "Weekly (External caches + silent trim if Shizuku is on)"
        )
        AlertDialog.Builder(this)
            .setTitle("Scheduled Cache Cleaner")
            .setSingleChoiceItems(options, current) { dialog, which ->
                CleanSchedulerService.setMode(this, which)
                updateScheduleButtonLabel()
                Toast.makeText(this, "Schedule: ${options[which]}", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun startScan() {
        if (isBusy) return
        isBusy = true
        duplicatesComputed = false
        corpsesComputed = false
        cleanerComputed = false
        cacheComputed = false
        tvScanStats.text = "Scanning storage..."
        startHeroFloat(scanning = true)

        executor.execute {
            val result = StorageScanner.scanExternalStorage { folderName ->
                runOnUiThread {
                    if (isBusy) tvScanStats.text = "Scanning: $folderName"
                }
            }
            val foundCorpses = StorageScanner.findCorpses(this, result.emptyDirs, result.directoryIndex)
            val foundCleaner = StorageScanner.findSystemCleanerItems(result)
            val foundCaches = StorageScanner.findExternalCaches(result.directoryIndex)
            val foundApps = if (StorageScanner.hasUsageStatsPermission(this)) {
                StorageScanner.scanAppStorage(this)
            } else {
                emptyList()
            }

            runOnUiThread {
                isBusy = false
                scanResult = result
                corpseItems = foundCorpses
                corpsesComputed = true
                cleanerItems = foundCleaner
                cleanerComputed = true
                extCacheItems = foundCaches
                cacheComputed = true
                if (foundApps.isNotEmpty()) appItems = foundApps

                if (currentFolder == null || currentFolder?.path == result.root.path) {
                    currentFolder = result.root
                } else {
                    currentFolder = findNodeByPath(result.root, currentFolder!!.path) ?: result.root
                }
                updateSummaryCard(result)
                updateDashboardBadges()
                startHeroFloat(scanning = false)
                celebrateHeroMascot()
                sparkleBurstView.burst()
                if (screenMode == ScreenMode.TOOL) {
                    if (currentTab == TabMode.DUPLICATES) computeDuplicatesAsync() else renderCurrentList()
                }
            }
        }
    }

    private fun updateDashboardBadges() {
        val r = scanResult ?: return
        tvCardAnalyzerSize.text = StorageScanner.formatBytes(r.scannedBytes)
        tvCardCorpsesSize.text = if (corpsesComputed) "${corpseItems.size} · ${StorageScanner.formatBytes(corpseItems.sumOf { it.sizeBytes })}" else "Tap"
        tvCardCleanerSize.text = if (cleanerComputed) "${cleanerItems.size} · ${StorageScanner.formatBytes(cleanerItems.sumOf { it.sizeBytes })}" else "Tap"
        val totalCache = extCacheItems.sumOf { it.sizeBytes } + appItems.sumOf { it.cacheBytes }
        tvCardCacheSize.text = if (cacheComputed) StorageScanner.formatBytes(totalCache) else "Tap"
        tvCardDupSize.text = if (duplicatesComputed) StorageScanner.formatBytes(duplicateGroups.sumOf { it.wastedBytes }) else "Scan"
        tvCardAppsSize.text = if (appItems.isNotEmpty()) "${appItems.size} apps" else "Tap"
    }

    private fun computeDuplicatesAsync() {
        val r = scanResult ?: return
        if (duplicatesComputed) {
            renderCurrentList()
            return
        }
        tvScanStats.text = "Hashing potential duplicates..."
        executor.execute {
            val dups = StorageScanner.findDuplicates(r.allFiles)
            runOnUiThread {
                duplicateGroups = dups
                duplicatesComputed = true
                updateSummaryCard(r)
                updateDashboardBadges()
                renderCurrentList()
            }
        }
    }

    private fun computeCorpsesAsync() {
        val r = scanResult ?: return
        if (corpsesComputed) {
            renderCurrentList()
            return
        }
        tvScanStats.text = "Scanning orphaned app corpses..."
        executor.execute {
            val found = StorageScanner.findCorpses(this, r.emptyDirs, r.directoryIndex)
            runOnUiThread {
                corpseItems = found
                corpsesComputed = true
                updateSummaryCard(r)
                updateDashboardBadges()
                renderCurrentList()
            }
        }
    }

    private fun computeCleanerAsync() {
        val r = scanResult ?: return
        if (cleanerComputed) {
            renderCurrentList()
            return
        }
        tvScanStats.text = "Scanning SystemCleaner junk rules..."
        executor.execute {
            val found = StorageScanner.findSystemCleanerItems(r)
            runOnUiThread {
                cleanerItems = found
                cleanerComputed = true
                updateSummaryCard(r)
                updateDashboardBadges()
                renderCurrentList()
            }
        }
    }

    private fun computeCacheAsync() {
        val r = scanResult ?: return
        if (cacheComputed) {
            renderCurrentList()
            return
        }
        tvScanStats.text = "Scanning external & thumbnail caches..."
        executor.execute {
            val found = StorageScanner.findExternalCaches(r.directoryIndex)
            runOnUiThread {
                extCacheItems = found
                cacheComputed = true
                updateSummaryCard(r)
                updateDashboardBadges()
                renderCurrentList()
            }
        }
    }

    private fun loadAppsStorage() {
        tvScanStats.text = "Querying installed app sizes..."
        executor.execute {
            val apps = StorageScanner.scanAppStorage(this)
            runOnUiThread {
                appItems = apps
                scanResult?.let { updateSummaryCard(it) }
                updateDashboardBadges()
                renderCurrentList()
            }
        }
    }

    private fun updateSummaryCard(r: ScanResult) {
        val used = (r.totalDeviceBytes - r.freeDeviceBytes).coerceAtLeast(0L)
        val pct = if (r.totalDeviceBytes > 0L) (used.toDouble() / r.totalDeviceBytes.toDouble()) * 100.0 else 0.0
        tvDeviceSummary.text = String.format(
            Locale.US,
            "%s / %s (%.1f%%)",
            StorageScanner.formatBytes(used),
            StorageScanner.formatBytes(r.totalDeviceBytes),
            pct
        )
        tvFreeSpace.text = "${StorageScanner.formatBytes(r.freeDeviceBytes)} free"
        val targetProgress = (pct * 10.0).toInt().coerceIn(0, 1000)
        ObjectAnimator.ofInt(pbStorageUsage, "progress", pbStorageUsage.progress, targetProgress).apply {
            duration = 550L
            interpolator = DecelerateInterpolator()
            start()
        }

        val systemAndApps = (used - r.scannedBytes).coerceAtLeast(0L)
        tvScanStats.text = "Files ${StorageScanner.formatBytes(r.scannedBytes)}  •  Hidden ${StorageScanner.formatBytes(r.hiddenBytes)}  •  Apps+OS ${StorageScanner.formatBytes(systemAndApps)}"
    }

    private fun setAppFilter(filter: AppFilter) {
        appFilter = filter
        val chips = listOf(
            filterAppsAll to AppFilter.ALL,
            filterAppsUser to AppFilter.USER,
            filterAppsSystem to AppFilter.SYSTEM
        )
        for ((view, mode) in chips) {
            val active = mode == filter
            view.setBackgroundResource(if (active) R.drawable.bg_pill_active else R.drawable.bg_pill_inactive)
            view.setTextColor(Color.parseColor(if (active) "#FFFFFF" else "#475569"))
        }
        renderCurrentList()
    }

    private fun updateCacheButtonsState() {
        if (CacheAccessibilityService.isRunning) {
            btnAutoCleanCache.text = "Stop Auto-Clean"
            btnAutoCleanCache.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#EF4444"))
        } else {
            btnAutoCleanCache.text = "Auto-Clean All"
            btnAutoCleanCache.backgroundTintList = null
        }
        btnAutoCleanCache.setTextColor(Color.WHITE)

        btnShizukuClean.setTextColor(
            Color.parseColor(if (ShizukuHelper.hasPermission()) "#6D5BD0" else "#2563EB")
        )
    }

    private fun renderCurrentList() {
        if (screenMode != ScreenMode.TOOL) return
        val result = scanResult

        when (currentTab) {
            TabMode.FOLDERS -> {
                breadcrumbBar.visibility = View.VISIBLE
                val folder = currentFolder ?: result?.root ?: return
                btnUp.visibility = if (folder.parent != null) View.VISIBLE else View.GONE
                tvBreadcrumb.text = folder.path
                val parentSize = folder.sizeBytes.coerceAtLeast(1L)
                val list = folder.children
                    .asSequence()
                    .filter { showHidden || !it.isHidden }
                    .filter { matchesQuery(it.name, it.path) }
                    .map { DisplayRow.NodeRow(it, parentSize) }
                    .toList()
                submitToolRows(list)
                btnSelectAllVisible.text = "Select All"
                btnSelectAllVisible.visibility = if (list.isNotEmpty() && !adapter.selectionMode) View.VISIBLE else View.GONE
            }

            TabMode.TYPES -> {
                val activeExt = selectedExtension
                if (activeExt == null) {
                    breadcrumbBar.visibility = View.GONE
                    val total = (result?.scannedBytes ?: 1L).coerceAtLeast(1L)
                    val list = (result?.extensionGroups ?: emptyList())
                        .asSequence()
                        .filter { matchesQuery(it.extension, it.extension) }
                        .map { DisplayRow.ExtensionRow(it, total) }
                        .toList()
                    submitToolRows(list)
                } else {
                    breadcrumbBar.visibility = View.VISIBLE
                    btnUp.visibility = View.VISIBLE
                    val group = result?.extensionGroups?.find { it.extension == activeExt }
                    val groupBytes = (group?.totalBytes ?: 1L).coerceAtLeast(1L)
                    val list = (group?.files ?: emptyList())
                        .asSequence()
                        .filter { showHidden || !it.isHidden }
                        .filter { matchesQuery(it.name, it.path) }
                        .map { DisplayRow.NodeRow(it, groupBytes, showShortPath = true) }
                        .toList()
                    tvBreadcrumb.text = "$activeExt (${list.size} files · ${StorageScanner.formatBytes(group?.totalBytes ?: 0L)})"
                    submitToolRows(list)
                    btnSelectAllVisible.text = "Select All"
                    btnSelectAllVisible.visibility = if (list.isNotEmpty() && !adapter.selectionMode) View.VISIBLE else View.GONE
                }
            }

            TabMode.LARGEST -> {
                breadcrumbBar.visibility = View.VISIBLE
                btnUp.visibility = View.GONE
                val total = (result?.scannedBytes ?: 1L).coerceAtLeast(1L)
                val list = (result?.largestFiles ?: emptyList())
                    .asSequence()
                    .filter { showHidden || !it.isHidden }
                    .filter { matchesQuery(it.name, it.path) }
                    .map { DisplayRow.NodeRow(it, total, showShortPath = true) }
                    .toList()
                tvBreadcrumb.text = "Top ${list.size} largest files"
                submitToolRows(list)
                btnSelectAllVisible.text = "Select All"
                btnSelectAllVisible.visibility = if (list.isNotEmpty() && !adapter.selectionMode) View.VISIBLE else View.GONE
            }

            TabMode.DUPLICATES -> {
                breadcrumbBar.visibility = View.VISIBLE
                btnUp.visibility = View.GONE
                val totalWasted = duplicateGroups.sumOf { it.wastedBytes }.coerceAtLeast(1L)
                val rows = ArrayList<DisplayRow>()
                for ((idx, grp) in duplicateGroups.withIndex()) {
                    val label = "Dup #${idx + 1} (${grp.files.size} copies)"
                    for (file in grp.files) {
                        if (!showHidden && file.isHidden) continue
                        if (!matchesQuery(file.name, file.path)) continue
                        rows.add(DisplayRow.NodeRow(file, totalWasted, showShortPath = true, groupLabel = label))
                    }
                }
                val wastedStr = if (duplicateGroups.isEmpty()) "0 B wasted" else "${StorageScanner.formatBytes(duplicateGroups.sumOf { it.wastedBytes })} wasted"
                tvBreadcrumb.text = "${duplicateGroups.size} duplicate groups · $wastedStr"
                submitToolRows(rows)
                btnSelectAllVisible.text = "Keep 1 · Select Dupes"
                btnSelectAllVisible.visibility = if (rows.isNotEmpty() && !adapter.selectionMode) View.VISIBLE else View.GONE
            }

            TabMode.CORPSES -> {
                breadcrumbBar.visibility = View.VISIBLE
                btnUp.visibility = View.GONE
                val totalBytes = corpseItems.sumOf { it.sizeBytes }.coerceAtLeast(1L)
                val list = corpseItems
                    .asSequence()
                    .filter { matchesQuery(it.name, it.path) }
                    .map { DisplayRow.CorpseRow(it, totalBytes) }
                    .toList()
                tvBreadcrumb.text = "${list.size} corpses & empty folders · ${StorageScanner.formatBytes(corpseItems.sumOf { it.sizeBytes })}"
                submitToolRows(list)
                btnSelectAllVisible.text = "Select All"
                btnSelectAllVisible.visibility = if (list.isNotEmpty() && !adapter.selectionMode) View.VISIBLE else View.GONE
            }

            TabMode.CLEANER -> {
                breadcrumbBar.visibility = View.VISIBLE
                btnUp.visibility = View.GONE
                val totalBytes = cleanerItems.sumOf { it.sizeBytes }.coerceAtLeast(1L)
                val list = cleanerItems
                    .asSequence()
                    .filter { matchesQuery(it.name, it.category) }
                    .map { DisplayRow.CleanerRow(it, totalBytes) }
                    .toList()
                tvBreadcrumb.text = "${list.size} junk items · ${StorageScanner.formatBytes(cleanerItems.sumOf { it.sizeBytes })}"
                submitToolRows(list)
                btnSelectAllVisible.text = "Select All"
                btnSelectAllVisible.visibility = if (list.isNotEmpty() && !adapter.selectionMode) View.VISIBLE else View.GONE
            }

            TabMode.CACHE -> {
                breadcrumbBar.visibility = View.VISIBLE
                btnUp.visibility = View.GONE
                val totalBytes = extCacheItems.sumOf { it.sizeBytes }.coerceAtLeast(1L)
                val list = extCacheItems
                    .asSequence()
                    .filter { matchesQuery(it.name, it.owner) }
                    .map { DisplayRow.CacheRow(it, totalBytes) }
                    .toList()
                val internalCacheTotal = appItems.sumOf { it.cacheBytes }
                tvBreadcrumb.text = "Ext: ${StorageScanner.formatBytes(extCacheItems.sumOf { it.sizeBytes })} · Internal: ${StorageScanner.formatBytes(internalCacheTotal)}"
                submitToolRows(list)
                btnSelectAllVisible.text = "Select All"
                btnSelectAllVisible.visibility = if (list.isNotEmpty() && !adapter.selectionMode) View.VISIBLE else View.GONE
            }

            TabMode.HIDDEN -> {
                breadcrumbBar.visibility = View.VISIBLE
                btnUp.visibility = View.GONE
                val total = (result?.scannedBytes ?: 1L).coerceAtLeast(1L)
                val list = (result?.hiddenAndJunk ?: emptyList())
                    .asSequence()
                    .filter { matchesQuery(it.name, it.path) }
                    .map { DisplayRow.NodeRow(it, total, showShortPath = true) }
                    .toList()
                tvBreadcrumb.text = "Hidden & junk (${list.size} items)"
                submitToolRows(list)
                btnSelectAllVisible.text = "Select All"
                btnSelectAllVisible.visibility = if (list.isNotEmpty() && !adapter.selectionMode) View.VISIBLE else View.GONE
            }

            TabMode.APPS -> {
                breadcrumbBar.visibility = View.GONE
                val filtered = appItems.filter { item ->
                    val filterOk = when (appFilter) {
                        AppFilter.ALL -> true
                        AppFilter.USER -> !item.isSystemApp
                        AppFilter.SYSTEM -> item.isSystemApp
                    }
                    filterOk && matchesQuery(item.label, item.packageName)
                }
                val maxBytes = filtered.firstOrNull()?.totalBytes?.coerceAtLeast(1L) ?: 1L
                val list = filtered.map { DisplayRow.AppRow(it, maxBytes) }
                submitToolRows(list)
            }

            TabMode.RAM -> {
                breadcrumbBar.visibility = View.GONE
                val snap = ramSnapshot
                if (snap == null) {
                    submitToolRows(emptyList())
                } else {
                    val filtered = snap.processes.filter {
                        matchesQuery(it.label, it.processName)
                    }
                    val list = filtered.map { DisplayRow.RamRow(it, snap.totalBytes) }
                    submitToolRows(list)
                }
            }
        }
    }

    private fun selectAllDuplicateExtras() {
        val extras = ArrayList<String>()
        for (grp in duplicateGroups) {
            if (grp.files.size < 2) continue
            for (i in 1 until grp.files.size) {
                extras.add(grp.files[i].path)
            }
        }
        if (extras.isEmpty()) {
            Toast.makeText(this, "No duplicate extras to select", Toast.LENGTH_SHORT).show()
            return
        }
        adapter.selectPaths(extras)
    }

    private fun cleanAllExternalCaches() {
        if (isBusy || extCacheItems.isEmpty()) {
            Toast.makeText(this, "No external caches found", Toast.LENGTH_SHORT).show()
            return
        }
        val total = extCacheItems.sumOf { it.sizeBytes }
        AlertDialog.Builder(this)
            .setTitle("Clean ${extCacheItems.size} external cache folders?")
            .setMessage("Frees ${StorageScanner.formatBytes(total)} from Android/data/*/cache and .thumbnails.")
            .setPositiveButton("Clean") { _, _ ->
                isBusy = true
                val items = extCacheItems.toList()
                executor.execute {
                    var deleted = 0
                    for (item in items) {
                        val dir = File(item.path)
                        if (dir.exists() && dir.deleteRecursively()) deleted++
                    }
                    runOnUiThread {
                        isBusy = false
                        Toast.makeText(this, "Cleaned $deleted cache folders", Toast.LENGTH_SHORT).show()
                        startScan()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun handleShizukuTrim() {
        if (!ShizukuHelper.isAvailable()) {
            Toast.makeText(this, "Shizuku service is not running. Start Shizuku app first or use Auto-Clean.", Toast.LENGTH_LONG).show()
            return
        }
        if (!ShizukuHelper.hasPermission()) {
            ShizukuHelper.requestPermission()
            return
        }
        tvScanStats.text = "Trimming internal caches silently via Shizuku..."
        executor.execute {
            val (ok, msg) = ShizukuHelper.trimAllCachesSilently()
            runOnUiThread {
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                if (ok) loadAppsStorage() else scanResult?.let { updateSummaryCard(it) }
            }
        }
    }

    // Persisted so returning from Accessibility settings still continues even if Android recreated the screen.
    private var awaitingAccessibilityEnable: Boolean
        get() = getSharedPreferences("spacelens_ui", MODE_PRIVATE).getBoolean("await_accessibility", false)
        set(value) {
            getSharedPreferences("spacelens_ui", MODE_PRIVATE).edit().putBoolean("await_accessibility", value).apply()
        }

    /**
     * Primary one-tap "clear all app caches": the Accessibility auto-cleaner steps through
     * each app's Settings page and taps Clear cache. No Shizuku or root needed.
     */
    private fun handleAutoCleanInternalCaches() {
        if (CacheAccessibilityService.isRunning) {
            CacheAccessibilityService.stopBatch()
            updateCacheButtonsState()
            return
        }
        if (!CacheAccessibilityService.isReady(this)) {
            if (CacheAccessibilityService.isEnabled(this)) {
                Toast.makeText(this, "SpaceLens Cache Cleaner is on but still connecting. Try again in a moment.", Toast.LENGTH_LONG).show()
            } else {
                showEnableAccessibilityDialog()
            }
            return
        }
        prepareAndConfirmAutoClean()
    }

    private fun showEnableAccessibilityDialog() {
        AlertDialog.Builder(this)
            .setTitle("Turn on SpaceLens Cache Cleaner")
            .setMessage(
                "To clear every app's cache automatically, SpaceLens uses Android's Accessibility " +
                    "feature to open each app's Storage page and tap Clear cache. It never taps Clear storage or Clear data.\n\n" +
                    "1. Tap Open Settings.\n" +
                    "2. Open Installed apps / Downloaded apps (or Installed services).\n" +
                    "3. Turn on 'SpaceLens Cache Cleaner' and allow it.\n" +
                    "4. Come back to SpaceLens. Auto-clean continues by itself.\n\n" +
                    "No Shizuku or root is needed."
            )
            .setPositiveButton("Open Settings") { _, _ ->
                awaitingAccessibilityEnable = true
                try {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                } catch (_: Exception) {
                    awaitingAccessibilityEnable = false
                    Toast.makeText(this, "Open Settings > Accessibility and turn on SpaceLens Cache Cleaner", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun prepareAndConfirmAutoClean() {
        tvScanStats.text = "Finding apps with cache..."
        executor.execute {
            val apps = collectAppsForAutoClean()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (apps.isEmpty()) {
                    Toast.makeText(this, "All app caches are already clean", Toast.LENGTH_SHORT).show()
                    scanResult?.let { updateSummaryCard(it) }
                    return@runOnUiThread
                }
                val knownCache = apps.sumOf { it.cacheBytes }
                val sizeNote = if (knownCache > 0L) " (about ${StorageScanner.formatBytes(knownCache)} of cache)" else ""
                AlertDialog.Builder(this)
                    .setTitle("Auto-clean caches of ${apps.size} apps?")
                    .setMessage(
                        "SpaceLens will open each app's Storage page and tap Clear cache${sizeNote}. " +
                            "Your app data is not touched. Keep the phone alone until it finishes; tap Stop Auto-Clean or the Stop notification anytime."
                    )
                    .setPositiveButton("Start") { _, _ -> startAutoCleanBatch(apps) }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
    }

    private fun startAutoCleanBatch(apps: List<AppStorageItem>) {
        CacheAccessibilityService.lastSummary = null
        val started = CacheAccessibilityService.startBatch(apps) { status, done ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                tvScanStats.text = status
                updateCacheButtonsState()
                // The completion dialog is shown from onResume via lastSummary, exactly once.
            }
        }
        if (!started) {
            Toast.makeText(this, "Cache Cleaner service is not connected yet. Turn it off and on again in Accessibility settings.", Toast.LENGTH_LONG).show()
        }
        updateCacheButtonsState()
    }

    private fun onAutoCleanFinished(status: String) {
        CacheAccessibilityService.lastSummary = null
        AlertDialog.Builder(this)
            .setTitle("Auto-Clean All")
            .setMessage(status)
            .setPositiveButton("OK", null)
            .show()
        if (StorageScanner.hasUsageStatsPermission(this)) loadAppsStorage()
        updateCacheButtonsState()
    }

    /**
     * Apps to auto-clean: with Usage Access, every app (user or system) that has cache > 0.
     * Without it, launchable user-installed apps plus updated system apps. Never SpaceLens itself.
     */
    private fun collectAppsForAutoClean(): List<AppStorageItem> {
        if (StorageScanner.hasUsageStatsPermission(this)) {
            val withCache = StorageScanner.scanAppStorage(this)
                .filter { it.packageName != packageName && it.cacheBytes > 0L }
            if (withCache.isNotEmpty()) return withCache
        }
        val pm = packageManager
        val launchable = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val launchablePkgs = pm.queryIntentActivities(launchable, 0)
            .mapTo(HashSet()) { it.activityInfo.packageName }
        return pm.getInstalledApplications(PackageManager.MATCH_ALL)
            .asSequence()
            .filter { it.packageName != packageName }
            .filter { app ->
                val system = (app.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
                val updatedSystem = (app.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                app.packageName in launchablePkgs && (!system || updatedSystem)
            }
            .map { app ->
                AppStorageItem(
                    packageName = app.packageName,
                    label = pm.getApplicationLabel(app).toString().ifBlank { app.packageName },
                    appBytes = 0L,
                    dataBytes = 0L,
                    cacheBytes = 0L,
                    isSystemApp = (app.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0,
                    sourceDir = app.sourceDir.orEmpty()
                )
            }
            .sortedBy { it.label.lowercase(Locale.US) }
            .toList()
    }

    private fun matchesQuery(name: String, pathOrPkg: String): Boolean {
        if (searchQuery.isEmpty()) return true
        return name.lowercase(Locale.US).contains(searchQuery) ||
            pathOrPkg.lowercase(Locale.US).contains(searchQuery)
    }

    private fun navigateUpInTool() {
        if (currentTab == TabMode.TYPES && selectedExtension != null) {
            selectedExtension = null
            adapter.setSelectionMode(false)
            renderCurrentList()
            return
        }
        val parent = currentFolder?.parent ?: return
        currentFolder = parent
        adapter.setSelectionMode(false)
        renderCurrentList()
    }

    private fun handleRowClick(row: DisplayRow) {
        when (row) {
            is DisplayRow.NodeRow -> {
                val n = row.node
                if (n.isDirectory) {
                    currentFolder = n
                    if (currentTab != TabMode.FOLDERS) {
                        switchAnalyzerTab(TabMode.FOLDERS)
                    } else {
                        renderCurrentList()
                    }
                } else {
                    // Normal tap on a file opens it directly like a file manager!
                    openFile(n, forceChooser = false)
                }
            }
            is DisplayRow.ExtensionRow -> {
                selectedExtension = row.group.extension
                adapter.setSelectionMode(false)
                renderCurrentList()
                recyclerView.scrollToPosition(0)
            }
            is DisplayRow.CorpseRow -> {
                if (!adapter.selectionMode) adapter.setSelectionMode(true)
                adapter.toggleSelect(row.corpse.path)
            }
            is DisplayRow.CacheRow -> {
                if (!adapter.selectionMode) adapter.setSelectionMode(true)
                adapter.toggleSelect(row.cache.path)
            }
            is DisplayRow.CleanerRow -> {
                if (!adapter.selectionMode) adapter.setSelectionMode(true)
                adapter.toggleSelect(row.item.path)
            }
            is DisplayRow.AppRow -> showAppControlDialog(row.app)
            is DisplayRow.RamRow -> showRamProcessDialog(row.item)
        }
    }

    private fun handleRowLongClick(row: DisplayRow) {
        when (row) {
            is DisplayRow.NodeRow -> showDetailsDialog(row.node)
            is DisplayRow.CorpseRow -> showPathDetailsDialog(row.corpse.name, row.corpse.path, row.corpse.sizeBytes, row.corpse.reason)
            is DisplayRow.CacheRow -> showPathDetailsDialog(row.cache.name, row.cache.path, row.cache.sizeBytes, row.cache.owner)
            is DisplayRow.CleanerRow -> showPathDetailsDialog(row.item.name, row.item.path, row.item.sizeBytes, row.item.category)
            else -> Unit
        }
    }

    private fun showDetailsDialog(node: StorageNode) {
        val f = File(node.path)
        val mod = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(f.lastModified()))
        val msg = "Size: ${StorageScanner.formatBytes(node.sizeBytes)}\nModified: $mod\nHidden: ${node.isHidden}\nPath: ${node.path}"

        val builder = AlertDialog.Builder(this)
            .setTitle(node.name)
            .setMessage(msg)
            .setPositiveButton("Select") { _, _ ->
                if (!adapter.selectionMode) adapter.setSelectionMode(true)
                adapter.toggleSelect(node.path)
            }
            .setNegativeButton("Delete") { _, _ ->
                adapter.setSelectionMode(true)
                adapter.toggleSelect(node.path)
                confirmBulkDelete()
            }
        if (!node.isDirectory) {
            builder.setNeutralButton("Open with...") { _, _ -> openFile(node, forceChooser = true) }
        } else {
            builder.setNeutralButton("Close", null)
        }
        builder.show()
    }

    private fun showPathDetailsDialog(name: String, path: String, sizeBytes: Long, subtitle: String) {
        val f = File(path)
        val mod = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(f.lastModified()))
        AlertDialog.Builder(this)
            .setTitle(name)
            .setMessage("Type: $subtitle\nSize: ${StorageScanner.formatBytes(sizeBytes)}\nModified: $mod\nPath: $path")
            .setPositiveButton("Select") { _, _ ->
                if (!adapter.selectionMode) adapter.setSelectionMode(true)
                adapter.toggleSelect(path)
            }
            .setNegativeButton("Delete") { _, _ ->
                adapter.setSelectionMode(true)
                adapter.toggleSelect(path)
                confirmBulkDelete()
            }
            .setNeutralButton("Close", null)
            .show()
    }

    private fun showAppControlDialog(app: AppStorageItem) {
        val actions = mutableListOf("Open App", "App Info", "Export APK")
        if (!app.isSystemApp) actions.add("Uninstall")

        AlertDialog.Builder(this)
            .setTitle("${app.label} (${StorageScanner.formatBytes(app.totalBytes)})")
            .setItems(actions.toTypedArray()) { _, idx ->
                when (actions[idx]) {
                    "Open App" -> {
                        val launch = packageManager.getLaunchIntentForPackage(app.packageName)
                        if (launch != null) startActivity(launch)
                        else Toast.makeText(this, "No launchable activity", Toast.LENGTH_SHORT).show()
                    }
                    "App Info" -> {
                        startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", app.packageName, null)
                            )
                        )
                    }
                    "Export APK" -> exportApk(app)
                    "Uninstall" -> {
                        startActivity(
                            Intent(Intent.ACTION_DELETE, Uri.fromParts("package", app.packageName, null))
                        )
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun exportApk(app: AppStorageItem) {
        if (app.sourceDir.isBlank()) {
            Toast.makeText(this, "APK path unavailable", Toast.LENGTH_SHORT).show()
            return
        }
        executor.execute {
            val outMsg = try {
                val src = File(app.sourceDir)
                val outDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "SpaceLens_APKs"
                )
                if (!outDir.exists()) outDir.mkdirs()
                val safeName = app.label.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                val dst = File(outDir, "${safeName}_${app.packageName}.apk")
                src.copyTo(dst, overwrite = true)
                "Exported to Download/SpaceLens_APKs/${dst.name}"
            } catch (e: Exception) {
                "Export failed: ${e.message}"
            }
            runOnUiThread {
                Toast.makeText(this, outMsg, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun updateSelectionBar() {
        if (!adapter.selectionMode || adapter.selectedPaths.isEmpty()) {
            selectionBar.visibility = View.GONE
            val showSelectBtn = screenMode == ScreenMode.TOOL &&
                adapter.hasSelectableItems() &&
                currentTab != TabMode.APPS &&
                !(currentTab == TabMode.TYPES && selectedExtension == null)
            btnSelectAllVisible.visibility = if (showSelectBtn) View.VISIBLE else View.GONE
            return
        }
        selectionBar.visibility = View.VISIBLE
        btnSelectAllVisible.visibility = View.GONE
        var total = 0L
        for (p in adapter.selectedPaths) {
            total += findItemSize(p)
        }
        tvSelectionSummary.text = "${adapter.selectedPaths.size} selected (${StorageScanner.formatBytes(total)})"
    }

    private fun resolveMimeType(ext: String): String {
        val explicit = when (ext.lowercase(Locale.US)) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "heic", "heif" -> "image/heic"
            "avif" -> "image/avif"
            "dng" -> "image/x-adobe-dng"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            "svg" -> "image/svg+xml"
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            "webm" -> "video/webm"
            "avi" -> "video/x-msvideo"
            "3gp" -> "video/3gpp"
            "flac" -> "audio/flac"
            "mp3" -> "audio/mpeg"
            "m4a", "aac" -> "audio/mp4"
            "wav" -> "audio/wav"
            "ogg", "opus" -> "audio/ogg"
            "pdf" -> "application/pdf"
            "apk" -> "application/vnd.android.package-archive"
            "zip" -> "application/zip"
            "rar" -> "application/vnd.rar"
            "7z" -> "application/x-7z-compressed"
            "txt", "log", "md", "csv" -> "text/plain"
            "json" -> "application/json"
            "xml" -> "text/xml"
            else -> null
        }
        return explicit ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.lowercase(Locale.US)) ?: "*/*"
    }

    private fun mimeCategory(mime: String): String = when {
        mime.startsWith("image/") -> "image"
        mime.startsWith("video/") -> "video"
        mime.startsWith("audio/") -> "audio"
        mime == "application/pdf" -> "pdf"
        mime.startsWith("text/") -> "text"
        else -> "other"
    }

    private fun openFile(node: StorageNode, forceChooser: Boolean) {
        try {
            val file = File(node.path)
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val ext = file.extension.lowercase(Locale.US)
            val mime = resolveMimeType(ext)
            val category = mimeCategory(mime)

            val baseIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            val resolved = packageManager.queryIntentActivities(baseIntent, PackageManager.MATCH_DEFAULT_ONLY)
            if (resolved.isEmpty()) {
                Toast.makeText(this, "No app to open this file", Toast.LENGTH_SHORT).show()
                return
            }

            val prefs = getSharedPreferences("spacelens_defaults", Context.MODE_PRIVATE)
            if (!prefs.contains("default_open_image")) {
                val hasGalleries = resolved.any { it.activityInfo.packageName == "com.simple.gallery" }
                if (hasGalleries && category == "image") {
                    prefs.edit().putString("default_open_image", "com.simple.gallery").apply()
                }
            }

            if (!forceChooser) {
                val savedPkg = prefs.getString("default_open_$category", null)
                if (savedPkg != null) {
                    val match = resolved.firstOrNull { it.activityInfo.packageName == savedPkg }
                    if (match != null) {
                        val targeted = Intent(baseIntent).apply {
                            setClassName(match.activityInfo.packageName, match.activityInfo.name)
                        }
                        startActivity(targeted)
                        return
                    }
                }
                if (resolved.size == 1) {
                    val only = resolved[0]
                    val targeted = Intent(baseIntent).apply {
                        setClassName(only.activityInfo.packageName, only.activityInfo.name)
                    }
                    startActivity(targeted)
                    return
                }
            }

            val labels = resolved.map { it.loadLabel(packageManager).toString() }.toTypedArray()
            var pickedIdx = 0
            AlertDialog.Builder(this)
                .setTitle("Open ${file.name}")
                .setSingleChoiceItems(labels, 0) { _, which -> pickedIdx = which }
                .setPositiveButton("Always") { _, _ ->
                    val chosen = resolved[pickedIdx]
                    prefs.edit().putString("default_open_$category", chosen.activityInfo.packageName).apply()
                    val targeted = Intent(baseIntent).apply {
                        setClassName(chosen.activityInfo.packageName, chosen.activityInfo.name)
                    }
                    startActivity(targeted)
                }
                .setNeutralButton("Just once") { _, _ ->
                    val chosen = resolved[pickedIdx]
                    val targeted = Intent(baseIntent).apply {
                        setClassName(chosen.activityInfo.packageName, chosen.activityInfo.name)
                    }
                    startActivity(targeted)
                }
                .setNegativeButton("Cancel", null)
                .show()
        } catch (_: Exception) {
            Toast.makeText(this, "No app to open this file", Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmBulkDelete() {
        if (isBusy) return
        val paths = adapter.selectedPaths.toList()
        if (paths.isEmpty()) return
        var totalBytes = 0L
        for (p in paths) totalBytes += findItemSize(p)

        AlertDialog.Builder(this)
            .setTitle("Delete ${paths.size} item(s)?")
            .setMessage("Permanently free ${StorageScanner.formatBytes(totalBytes)} from storage?")
            .setPositiveButton("Delete") { _, _ ->
                isBusy = true
                adapter.setSelectionMode(false)
                tvScanStats.text = "Deleting ${paths.size} item(s)..."
                executor.execute {
                    var deleted = 0
                    for (p in paths) {
                        val f = File(p)
                        if (f.exists() && f.deleteRecursively()) deleted++
                    }
                    runOnUiThread {
                        isBusy = false
                        celebrateHeroMascot()
                        sparkleBurstView.burst()
                        Toast.makeText(this, "Deleted $deleted item(s)", Toast.LENGTH_SHORT).show()
                        startScan()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun findItemSize(path: String): Long {
        corpseItems.find { it.path == path }?.let { return it.sizeBytes }
        extCacheItems.find { it.path == path }?.let { return it.sizeBytes }
        cleanerItems.find { it.path == path }?.let { return it.sizeBytes }
        val r = scanResult ?: return File(path).length()
        return findNodeByPath(r.root, path)?.sizeBytes ?: File(path).length()
    }

    private fun findNodeByPath(node: StorageNode, targetPath: String): StorageNode? {
        if (node.path == targetPath) return node
        for (child in node.children) {
            if (targetPath == child.path) return child
            if (child.isDirectory && targetPath.startsWith(child.path + "/")) {
                return findNodeByPath(child, targetPath)
            }
        }
        return null
    }

    private val ramPollRunnable = object : Runnable {
        override fun run() {
            if (!ramPollingActive) return
            ramExecutor.execute {
                val snap = RamMonitor.readSnapshot(this@MainActivity)
                runOnUiThread {
                    ramSnapshot = snap
                    if (screenMode == ScreenMode.TOOL && currentTab == TabMode.RAM) {
                        val pct = ((snap.usedBytes.toDouble() / snap.totalBytes.toDouble()) * 100.0)
                        tvRamSummary.text = String.format(
                            Locale.US,
                            "%s / %s used (%.0f%%)",
                            StorageScanner.formatBytes(snap.usedBytes),
                            StorageScanner.formatBytes(snap.totalBytes),
                            pct
                        )
                        pbRamUsage.progress = (pct * 10.0).toInt().coerceIn(0, 1000)
                        btnGrantShizukuRam.visibility = if (snap.shizukuGranted) View.GONE else View.VISIBLE
                        tvRamSub.text = if (snap.shizukuGranted) {
                            "${StorageScanner.formatBytes(snap.availBytes)} free · ${snap.processes.size} processes live (2s)"
                        } else {
                            "${StorageScanner.formatBytes(snap.availBytes)} free · Enable Shizuku to see per-app RAM"
                        }
                        renderCurrentList()
                    }
                    if (ramPollingActive) {
                        ramHandler.postDelayed(this, 2000L)
                    }
                }
            }
        }
    }

    private fun startRamPolling() {
        if (ramPollingActive) return
        ramPollingActive = true
        ramHandler.removeCallbacks(ramPollRunnable)
        ramHandler.post(ramPollRunnable)
    }

    private fun stopRamPolling() {
        ramPollingActive = false
        ramHandler.removeCallbacks(ramPollRunnable)
    }

    private fun showRamProcessDialog(item: RamProcessItem) {
        val msg = "RAM Used: ${StorageScanner.formatBytes(item.ramBytes)}\nProcess: ${item.processName}\nPID: ${item.pid}\nPackage: ${item.packageName}"
        AlertDialog.Builder(this)
            .setTitle(item.label)
            .setMessage(msg)
            .setPositiveButton("Force Stop") { _, _ ->
                ramExecutor.execute {
                    val (ok, res) = ShizukuHelper.forceStopPackage(item.packageName)
                    runOnUiThread {
                        Toast.makeText(
                            this,
                            if (ok) "Stopped ${item.label}" else res,
                            Toast.LENGTH_SHORT
                        ).show()
                        if (ok) {
                            ramHandler.removeCallbacks(ramPollRunnable)
                            ramHandler.post(ramPollRunnable)
                        }
                    }
                }
            }
            .setNeutralButton("App Info") { _, _ ->
                try {
                    startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(Uri.parse("package:${item.packageName}"))
                    )
                } catch (_: Throwable) {
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun submitToolRows(rows: List<DisplayRow>) {
        adapter.submitRows(rows)
        if (rows.isEmpty() && !isBusy) {
            recyclerView.visibility = View.GONE
            emptyStateLayout.visibility = View.VISIBLE
            if (searchQuery.isNotBlank()) {
                ivEmptyMascot.setImageResource(R.drawable.mascot_owl)
                tvEmptyTitle.text = "No matches found"
                tvEmptySub.text = "Try a different keyword or clear the filter."
            } else {
                val (resId, title, sub) = when (currentTab) {
                    TabMode.CORPSES -> Triple(R.drawable.mascot_hedgehog, "No app leftovers!", "Everything from old apps is already tidy.")
                    TabMode.CLEANER -> Triple(R.drawable.mascot_fox, "All swept clean!", "No temp clutter or old APKs found.")
                    TabMode.CACHE -> Triple(R.drawable.mascot_cat, "Squeaky clean!", "No external app caches to sweep right now.")
                    TabMode.DUPLICATES -> Triple(R.drawable.mascot_panda, "Zero twin files!", "Every file here is one of a kind.")
                    TabMode.RAM -> if (ramSnapshot == null) {
                        Triple(R.drawable.mascot_owl, "Checking live RAM...", "Reading running apps right now.")
                    } else {
                        Triple(R.drawable.mascot_cat, "Grant Shizuku above", "Tap Enable Shizuku to see per-app live RAM.")
                    }
                    else -> Triple(R.drawable.mascot_bunny, "All tidy!", "Nothing to show in this view.")
                }
                ivEmptyMascot.setImageResource(resId)
                tvEmptyTitle.text = title
                tvEmptySub.text = sub
            }
            startEmptyFloat()
        } else {
            stopEmptyFloat()
            emptyStateLayout.visibility = View.GONE
            recyclerView.visibility = View.VISIBLE
        }
    }

    private fun startHeroFloat(scanning: Boolean) {
        heroFloatAnim?.cancel()
        val dp = resources.displayMetrics.density
        val delta = if (scanning) 5f * dp else 3f * dp
        heroFloatAnim = ObjectAnimator.ofFloat(ivHeroMascot, View.TRANSLATION_Y, -delta, delta).apply {
            duration = if (scanning) 650L else 1900L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = DecelerateInterpolator()
            start()
        }
    }

    private fun celebrateHeroMascot() {
        ivHeroMascot.animate()
            .scaleX(1.16f)
            .scaleY(1.16f)
            .setDuration(180L)
            .withEndAction {
                ivHeroMascot.animate()
                    .scaleX(1.0f)
                    .scaleY(1.0f)
                    .setDuration(320L)
                    .setInterpolator(OvershootInterpolator(2.4f))
                    .start()
            }
            .start()
    }

    private fun startEmptyFloat() {
        if (emptyFloatAnim?.isRunning == true) return
        val dp = resources.displayMetrics.density
        emptyFloatAnim = ObjectAnimator.ofFloat(ivEmptyMascot, View.TRANSLATION_Y, -6f * dp, 6f * dp).apply {
            duration = 1700L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = DecelerateInterpolator()
            start()
        }
    }

    private fun stopEmptyFloat() {
        emptyFloatAnim?.cancel()
        emptyFloatAnim = null
        ivEmptyMascot.translationY = 0f
    }

    private fun animateDashboardCards() {
        val ids = intArrayOf(
            R.id.cardAnalyzer,
            R.id.cardCorpses,
            R.id.cardCleaner,
            R.id.cardCache,
            R.id.cardDuplicates,
            R.id.cardApps
        )
        val offsetPx = 22f * resources.displayMetrics.density
        ids.forEachIndexed { idx, id ->
            val v = findViewById<View>(id)
            v.animate().cancel()
            v.alpha = 0f
            v.translationY = offsetPx
            v.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(idx * 42L)
                .setDuration(260L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachSpringPress(view: View) {
        val pressDropPx = 3f * resources.displayMetrics.density
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate()
                        .scaleX(0.97f)
                        .scaleY(0.97f)
                        .translationY(pressDropPx)
                        .setDuration(80L)
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .translationY(0f)
                        .setDuration(220L)
                        .setInterpolator(OvershootInterpolator(2.2f))
                        .start()
                }
            }
            false
        }
    }
}
