package com.simple.storage

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.storage.StorageManager
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Locale

data class StorageNode(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val isHidden: Boolean,
    var sizeBytes: Long = 0L,
    var fileCount: Int = 0,
    var dirCount: Int = 0,
    var hiddenBytes: Long = 0L,
    val children: MutableList<StorageNode> = mutableListOf(),
    val parent: StorageNode? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is StorageNode) return false
        return path == other.path &&
            sizeBytes == other.sizeBytes &&
            fileCount == other.fileCount &&
            dirCount == other.dirCount &&
            hiddenBytes == other.hiddenBytes
    }

    override fun hashCode(): Int {
        var result = path.hashCode()
        result = 31 * result + sizeBytes.hashCode()
        result = 31 * result + fileCount
        result = 31 * result + dirCount
        return result
    }
}

data class ExtensionGroup(
    val extension: String,
    val totalBytes: Long,
    val hiddenCount: Int,
    val files: List<StorageNode>
)

data class DuplicateGroup(
    val hash: String,
    val sizeBytes: Long,
    val files: List<StorageNode>
) {
    val wastedBytes: Long get() = sizeBytes * (files.size - 1).coerceAtLeast(0)
}

data class CorpseItem(
    val path: String,
    val name: String,
    val reason: String,
    val sizeBytes: Long
)

data class ExternalCacheItem(
    val path: String,
    val name: String,
    val owner: String,
    val sizeBytes: Long
)

data class SystemCleanerItem(
    val path: String,
    val name: String,
    val category: String,
    val sizeBytes: Long
)

data class AppStorageItem(
    val packageName: String,
    val label: String,
    val appBytes: Long,
    val dataBytes: Long,
    val cacheBytes: Long,
    val isSystemApp: Boolean,
    val sourceDir: String
) {
    val totalBytes: Long get() = appBytes + dataBytes + cacheBytes
}

data class ScanResult(
    val root: StorageNode,
    val totalDeviceBytes: Long,
    val freeDeviceBytes: Long,
    val scannedBytes: Long,
    val totalFiles: Int,
    val totalDirs: Int,
    val hiddenBytes: Long,
    val largestFiles: List<StorageNode>,
    val hiddenAndJunk: List<StorageNode>,
    val extensionGroups: List<ExtensionGroup>,
    val allFiles: List<StorageNode>,
    val emptyDirs: List<StorageNode>,
    /** Directory path -> node, so later tools can reuse sizes instead of walking the disk again. */
    val directoryIndex: Map<String, StorageNode> = emptyMap()
)

object StorageScanner {

    private val JUNK_EXTENSIONS = setOf("apk", "tmp", "temp", "log", "bak", "dmp", "chk")

    fun scanExternalStorage(onProgress: ((String) -> Unit)? = null): ScanResult {
        val rootDir = Environment.getExternalStorageDirectory()
        val statFs = StatFs(rootDir.path)
        val totalDevice = statFs.totalBytes
        val freeDevice = statFs.availableBytes

        val visitedCanonical = HashSet<String>(1024)
        val allFiles = ArrayList<StorageNode>(4096)
        val hiddenAndJunkList = ArrayList<StorageNode>(512)
        val emptyDirsList = ArrayList<StorageNode>(128)
        val extBuckets = HashMap<String, MutableList<StorageNode>>(64)
        val directoryIndex = HashMap<String, StorageNode>(1024)
        var lastProgressAt = 0L

        fun walk(dir: File, parentNode: StorageNode?, ancestorHidden: Boolean): StorageNode {
            val dirName = dir.name.ifEmpty { dir.path }
            val selfHidden = ancestorHidden || dirName.startsWith(".")
            val node = StorageNode(
                path = dir.absolutePath,
                name = dirName,
                isDirectory = true,
                isHidden = selfHidden,
                parent = parentNode
            )

            // Symlinks are skipped below, so the absolute path is enough to detect revisits.
            // canonicalPath would resolve every component through the filesystem on each directory.
            if (!visitedCanonical.add(dir.absolutePath)) {
                return node
            }
            directoryIndex[node.path] = node

            if (Thread.currentThread().isInterrupted) {
                return node
            }

            if (onProgress != null) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastProgressAt >= 200L) {
                    lastProgressAt = now
                    onProgress.invoke(dir.name)
                }
            }

