package com.forreal.ipsw

import android.Manifest
import android.app.*
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.format.Formatter
import android.view.*
import android.widget.*
import com.dd.plist.PropertyListParser
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import java.io.File
import kotlin.concurrent.thread

/** archive == null: phone storage, dir is absolute. Otherwise dir is a path inside the archive. */
data class Loc(val archive: File?, val dir: String, val volumeIndex: Int? = null)

class MainActivity : ComponentActivity() {
    private val root = Environment.getExternalStorageDirectory()
    private val stack = ArrayList<Loc>()
    private val cache = HashMap<String, List<Item>>()
    private var all = listOf<Item>()
    private var shown = listOf<Item>()
    private var busy = false
    private lateinit var zip: SevenZip
    private lateinit var header: TextView
    private lateinit var path: TextView
    private lateinit var search: EditText
    private lateinit var progress: ProgressBar
    private lateinit var p: Palette
    private var clip: Triple<File?, List<Item>, Boolean>? = null // source archive, items, isMove
    private val selected = LinkedHashSet<String>()
    private var sortBy = 0
    private lateinit var status: TextView
    private var searching = false
    private var reverse = false
    private val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(i: Int) = shown[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View = row(shown[i])
    }
    private val work get() = File(getExternalFilesDir(null), "work")
    private val apfsCacheDir get() = File(work, "apfs-partitions")
    private val apfsIndexes = HashMap<String, ApfsIndex>()
    private var uiTitle by mutableStateOf("IPSW Explorer")
    private var uiPath by mutableStateOf("")
    private var uiQuery by mutableStateOf("")
    private var uiItems by mutableStateOf<List<Item>>(emptyList())
    private var uiSelected by mutableStateOf<Set<String>>(emptySet())
    private var uiBusy by mutableStateOf(false)
    private var uiProgress by mutableStateOf<String?>(null)
    private var explorerSettings by mutableStateOf(ExplorerSettings())
    private val openable = setOf("ipsw", "zip", "dmg", "apfs", "hfs", "hfsx", "img", "ipa", "apk", "jar", "7z", "tar", "gz", "xz", "bz2", "rar", "iso", "cpio", "deb")

    private val diagnosticsDir get() = File(filesDir, "diagnostics")
    private val diagnosticLog get() = File(diagnosticsDir, "startup.log")
    private val crashReport get() = File(diagnosticsDir, "last-crash.txt")
    private val exitReport get() = File(diagnosticsDir, "last-system-exit.txt")

    @Synchronized
    private fun recordStartupStage(stage: String) {
        runCatching {
            diagnosticsDir.mkdirs()
            if (diagnosticLog.length() > 180_000) {
                val oldText = diagnosticLog.readText()
                diagnosticLog.writeText(oldText.takeLast(80_000))
            }
            diagnosticLog.appendText("${System.currentTimeMillis()} [${Thread.currentThread().name}] $stage\n")
        }
    }

    private fun recordFailure(stage: String, error: Throwable) {
        runCatching {
            diagnosticsDir.mkdirs()
            crashReport.writeText(
                "Stage: $stage\n" +
                    "Time: ${java.util.Date()}\n" +
                    "Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n" +
                    "Device: ${Build.MANUFACTURER} ${Build.MODEL}\n\n" +
                    error.stackTraceToString()
            )
        }
        recordStartupStage("FAILURE at $stage: ${error.javaClass.name}: ${error.message}")
    }

