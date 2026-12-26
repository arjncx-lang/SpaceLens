package com.simple.storage

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.pdf.PdfRenderer
import android.media.ThumbnailUtils
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.util.Size
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

sealed class DisplayRow {
    abstract val stableId: String

    data class NodeRow(
        val node: StorageNode,
        val parentTotalBytes: Long,
        val showShortPath: Boolean = false,
        val groupLabel: String? = null
    ) : DisplayRow() {
        override val stableId: String get() = "node:${node.path}"
    }

    data class ExtensionRow(
        val group: ExtensionGroup,
        val totalScannedBytes: Long
    ) : DisplayRow() {
        override val stableId: String get() = "ext:${group.extension}"
    }

    data class CorpseRow(
        val corpse: CorpseItem,
        val totalCorpseBytes: Long
    ) : DisplayRow() {
        override val stableId: String get() = "corpse:${corpse.path}"
    }

    data class CacheRow(
        val cache: ExternalCacheItem,
        val totalCacheBytes: Long
    ) : DisplayRow() {
        override val stableId: String get() = "cache:${cache.path}"
    }

    data class CleanerRow(
        val item: SystemCleanerItem,
        val totalCleanerBytes: Long
    ) : DisplayRow() {
        override val stableId: String get() = "cleaner:${item.path}"
    }

    data class AppRow(
        val app: AppStorageItem,
        val maxAppBytes: Long
    ) : DisplayRow() {
        override val stableId: String get() = "app:${app.packageName}"
    }

    data class RamRow(
        val item: RamProcessItem,
        val totalRamBytes: Long
    ) : DisplayRow() {
        override val stableId: String get() = "ram:${item.pid}:${item.processName}"
    }
}