            val entries = dir.listFiles() ?: return node
            for (child in entries) {
                // One lstat gives type, symlink flag and size; isDirectory/isFile/length would stat again.
                val st = try {
                    Os.lstat(child.path)
                } catch (_: Exception) {
                    continue
                }
                val mode = st.st_mode
                if (OsConstants.S_ISLNK(mode)) continue

                if (OsConstants.S_ISDIR(mode)) {
                    val childNode = walk(child, node, selfHidden)
                    node.children.add(childNode)
                    node.sizeBytes += childNode.sizeBytes
                    node.fileCount += childNode.fileCount
                    node.dirCount += 1 + childNode.dirCount
                    node.hiddenBytes += childNode.hiddenBytes

                    if (childNode.sizeBytes == 0L && childNode.fileCount == 0 && childNode.dirCount == 0) {
                        emptyDirsList.add(childNode)
                    }
                    if (childNode.name.startsWith(".") || childNode.sizeBytes == 0L) {
                        hiddenAndJunkList.add(childNode)
                    }
                } else if (OsConstants.S_ISREG(mode)) {
                    val len = st.st_size.coerceAtLeast(0L)
                    val fileHidden = selfHidden || child.name.startsWith(".")
                    val fileNode = StorageNode(
                        path = child.absolutePath,
                        name = child.name,
                        isDirectory = false,
                        isHidden = fileHidden,
                        sizeBytes = len,
                        fileCount = 1,
                        hiddenBytes = if (fileHidden) len else 0L,
                        parent = node
                    )
                    node.children.add(fileNode)
                    node.sizeBytes += len
                    node.fileCount += 1
                    if (fileHidden) {
                        node.hiddenBytes += len
                    }
                    allFiles.add(fileNode)

                    val rawExt = child.extension.lowercase(Locale.US)
                    val bucketKey = if (rawExt.isEmpty()) "(no ext)" else ".$rawExt"
                    extBuckets.getOrPut(bucketKey) { ArrayList() }.add(fileNode)

                    if (fileHidden || rawExt in JUNK_EXTENSIONS) {
                        hiddenAndJunkList.add(fileNode)
                    }
                }
            }

