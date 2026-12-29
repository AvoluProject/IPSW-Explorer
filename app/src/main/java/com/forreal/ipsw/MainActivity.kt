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
import androidx.compose.ui.platform.ComposeView
import java.io.File
import kotlin.concurrent.thread

/** archive == null: phone storage, dir is absolute. Otherwise dir is a path inside the archive. */
data class Loc(val archive: File?, val dir: String, val volumeIndex: Int? = null)

class MainActivity : Activity() {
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
    private val openable = setOf("ipsw", "zip", "dmg", "apfs", "hfs", "hfsx", "img", "ipa", "apk", "jar", "7z", "tar", "gz", "xz", "bz2", "rar", "iso", "cpio", "deb")

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        zip = SevenZip(applicationInfo.nativeLibraryDir)
        p = Palette(this)
        window.statusBarColor = p.bg
        if (!p.dark) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        val frame = FrameLayout(this).apply { setBackgroundColor(p.bg) }
        val list = ListView(this).apply {
            divider = null; clipToPadding = false; setPadding(0, dp(150), 0, dp(84)); adapter = this@MainActivity.adapter
        }
        val top = Glass(this, list, p)
        val bottom = Glass(this, list, p).apply { orientation = LinearLayout.HORIZONTAL }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(8), dp(16), 0) }
        head.addView(icon("back", p.blue) { onBackPressed() })
        header = TextView(this).apply { textSize = 28f; setTextColor(p.text); setSingleLine(); typeface = android.graphics.Typeface.DEFAULT_BOLD }
        head.addView(header)
        path = TextView(this).apply { textSize = 12f; setTextColor(p.sub); setSingleLine()
            ellipsize = android.text.TextUtils.TruncateAt.START; setPadding(dp(20), 0, dp(16), dp(6)) }
        search = EditText(this).apply { hint = "Cari / Search"; setSingleLine(); textSize = 15f
            background = round(p.sub and 0x33FFFFFF, 12); setPadding(dp(14), dp(10), dp(14), dp(10)) }
        top.addView(head); top.addView(path)
        top.addView(search, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), 0, dp(16), dp(10)) })
        listOf<Triple<String, String, () -> Unit>>(
            Triple("new", "Baru", { sheet(p, "Buat / New", listOf("Folder" to { newFolder() }, "File teks / Text file" to { newFile() })) }),
            Triple("paste", "Tempel", { paste() }),
            Triple("sort", "Urutkan", { sorting() }),
            Triple("select", "Pilih semua", { selectAll() }),
            Triple("more", "Aksi", { if (picked().isEmpty()) sheet(p, "Aksi", listOf("Cari di semua subfolder" to { deepSearch() }, "Pilih file berdasarkan jenis / Pick by type" to { pickType() }, "Tandai folder ini / Bookmark" to { bookmark() }, "Penanda / Bookmarks" to { bookmarks() }, "Info penyimpanan / Storage" to { storage() }, "Segarkan / Refresh" to { show() }, "Bersihkan cache" to { clearCache() })) else actions(picked()) })
        ).forEach { (ic, label, run) ->
            val b = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, dp(10)); setOnClickListener { if (!busy) run() } }
            b.addView(ImageView(this).apply { setImageResource(res(ic)); setColorFilter(p.blue) })
            b.addView(TextView(this).apply { text = label; textSize = 11f; setTextColor(p.blue) })
            bottom.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        }
        progress = ProgressBar(this).apply { visibility = View.GONE }
        status = TextView(this).apply { visibility = View.GONE; textSize = 14f; setTextColor(p.text)
            background = round(p.card, 14); setPadding(dp(18), dp(12), dp(18), dp(12))
            setOnClickListener { zip.process?.destroy() } }
        zip.onProgress = { pct -> runOnUiThread { status.text = "$pct  •  ketuk untuk batalkan" } }
        frame.addView(list)
        frame.addView(top, FrameLayout.LayoutParams(-1, dp(150)))
        frame.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        frame.addView(progress, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        frame.addView(status, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER).apply { topMargin = dp(70) })
        setContentView(frame)
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(v: AbsListView?, s: Int) {}
            override fun onScroll(v: AbsListView?, a: Int, b: Int, c: Int) { top.invalidate(); bottom.invalidate() }
        })
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) = render()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        list.setOnItemClickListener { _, _, i, _ -> if (!busy) { if (selected.isEmpty()) tap(shown[i]) else toggle(shown[i]) } }
        list.setOnItemLongClickListener { _, _, i, _ -> if (!busy) toggle(shown[i]); true }
        list.setOnGenericMotionListener { _, e ->
            val i = list.pointToPosition(e.x.toInt(), e.y.toInt())
            val right = e.actionMasked == MotionEvent.ACTION_BUTTON_PRESS && e.actionButton == MotionEvent.BUTTON_SECONDARY
            if (right && i >= 0 && !busy) menu(shown[i])
            right
        }
        path.setOnClickListener { if (!busy && stack.last().archive == null) ask("Ke folder / Go to", stack.last().dir, true) {
            if (File(it).isDirectory) go(Loc(null, File(it).absolutePath)) else toast("Folder tidak ada") } }
        val crash = File(getExternalFilesDir(null), "crash.txt")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { crash.writeText(e.stackTraceToString()) }
            previous?.uncaughtException(t, e)
        }
        if (crash.exists()) { dialog("Laporan crash terakhir / Last crash", crash.readText().take(20000)); crash.delete() }
        askPermission()
        go(Loc(null, root.path))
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
        val card = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = round(if (item.path in selected) (p.blue and 0x00FFFFFF) or 0x44000000 else p.card, 16)
            setPadding(dp(14), dp(10), dp(6), dp(10)) }
        card.addView(ImageView(this).apply { setImageResource(res(kind)); setColorFilter(if (item.isDir) p.blue else p.sub) },
            LinearLayout.LayoutParams(dp(32), dp(32)))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        col.addView(TextView(this).apply { text = item.name; textSize = 15f; setTextColor(p.text) })
        col.addView(TextView(this).apply { textSize = 12f; setTextColor(p.sub)
            text = if (item.isDir) "Folder" else buildString { append(Formatter.formatFileSize(this@MainActivity, item.size)); if (searching && item.path.contains('/')) append("  •  ").append(item.path.substringBeforeLast('/')) } })
        card.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(CheckBox(this).apply {
            isChecked = item.path in selected
            isFocusable = false
            isClickable = false
            visibility = if (selected.isNotEmpty()) View.VISIBLE else View.GONE
            buttonTintList = android.content.res.ColorStateList.valueOf(p.blue)
        }, LinearLayout.LayoutParams(dp(36), dp(36)))
        card.addView(icon("more", p.sub) { menu(item) }.apply { isFocusable = false })
        return FrameLayout(this).apply { setPadding(dp(12), dp(3), dp(12), dp(3)); addView(card) }
    }

    private fun picked() = all.filter { it.path in selected }

    private fun mark() {
        adapter.notifyDataSetChanged()
        if (selected.isNotEmpty()) header.text = "${selected.size} dipilih"
        else if (searching) header.text = "${all.size} hasil" else show()
    }

    private fun toggle(item: Item) { if (!selected.remove(item.path)) selected.add(item.path); mark() }

    private fun selectAll() {
        if (shown.all { it.path in selected }) selected.clear() else shown.forEach { selected.add(it.path) }
        mark()
    }

    private fun menu(item: Item) = actions(if (item.path in selected) picked() else listOf(item))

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
        val dest = File(work, Integer.toHexString("${a.path}|${item.path}".hashCode()))
        task({ File(dest, item.name).also { zip.extract(a, item.path, dest, false) } }) { use(it) }
    }

    private fun deepSearch() = ask("Cari di semua subfolder", "") { q ->
        val loc = stack.last()
        val a = loc.archive
        task({
            if (a == null) File(loc.dir).walk().drop(1).filter { it.name.contains(q, true) }.take(500)
                .map { Item(it.name, it.path, it.length(), it.isDirectory) }.toList()
            else cache[a.path].orEmpty().filter { it.name.contains(q, true) &&
                (loc.dir.isEmpty() || it.path.startsWith(loc.dir + "/")) }.take(500)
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
                            !it.isDir && it.name.substringAfterLast('.', "").lowercase() in extensions
                        }.take(20000)
                    }
                }) { found ->
                    selected.clear()
                    all = found
                    found.forEach { selected.add(it.path) }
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

    private fun clearCache() {
        if (!busy) task({ work.deleteRecursively() }) {
            cache.clear(); clip = null; stack.clear(); go(Loc(null, root.path))
        }
    }

    private fun askPermission() {
        if (Build.VERSION.SDK_INT >= 30) {
            if (!Environment.isExternalStorageManager()) startActivity(Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
        } else if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        }
    }

    override fun onResume() { super.onResume(); if (!busy && stack.lastOrNull()?.archive == null && stack.isNotEmpty()) show() }
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) = show()

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (busy) return
        if (selected.isNotEmpty()) { selected.clear(); mark(); return }
        if (searching) { show(); return }
        if (stack.size > 1) { stack.removeAt(stack.lastIndex); show() } else finish()
    }

    private fun <T> task(job: () -> T, done: (T) -> Unit) {
        busy = true; progress.visibility = View.VISIBLE
        status.text = "Memproses…  •  ketuk untuk batalkan"; status.visibility = View.VISIBLE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        thread {
            val result = runCatching(job)
            runOnUiThread {
                busy = false; progress.visibility = View.GONE; status.visibility = View.GONE
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                result.onSuccess(done).onFailure { dialog("Gagal / Failed", it.message ?: it.toString()) }
            }
        }
    }

    private fun go(loc: Loc) { selected.clear(); stack.add(loc); search.setText(""); show() }

    private fun show() {
        searching = false
        val loc = stack.last()
        val a = loc.archive
        header.text = if (loc.dir == root.path) "IPSW Explorer" else loc.dir.substringAfterLast('/').ifEmpty { a?.name ?: "/" }
        path.text = if (a == null) loc.dir else "${a.name}/${loc.dir}"
        all = if (a == null) {
            File(loc.dir).listFiles().orEmpty().map { Item(it.name, it.path, it.length(), it.isDirectory) }
        } else {
            // Direct children, including folders that only exist implicitly in paths.
            val prefix = if (loc.dir.isEmpty()) "" else loc.dir + "/"
            val kids = LinkedHashMap<String, Item>()
            cache[a.path].orEmpty().forEach {
                if (it.path.startsWith(prefix)) {
                    val rest = it.path.substring(prefix.length)
                    val name = rest.substringBefore('/')
                    if ('/' !in rest) kids[name] = it
                    else kids.getOrPut(name) { Item(name, prefix + name, 0, true) }
                }
            }
            kids.values.toList()
        }.let { items ->
            val key = Comparator<Item> { x, y -> when (sortBy) {
                1 -> x.size.compareTo(y.size)
                2 -> x.name.substringAfterLast('.').compareTo(y.name.substringAfterLast('.'), true)
                else -> x.name.compareTo(y.name, true) } }
            items.sortedWith(compareBy<Item> { !it.isDir }.then(if (reverse) key.reversed() else key))
        }
        render()
    }

    private fun render() {
        val q = search.text.toString()
        shown = all.filter { it.name.contains(q, true) }
        adapter.notifyDataSetChanged()
    }

    private fun tap(item: Item) {
        val loc = stack.last()
        val isArchive = item.name.substringAfterLast('.').lowercase() in openable
        val a = loc.archive
        if (item.isDir) go(Loc(a, item.path))
        else if (a == null) {
            if (isArchive) open(File(item.path)) else if (!preview(File(item.path))) view(File(item.path))
        } else {
            val dest = File(work, Integer.toHexString("${a.path}|${item.path}".hashCode()))
            val out = File(dest, item.name)
            task({
                if (!out.exists() || out.length() != item.size) zip.extract(a, item.path, dest, false)
                out
            }) { if (isArchive) open(it) else if (!preview(it)) view(it) }
        }
    }

    private fun open(file: File) = task({ zip.list(file) }) { cache[file.path] = it; go(Loc(file, "")) }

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
