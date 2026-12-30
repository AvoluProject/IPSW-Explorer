package com.forreal.ipsw

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as columnItems
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class ExplorerSettings(
    val themeMode: String = "system",
    val dynamicColors: Boolean = true,
    val accent: String = "blue",
    val gridView: Boolean = false,
    val compactRows: Boolean = false,
    val showHidden: Boolean = false,
    val showFileSizes: Boolean = true
)

private data class AccentPair(val light: Color, val dark: Color)

private fun accentPair(name: String): AccentPair = when (name) {
    "purple" -> AccentPair(Color(0xFF6750A4), Color(0xFFD0BCFF))
    "green" -> AccentPair(Color(0xFF386A20), Color(0xFFA4D18B))
    "orange" -> AccentPair(Color(0xFF8D4E00), Color(0xFFFFB96F))
    "pink" -> AccentPair(Color(0xFF9A4070), Color(0xFFFFB0D2))
    "teal" -> AccentPair(Color(0xFF006A6A), Color(0xFF80D5D2))
    else -> AccentPair(Color(0xFF315EA8), Color(0xFFA8C7FA))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IPSWExplorerMaterialScreen(
    title: String,
    path: String,
    query: String,
    items: List<Item>,
    selected: Set<String>,
    busy: Boolean,
    progress: String?,
    settings: ExplorerSettings,
    onSettingsChange: (ExplorerSettings) -> Unit,
    onQuery: (String) -> Unit,
    onBack: () -> Unit,
    onPath: () -> Unit,
    onOpen: (Item) -> Unit,
    onMenu: (Item) -> Unit,
    onToggle: (Item) -> Unit,
    onNew: () -> Unit,
    onPaste: () -> Unit,
    onSort: () -> Unit,
    onSelectAll: () -> Unit,
    onMore: () -> Unit,
    onCancel: () -> Unit,
    onBookmarks: () -> Unit,
    onStorage: () -> Unit,
    onUpdates: () -> Unit,
    onDiagnostics: () -> Unit,
    onRefresh: () -> Unit,
    onClearCache: () -> Unit
) {
    var page by rememberSaveable { mutableStateOf(0) }
    var filter by rememberSaveable { mutableStateOf("all") }
    val context = LocalContext.current
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val dark = when (settings.themeMode) {
        "light" -> false
        "dark" -> true
        else -> systemDark
    }
    val pair = accentPair(settings.accent)
    val colors = when {
        settings.dynamicColors && Build.VERSION.SDK_INT >= 31 ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme(
            primary = pair.dark,
            onPrimary = Color(0xFF142033),
            primaryContainer = pair.dark.copy(alpha = .22f),
            onPrimaryContainer = pair.dark,
            secondary = pair.dark,
            tertiary = pair.dark
        )
        else -> lightColorScheme(
            primary = pair.light,
            onPrimary = Color.White,
            primaryContainer = pair.light.copy(alpha = .14f),
            onPrimaryContainer = pair.light,
            secondary = pair.light,
            tertiary = pair.light
        )
    }

    BackHandler(enabled = page != 0) { page = 0 }

    MaterialTheme(
        colorScheme = colors,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(8.dp),
            small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(22.dp),
            extraLarge = RoundedCornerShape(28.dp)
        )
    ) {
        val visibleItems = remember(items, filter, settings.showHidden) {
            items.filter { item ->
                (settings.showHidden || !item.name.startsWith(".")) &&
                    when (filter) {
                        "folders" -> item.isDir
                        "files" -> !item.isDir
                        else -> true
                    }
            }
        }

        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column(Modifier.fillMaxWidth()) {
                            Text(
                                when (page) {
                                    1 -> "Alat"
                                    2 -> "Pengaturan"
                                    else -> title
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (page == 0) {
                                TextButton(
                                    onClick = onPath,
                                    contentPadding = PaddingValues(0.dp),
                                    modifier = Modifier.height(22.dp)
                                ) {
                                    Text(
                                        path.ifBlank { "Penyimpanan perangkat" },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            } else {
                                Text(
                                    when (page) {
                                        1 -> "Operasi cepat dan utilitas"
                                        else -> "Tampilan, warna, dan perilaku file"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        if (page == 0) {
                            IconButton(onClick = onPath) { Text("⌂", fontSize = 22.sp) }
                        } else {
                            IconButton(onClick = { page = 0 }) { Text("‹", fontSize = 26.sp) }
                        }
                    },
                    actions = {
                        if (page == 0) {
                            TextButton(onClick = onSort) { Text("Urut") }
                            TextButton(onClick = onSelectAll) { Text(if (selected.isEmpty()) "Pilih" else "Semua") }
                            IconButton(onClick = onMore) { Text("⋮", fontSize = 22.sp) }
                        }
                    }
                )
            },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = page == 0,
                        onClick = { page = 0 },
                        icon = { Text("▦", fontSize = 20.sp) },
                        label = { Text("File") }
                    )
                    NavigationBarItem(
                        selected = page == 1,
                        onClick = { page = 1 },
                        icon = { Text("⌘", fontSize = 20.sp) },
                        label = { Text("Alat") }
                    )
                    NavigationBarItem(
                        selected = page == 2,
                        onClick = { page = 2 },
                        icon = { Text("⚙", fontSize = 20.sp) },
                        label = { Text("Setelan") }
                    )
                }
            },
            floatingActionButton = {
                if (page == 0) {
                    ExtendedFloatingActionButton(
                        onClick = onNew,
                        icon = { Text("＋", fontSize = 20.sp) },
                        text = { Text("Baru") }
                    )
                }
            }
        ) { insets ->
            when (page) {
                1 -> ToolsPage(
                    modifier = Modifier.fillMaxSize().padding(insets),
                    onNew = onNew,
                    onPaste = onPaste,
                    onSort = onSort,
                    onSelectAll = onSelectAll,
                    onMore = onMore,
                    onBookmarks = onBookmarks,
                    onStorage = onStorage,
                    onUpdates = onUpdates,
                    onDiagnostics = onDiagnostics,
                    onRefresh = onRefresh,
                    onClearCache = onClearCache,
                    onCancel = onCancel,
                    busy = busy,
                    progress = progress
                )
                2 -> SettingsPage(
                    modifier = Modifier.fillMaxSize().padding(insets),
                    settings = settings,
                    onChange = onSettingsChange,
                    onReset = { onSettingsChange(ExplorerSettings()) }
                )
                else -> FileBrowserPage(
                    modifier = Modifier.fillMaxSize().padding(insets),
                    query = query,
                    onQuery = onQuery,
                    items = visibleItems,
                    selected = selected,
                    settings = settings,
                    filter = filter,
                    onFilter = { filter = it },
                    onOpen = onOpen,
                    onMenu = onMenu,
                    onToggle = onToggle,
                    busy = busy,
                    progress = progress,
                    onCancel = onCancel
                )
            }
        }
    }
}

@Composable
private fun FileBrowserPage(
    modifier: Modifier,
    query: String,
    onQuery: (String) -> Unit,
    items: List<Item>,
    selected: Set<String>,
    settings: ExplorerSettings,
    filter: String,
    onFilter: (String) -> Unit,
    onOpen: (Item) -> Unit,
    onMenu: (Item) -> Unit,
    onToggle: (Item) -> Unit,
    busy: Boolean,
    progress: String?,
    onCancel: () -> Unit
) {
    Column(modifier) {
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            singleLine = true,
            label = { Text("Cari file atau folder") },
            placeholder = { Text("Nama, ekstensi, atau kata kunci") },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    TextButton(onClick = { onQuery("") }) { Text("Hapus") }
                }
            }
        )

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(selected = filter == "all", onClick = { onFilter("all") }, label = { Text("Semua") })
            FilterChip(selected = filter == "folders", onClick = { onFilter("folders") }, label = { Text("Folder") })
            FilterChip(selected = filter == "files", onClick = { onFilter("files") }, label = { Text("File") })
            Spacer(Modifier.weight(1f))
            Text("${items.size} item", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        if (busy) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(progress ?: "Sedang memproses…", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onCancel) { Text("Batal") }
            }
        }

        if (items.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Folder kosong", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Tidak ada item yang cocok dengan filter atau pencarian.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else if (settings.gridView) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(156.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 100.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                gridItems(items, key = { it.key }) { item ->
                    FileItemCard(
                        item = item,
                        selected = item.key in selected,
                        selectionMode = selected.isNotEmpty(),
                        grid = true,
                        compact = settings.compactRows,
                        showFileSizes = settings.showFileSizes,
                        onOpen = { if (selected.isEmpty()) onOpen(item) else onToggle(item) },
                        onMenu = { onMenu(item) },
                        onToggle = { onToggle(item) }
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 100.dp),
                verticalArrangement = Arrangement.spacedBy(if (settings.compactRows) 4.dp else 8.dp)
            ) {
                columnItems(items, key = { it.key }) { item ->
                    FileItemCard(
                        item = item,
                        selected = item.key in selected,
                        selectionMode = selected.isNotEmpty(),
                        grid = false,
                        compact = settings.compactRows,
                        showFileSizes = settings.showFileSizes,
                        onOpen = { if (selected.isEmpty()) onOpen(item) else onToggle(item) },
                        onMenu = { onMenu(item) },
                        onToggle = { onToggle(item) }
                    )
                }
            }
        }
    }
}