    private fun installCrashDiagnostics() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            recordFailure("uncaught on ${thread.name}", error)
            previous?.uncaughtException(thread, error)
        }
    }

    private fun collectPreviousSystemExit() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching {
            val manager = getSystemService(android.app.ActivityManager::class.java) ?: return
            val relevant = manager.getHistoricalProcessExitReasons(packageName, 0, 10)
                .filter { info ->
                    info.processName == packageName && info.reason in setOf(
                        android.app.ApplicationExitInfo.REASON_CRASH,
                        android.app.ApplicationExitInfo.REASON_CRASH_NATIVE,
                        android.app.ApplicationExitInfo.REASON_ANR,
                        android.app.ApplicationExitInfo.REASON_LOW_MEMORY,
                        android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
                        android.app.ApplicationExitInfo.REASON_SIGNALED,
                    )
                }
                .take(4)
            if (relevant.isNotEmpty()) {
                val report = relevant.joinToString("\n\n------------------------------\n\n") { info ->
                    val reason = when (info.reason) {
                        android.app.ApplicationExitInfo.REASON_CRASH -> "Java/Kotlin crash"
                        android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash"
                        android.app.ApplicationExitInfo.REASON_ANR -> "ANR / aplikasi tidak merespons"
                        android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "Dihentikan karena memori rendah"
                        android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "Inisialisasi gagal"
                        android.app.ApplicationExitInfo.REASON_SIGNALED -> "Process dihentikan oleh signal"
                        else -> "Unknown"
                    }
                    val trace = runCatching {
                        info.traceInputStream?.use { it.readBytes().toString(Charsets.UTF_8).take(9000) }.orEmpty()
                    }.getOrDefault("")
                    buildString {
                        append("Time: ").append(java.util.Date(info.timestamp)).append('\n')
                        append("Reason: ").append(reason).append(" (").append(info.reason).append(')').append('\n')
                        append("Status: ").append(info.status).append(" | Importance: ").append(info.importance).append('\n')
                        append("Process: ").append(info.processName).append('\n')
                        append("Description: ").append(info.description ?: "-").append('\n')
                        if (trace.isNotBlank()) append("\nTrace:\n").append(trace)
                    }
                }
                diagnosticsDir.mkdirs()
                exitReport.writeText(report)
                recordStartupStage("Previous Android process exit captured")
            }
        }.onFailure { recordFailure("collect previous process exit", it) }
    }

    private fun showDiagnostics() {
        val parts = listOf(
            "CRASH TERAKHIR" to crashReport,
            "RIWAYAT EXIT ANDROID" to exitReport,
            "LOG STARTUP" to diagnosticLog
        ).mapNotNull { (label, file) ->
            if (file.exists() && file.length() > 0) "$label\n${file.readText().takeLast(12000)}" else null
        }
        dialog("Diagnostik / Startup log", parts.joinToString("\n\n==============================\n\n").ifBlank {
            "Belum ada crash atau log diagnostik."
        }.takeLast(26000))
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        explorerSettings = readExplorerSettings()
        installCrashDiagnostics()
        collectPreviousSystemExit()
        recordStartupStage("onCreate entered")
        zip = SevenZip(applicationInfo.nativeLibraryDir)
        p = Palette(this, explorerSettings)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            if (!p.dark) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0

        // The old EditText remains the single search-state source for file operations;
        // the Compose field mirrors it and drives the same filtering pipeline.
        header = TextView(this)
        path = TextView(this)
        search = EditText(this)
        progress = ProgressBar(this)
        status = TextView(this)
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                uiQuery = s?.toString().orEmpty()
                render()
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, count: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        zip.onProgress = { pct ->
            runOnUiThread {
                status.text = pct
                uiProgress = pct
            }
        }

        val compose = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                IPSWExplorerScreen(
                    title = uiTitle,
                    path = uiPath,
                    query = uiQuery,
                    items = uiItems,
                    selected = uiSelected,
                    busy = uiBusy,
                    progress = uiProgress,
                    settings = explorerSettings,
                    onSettingsChange = { updateExplorerSettings(it) },
                    onQuery = { value ->
                        if (search.text.toString() != value) search.setText(value)
                    },
                    onBack = { onBackPressed() },
                    onPath = {
                        val loc = stack.lastOrNull()
                        when {
                            stack.size > 1 -> onBackPressed()
                            loc?.archive == null && loc != null -> ask("Ke folder / Go to", loc.dir, true) {
                                if (File(it).isDirectory) go(Loc(null, File(it).absolutePath))
                                else toast("Folder tidak ada")
                            }
                            else -> toast("Gunakan tombol kembali untuk pindah volume")
                        }
                    },
                    onOpen = { if (!busy) tap(it) },
                    onMenu = { if (!busy) menu(it) },
                    onToggle = { if (!busy) toggle(it) },
                    onNew = {
                        if (!busy) sheet(p, "Buat / New", listOf(
                            "Folder" to { newFolder() },
                            "File teks / Text file" to { newFile() }
                        ))
                    },
                    onPaste = { if (!busy) paste() },
                    onSort = { if (!busy) sorting() },
                    onSelectAll = { if (!busy) selectAll() },
                    onMore = { if (!busy) moreActions() },
                    onCancel = {
                        zip.process?.destroy()
                        uiProgress = "Membatalkan…"
                    },
                    onBookmarks = { bookmarks() },
                    onStorage = { storage() },
                    onUpdates = { checkForUpdates() },
                    onDiagnostics = { showDiagnostics() },
                    onRefresh = { if (!busy) show() },
                    onClearCache = { if (!busy) clearCache() }
                )
            }
        }
        setContentView(compose)

        recordStartupStage("ComposeView attached")
        askPermission()
        recordStartupStage("permission flow requested")
        go(Loc(null, root.path))
        recordStartupStage("initial storage view rendered")
    }

    private fun readExplorerSettings(): ExplorerSettings {
        val prefs = getSharedPreferences("explorer_settings", MODE_PRIVATE)
        return ExplorerSettings(
            themeMode = prefs.getString("theme_mode", "system") ?: "system",
            dynamicColors = prefs.getBoolean("dynamic_colors", Build.VERSION.SDK_INT >= 31),
            accent = prefs.getString("accent", "blue") ?: "blue",
            gridView = prefs.getBoolean("grid_view", false),
            compactRows = prefs.getBoolean("compact_rows", false),
            showHidden = prefs.getBoolean("show_hidden", false),
            showFileSizes = prefs.getBoolean("show_file_sizes", true),
            designSystem = prefs.getString("design_system", "material") ?: "material"
        )
    }

    private fun updateExplorerSettings(value: ExplorerSettings) {
        explorerSettings = value
        p = Palette(this, value)
        getSharedPreferences("explorer_settings", MODE_PRIVATE).edit()
            .putString("theme_mode", value.themeMode)
            .putBoolean("dynamic_colors", value.dynamicColors)
            .putString("accent", value.accent)
            .putBoolean("grid_view", value.gridView)
            .putBoolean("compact_rows", value.compactRows)
            .putBoolean("show_hidden", value.showHidden)
            .putBoolean("show_file_sizes", value.showFileSizes)
            .putString("design_system", value.designSystem)
            .apply()
        val dark = when (value.themeMode) {
            "light" -> false
            "dark" -> true
            else -> resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            if (!dark) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
        render()
    }

    private fun res(n: String) = resources.getIdentifier("ic_$n", "drawable", packageName)

    private fun icon(n: String, color: Int, click: () -> Unit) = ImageView(this).apply {
        setImageResource(res(n)); setColorFilter(color); setPadding(dp(8), dp(8), dp(8), dp(8))
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)); setOnClickListener { if (!busy) click() }
    }

    private fun row(item: Item): View {
        val ext = item.name.substringAfterLast('.').lowercase()
        val kind = when { item.isDir -> "folder"; ext in setOf("dmg", "apfs", "hfs", "img") -> "disk"
            ext in openable -> "archive"; else -> "file" }
        val card = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = round(if (item.key in selected) (p.blue and 0x00FFFFFF) or 0x44000000 else p.card, 16)
            setPadding(dp(14), dp(10), dp(6), dp(10)) }
        card.addView(ImageView(this).apply { setImageResource(res(kind)); setColorFilter(if (item.isDir) p.blue else p.sub) },
            LinearLayout.LayoutParams(dp(32), dp(32)))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        col.addView(TextView(this).apply { text = item.name; textSize = 15f; setTextColor(p.text) })
        col.addView(TextView(this).apply { textSize = 12f; setTextColor(p.sub)
            text = if (item.isDir) "Folder" else buildString { append(Formatter.formatFileSize(this@MainActivity, item.size)); if (searching && item.path.contains('/')) append("  •  ").append(item.path.substringBeforeLast('/')) } })
        card.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(CheckBox(this).apply {
            isChecked = item.key in selected
            isFocusable = false
            isClickable = false
            visibility = if (selected.isNotEmpty()) View.VISIBLE else View.GONE
            buttonTintList = android.content.res.ColorStateList.valueOf(p.blue)
        }, LinearLayout.LayoutParams(dp(36), dp(36)))
        card.addView(icon("more", p.sub) { menu(item) }.apply { isFocusable = false })
        return FrameLayout(this).apply { setPadding(dp(12), dp(3), dp(12), dp(3)); addView(card) }
    }

    private fun picked() = all.filter { it.key in selected }

    private fun mark() {
        uiSelected = selected.toSet()
        adapter.notifyDataSetChanged()
        if (selected.isNotEmpty()) {
            header.text = "${selected.size} dipilih"
            uiTitle = header.text.toString()
        } else if (searching) {
            header.text = "${all.size} hasil"
            uiTitle = header.text.toString()
        } else show()
    }

    private fun toggle(item: Item) { if (!selected.remove(item.key)) selected.add(item.key); mark() }

    private fun selectAll() {
        if (shown.all { it.key in selected }) selected.clear() else shown.forEach { selected.add(it.key) }
        mark()
    }

    private fun menu(item: Item) = actions(if (item.key in selected) picked() else listOf(item))

    private fun copy(items: List<Item>, move: Boolean) {
        if (items.isEmpty()) return
        clip = Triple(stack.last().archive, items, move && stack.last().archive == null)
        selected.clear(); mark(); toast("${items.size} item siap ditempel")
    }

    private fun delete(items: List<Item>) {
        if (items.isEmpty() || stack.last().archive != null) return
        AlertDialog.Builder(this).setTitle("Hapus ${items.size} item?")
            .setMessage(items.take(8).joinToString("\n") { it.name } + "\nPermanen / Permanent")
            .setPositiveButton("Hapus") { _, _ -> task({
                check(items.count { !File(it.path).deleteRecursively() } == 0) { "Sebagian tidak bisa dihapus" }
            }) { selected.clear(); show() } }
            .setNegativeButton("Batal", null).show()
    }

    private fun rename(item: Item) {
        if (stack.last().archive != null) return
        val f = File(item.path)
        ask("Ganti nama", item.name) { n ->
            val to = File(f.parentFile, n)
            if (to.exists() || !f.renameTo(to)) toast("Nama tidak bisa dipakai")
            selected.clear(); show()
        }
    }

    private fun moreActions() {
        if (picked().isNotEmpty()) {
            actions(picked())
        } else {
            sheet(p, "Aksi", listOf(
                "Cari di semua subfolder" to { deepSearch() },
                "Pilih file berdasarkan jenis / Pick by type" to { pickType() },
                "Tandai folder ini / Bookmark" to { bookmark() },
                "Penanda / Bookmarks" to { bookmarks() },
                "Periksa pembaruan / Check updates" to { checkForUpdates() },
                "Diagnostik / Startup log" to { showDiagnostics() },
                "Info penyimpanan / Storage" to { storage() },
                "Segarkan / Refresh" to { show() },
                "Bersihkan cache" to { clearCache() }
            ))
        }
    }

    private fun checkForUpdates() {
        if (busy) return
        task({ UpdateChecker.fetch(this) }) { update ->
            if (update.available) {
                val details = buildString {
                    append("Versi terpasang: ").append(update.currentVersion)
                    append("\\nVersi tersedia: ").append(update.latestVersion)
                    if (update.changelog.isNotBlank()) {
                        append("\\n\\nCatatan rilis:\\n")
                        append(update.changelog.take(1800))
                    }
                    append("\\n\\nAPK akan diunduh dari GitHub. Pemasangan tetap memerlukan persetujuan Android.")
                }
                AlertDialog.Builder(this)
                    .setTitle("Pembaruan tersedia")
                    .setMessage(details)
                    .setPositiveButton("Unduh APK") { _, _ ->
                        runCatching {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.apkUrl)))
                        }.onFailure { dialog("Gagal membuka unduhan", it.message ?: "Browser tidak tersedia") }
                    }
                    .setNeutralButton("Lihat rilis") { _, _ ->
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.releaseUrl)))
                    }
                    .setNegativeButton("Nanti", null)
                    .show()
            } else {
                AlertDialog.Builder(this)
                    .setTitle("IPSW Explorer terbaru")
                    .setMessage("Versi ${update.currentVersion} sudah merupakan versi terbaru yang tersedia di GitHub.")
                    .setPositiveButton("OK", null)
                    .setNeutralButton("Lihat GitHub") { _, _ ->
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.releaseUrl)))
                    }
                    .show()
            }
        }
    }

    private fun actions(items: List<Item>) {
        val a = stack.last().archive
        val one = items.singleOrNull()
        val acts = mutableListOf<Pair<String, () -> Unit>>()
        if (one != null) acts.add("Buka / Open" to { selected.clear(); tap(one) })
        acts.add("Salin / Copy" to { copy(items, false) })
        if (a != null) acts.add("Ekspor ${items.size} pilihan / Export selected" to {
            val dest = File(root, "Download/IPSW_Explorer")
            task({ dest.mkdirs(); items.forEach { transfer(a, it, dest, false) } }) { selected.clear(); mark(); toast("Tersimpan di ${dest.path}") }
        }) else {
            val dir = File(stack.last().dir)
            acts.add("Potong / Cut" to { copy(items, true) })
            if (one != null) acts.add("Ganti nama / Rename" to { rename(one) })
            if (items.size > 1) acts.add("Ganti nama massal / Batch rename" to { batchRename(items) })
            acts.add("Kompres ke ZIP" to { ask("Nama ZIP", items.first().name + ".zip") { n ->
                val out = free(dir, n)
                task({ items.forEach { zip.update(out, dir, it.name) } }) { selected.clear(); show() } } })
            if (one != null && !one.isDir && one.name.substringAfterLast('.').lowercase() in openable)
                acts.add("Ekstrak semua / Extract all" to {
                    val out = free(dir, one.name + "_isi")
                    task({ zip.extractAll(File(one.path), out) }) { selected.clear(); show() }
                })
            if (one != null && !one.isDir) acts.add("Ambil payload IM4P" to {
                task({ im4p(File(one.path), free(dir, one.name + ".payload")) }) { show(); dialog("IM4P", it) } })
            acts.add("Hapus / Delete" to { delete(items) })
        }
        if (one != null && !one.isDir) {
            acts.add("Buka dengan / Open with" to { withFile(one) { external(it, false) } })
            acts.add("Bagikan / Share" to { withFile(one) { external(it, true) } })
            acts.add("Hex editor" to { withFile(one) { hex(it, a == null) } })
        }
        if (one != null) acts.add("Properti / Info" to { info(one, a) })
        sheet(p, one?.name ?: "${items.size} item", acts)
    }

    private fun withFile(item: Item, use: (File) -> Unit) {
        selected.clear(); mark()
        val a = stack.last().archive ?: return use(File(item.path))
        val dest = File(work, Integer.toHexString("${a.path}|${item.key}".hashCode()))
        task({
            File(dest, item.name).also { out ->
                if (item.volumeIndex != null) ApfsNative.extractFile(a, apfsCacheDir, item, out)
                else zip.extract(a, item.path, dest, false)
            }
        }) { use(it) }
    }

    private fun deepSearch() = ask("Cari di semua subfolder", "") { q ->
        val loc = stack.last()
        val a = loc.archive
        task({
            if (a == null) File(loc.dir).walk().drop(1).filter { it.name.contains(q, true) }.take(500)
                .map { Item(it.name, it.path, it.length(), it.isDirectory) }.toList()
            else cache[a.path].orEmpty().filter { item ->
                item.name.contains(q, true) &&
                    (loc.volumeIndex == null || item.volumeIndex == loc.volumeIndex) &&
                    (loc.dir.isEmpty() || loc.dir == "/" || item.path.startsWith(loc.dir.trimEnd('/') + "/"))
            }.take(500)
        }) { found ->
            selected.clear(); search.setText(""); all = found; searching = true; render()
            header.text = "${found.size} hasil"
        }
    }

    private fun pickType() {
        val types = listOf(
            "Foto & gambar / Images" to setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif", "tif", "tiff", "ico", "icns"),
            "Video" to setOf("mp4", "m4v", "mov", "3gp", "webm", "mkv"),
            "Audio" to setOf("mp3", "m4a", "m4r", "aac", "wav", "ogg", "flac", "amr", "caf"),
            "Dokumen / Documents" to setOf("pdf", "txt", "rtf", "plist", "json", "xml", "csv", "log", "md"),
            "Aset Apple / Apple assets" to setOf("car", "strings", "nib", "storyboardc", "metallib", "dyld_shared_cache")
        )
        AlertDialog.Builder(this).setTitle("Pilih jenis file / Pick file type")
            .setItems(types.map { it.first }.toTypedArray()) { _, which ->
                val loc = stack.last()
                val extensions = types[which].second
                task({
                    if (loc.archive == null) {
                        File(loc.dir).walkTopDown().filter {
                            it.isFile && it.extension.lowercase() in extensions
                        }.take(20000).map {
                            Item(it.name, it.absolutePath, it.length(), false)
                        }.toList()
                    } else {
                        cache[loc.archive.path].orEmpty().filter {
                            !it.isDir &&
                                (loc.volumeIndex == null || it.volumeIndex == loc.volumeIndex) &&
                                it.name.substringAfterLast('.', "").lowercase() in extensions
                        }.take(20000)
                    }
                }) { found ->
                    selected.clear()
                    all = found
                    found.forEach { selected.add(it.key) }
                    searching = true
                    search.setText("")
                    render()
                    header.text = "${found.size} ${types[which].first} dipilih"
                    if (found.isEmpty()) toast("Tidak ada file jenis ini")
                }
            }.setNegativeButton("Batal", null).show()
    }

    private fun marks() = getPreferences(0).getStringSet("marks", emptySet()).orEmpty()

    private fun bookmark() {
        val loc = stack.last()
        if (loc.archive != null) return toast("Penanda hanya untuk folder HP")
        getPreferences(0).edit().putStringSet("marks", marks() + loc.dir).apply()
        toast("Folder ditandai")
    }

    private fun bookmarks() {
        val list = marks().sorted()
        if (list.isEmpty()) return toast("Belum ada penanda")
        sheet(p, "Penanda", list.map { it to { go(Loc(null, it)) } } + ("Hapus semua penanda" to {
            getPreferences(0).edit().remove("marks").apply() }))
    }

    private fun storage() = dialog("Penyimpanan / Storage",
        "Kosong: ${Formatter.formatFileSize(this, root.usableSpace)}\nTotal: ${Formatter.formatFileSize(this, root.totalSpace)}\n" +
        "Cache ekstraksi: ${Formatter.formatFileSize(this, work.walk().filter { it.isFile }.sumOf { it.length() })}")

    private fun batchRename(items: List<Item>) = ask("Awalan nama / Prefix", "file") { prefix ->
        var failed = 0
        items.forEachIndexed { i, item ->
            val f = File(item.path)
            val ext = if (f.isFile && f.extension.isNotEmpty()) "." + f.extension else ""
            if (!f.renameTo(free(f.parentFile!!, "%s_%03d%s".format(prefix, i + 1, ext)))) failed++
        }
        selected.clear(); show()
        if (failed > 0) toast("$failed item gagal")
    }

    private fun info(item: Item, a: File?) = task({
        if (a != null) "Arsip: ${a.name}\nPath: ${item.path}\nUkuran: ${item.size} byte"
        else {
            val f = File(item.path)
            val size = f.walk().filter { it.isFile }.sumOf { it.length() }
            var text = "Path: ${f.path}\nUkuran: $size byte\nDiubah: ${java.util.Date(f.lastModified())}"
            if (f.isFile) {
                val md = java.security.MessageDigest.getInstance("SHA-256")
                f.inputStream().use { s -> val b = ByteArray(1 shl 20)
                    while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
                text += "\nSHA-256: " + md.digest().joinToString("") { "%02x".format(it) }
            }
            text
        }
    }) { dialog(item.name, it) }

    /** IM4P = DER SEQUENCE { "IM4P", type, description, OCTET STRING payload, ... } */
    private fun im4p(src: File, out: File): String {
        check(src.length() < 150_000_000) { "File terlalu besar" }
        val d = src.readBytes()
        var i = 0
        fun next(tag: Int): Int {
            check(i + 2 <= d.size && (d[i].toInt() and 255) == tag) { "Bukan file IM4P" }
            var len = d[i + 1].toInt() and 255; i += 2
            if (len > 127) { val n = len - 128; len = 0; repeat(n) { len = (len shl 8) or (d[i++].toInt() and 255) } }
            check(len >= 0 && len <= d.size - i) { "IM4P rusak" }
            return len
        }
        fun str(): String { val n = next(0x16); return String(d, i, n).also { i += n } }
        next(0x30)
        check(str() == "IM4P") { "Bukan file IM4P" }
        val type = str(); val desc = str(); val n = next(0x04)
        out.outputStream().use { it.write(d, i, n) }
        val note = decompress(out, applicationInfo.nativeLibraryDir)
        return "Tipe: $type\n$desc\n$n byte -> ${out.name}\n$note"
    }

    private fun sorting() = sheet(p, "Urutkan / Sort", listOf("Nama", "Ukuran", "Jenis").mapIndexed { i, label ->
        (label + if (sortBy == i) (if (reverse) "  (turun)" else "  (naik)") else "") to {
            reverse = sortBy == i && !reverse; sortBy = i; show() }
    })

    private fun newFile() {
        val loc = stack.last()
        if (loc.archive != null) return toast("Hanya di penyimpanan HP")
        ask("File baru", "baru.txt") { if (!File(loc.dir, it).createNewFile()) toast("Sudah ada"); show() }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action != KeyEvent.ACTION_DOWN || busy || search.hasFocus() || stack.isEmpty()) return super.dispatchKeyEvent(e)
        val k = e.keyCode
        when {
            e.isCtrlPressed && k == KeyEvent.KEYCODE_C -> copy(picked(), false)
            e.isCtrlPressed && k == KeyEvent.KEYCODE_X -> copy(picked(), true)
            e.isCtrlPressed && k == KeyEvent.KEYCODE_V -> paste()
            e.isCtrlPressed && k == KeyEvent.KEYCODE_A -> selectAll()
            e.isCtrlPressed && k == KeyEvent.KEYCODE_F -> search.requestFocus()
            k == KeyEvent.KEYCODE_FORWARD_DEL -> delete(picked())
            k == KeyEvent.KEYCODE_F2 -> picked().singleOrNull()?.let { rename(it) }
            k == KeyEvent.KEYCODE_F5 -> show()
            k == KeyEvent.KEYCODE_DEL -> onBackPressed()
            else -> return super.dispatchKeyEvent(e)
        }
        return true
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun ask(head: String, value: String, isPath: Boolean = false, ok: (String) -> Unit) {
        val input = EditText(this).apply { setText(value); setSingleLine() }
        AlertDialog.Builder(this).setTitle(head).setView(input).setPositiveButton("OK") { _, _ ->
            val n = input.text.toString().trim()
            if (n.isEmpty() || !isPath && ('/' in n || n == "." || n == "..")) toast("Nama tidak valid") else ok(n)
        }.setNegativeButton("Batal", null).show()
    }

    private fun newFolder() {
        val loc = stack.last()
        if (loc.archive != null) return toast("Hanya di penyimpanan HP")
        ask("Folder baru", "") { if (!File(loc.dir, it).mkdir()) toast("Gagal membuat folder"); show() }
    }

    private fun free(dir: File, name: String): File {
        var f = File(dir, name); var n = 1
        while (f.exists()) f = File(dir, "${n++}_$name")
        return f
    }

    private fun paste() {
        val (a, items, move) = clip ?: return toast("Belum ada yang disalin")
        val loc = stack.last()
        if (loc.archive != null) return toast("Tempel hanya ke penyimpanan HP")
        val dir = File(loc.dir)
        if (a == null && items.any { it.isDir && (dir.path + "/").startsWith(it.path + "/") }) return toast("Tujuan ada di dalam sumber")
        task({ items.forEach { transfer(a, it, dir, move) } }) { if (move) clip = null; show() }
    }

    private fun transfer(a: File?, item: Item, dir: File, move: Boolean) {
        if (a != null && item.volumeIndex != null) {
            extractApfsItem(a, item, dir)
            return
        }
        val to = free(dir, item.name)
        val tmp = File(work, "tmp").apply { deleteRecursively() }
        val from = if (a == null) File(item.path) else {
            zip.extract(a, item.path, tmp, item.isDir)
            File(tmp, if (item.isDir) item.path else item.name)
        }
        if ((a != null || move) && from.renameTo(to)) return
        check(from.copyRecursively(to)) { "Gagal menyalin" }
        if (move) from.deleteRecursively()
    }

    private fun extractApfsItem(archive: File, item: Item, destination: File) {
        val volume = item.volumeIndex ?: error("Volume APFS tidak diketahui.")
        val targetRoot = free(destination, item.name)
        if (!item.isDir) {
            ApfsNative.extractFile(archive, apfsCacheDir, item, targetRoot)
            return
        }
        check(targetRoot.mkdirs() || targetRoot.isDirectory) { "Folder ekspor gagal dibuat." }
        val prefix = if (item.path == "/") "/" else item.path.trimEnd('/') + "/"
        val descendants = cache[archive.path].orEmpty()
            .filter { it.volumeIndex == volume && it.path.startsWith(prefix) }
            .sortedBy { it.path.length }
        val canonicalRoot = targetRoot.canonicalPath + File.separator
        for (child in descendants) {
            val relative = child.path.removePrefix(prefix)
            if (relative.isBlank()) continue
            val output = File(targetRoot, relative).canonicalFile
            check(output.path.startsWith(canonicalRoot)) { "Path APFS keluar dari folder tujuan." }
            if (child.isDir) {
                check(output.mkdirs() || output.isDirectory) { "Folder gagal dibuat: $relative" }
            } else {
                output.parentFile?.mkdirs()
                ApfsNative.extractFile(archive, apfsCacheDir, child, output)
            }
        }
    }

    private fun clearCache() {
        if (!busy) task({ work.deleteRecursively() }) {
            cache.clear()
            apfsIndexes.clear()
            clip = null
            stack.clear()
            go(Loc(null, root.path))
        }
    }

    private fun askPermission() {
        if (Build.VERSION.SDK_INT >= 30) {
            if (!Environment.isExternalStorageManager()) runCatching {
                startActivity(Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName")
                ))
            }.onFailure {
                recordFailure("open all-files permission settings", it)
                toast("Pengaturan akses file tidak dapat dibuka.")
            }
        } else if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        if (!busy && stack.lastOrNull()?.archive == null && stack.isNotEmpty()) {
            runCatching { show() }.onFailure {
                recordFailure("onResume/show storage", it)
                toast("Gagal memuat penyimpanan. Buka Diagnostik di menu Lainnya.")
            }
        }
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        show()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (busy) return
        if (selected.isNotEmpty()) { selected.clear(); mark(); return }
        if (searching) { show(); return }
        if (stack.size > 1) { stack.removeAt(stack.lastIndex); show() } else finish()
    }

    private fun <T> task(job: () -> T, done: (T) -> Unit) {
        busy = true
        uiBusy = true
        uiProgress = "Menyiapkan engine…"
        progress.visibility = View.VISIBLE
        status.text = "Memproses…  •  ketuk untuk batalkan"; status.visibility = View.VISIBLE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        thread {
            val result = runCatching(job)
            runOnUiThread {
                busy = false
                uiBusy = false
                uiProgress = null
                progress.visibility = View.GONE; status.visibility = View.GONE
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                result.onSuccess(done).onFailure { dialog("Gagal / Failed", it.message ?: it.toString()) }
            }
        }
    }

    private fun go(loc: Loc) {
        selected.clear()
        uiSelected = emptySet()
        stack.add(loc)
        search.setText("")
        show()
    }

    private fun show() {
        searching = false
        val loc = stack.last()
        val a = loc.archive
        val native = a?.let { apfsIndexes[it.path] }
        if (a == null) {
            header.text = if (loc.dir == root.path) "IPSW Explorer" else loc.dir.substringAfterLast('/').ifEmpty { "/" }
            path.text = loc.dir
            all = File(loc.dir).listFiles().orEmpty().map {
                Item(it.name, it.path, if (it.isFile) it.length() else 0L, it.isDirectory)
            }
        } else if (native != null) {
            if (loc.volumeIndex == null) {
                header.text = "${a.name} · APFS"
                path.text = "Pilih volume / Select a volume"
                all = native.volumes.map { volume ->
                    val suffix = when {
                        volume.encrypted -> "  🔒"
                        volume.error != null -> "  ⚠"
                        else -> ""
                    }
                    Item(volume.name + suffix, "/", 0L, true, volume.index)
                }
            } else {
                val volume = native.volumes.firstOrNull { it.index == loc.volumeIndex }
                header.text = volume?.name ?: "APFS Volume"
                path.text = "${a.name} / ${volume?.name ?: "Volume"}${if (loc.dir == "/") "" else loc.dir}"
                val current = loc.dir.ifBlank { "/" }
                all = native.entries.filter { entry ->
                    entry.volumeIndex == loc.volumeIndex &&
                        entry.path.substringBeforeLast('/', "").ifEmpty { "/" } == current
                }
            }
        } else {
            header.text = if (loc.dir.isEmpty()) a.name else loc.dir.substringAfterLast('/').ifEmpty { a.name }
            path.text = "${a.name}/${loc.dir}"
            // Direct children, including folders that only exist implicitly in paths.
            val prefix = if (loc.dir.isEmpty()) "" else loc.dir + "/"
            val kids = LinkedHashMap<String, Item>()
            cache[a.path].orEmpty().forEach { item ->
                if (item.path.startsWith(prefix)) {
                    val rest = item.path.substring(prefix.length)
                    val name = rest.substringBefore('/')
                    if ('/' !in rest) kids[name] = item
                    else kids.getOrPut(name) { Item(name, prefix + name, 0L, true) }
                }
            }
            all = kids.values.toList()
        }
        val key = Comparator<Item> { x, y -> when (sortBy) {
            1 -> x.size.compareTo(y.size)
            2 -> x.name.substringAfterLast('.').compareTo(y.name.substringAfterLast('.'), true)
            else -> x.name.compareTo(y.name, true)
        } }
        all = all.sortedWith(compareBy<Item> { !it.isDir }.then(if (reverse) key.reversed() else key))
        uiTitle = header.text.toString()
        uiPath = path.text.toString()
        render()
    }

    private fun render() {
        val q = search.text.toString()
        shown = all.filter { (explorerSettings.showHidden || !it.name.startsWith(".")) && it.name.contains(q, true) }
        uiQuery = q
        uiItems = shown
        uiSelected = selected.toSet()
        adapter.notifyDataSetChanged()
    }

    private fun tap(item: Item) {
        val isArchive = item.name.substringAfterLast('.').lowercase() in openable
        val a = stack.last().archive
        if (item.isDir) {
            if (item.volumeIndex != null && a != null) {
                val volume = apfsIndexes[a.path]?.volumes?.firstOrNull { it.index == item.volumeIndex }
                when {
                    volume?.encrypted == true -> toast("Volume terenkripsi; kontennya belum dapat dibaca.")
                    volume?.error != null -> toast(volume.error)
                    else -> go(Loc(a, item.path, item.volumeIndex))
                }
            } else {
                go(Loc(a, item.path))
            }
        } else if (a == null) {
            if (isArchive) open(File(item.path)) else if (!preview(File(item.path))) view(File(item.path))
        } else if (item.volumeIndex != null) {
            val dest = File(work, "apfs-open").apply { mkdirs() }
            val out = File(dest, Integer.toHexString(item.key.hashCode()) + "_" + item.name)
            task({
                ApfsNative.extractFile(a, apfsCacheDir, item, out)
                out
            }) { if (isArchive) open(it) else if (!preview(it)) view(it) }
        } else {
            val cacheIdentity = "${a.absolutePath}|${item.path}"
            val cacheKey = java.security.MessageDigest.getInstance("SHA-256")
                .digest(cacheIdentity.toByteArray(Charsets.UTF_8))
                .take(12)
                .joinToString("") { "%02x".format(it) }
            val dest = File(work, "entry-$cacheKey")
            val out = File(dest, item.name)
            val metadata = File(work, "entry-$cacheKey.extract-meta")
            task({
                val sourceStamp = "${a.length()}|${a.lastModified()}|${item.size}|${item.path}"
                val stored = runCatching { metadata.readLines() }.getOrNull()
                val cachedWarning = stored?.drop(1)?.joinToString("\n")?.takeIf { it.isNotBlank() }
                val cacheValid = out.isFile && out.length() == item.size &&
                    stored?.firstOrNull() == sourceStamp

                if (!cacheValid) {
                    dest.deleteRecursively()
                    metadata.delete()
                    check(dest.mkdirs() || dest.isDirectory) { "Folder cache ekstraksi gagal dibuat." }
                    zip.extract(a, item.path, dest, false)
                    metadata.writeText(sourceStamp + "\n" + zip.lastWarning.orEmpty())
                }

                val warning = if (cacheValid) cachedWarning else zip.lastWarning
                out to warning
            }) { result ->
                val (extractedFile, warning) = result
                warning?.let {
                    recordStartupStage("ZIP recovery warning: $it")
                    toast(it)
                }
                if (isArchive) open(extractedFile) else if (!preview(extractedFile)) view(extractedFile)
            }
        }
    }

    private data class ArchiveListing(val entries: List<Item>, val apfs: ApfsIndex? = null)

    private fun open(file: File) = task({
        zip.clearWarning()
        if (file.extension.equals("dmg", ignoreCase = true)) {
            val native = ApfsNative.listDmg(file, apfsCacheDir)
            if (native != null) ArchiveListing(native.entries, native) else ArchiveListing(zip.list(file))
        } else {
            ArchiveListing(zip.list(file))
        }
    }) { listing ->
        cache[file.path] = listing.entries
        zip.lastWarning?.let { toast(it) }
        if (listing.apfs != null) {
            apfsIndexes[file.path] = listing.apfs
            val encrypted = listing.apfs.volumes.count { it.encrypted }
            if (encrypted > 0) toast("$encrypted volume APFS terenkripsi dan dilewati.")
            listing.apfs.warnings.firstOrNull()?.let { toast(it) }
        } else {
            apfsIndexes.remove(file.path)
        }
        go(Loc(file, ""))
    }

    private fun export(a: File, item: Item) {
        val dest = File(root, "Download/IPSW_Explorer")
        AlertDialog.Builder(this).setTitle(item.name)
            .setMessage("Ekspor ke / Export to\n${dest.path}")
            .setPositiveButton("Ekspor / Export") { _, _ ->
                task({ dest.mkdirs(); transfer(a, item, dest, false) }) { dialog("Selesai / Done", dest.path) }
            }.setNegativeButton("Batal / Cancel", null).show()
    }

    private fun view(file: File): Unit = task({
        val head = file.inputStream().use { s ->
            val b = ByteArray(65536); var n = 0
            while (n < b.size) { val r = s.read(b, n, b.size - n); if (r < 0) break; n += r }
            b.copyOf(n)
        }
        val isPlist = String(head.copyOf(minOf(8, head.size))) == "bplist00" || file.extension == "plist"
        val plist = if (isPlist && file.length() < 3_000_000)
            runCatching { PropertyListParser.parse(file).toXMLPropertyList() }.getOrNull() else null
        when {
            plist != null -> plist.take(60000)
            head.none { it == 0.toByte() } -> String(head)
            else -> head.take(4096).chunked(8).mapIndexed { i, row ->
                "%06X  ".format(i * 8) + row.joinToString(" ") { "%02X".format(it) }.padEnd(24) +
                    row.map { val c = it.toInt(); if (c in 32..126) c.toChar() else '.' }.joinToString("")
            }.joinToString("\n")
        }
    }) { body ->
        val binary = head(file).startsWith("bplist00")
        val editable = file.length() < 500_000 && (binary && body.startsWith("<?xml") && body.length < 60000 ||
            !binary && file.readBytes().let { it.none { c -> c == 0.toByte() } && String(it).toByteArray().contentEquals(it) })
        if (editable) editor(file, body, binary) else dialog(file.name, body)
    }

    private fun head(f: File) = f.inputStream().use { val b = ByteArray(8); val n = it.read(b); String(b, 0, maxOf(n, 0)) }

    private fun editor(file: File, body: String, binary: Boolean) {
        val loc = stack.last()
        val a = loc.archive
        val edit = EditText(this).apply { setText(body); textSize = 12f; typeface = android.graphics.Typeface.MONOSPACE
            gravity = Gravity.TOP; setHorizontallyScrolling(true) }
        fun write(to: File) {
            to.parentFile?.mkdirs()
            val bytes = edit.text.toString().toByteArray()
            if (binary) com.dd.plist.BinaryPropertyListWriter.write(to, PropertyListParser.parse(bytes))
            else to.writeBytes(bytes)
        }
        val b = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_NoActionBar).setTitle(file.name).setView(edit)
            .setNegativeButton("Tutup", null)
            .setPositiveButton(if (a == null) "Simpan / Save" else "Simpan salinan") { _, _ ->
                val to = if (a == null) file else free(File(root, "Download/IPSW_Explorer"), file.name)
                task({ write(to) }) { toast("Tersimpan: ${to.path}"); show() }
            }
        val entry = cache[a?.path ?: ""].orEmpty().firstOrNull {
            File(File(work, Integer.toHexString("${a?.path}|${it.path}".hashCode())), it.name) == file }?.path
        if (a != null && entry != null && a.extension.lowercase() in setOf("ipsw", "zip"))
            b.setNeutralButton("Simpan ke arsip") { _, _ ->
                task({
                    val staging = File(work, "edit").apply { deleteRecursively() }
                    write(File(staging, entry)); zip.update(a, staging, entry)
                    staging.deleteRecursively(); zip.list(a)
                }) { cache[a.path] = it; show(); toast("Arsip diperbarui") }
            }
        b.show()
    }

    private fun dialog(head: String, body: String) {
        val text = TextView(this).apply {
            text = body; textSize = 11f; typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true); setPadding(32, 16, 32, 16)
        }
        AlertDialog.Builder(this).setTitle(head).setView(ScrollView(this).apply { addView(text) })
            .setPositiveButton("OK", null).show()
    }
}
