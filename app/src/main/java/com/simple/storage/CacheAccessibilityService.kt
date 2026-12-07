package com.simple.storage

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * SD Maid style cache-clearing Accessibility automation.
 * Strictly bounded by per-step timeouts and an explicit Stop flag so it never hangs.
 */
class CacheAccessibilityService : AccessibilityService() {

    enum class Step { IDLE, WAIT_STORAGE, WAIT_CLEAR_CACHE }

    companion object {
        @Volatile
        var instance: CacheAccessibilityService? = null

        @Volatile
        var isRunning: Boolean = false
            private set

        private val queue = ArrayList<AppStorageItem>()
        private var currentIndex = 0
        private var cleanedCount = 0
        private var freedBytes = 0L
        private var step = Step.IDLE
        private var callback: ((status: String, done: Boolean) -> Unit)? = null

        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return enabled.contains("${context.packageName}/${CacheAccessibilityService::class.java.name}") ||
                enabled.contains("${context.packageName}/.CacheAccessibilityService")
        }

        fun startBatch(
            apps: List<AppStorageItem>,
            onUpdate: (status: String, done: Boolean) -> Unit
        ): Boolean {
            val svc = instance ?: return false
            if (apps.isEmpty()) {
                onUpdate("No apps with internal cache > 0 B", true)
                return true
            }
            queue.clear()
            queue.addAll(apps)
            currentIndex = 0
            cleanedCount = 0
            freedBytes = 0L
            isRunning = true
            callback = onUpdate
            svc.launchNextApp()
            return true
        }

        fun stopBatch() {
            isRunning = false
            step = Step.IDLE
            instance?.cancelTimeout()
            callback?.invoke("Stopped ($cleanedCount cleaned, ~${StorageScanner.formatBytes(freedBytes)})", true)
            callback = null
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val stepTimeoutRunnable = Runnable {
        if (isRunning) {
            advanceToNext()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        isRunning = false
        step = Step.IDLE
        cancelTimeout()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        isRunning = false
        cancelTimeout()
        super.onDestroy()
    }

    private fun cancelTimeout() {
        handler.removeCallbacks(stepTimeoutRunnable)
    }

    private fun scheduleTimeout(ms: Long = 3200L) {
        handler.removeCallbacks(stepTimeoutRunnable)
        handler.postDelayed(stepTimeoutRunnable, ms)
    }

    private fun launchNextApp() {
        if (!isRunning) return
        if (currentIndex >= queue.size) {
            isRunning = false
            step = Step.IDLE
            cancelTimeout()
            val returnIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            startActivity(returnIntent)
            callback?.invoke("Cleaned $cleanedCount apps (~${StorageScanner.formatBytes(freedBytes)})", true)
            callback = null
            return
        }

        val item = queue[currentIndex]
        step = Step.WAIT_STORAGE
        callback?.invoke("Cleaning ${currentIndex + 1}/${queue.size}: ${item.label}", false)
        scheduleTimeout(3500L)

        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", item.packageName, null)
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        startActivity(intent)
    }

    private fun advanceToNext() {
        currentIndex++
        handler.postDelayed({ launchNextApp() }, 180L)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!isRunning || step == Step.IDLE) return
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != "com.android.settings") return

        when (step) {
            Step.WAIT_STORAGE -> {
                if (clickMatchingNode(root, listOf("Storage & cache", "Storage and cache", "Storage"))) {
                    step = Step.WAIT_CLEAR_CACHE
                    scheduleTimeout(2800L)
                }
            }
            Step.WAIT_CLEAR_CACHE -> {
                val clearNode = findMatchingNode(root, listOf("Clear cache"))
                if (clearNode != null) {
                    val clickable = findClickableAncestor(clearNode)
                    if (clickable != null && clickable.isEnabled) {
                        clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        cleanedCount++
                        queue.getOrNull(currentIndex)?.let { freedBytes += it.cacheBytes }
                    }
                    step = Step.IDLE
                    cancelTimeout()
                    advanceToNext()
                }
            }
            Step.IDLE -> Unit
        }
    }

    override fun onInterrupt() {
        stopBatch()
    }

    private fun clickMatchingNode(root: AccessibilityNodeInfo, labels: List<String>): Boolean {
        val target = findMatchingNode(root, labels) ?: return false
        val clickable = findClickableAncestor(target) ?: return false
        if (!clickable.isEnabled) return false
        return clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun findMatchingNode(root: AccessibilityNodeInfo, labels: List<String>): AccessibilityNodeInfo? {
        for (label in labels) {
            val matches = root.findAccessibilityNodeInfosByText(label)
            if (!matches.isNullOrEmpty()) {
                for (m in matches) {
                    val txt = m.text?.toString()?.trim().orEmpty()
                    if (txt.equals(label, ignoreCase = true) || txt.contains(label, ignoreCase = true)) {
                        return m
                    }
                }
            }
        }
        return null
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur.isClickable) return cur
            cur = cur.parent
            depth++
        }
        return null
    }
}