@Composable
private fun FileItemCard(
    item: Item,
    selected: Boolean,
    selectionMode: Boolean,
    grid: Boolean,
    compact: Boolean,
    showFileSizes: Boolean,
    onOpen: () -> Unit,
    onMenu: () -> Unit,
    onToggle: () -> Unit
) {
    val icon = when {
        item.isDir -> "📁"
        item.name.substringAfterLast('.', "").lowercase() in setOf("ipsw", "zip", "7z", "rar", "apk", "ipa") -> "📦"
        item.name.substringAfterLast('.', "").lowercase() in setOf("dmg", "apfs", "img", "iso") -> "💽"
        else -> "📄"
    }
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onOpen() },
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .58f)
        )
    ) {
        if (grid) {
            Column(
                Modifier.fillMaxWidth().padding(if (compact) 10.dp else 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(icon, fontSize = 26.sp)
                    Spacer(Modifier.weight(1f))
                    if (selectionMode) {
                        Checkbox(checked = selected, onCheckedChange = { onToggle() })
                    } else {
                        TextButton(onClick = onMenu, contentPadding = PaddingValues(horizontal = 4.dp)) { Text("⋮") }
                    }
                }
                Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    if (item.isDir) "Folder" else if (showFileSizes) humanSize(item.size) else item.name.substringAfterLast('.', "File").uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = if (compact) 7.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(icon, fontSize = if (compact) 22.sp else 26.sp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val detail = when {
                        item.isDir -> "Folder"
                        showFileSizes -> humanSize(item.size)
                        else -> item.name.substringAfterLast('.', "File").uppercase()
                    }
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (item.volumeIndex != null && item.path.isNotBlank()) {
                        Text(item.path, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (selectionMode) {
                    Checkbox(checked = selected, onCheckedChange = { onToggle() })
                } else {
                    TextButton(onClick = onMenu, contentPadding = PaddingValues(horizontal = 4.dp)) { Text("⋮", fontSize = 20.sp) }
                }
            }
        }
    }
}

@Composable
private fun ToolsPage(
    modifier: Modifier,
    onNew: () -> Unit,
    onPaste: () -> Unit,
    onSort: () -> Unit,
    onSelectAll: () -> Unit,
    onMore: () -> Unit,
    onBookmarks: () -> Unit,
    onStorage: () -> Unit,
    onUpdates: () -> Unit,
    onDiagnostics: () -> Unit,
    onRefresh: () -> Unit,
    onClearCache: () -> Unit,
    onCancel: () -> Unit,
    busy: Boolean,
    progress: String?
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { Text("Operasi file", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
        item { ToolAction("Buat folder / file", "Buat item baru di folder aktif", onNew) }
        item { ToolAction("Tempel", "Salin atau pindahkan item dari clipboard internal", onPaste) }
        item { ToolAction("Urutkan", "Atur urutan berdasarkan nama, ukuran, atau jenis", onSort) }
        item { ToolAction("Pilih item", "Pilih semua item yang sedang terlihat", onSelectAll) }
        item { ToolAction("Aksi lainnya", "Cari mendalam, pilih berdasarkan jenis, dan operasi lanjutan", onMore) }
        item { Spacer(Modifier.height(8.dp)); Text("Navigasi dan sistem", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
        item { ToolAction("Penanda folder", "Buka daftar folder yang disimpan", onBookmarks) }
        item { ToolAction("Penyimpanan", "Lihat kapasitas dan ruang kosong perangkat", onStorage) }
        item { ToolAction("Segarkan", "Muat ulang isi folder saat ini", onRefresh) }
        item { ToolAction("Diagnostik", "Baca log startup, crash, dan riwayat penghentian proses", onDiagnostics) }
        item { ToolAction("Periksa pembaruan", "Cek rilis terbaru IPSW Explorer", onUpdates) }
        item { ToolAction("Bersihkan cache kerja", "Hapus file sementara hasil ekstraksi", onClearCache) }
        if (busy) {
            item {
                Card {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Proses berjalan", fontWeight = FontWeight.SemiBold)
                        Text(progress ?: "Sedang memproses…", style = MaterialTheme.typography.bodySmall)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.End)) { Text("Batalkan") }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolAction(title: String, description: String, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .55f))
    ) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("›", fontSize = 24.sp, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun SettingsPage(
    modifier: Modifier,
    settings: ExplorerSettings,
    onChange: (ExplorerSettings) -> Unit,
    onReset: () -> Unit
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SettingsCard(title = "Tema") {
                Text("Mode tampilan", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("system" to "Sistem", "light" to "Terang", "dark" to "Gelap").forEach { (value, label) ->
                        FilterChip(
                            selected = settings.themeMode == value,
                            onClick = { onChange(settings.copy(themeMode = value)) },
                            label = { Text(label) }
                        )
                    }
                }
                SettingsSwitch(
                    title = "Warna dinamis Material You",
                    description = "Ikuti warna wallpaper Android pada perangkat yang mendukung.",
                    checked = settings.dynamicColors,
                    onChecked = { onChange(settings.copy(dynamicColors = it)) }
                )
                Text("Warna aksen", style = MaterialTheme.typography.labelLarge)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AccentChip("blue", "Biru", settings, onChange)
                        AccentChip("purple", "Ungu", settings, onChange)
                        AccentChip("green", "Hijau", settings, onChange)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AccentChip("orange", "Oranye", settings, onChange)
                        AccentChip("pink", "Merah muda", settings, onChange)
                        AccentChip("teal", "Toska", settings, onChange)
                    }
                }
            }
        }
        item {
            SettingsCard(title = "Tampilan file") {
                Text("Susunan item", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !settings.gridView,
                        onClick = { onChange(settings.copy(gridView = false)) },
                        label = { Text("Daftar") }
                    )
                    FilterChip(
                        selected = settings.gridView,
                        onClick = { onChange(settings.copy(gridView = true)) },
                        label = { Text("Grid") }
                    )
                }
                SettingsSwitch(
                    title = "Baris ringkas",
                    description = "Kurangi jarak antaritem agar lebih banyak file terlihat.",
                    checked = settings.compactRows,
                    onChecked = { onChange(settings.copy(compactRows = it)) }
                )
                SettingsSwitch(
                    title = "Tampilkan file tersembunyi",
                    description = "Tampilkan nama yang diawali titik.",
                    checked = settings.showHidden,
                    onChecked = { onChange(settings.copy(showHidden = it)) }
                )
                SettingsSwitch(
                    title = "Tampilkan ukuran file",
                    description = "Tampilkan ukuran file di daftar.",
                    checked = settings.showFileSizes,
                    onChecked = { onChange(settings.copy(showFileSizes = it)) }
                )
            }
        }
        item {
            SettingsCard(title = "Tentang") {
                Text("IPSW Explorer", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("File manager dan pembaca arsip IPSW, ZIP, DMG, serta APFS.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Engine: 7-Zip ARM64 + pembaca DMG/APFS native", style = MaterialTheme.typography.bodySmall)
                Text("UI: Material 3 / Material You", style = MaterialTheme.typography.bodySmall)
            }
        }
        item {
            OutlinedButton(onClick = onReset, modifier = Modifier.fillMaxWidth()) {
                Text("Kembalikan pengaturan default")
            }
        }
    }
}

@Composable
private fun AccentChip(
    value: String,
    label: String,
    settings: ExplorerSettings,
    onChange: (ExplorerSettings) -> Unit
) {
    FilterChip(
        selected = settings.accent == value,
        onClick = { onChange(settings.copy(accent = value, dynamicColors = false)) },
        label = { Text(label) }
    )
}

@Composable
private fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .48f))
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                content()
            }
        )
    }
}

@Composable
private fun SettingsSwitch(
    title: String,
    description: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}

private fun humanSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = listOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var index = -1
    do {
        value /= 1024.0
        index++
    } while (value >= 1024 && index < units.lastIndex)
    return String.format("%.1f %s", value, units[index])
}
