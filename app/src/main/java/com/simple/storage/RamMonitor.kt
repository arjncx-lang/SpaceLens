package com.simple.storage

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import java.util.concurrent.ConcurrentHashMap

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
    val shizukuGranted: Boolean,
    val processes: List<RamProcessItem>
)

object RamMonitor {

    private val labelCache = ConcurrentHashMap<String, String>()
    private val lineRegex = Regex("""^\s*([\d,]+)K:\s+(\S+)\s+\(pid\s+(\d+)([^)]*)\)(.*)$""")

    fun readSnapshot(context: Context): RamSnapshot {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)

        val total = mi.totalMem.coerceAtLeast(1L)
        val avail = mi.availMem.coerceIn(0L, total)
        val used = (total - avail).coerceAtLeast(0L)

        val shizukuOk = ShizukuHelper.hasPermission()
        val items = if (shizukuOk) {
            val (ok, output) = ShizukuHelper.readLiveMeminfo()
            if (ok) parseMeminfo(context, output) else emptyList()
        } else {
            emptyList()
        }

        return RamSnapshot(
            totalBytes = total,
            usedBytes = used,
            availBytes = avail,
            shizukuGranted = shizukuOk,
            processes = items
        )
    }

    private fun parseMeminfo(context: Context, output: String): List<RamProcessItem> {
        val pm = context.packageManager
        val result = ArrayList<RamProcessItem>()

        for (rawLine in output.lineSequence()) {
            val match = lineRegex.find(rawLine) ?: continue
            val kb = match.groupValues[1].replace(",", "").toLongOrNull() ?: continue
            if (kb <= 0L) continue
            val procName = match.groupValues[2]
            val pid = match.groupValues[3].toIntOrNull() ?: 0
            val pidMeta = match.groupValues[4]
            val trailing = match.groupValues[5]

            val pkg = procName.substringBefore(':')
            val label = resolveLabel(pm, pkg, procName)
            val hasActivities = pidMeta.contains("activities")
            val isWork = trailing.contains("user 10")

            result.add(
                RamProcessItem(
                    packageName = pkg,
                    label = label,
                    processName = procName,
                    pid = pid,
                    ramBytes = kb * 1024L,
                    hasActivities = hasActivities,
                    isWorkProfile = isWork
                )
            )
        }
        result.sortByDescending { it.ramBytes }
        return result
    }

    private fun resolveLabel(pm: PackageManager, pkg: String, fallback: String): String {
        labelCache[pkg]?.let { return it }
        val resolved = try {
            val info = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(info).toString()
        } catch (_: Throwable) {
            fallback
        }
        labelCache[pkg] = resolved
        return resolved
    }
}
