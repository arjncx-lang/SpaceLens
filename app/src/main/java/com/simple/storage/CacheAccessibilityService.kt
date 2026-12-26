package com.simple.storage

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

/**
 * SD Maid style automated "Clear cache" for every app, without root or Shizuku.
 *
 * For each queued app it opens Settings > App info, opens "Storage" / "Storage & cache"
 * (unless the OEM shows "Clear cache" right on the App info page), taps "Clear cache",
 * and moves on. It never taps "Clear storage" / "Clear data".
 *
 * Reliability rules:
 * - A watchdog polls the screen every 450 ms, so progress does not depend on OEMs
 *   delivering accessibility events.
 * - Every app has a hard deadline; a stuck or unexpected screen just skips that app.
 * - Disabled / greyed-out "Clear cache" (cache already empty) is skipped immediately.
 * - If the user leaves Settings (Back, Home, another app) the batch stops by itself.
 * - A notification with a Stop action is shown while running, and SpaceLens is
 *   brought back to the front with a summary when the batch ends.
 */
class CacheAccessibilityService : AccessibilityService() {

    private enum class Step { IDLE, OPEN_STORAGE, CLEAR_CACHE }

    data class Summary(
        val processed: Int,
        val total: Int,
        val cleared: Int,
        val alreadyClean: Int,
        val skipped: Int,
        val freedBytes: Long,
        val stopped: Boolean
    ) {
        fun message(): String {
            val head = if (stopped) "Auto-clean stopped" else "Auto-clean finished"
            val freed = if (freedBytes > 0L) ", about ${StorageScanner.formatBytes(freedBytes)} of cache" else ""
            return "$head: $processed/$total apps checked · $cleared caches cleared$freed · $alreadyClean already clean · $skipped skipped"
        }
    }

    companion object {
        private const val POLL_MS = 450L
        private const val PER_APP_TIMEOUT_MS = 9_000L
        private const val SCREEN_SETTLE_MS = 350L
        private const val AFTER_CLICK_WAIT_MS = 700L
        private const val USER_LEFT_GRACE_MS = 2_500L
        private const val NOTIF_ID = 4302
        private const val CHANNEL_ID = "spacelens_auto_clean"
        const val ACTION_STOP = "com.simple.storage.STOP_AUTO_CLEAN"

        @Volatile
        var instance: CacheAccessibilityService? = null
            private set

        @Volatile
        var isRunning: Boolean = false
            private set

        /** Summary of the last finished batch, picked up by MainActivity when it returns to the front. */
        @Volatile
        var lastSummary: Summary? = null

        private var listener: ((status: String, done: Boolean) -> Unit)? = null

        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val full = "${context.packageName}/${CacheAccessibilityService::class.java.name}"
            val short = "${context.packageName}/.CacheAccessibilityService"
            return enabled.split(':').any { it.equals(full, true) || it.equals(short, true) }
        }

        /** True when the system reports the service switched on and it is actually connected. */
        fun isReady(context: Context): Boolean = isEnabled(context) && instance != null

        fun startBatch(
            apps: List<AppStorageItem>,
            onUpdate: (status: String, done: Boolean) -> Unit
        ): Boolean {
            val svc = instance ?: return false
            if (isRunning) return false
            if (apps.isEmpty()) {
                onUpdate("No apps with cache to clear", true)
                return true
            }
            listener = onUpdate
            svc.begin(apps)
            return true
        }

        fun stopBatch() {
            instance?.finish(stopped = true)
        }