            node.children.sortByDescending { it.sizeBytes }
            return node
        }

        val rootNode = walk(rootDir, null, false)
        allFiles.sortByDescending { it.sizeBytes }
        val topFiles = if (allFiles.size > 300) allFiles.subList(0, 300) else allFiles
        hiddenAndJunkList.sortByDescending { it.sizeBytes }

        val extGroups = extBuckets.entries.map { (ext, list) ->
            list.sortByDescending { it.sizeBytes }
            var sum = 0L
            var hiddenCnt = 0
            for (f in list) {
                sum += f.sizeBytes
                if (f.isHidden) hiddenCnt++
            }
            ExtensionGroup(
                extension = ext,
                totalBytes = sum,
                hiddenCount = hiddenCnt,
                files = list
            )
        }.sortedByDescending { it.totalBytes }

        return ScanResult(
            root = rootNode,
            totalDeviceBytes = totalDevice,
            freeDeviceBytes = freeDevice,
            scannedBytes = rootNode.sizeBytes,
            totalFiles = rootNode.fileCount,
            totalDirs = rootNode.dirCount,
            hiddenBytes = rootNode.hiddenBytes,
            largestFiles = topFiles,
            hiddenAndJunk = hiddenAndJunkList,
            extensionGroups = extGroups,
            allFiles = allFiles,
            emptyDirs = emptyDirsList,
            directoryIndex = directoryIndex
        )
    }

    /**
     * Fast 3-stage duplicate finder:
     * 1) Exact size match (> 0 bytes)
     * 2) Partial hash (first 4KB + last 4KB)
     * 3) Full SHA-256 verification
     */
    fun findDuplicates(allFiles: List<StorageNode>): List<DuplicateGroup> {
        val bySize = HashMap<Long, MutableList<StorageNode>>(allFiles.size / 2)
        for (f in allFiles) {
            if (f.sizeBytes > 0L) {
                bySize.getOrPut(f.sizeBytes) { ArrayList(2) }.add(f)
            }
        }

        val byPartial = HashMap<String, MutableList<StorageNode>>()
        for ((size, group) in bySize) {
            if (group.size < 2) continue
            if (Thread.currentThread().isInterrupted) break
            for (node in group) {
                val pHash = partialHash(File(node.path), size) ?: continue
                byPartial.getOrPut("$size:$pHash") { ArrayList(2) }.add(node)
            }
        }

        val byFull = HashMap<String, MutableList<StorageNode>>()
        for ((partialKey, group) in byPartial) {
            if (group.size < 2) continue
            if (Thread.currentThread().isInterrupted) break
            // At or below 8 KB the partial hash already read every byte (head 4 KB + tail 4 KB),
            // so a second full read cannot separate anything the partial hash did not.
            if (group[0].sizeBytes <= PARTIAL_COVERS_WHOLE_FILE) {
                byFull[partialKey] = group
                continue
            }
            for (node in group) {
                val full = fullSha256(File(node.path)) ?: continue
                byFull.getOrPut("${node.sizeBytes}:$full") { ArrayList(2) }.add(node)
            }
        }

        return byFull.entries
            .asSequence()
            .filter { it.value.size >= 2 }
            .map { (key, list) ->
                // Sort shortest path / oldest-like first so Keep 1 preserves the cleanest original
                list.sortBy { it.path.length }
                DuplicateGroup(
                    hash = key,
                    sizeBytes = list[0].sizeBytes,
                    files = list
                )
            }
            .sortedByDescending { it.wastedBytes }
            .toList()
    }

    private const val PARTIAL_COVERS_WHOLE_FILE = 8192L

    private val digestLocal = ThreadLocal.withInitial { MessageDigest.getInstance("SHA-256") }
    private val partialBufLocal = ThreadLocal.withInitial { ByteArray(8192) }
    private val fullBufLocal = ThreadLocal.withInitial { ByteArray(64 * 1024) }
    private val HEX = "0123456789abcdef"

    private fun toHex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xff
            out[i * 2] = HEX[v ushr 4]
            out[i * 2 + 1] = HEX[v and 0x0f]
        }
        return String(out)
    }

    private fun partialHash(file: File, size: Long): String? {
        return try {
            val md = digestLocal.get()!!
            md.reset()
            val buf = partialBufLocal.get()!!
            if (size <= PARTIAL_COVERS_WHOLE_FILE) {
                // Small file: hash the whole content in one sequential read.
                FileInputStream(file).use { fis ->
                    while (true) {
                        val n = fis.read(buf)
                        if (n <= 0) break
                        md.update(buf, 0, n)
                    }
                }
            } else {
                RandomAccessFile(file, "r").use { raf ->
                    val headRead = raf.read(buf, 0, 4096)
                    if (headRead > 0) md.update(buf, 0, headRead)
                    raf.seek(size - 4096L)
                    val tailRead = raf.read(buf, 0, 4096)
                    if (tailRead > 0) md.update(buf, 0, tailRead)
                }
            }
            toHex(md.digest())
        } catch (_: Exception) {
            null
        }
    }

    private fun fullSha256(file: File): String? {
        return try {
            val md = digestLocal.get()!!
            md.reset()
            val buf = fullBufLocal.get()!!
            FileInputStream(file).use { fis ->
                while (true) {
                    val n = fis.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            toHex(md.digest())
        } catch (_: Exception) {
            null
        }
    }

    /**
     * SD Maid style Corpse Finder:
     * Finds orphaned app folders in Android/data, Android/obb, Android/media + empty folders.
     */
    fun findCorpses(
        context: Context,
        emptyDirs: List<StorageNode>,
        directoryIndex: Map<String, StorageNode> = emptyMap()
    ): List<CorpseItem> {
        val pm = context.packageManager
        val installed = pm.getInstalledApplications(PackageManager.MATCH_ALL)
            .mapTo(HashSet()) { it.packageName }

        val root = Environment.getExternalStorageDirectory()
        val subDirs = listOf("Android/data" to "App Data Corpse", "Android/obb" to "OBB Corpse", "Android/media" to "Media Corpse")
        val results = ArrayList<CorpseItem>()

        for ((rel, label) in subDirs) {
            val base = File(root, rel)
            val children = base.listFiles() ?: continue
            for (dir in children) {
                if (!dir.isDirectory) continue
                val pkg = dir.name
                if (pkg.startsWith(".")) continue
                if (pkg !in installed) {
                    results.add(
                        CorpseItem(
                            path = dir.absolutePath,
                            name = pkg,
                            reason = "$label (uninstalled app)",
                            sizeBytes = directoryIndex[dir.absolutePath]?.sizeBytes ?: dirSizeFast(dir)
                        )
                    )
                }
            }
        }

        for (empty in emptyDirs) {
            if (!empty.path.contains("/Android/")) {
                results.add(
                    CorpseItem(
                        path = empty.path,
                        name = empty.name,
                        reason = "Empty folder",
                        sizeBytes = 0L
                    )
                )
            }
        }

        results.sortByDescending { it.sizeBytes }
        return results
    }

    /**
     * External app caches + thumbnails that SpaceLens can delete directly & safely.
     */
    fun findExternalCaches(directoryIndex: Map<String, StorageNode> = emptyMap()): List<ExternalCacheItem> {
        val root = Environment.getExternalStorageDirectory()
        val results = ArrayList<ExternalCacheItem>()

        val androidData = File(root, "Android/data")
        androidData.listFiles()?.forEach { pkgDir ->
            if (!pkgDir.isDirectory) return@forEach
            val cacheCandidates = listOf(
                File(pkgDir, "cache"),
                File(pkgDir, "code_cache"),
                File(pkgDir, "files/cache")
            )
            for (c in cacheCandidates) {
                val known = directoryIndex[c.absolutePath]
                if (known != null || (c.exists() && c.isDirectory)) {
                    val bytes = known?.sizeBytes ?: dirSizeFast(c)
                    if (bytes > 0L) {
                        results.add(
                            ExternalCacheItem(
                                path = c.absolutePath,
                                name = "${pkgDir.name}/${c.name}",
                                owner = pkgDir.name,
                                sizeBytes = bytes
                            )
                        )
                    }
                }
            }
        }

        val thumbDirs = listOf(
            File(root, "DCIM/.thumbnails"),
            File(root, "Pictures/.thumbnails"),
            File(root, "Movies/.thumbnails")
        )
        for (td in thumbDirs) {
            val known = directoryIndex[td.absolutePath]
            if (known != null || (td.exists() && td.isDirectory)) {
                val bytes = known?.sizeBytes ?: dirSizeFast(td)
                if (bytes > 0L) {
                    results.add(
                        ExternalCacheItem(
                            path = td.absolutePath,
                            name = "${td.parentFile?.name}/.thumbnails",
                            owner = "Media Thumbnails",
                            sizeBytes = bytes
                        )
                    )
                }
            }
        }

        results.sortByDescending { it.sizeBytes }
        return results
    }

    /**
     * SD Maid SE SystemCleaner rules:
     * Old APKs, Temp/Log files, Thumbnail caches, Empty folders, Messenger Sent media.
     */
    fun findSystemCleanerItems(result: ScanResult): List<SystemCleanerItem> {
        val items = ArrayList<SystemCleanerItem>()
        val apkExts = setOf("apk", "xapk", "apks")
        val tempExts = setOf("tmp", "temp", "log", "bak", "dmp", "chk")

        for (file in result.allFiles) {
            val ext = file.name.substringAfterLast('.', "").lowercase(Locale.US)
            when {
                ext in apkExts -> items.add(
                    SystemCleanerItem(file.path, file.name, "Old APK Installer", file.sizeBytes)
                )
                ext in tempExts -> items.add(
                    SystemCleanerItem(file.path, file.name, "Temp / Log File", file.sizeBytes)
                )
                file.path.contains("/.thumbnails/", ignoreCase = true) -> items.add(
                    SystemCleanerItem(file.path, file.name, "Thumbnail Cache", file.sizeBytes)
                )
                file.path.contains("/WhatsApp/Media/", ignoreCase = true) && file.path.contains("/Sent/", ignoreCase = true) -> items.add(
                    SystemCleanerItem(file.path, file.name, "WhatsApp Sent Copy", file.sizeBytes)
                )
            }
        }

        for (empty in result.emptyDirs) {
            if (!empty.path.contains("/Android/")) {
                items.add(
                    SystemCleanerItem(empty.path, empty.name, "Empty Folder", 0L)
                )
            }
        }

        items.sortByDescending { it.sizeBytes }
        return items
    }

    private fun dirSizeFast(dir: File): Long {
        var total = 0L
        val stack = ArrayDeque<File>()
        stack.addLast(dir)
        while (stack.isNotEmpty()) {
            if (Thread.currentThread().isInterrupted) break
            val cur = stack.removeLast()
            val files = cur.listFiles() ?: continue
            for (f in files) {
                val st = try {
                    Os.lstat(f.path)
                } catch (_: Exception) {
                    continue
                }
                if (OsConstants.S_ISLNK(st.st_mode)) continue
                if (OsConstants.S_ISDIR(st.st_mode)) stack.addLast(f) else if (OsConstants.S_ISREG(st.st_mode)) {
                    total += st.st_size.coerceAtLeast(0L)
                }
            }
        }
        return total
    }

    fun hasUsageStatsPermission(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun scanAppStorage(context: Context): List<AppStorageItem> {
        val pm = context.packageManager
        val statsManager = context.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
        val user = Process.myUserHandle()
        val apps = pm.getInstalledApplications(PackageManager.MATCH_ALL)
        val result = ArrayList<AppStorageItem>(apps.size)

        for (app in apps) {
            try {
                val stats = statsManager.queryStatsForPackage(
                    StorageManager.UUID_DEFAULT,
                    app.packageName,
                    user
                )
                val total = stats.appBytes + stats.dataBytes + stats.cacheBytes
                if (total <= 0L) continue
                val label = pm.getApplicationLabel(app).toString().ifBlank { app.packageName }
                val isSys = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                result.add(
                    AppStorageItem(
                        packageName = app.packageName,
                        label = label,
                        appBytes = stats.appBytes,
                        dataBytes = stats.dataBytes,
                        cacheBytes = stats.cacheBytes,
                        isSystemApp = isSys,
                        sourceDir = app.sourceDir.orEmpty()
                    )
                )
            } catch (_: Exception) {
            }
        }
        result.sortByDescending { it.totalBytes }
        return result
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }
}