class StorageAdapter(
    private val context: Context,
    private val onRowClick: (DisplayRow) -> Unit,
    private val onRowLongClick: (DisplayRow) -> Unit,
    private val onSelectionChanged: () -> Unit
) : RecyclerView.Adapter<StorageAdapter.Holder>() {

    private var rows: List<DisplayRow> = emptyList()
    private val appIconCache = ConcurrentHashMap<String, Drawable>()
    private val thumbExecutor = Executors.newFixedThreadPool(3)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val iconPadPx = (8 * context.resources.displayMetrics.density).toInt()
    private val thumbSize = Size(128, 128)

    private val thumbCache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private val failedThumbs = ConcurrentHashMap.newKeySet<String>()

    private companion object {
        val PAYLOAD_SELECTION = Any()
    }

    var selectionMode: Boolean = false
        private set
    val selectedPaths = LinkedHashSet<String>()

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long = rows[position].stableId.hashCode().toLong()

    fun submitRows(newRows: List<DisplayRow>) {
        val oldRows = rows
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldRows.size
            override fun getNewListSize(): Int = newRows.size
            override fun areItemsTheSame(oldPos: Int, newPos: Int): Boolean =
                oldRows[oldPos].stableId == newRows[newPos].stableId
            override fun areContentsTheSame(oldPos: Int, newPos: Int): Boolean {
                val a = oldRows[oldPos]
                val b = newRows[newPos]
                return when {
                    a is DisplayRow.NodeRow && b is DisplayRow.NodeRow ->
                        a.node == b.node && a.parentTotalBytes == b.parentTotalBytes && a.groupLabel == b.groupLabel
                    a is DisplayRow.ExtensionRow && b is DisplayRow.ExtensionRow ->
                        a.group.extension == b.group.extension && a.group.totalBytes == b.group.totalBytes && a.group.files.size == b.group.files.size && a.totalScannedBytes == b.totalScannedBytes
                    else -> a == b
                }
            }
        }, false)
        rows = newRows
        diff.dispatchUpdatesTo(this)
    }

    fun setSelectionMode(enabled: Boolean) {
        if (selectionMode == enabled && (!enabled || selectedPaths.isEmpty())) return
        selectionMode = enabled
        if (!enabled) selectedPaths.clear()
        notifySelectionChanged()
        onSelectionChanged()
    }

    fun toggleSelect(path: String) {
        if (!selectedPaths.add(path)) {
            selectedPaths.remove(path)
        }
        if (selectedPaths.isEmpty()) {
            selectionMode = false
        }
        notifySelectionChanged()
        onSelectionChanged()
    }

    fun selectAllSelectable() {
        var added = 0
        for (row in rows) {
            val path = rowPath(row) ?: continue
            selectedPaths.add(path)
            added++
        }
        if (added > 0) {
            selectionMode = true
            notifySelectionChanged()
            onSelectionChanged()
        }
    }

    fun selectPaths(paths: Collection<String>) {
        selectedPaths.clear()
        selectedPaths.addAll(paths)
        selectionMode = selectedPaths.isNotEmpty()
        notifySelectionChanged()
        onSelectionChanged()
    }

    fun hasSelectableItems(): Boolean = rows.any { rowPath(it) != null }

    private fun rowPath(row: DisplayRow): String? = when (row) {
        is DisplayRow.NodeRow -> row.node.path
        is DisplayRow.CorpseRow -> row.corpse.path
        is DisplayRow.CacheRow -> row.cache.path
        is DisplayRow.CleanerRow -> row.item.path
        else -> null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val v = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_storage_row, parent, false)
        return Holder(v)
    }

    override fun getItemCount(): Int = rows.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(rows[position])
    }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it === PAYLOAD_SELECTION }) {
            holder.bindSelection(rows[position])
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    private fun notifySelectionChanged() {
        if (rows.isNotEmpty()) notifyItemRangeChanged(0, rows.size, PAYLOAD_SELECTION)
    }

    override fun onViewRecycled(holder: Holder) {
        super.onViewRecycled(holder)
        holder.clearPendingThumb()
    }

    private fun isImageExt(ext: String): Boolean =
        ext in setOf("jpg", "jpeg", "png", "webp", "heic", "avif", "dng", "gif", "bmp")

    private fun isVideoExt(ext: String): Boolean =
        ext in setOf("mp4", "mkv", "mov", "avi", "webm", "3gp", "m4v")

    private fun iconForExt(ext: String, isDir: Boolean): Int {
        if (isDir) return R.drawable.ic_folder
        val clean = ext.removePrefix(".").lowercase(Locale.US)
        return when {
            isImageExt(clean) || clean == "svg" -> R.drawable.ic_image
            isVideoExt(clean) -> R.drawable.ic_video
            clean in setOf("mp3", "m4a", "wav", "flac", "ogg", "aac", "opus") -> R.drawable.ic_audio
            clean in setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz") -> R.drawable.ic_archive
            clean in setOf("apk", "xapk", "apks") -> R.drawable.ic_apk
            clean in setOf("pdf", "txt", "doc", "docx", "xls", "xlsx", "csv", "json", "xml", "md", "log") -> R.drawable.ic_doc
            else -> R.drawable.ic_file
        }
    }

    private fun categoryForExt(ext: String): String {
        val clean = ext.removePrefix(".").lowercase(Locale.US)
        return when {
            isImageExt(clean) || clean == "svg" -> "Image"
            isVideoExt(clean) -> "Video"
            clean in setOf("mp3", "m4a", "wav", "flac", "ogg", "aac", "opus") -> "Audio"
            clean in setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz") -> "Archive"
            clean in setOf("apk", "xapk", "apks") -> "Installer"
            clean in setOf("pdf", "txt", "doc", "docx", "xls", "xlsx", "csv", "json", "xml", "md", "log") -> "Document"
            clean.isEmpty() || clean == "(no ext)" -> "File"
            else -> clean.uppercase(Locale.US)
        }
    }

    private fun getAppIcon(packageName: String): Drawable? {
        appIconCache[packageName]?.let { return it }
        return try {
            val icon = context.packageManager.getApplicationIcon(packageName)
            appIconCache[packageName] = icon
            icon
        } catch (_: Exception) {
            null
        }
    }

    private fun bindMediaThumbnail(ivIcon: ImageView, node: StorageNode) {
        val ext = node.name.substringAfterLast('.', "").lowercase(Locale.US)
        val isImage = isImageExt(ext)
        val isVideo = isVideoExt(ext)
        val isApk = ext == "apk"
        val isPdf = ext == "pdf"

        if (node.isDirectory || (!isImage && !isVideo && !isApk && !isPdf)) {
            ivIcon.tag = null
            ivIcon.setPadding(iconPadPx, iconPadPx, iconPadPx, iconPadPx)
            ivIcon.scaleType = ImageView.ScaleType.FIT_CENTER
            ivIcon.setImageResource(iconForExt(ext, node.isDirectory))
            return
        }

        val cached = thumbCache.get(node.path)
        if (cached != null && !cached.isRecycled) {
            ivIcon.tag = node.path
            if (isApk) {
                val appPad = (4 * context.resources.displayMetrics.density).toInt()
                ivIcon.setPadding(appPad, appPad, appPad, appPad)
                ivIcon.scaleType = ImageView.ScaleType.FIT_CENTER
            } else {
                ivIcon.setPadding(0, 0, 0, 0)
                ivIcon.scaleType = ImageView.ScaleType.CENTER_CROP
            }
            ivIcon.setImageBitmap(cached)
            return
        }

        ivIcon.tag = node.path
        ivIcon.setPadding(iconPadPx, iconPadPx, iconPadPx, iconPadPx)
        ivIcon.scaleType = ImageView.ScaleType.FIT_CENTER
        ivIcon.setImageResource(iconForExt(ext, false))

        if (node.path in failedThumbs) return

        val targetPath = node.path
        thumbExecutor.execute {
            if (ivIcon.tag != targetPath) return@execute
            val bmp = try {
                val file = File(targetPath)
                when {
                    isVideo -> ThumbnailUtils.createVideoThumbnail(file, thumbSize, null)
                    isImage -> ThumbnailUtils.createImageThumbnail(file, thumbSize, null)
                    isApk -> decodeApkIconBitmap(targetPath)
                    isPdf -> decodePdfPageOneBitmap(file)
                    else -> null
                }
            } catch (_: Exception) {
                null
            }

            if (bmp != null) {
                thumbCache.put(targetPath, bmp)
                mainHandler.post {
                    if (ivIcon.tag == targetPath && !bmp.isRecycled) {
                        if (isApk) {
                            val appPad = (4 * context.resources.displayMetrics.density).toInt()
                            ivIcon.setPadding(appPad, appPad, appPad, appPad)
                            ivIcon.scaleType = ImageView.ScaleType.FIT_CENTER
                        } else {
                            ivIcon.setPadding(0, 0, 0, 0)
                            ivIcon.scaleType = ImageView.ScaleType.CENTER_CROP
                        }
                        ivIcon.setImageBitmap(bmp)
                    }
                }
            } else {
                failedThumbs.add(targetPath)
            }
        }
    }

    private fun decodeApkIconBitmap(apkPath: String): Bitmap? {
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val pkgInfo = pm.getPackageArchiveInfo(apkPath, PackageManager.GET_ACTIVITIES) ?: return null
        val appInfo = pkgInfo.applicationInfo ?: return null
        appInfo.sourceDir = apkPath
        appInfo.publicSourceDir = apkPath
        val drawable = appInfo.loadIcon(pm) ?: return null
        val bmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, 128, 128)
        drawable.draw(canvas)
        return bmp
    }

    private fun decodePdfPageOneBitmap(file: File): Bitmap? {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                if (renderer.pageCount <= 0) return null
                renderer.openPage(0).use { page ->
                    val bmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    return bmp
                }
            }
        }
    }

    inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
        private val cbSelect: CheckBox = view.findViewById(R.id.cbSelect)
        private val iconContainer: FrameLayout = view.findViewById(R.id.iconContainer)
        private val ivIcon: ImageView = view.findViewById(R.id.ivIcon)
        private val tvName: TextView = view.findViewById(R.id.tvName)
        private val tvHiddenBadge: TextView = view.findViewById(R.id.tvHiddenBadge)
        private val tvSize: TextView = view.findViewById(R.id.tvSize)
        private val tvSubtitle: TextView = view.findViewById(R.id.tvSubtitle)
        private val tvPercent: TextView = view.findViewById(R.id.tvPercent)
        private val pbOccupancy: ProgressBar = view.findViewById(R.id.pbOccupancy)

        init {
            iconContainer.clipToOutline = true
        }

        fun clearPendingThumb() {
            ivIcon.tag = null
        }

        /** Updates only the checkbox, so toggling selection does not reload thumbnails or re-measure rows. */
        fun bindSelection(row: DisplayRow) {
            val selectablePath = rowPath(row)
            if (selectionMode && selectablePath != null) {
                cbSelect.visibility = View.VISIBLE
                cbSelect.setOnCheckedChangeListener(null)
                cbSelect.isChecked = selectablePath in selectedPaths
                cbSelect.setOnCheckedChangeListener { _, _ -> toggleSelect(selectablePath) }
            } else {
                cbSelect.visibility = View.GONE
            }
            itemView.setOnClickListener {
                if (selectionMode && selectablePath != null) {
                    toggleSelect(selectablePath)
                } else {
                    onRowClick(row)
                }
            }
        }

        fun bind(row: DisplayRow) {
            val selectablePath = rowPath(row)
            if (selectionMode && selectablePath != null) {
                cbSelect.visibility = View.VISIBLE
                cbSelect.setOnCheckedChangeListener(null)
                cbSelect.isChecked = selectablePath in selectedPaths
                cbSelect.setOnCheckedChangeListener { _, _ -> toggleSelect(selectablePath) }
            } else {
                cbSelect.visibility = View.GONE
            }

            when (row) {
                is DisplayRow.NodeRow -> {
                    val n = row.node
                    bindMediaThumbnail(ivIcon, n)
                    ivIcon.alpha = if (n.isHidden) 0.72f else 1.0f

                    tvName.text = n.name
                    tvHiddenBadge.visibility = if (n.isHidden) View.VISIBLE else View.GONE
                    if (n.isHidden) {
                        tvHiddenBadge.text = "HIDDEN"
                        tvHiddenBadge.setTextColor(Color.parseColor("#EA580C"))
                        tvHiddenBadge.setBackgroundColor(Color.parseColor("#FFF7ED"))
                    }
                    tvSize.text = StorageScanner.formatBytes(n.sizeBytes)

                    val denom = row.parentTotalBytes.coerceAtLeast(1L)
                    val pct = (n.sizeBytes.toDouble() / denom.toDouble()) * 100.0
                    applyBar(pct)

                    val ext = n.name.substringAfterLast('.', "")
                    tvSubtitle.text = when {
                        row.groupLabel != null -> {
                            val parentName = File(n.path).parentFile?.name ?: "/"
                            "${row.groupLabel}  •  $parentName/"
                        }
                        n.isDirectory -> {
                            val hiddenPart = if (n.hiddenBytes > 0L) "  •  Hidden ${StorageScanner.formatBytes(n.hiddenBytes)}" else ""
                            "${n.fileCount} files, ${n.dirCount} folders$hiddenPart"
                        }
                        row.showShortPath -> {
                            val parentName = File(n.path).parentFile?.name ?: "/"
                            "${categoryForExt(ext)}  •  $parentName/"
                        }
                        else -> categoryForExt(ext)
                    }
                }

                is DisplayRow.ExtensionRow -> {
                    val g = row.group
                    tvHiddenBadge.visibility = View.GONE
                    ivIcon.tag = null
                    ivIcon.setPadding(iconPadPx, iconPadPx, iconPadPx, iconPadPx)
                    ivIcon.scaleType = ImageView.ScaleType.FIT_CENTER
                    ivIcon.setImageResource(iconForExt(g.extension, false))
                    ivIcon.alpha = 1.0f

                    tvName.text = "${g.extension}  (${g.files.size} files)"
                    tvSize.text = StorageScanner.formatBytes(g.totalBytes)

                    val denom = row.totalScannedBytes.coerceAtLeast(1L)
                    val pct = (g.totalBytes.toDouble() / denom.toDouble()) * 100.0
                    applyBar(pct)

                    val hiddenInfo = if (g.hiddenCount > 0) "  •  ${g.hiddenCount} hidden" else ""
                    tvSubtitle.text = "${categoryForExt(g.extension)} files$hiddenInfo  •  Tap to inspect"
                }

                is DisplayRow.CorpseRow -> {
                    val c = row.corpse
                    tvHiddenBadge.visibility = View.GONE
                    ivIcon.tag = null
                    ivIcon.setPadding(iconPadPx, iconPadPx, iconPadPx, iconPadPx)
                    ivIcon.scaleType = ImageView.ScaleType.FIT_CENTER
                    ivIcon.setImageResource(R.drawable.ic_folder)
                    ivIcon.alpha = 0.85f

                    tvName.text = c.name
                    tvSize.text = StorageScanner.formatBytes(c.sizeBytes)

                    val denom = row.totalCorpseBytes.coerceAtLeast(1L)
                    val pct = (c.sizeBytes.toDouble() / denom.toDouble()) * 100.0
                    applyBar(pct)

                    tvSubtitle.text = c.reason
                }

                is DisplayRow.CacheRow -> {
                    val c = row.cache
                    tvHiddenBadge.visibility = View.GONE
                    ivIcon.tag = null
                    ivIcon.setPadding(iconPadPx, iconPadPx, iconPadPx, iconPadPx)
                    ivIcon.scaleType = ImageView.ScaleType.FIT_CENTER
                    ivIcon.setImageResource(R.drawable.ic_archive)
                    ivIcon.alpha = 1.0f

                    tvName.text = c.name
                    tvSize.text = StorageScanner.formatBytes(c.sizeBytes)

                    val denom = row.totalCacheBytes.coerceAtLeast(1L)
                    val pct = (c.sizeBytes.toDouble() / denom.toDouble()) * 100.0
                    applyBar(pct)

                    tvSubtitle.text = c.owner
                }

                is DisplayRow.CleanerRow -> {
                    val item = row.item
                    tvHiddenBadge.visibility = View.GONE
                    ivIcon.tag = null
                    ivIcon.setPadding(iconPadPx, iconPadPx, iconPadPx, iconPadPx)
                    ivIcon.scaleType = ImageView.ScaleType.FIT_CENTER
                    val ext = item.name.substringAfterLast('.', "")
                    ivIcon.setImageResource(iconForExt(ext, item.category == "Empty Folder"))
                    ivIcon.alpha = 1.0f

                    tvName.text = item.name
                    tvSize.text = StorageScanner.formatBytes(item.sizeBytes)

                    val denom = row.totalCleanerBytes.coerceAtLeast(1L)
                    val pct = (item.sizeBytes.toDouble() / denom.toDouble()) * 100.0
                    applyBar(pct)

                    val parentName = File(item.path).parentFile?.name ?: "/"
                    tvSubtitle.text = "${item.category}  •  $parentName/"
                }

                is DisplayRow.AppRow -> {
                    val a = row.app
                    tvHiddenBadge.visibility = View.GONE
                    ivIcon.tag = null
                    val appPad = (4 * context.resources.displayMetrics.density).toInt()
                    ivIcon.setPadding(appPad, appPad, appPad, appPad)
                    ivIcon.scaleType = ImageView.ScaleType.FIT_CENTER

                    val appIcon = getAppIcon(a.packageName)
                    if (appIcon != null) {
                        ivIcon.setImageDrawable(appIcon)
                    } else {
                        ivIcon.setImageResource(R.drawable.ic_apk)
                    }
                    ivIcon.alpha = 1.0f

                    tvName.text = a.label
                    tvSize.text = StorageScanner.formatBytes(a.totalBytes)

                    val denom = row.maxAppBytes.coerceAtLeast(1L)
                    val pct = (a.totalBytes.toDouble() / denom.toDouble()) * 100.0
                    tvPercent.text = String.format(Locale.US, "%.0f%%", pct)
                    pbOccupancy.progress = (pct * 10.0).toInt().coerceIn(0, 1000)
                    pbOccupancy.progressTintList = ColorStateList.valueOf(Color.parseColor("#8B5CF6"))
                    tvPercent.setTextColor(Color.parseColor("#8B5CF6"))

                    tvSubtitle.text = "App ${StorageScanner.formatBytes(a.appBytes)}  •  Data ${StorageScanner.formatBytes(a.dataBytes)}  •  Cache ${StorageScanner.formatBytes(a.cacheBytes)}"
                }

                is DisplayRow.RamRow -> {
                    val r = row.item
                    tvHiddenBadge.visibility = if (r.hasActivities) View.VISIBLE else View.GONE
                    if (r.hasActivities) {
                        tvHiddenBadge.text = "ACTIVE"
                        tvHiddenBadge.setTextColor(Color.parseColor("#6D5BD0"))
                        tvHiddenBadge.setBackgroundColor(Color.parseColor("#ECFDF5"))
                    }
                    ivIcon.tag = null
                    val appPad = (4 * context.resources.displayMetrics.density).toInt()
                    ivIcon.setPadding(appPad, appPad, appPad, appPad)
                    ivIcon.scaleType = ImageView.ScaleType.FIT_CENTER

                    val appIcon = getAppIcon(r.packageName)
                    if (appIcon != null) {
                        ivIcon.setImageDrawable(appIcon)
                    } else {
                        ivIcon.setImageResource(R.drawable.ic_apk)
                    }
                    ivIcon.alpha = 1.0f

                    tvName.text = r.label
                    tvSize.text = StorageScanner.formatBytes(r.ramBytes)

                    val denom = row.totalRamBytes.coerceAtLeast(1L)
                    val pct = (r.ramBytes.toDouble() / denom.toDouble()) * 100.0
                    applyBar(pct)

                    val userTag = if (r.isWorkProfile) "Work • " else ""
                    val procTag = if (r.processName != r.packageName) r.processName.substringAfter(':') + " • " else ""
                    tvSubtitle.text = "${userTag}${procTag}PID ${r.pid}"
                }
            }

            itemView.setOnClickListener {
                if (selectionMode && selectablePath != null) {
                    toggleSelect(selectablePath)
                } else {
                    onRowClick(row)
                }
            }
            itemView.setOnLongClickListener {
                onRowLongClick(row)
                true
            }
        }

        private fun applyBar(pct: Double) {
            tvPercent.text = String.format(Locale.US, "%.1f%%", pct)
            pbOccupancy.progress = (pct * 10.0).toInt().coerceIn(0, 1000)

            val barColor = when {
                pct >= 45.0 -> Color.parseColor("#EF4444")
                pct >= 18.0 -> Color.parseColor("#F59E0B")
                else -> Color.parseColor("#7C6AE8")
            }
            pbOccupancy.progressTintList = ColorStateList.valueOf(barColor)
            tvPercent.setTextColor(barColor)
        }
    }
}