        fun setListener(onUpdate: ((status: String, done: Boolean) -> Unit)?) {
            listener = onUpdate
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val queue = ArrayList<AppStorageItem>()
    private var index = 0
    private var cleared = 0
    private var alreadyClean = 0
    private var skipped = 0
    private var freedBytes = 0L
    private var step = Step.IDLE
    private var appStartedAt = 0L
    private var stepStartedAt = 0L
    private var clickedAt = 0L
    private var leftSettingsSince = 0L
    private var scrolls = 0

    private val poll = object : Runnable {
        override fun run() {
            if (!isRunning) return
            try {
                tick()
            } catch (_: Throwable) {
                // Never let a bad node crash the service; the per-app deadline handles stalls.
            }
            if (isRunning) handler.postDelayed(this, POLL_MS)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        registerStopReceiver()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (isRunning) finish(stopped = true, returnToApp = false)
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (isRunning) finish(stopped = true, returnToApp = false)
        if (instance === this) instance = null
        if (stopReceiverRegistered) {
            try {
                unregisterReceiver(stopReceiver)
            } catch (_: Throwable) {
            }
            stopReceiverRegistered = false
        }
        super.onDestroy()
    }

    override fun onInterrupt() {
        if (isRunning) finish(stopped = true)
    }

    private val stopReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_STOP && isRunning) finish(stopped = true)
        }
    }
    private var stopReceiverRegistered = false

    private fun registerStopReceiver() {
        if (stopReceiverRegistered) return
        val filter = IntentFilter(ACTION_STOP)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(stopReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(stopReceiver, filter)
        }
        stopReceiverRegistered = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!isRunning) return
        // Events just make reactions faster; the watchdog does the same work if they never arrive.
        handler.removeCallbacks(poll)
        handler.post(poll)
    }

    private fun begin(apps: List<AppStorageItem>) {
        queue.clear()
        queue.addAll(apps)
        index = 0
        cleared = 0
        alreadyClean = 0
        skipped = 0
        freedBytes = 0L
        lastSummary = null
        isRunning = true
        showNotification("Starting…")
        openCurrentApp()
        handler.removeCallbacks(poll)
        handler.postDelayed(poll, POLL_MS)
    }

    private fun openCurrentApp() {
        if (index >= queue.size) {
            finish(stopped = false)
            return
        }
        val item = queue[index]
        step = Step.OPEN_STORAGE
        val now = SystemClock.elapsedRealtime()
        appStartedAt = now
        stepStartedAt = now
        clickedAt = 0L
        leftSettingsSince = 0L
        scrolls = 0
        listener?.invoke("Auto-clean ${index + 1}/${queue.size}: ${item.label}", false)
        showNotification("${index + 1}/${queue.size}: ${item.label}")
        try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", item.packageName, null)
            ).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION
            )
            startActivity(intent)
        } catch (_: Throwable) {
            skipped++
            nextApp()
        }
    }

    private fun nextApp() {
        index++
        step = Step.IDLE
        handler.postDelayed({ if (isRunning) openCurrentApp() }, 150L)
    }

    private fun tick() {
        if (index >= queue.size) return
        val now = SystemClock.elapsedRealtime()

        if (now - appStartedAt > PER_APP_TIMEOUT_MS) {
            skipped++
            nextApp()
            return
        }

        val root = rootInActiveWindow
        val pkg = root?.packageName?.toString()

        if (root == null || pkg == null || !isSettingsPackage(pkg)) {
            // SpaceLens itself is in front right after launch; anything else for a while means the user left.
            if (pkg != null && pkg != packageName) {
                if (leftSettingsSince == 0L) leftSettingsSince = now
                if (now - leftSettingsSince > USER_LEFT_GRACE_MS && now - appStartedAt > USER_LEFT_GRACE_MS) {
                    finish(stopped = true)
                }
            }
            return
        }
        leftSettingsSince = 0L

        // Give each newly opened screen a moment to finish drawing.
        if (now - stepStartedAt < SCREEN_SETTLE_MS) return

        when (step) {
            Step.OPEN_STORAGE -> {
                // Some OEMs (e.g. Xiaomi) put "Clear cache" directly on the App info page.
                val direct = findClearCacheButton(root)
                if (direct != null) {
                    handleClearCache(direct, now)
                    return
                }
                val storage = findStorageEntry(root)
                if (storage != null) {
                    val target = clickableAncestor(storage) ?: storage
                    if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        step = Step.CLEAR_CACHE
                        stepStartedAt = now
                        scrolls = 0
                        return
                    }
                }
                // Storage row may be below the fold on tall OEM layouts.
                if (scrolls < 3 && now - stepStartedAt > 1_200L * (scrolls + 1)) {
                    if (scrollForward(root)) scrolls++
                }
            }
            Step.CLEAR_CACHE -> {
                if (clickedAt != 0L) {
                    if (now - clickedAt >= AFTER_CLICK_WAIT_MS) {
                        cleared++
                        queue.getOrNull(index)?.let { freedBytes += it.cacheBytes.coerceAtLeast(0L) }
                        nextApp()
                    }
                    return
                }
                val btn = findClearCacheButton(root)
                if (btn != null) {
                    handleClearCache(btn, now)
                }
            }
            Step.IDLE -> Unit
        }
    }

    private fun handleClearCache(node: AccessibilityNodeInfo, now: Long) {
        val target = clickableAncestor(node) ?: node
        if (!node.isEnabled || !target.isEnabled) {
            // Greyed out means there is no cache to clear.
            alreadyClean++
            nextApp()
            return
        }
        if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK) ||
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        ) {
            step = Step.CLEAR_CACHE
            clickedAt = now
        } else {
            skipped++
            nextApp()
        }
    }

    private fun finish(stopped: Boolean, returnToApp: Boolean = true) {
        if (!isRunning) return
        isRunning = false
        step = Step.IDLE
        handler.removeCallbacks(poll)
        val summary = Summary(
            processed = if (stopped) index.coerceAtMost(queue.size) else queue.size,
            total = queue.size,
            cleared = cleared,
            alreadyClean = alreadyClean,
            skipped = skipped,
            freedBytes = freedBytes,
            stopped = stopped
        )
        lastSummary = summary
        hideNotification()
        if (returnToApp) {
            try {
                startActivity(
                    Intent(this, MainActivity::class.java).addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
                )
            } catch (_: Throwable) {
            }
        }
        listener?.invoke(summary.message(), true)
    }

    // ---------- node matching ----------

    private fun isSettingsPackage(pkg: String): Boolean {
        val p = pkg.lowercase(Locale.US)
        return p == "com.android.settings" ||
            p.endsWith(".settings") ||
            p.contains("settings") ||
            p == "com.miui.securitycenter" ||
            p == "com.samsung.android.lool"
    }

    private fun labelOf(n: AccessibilityNodeInfo): String {
        val t = n.text?.toString()?.trim().orEmpty()
        if (t.isNotEmpty()) return t
        return n.contentDescription?.toString()?.trim().orEmpty()
    }

    private fun norm(s: String): String =
        s.lowercase(Locale.ROOT).replace('\u00a0', ' ').replace(Regex("\\s+"), " ").trim()

    private fun isDangerousLabel(label: String): Boolean {
        val l = norm(label)
        return l.contains("clear storage") || l.contains("clear data") || l.contains("clear all data") ||
            l.contains("manage space") || l.contains("delete") || l.contains("uninstall") ||
            l.contains("force stop")
    }

    private val clearCacheLabels = listOf("clear cache", "clear cached data", "clear app cache")
    private val storageLabels = listOf(
        "storage & cache", "storage and cache", "storage usage", "storage", "app storage"
    )
    private val clearCacheIds = listOf("clear_cache", "clearcache", "btn_clear_cache", "clear_cache_button")

    private fun walk(root: AccessibilityNodeInfo, visit: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.addLast(root)
        var seen = 0
        while (stack.isNotEmpty() && seen < 600) {
            val n = stack.removeLast()
            seen++
            if (visit(n)) return n
            for (i in n.childCount - 1 downTo 0) {
                n.getChild(i)?.let { stack.addLast(it) }
            }
        }
        return null
    }

    private fun findClearCacheButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        for (id in clearCacheIds) {
            val found = try {
                root.findAccessibilityNodeInfosByViewId("com.android.settings:id/$id")
            } catch (_: Throwable) {
                null
            }
            val hit = found?.firstOrNull { !isDangerousLabel(labelOf(it)) }
            if (hit != null) return hit
        }
        return walk(root) { n ->
            val idName = n.viewIdResourceName?.substringAfter(":id/")?.lowercase(Locale.US).orEmpty()
            if (idName.contains("clear_cache") && !idName.contains("data") && !idName.contains("storage")) {
                return@walk true
            }
            val label = labelOf(n)
            if (label.isEmpty() || isDangerousLabel(label)) return@walk false
            val l = norm(label)
            clearCacheLabels.any { l == it }
        }
    }

    private fun findStorageEntry(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        // Prefer the most specific labels first.
        for (wanted in storageLabels) {
            val hit = walk(root) { n ->
                val label = labelOf(n)
                if (label.isEmpty() || isDangerousLabel(label)) return@walk false
                norm(label) == wanted
            }
            if (hit != null) return hit
        }
        return null
    }

    private fun clickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur.isClickable) return cur
            cur = cur.parent
            depth++
        }
        return null
    }

    private fun scrollForward(root: AccessibilityNodeInfo): Boolean {
        val scrollable = walk(root) { it.isScrollable } ?: return false
        return scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
    }

    // ---------- notification ----------

    private fun showNotification(text: String) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "SpaceLens Auto-Clean", NotificationManager.IMPORTANCE_LOW)
                )
            }
            val stop = PendingIntent.getBroadcast(
                this, 1,
                Intent(ACTION_STOP).setPackage(packageName),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION") Notification.Builder(this)
            }
            nm.notify(
                NOTIF_ID,
                builder
                    .setSmallIcon(R.drawable.ic_archive)
                    .setContentTitle("SpaceLens is clearing app caches")
                    .setContentText(text)
                    .setOngoing(true)
                    .addAction(Notification.Action.Builder(null, "Stop", stop).build())
                    .build()
            )
        } catch (_: Throwable) {
        }
    }

    private fun hideNotification() {
        try {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_ID)
        } catch (_: Throwable) {
        }
    }
}
