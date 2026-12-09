package com.simple.storage

import android.app.ActivityManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Debug

data class RamProcessItem(
    val packageName: String,
    val label: String,
    val processName: String,
    val pid: Int,
    val ramBytes: Long,
    val hasActivities: Boolean,
    val isWorkProfile: Boolean
)

data class RamSnapshot(
    val totalBytes: Long,
    val usedBytes: Long,
    val availBytes: Long,
    val processes: List<RamProcessItem>
)

object RamMonitor {

    fun readSnapshot(context: Context): RamSnapshot {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)

        val total = mi.totalMem.coerceAtLeast(1L)
        val avail = mi.availMem.coerceIn(0L, total)
        val used = (total - avail).coerceAtLeast(0L)

        val items = ArrayList<RamProcessItem>()
        val pm = context.packageManager

        // Add SpaceLens's own live process RSS/PSS
        val myPid = android.os.Process.myPid()
        val myMem = am.getProcessMemoryInfo(intArrayOf(myPid)).firstOrNull()
        val myBytes = (myMem?.totalPss ?: 0).toLong() * 1024L
        if (myBytes > 0L) {
            items.add(
                RamProcessItem(
                    packageName = context.packageName,
                    label = "SpaceLens",
                    processName = context.packageName,
                    pid = myPid,
                    ramBytes = myBytes,
                    hasActivities = true,
                    isWorkProfile = false
                )
            )
        }

        // Also surface recently active apps (if Usage Access is granted) so user can tap App Info -> Force Stop manually
        if (StorageScanner.hasUsageStatsPermission(context)) {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis()
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 6L * 3600L * 1000L, now)
                ?.filter { it.lastTimeUsed > now - 30L * 60L * 1000L && it.packageName != context.packageName }
                ?.sortedByDescending { it.lastTimeUsed }
                ?.distinctBy { it.packageName }
                ?.take(25)
                ?: emptyList()

            for (u in stats) {
                val label = try {
                    val info = pm.getApplicationInfo(u.packageName, 0)
                    if ((info.flags and ApplicationInfo.FLAG_SYSTEM) != 0 && (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0) {
                        continue
                    }
                    pm.getApplicationLabel(info).toString()
                } catch (_: Throwable) {
                    continue
                }
                items.add(
                    RamProcessItem(
                        packageName = u.packageName,
                        label = label,
                        processName = "Recent app",
                        pid = 0,
                        ramBytes = 0L,
                        hasActivities = true,
                        isWorkProfile = false
                    )
                )
            }
        }

        return RamSnapshot(
            totalBytes = total,
            usedBytes = used,
            availBytes = avail,
            processes = items
        )
    }
}
