package com.simple.storage

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

object ShizukuHelper {

    fun isAvailable(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
    }

    fun hasPermission(): Boolean {
        return try {
            isAvailable() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    fun requestPermission(requestCode: Int = 9001) {
        try {
            if (isAvailable()) {
                Shizuku.requestPermission(requestCode)
            }
        } catch (_: Throwable) {
        }
    }

    fun runShellCommand(command: String): Pair<Boolean, String> {
        if (!hasPermission()) return false to "Shizuku permission not granted"
        return try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            val process = method.invoke(
                null,
                arrayOf("sh", "-c", command),
                null,
                null
            ) as Process
            val out = process.inputStream.bufferedReader().readText()
            val err = process.errorStream.bufferedReader().readText().trim()
            val code = process.waitFor()
            if (code == 0) {
                true to out
            } else {
                false to err.ifBlank { "Shizuku command exited with code $code" }
            }
        } catch (t: Throwable) {
            false to (t.message ?: "Shizuku execution failed")
        }
    }

    /**
     * Runs `pm trim-caches` via Shizuku without opening Settings UI.
     */
    fun trimAllCachesSilently(): Pair<Boolean, String> {
        val (ok, msg) = runShellCommand("pm trim-caches 4G")
        return if (ok) {
            true to "Trimmed internal caches silently via Shizuku"
        } else {
            false to msg
        }
    }

    fun readLiveMeminfo(): Pair<Boolean, String> {
        return runShellCommand("dumpsys meminfo | sed -n '/Total PSS by process:/,/Total PSS by OOM/p'")
    }

    fun forceStopPackage(packageName: String): Pair<Boolean, String> {
        val safePkg = packageName.replace(Regex("[^a-zA-Z0-9._]"), "")
        if (safePkg.isBlank()) return false to "Invalid package"
        return runShellCommand("am force-stop $safePkg")
    }
}
