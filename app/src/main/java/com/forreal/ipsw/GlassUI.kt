package com.forreal.ipsw

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Startup-safe glass UI.
 *
 * Keep the translucent layered appearance, but avoid per-frame GPU blur/lens
 * effects during first composition. Those effects can fail on device-specific
 * hardware renderers even when the APK builds successfully.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun IPSWExplorerGlassScreen(
    title: String,
    path: String,
    query: String,
    items: List<Item>,
    selected: Set<String>,
    busy: Boolean,
    progress: String?,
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
    onCancel: () -> Unit
) {
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val bg = if (dark) Color(0xFF080B12) else Color(0xFFF1F4FA)
    val main = if (dark) Color(0xFFF5F7FF) else Color(0xFF152033)
    val sub = if (dark) Color(0xFFAAB4C7) else Color(0xFF68758A)
    val accent = Color(0xFF62A8FF)
    val surface = if (dark) Color(0xCC182235) else Color(0xDDFBFCFF)
    val stroke = if (dark) Color.White.copy(alpha = .13f) else Color.White.copy(alpha = .88f)

    Box(
        Modifier.fillMaxSize().background(
            Brush.linearGradient(
                if (dark) listOf(Color(0xFF101B31), bg, Color(0xFF171326))
                else listOf(Color(0xFFDCEBFF), bg, Color(0xFFF8E9F3))
            )
        )
    ) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Box(Modifier.fillMaxSize()) {
                    Box(
                        Modifier.align(Alignment.TopStart).size(260.dp).offset((-105).dp, 70.dp)
                            .clip(CircleShape)
                            .background(Brush.radialGradient(listOf(Color(0xFF58A6FF).copy(alpha = .22f), Color.Transparent)))
                    )
                    Box(
                        Modifier.align(Alignment.BottomEnd).size(280.dp).offset(120.dp, 40.dp)
                            .clip(CircleShape)
                            .background(Brush.radialGradient(listOf(Color(0xFFB47BFF).copy(alpha = .18f), Color.Transparent)))
                    )
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 158.dp, bottom = 112.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (items.isEmpty() && !busy) {
                        item {
                            Column(
                                Modifier.fillMaxWidth().padding(top = 54.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                BasicText("⌕", style = TextStyle(color = sub, fontSize = 42.sp))
                                Spacer(Modifier.height(8.dp))
                                BasicText(
                                    if (query.isEmpty()) "Folder ini kosong" else "Tidak ada hasil",
                                    style = TextStyle(color = main, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                                )
                                BasicText(
                                    "Coba buka folder lain atau ubah pencarian",
                                    style = TextStyle(color = sub, fontSize = 13.sp)
                                )
                            }
                        }
                    }
                    items(items, key = { it.key }) { item ->
                        val chosen = item.key in selected
                        val ext = item.name.substringAfterLast('.', "").lowercase()
                        val glyph = when {
                            item.isDir -> "▰"
                            ext in setOf("png", "jpg", "jpeg", "gif", "webp", "heic", "bmp", "icns") -> "▧"
                            ext in setOf("mp4", "mov", "m4v", "mkv", "webm") -> "▶"
                            ext in setOf("zip", "ipsw", "dmg", "7z", "rar", "iso") -> "◇"
                            ext in setOf("plist", "json", "xml", "txt", "pdf") -> "≡"
                            else -> "▤"
                        }
                        Row(
                            Modifier.fillMaxWidth()
                                .shadow(7.dp, RoundedCornerShape(22.dp))
                                .background(
                                    if (chosen) accent.copy(alpha = if (dark) .23f else .17f) else surface,
                                    RoundedCornerShape(22.dp)
                                )
                                .border(1.dp, stroke, RoundedCornerShape(22.dp))
                                .combinedClickable(
                                    enabled = !busy,
                                    onClick = { if (selected.isEmpty()) onOpen(item) else onToggle(item) },
                                    onLongClick = { onToggle(item) }
                                )
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier.size(42.dp).clip(RoundedCornerShape(14.dp))
                                    .background(if (dark) Color.White.copy(alpha = .09f) else Color(0xFFDFEAFC)),
                                contentAlignment = Alignment.Center
                            ) {
                                BasicText(glyph, style = TextStyle(color = accent, fontSize = 23.sp, fontWeight = FontWeight.Bold))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                BasicText(
                                    item.name,
                                    style = TextStyle(color = main, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                BasicText(
                                    if (item.isDir) "Folder" else humanSize(item.size),
                                    style = TextStyle(color = sub, fontSize = 11.sp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (item.volumeIndex != null && item.path.isNotBlank()) {
                                    BasicText(
                                        item.path,
                                        style = TextStyle(color = sub.copy(alpha = .78f), fontSize = 10.sp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (selected.isNotEmpty()) {
                                GlassCheck(chosen, accent, dark) { onToggle(item) }
                            } else {
                                GlassMiniAction("···", main, surface, stroke, onClick = { onMenu(item) })
                            }
                        }
                    }
                }
            }
        }

        GlassHeader(
            title = title, path = path, query = query, main = main, sub = sub,
            surface = surface, stroke = stroke,
            onQuery = onQuery, onBack = onBack, onPath = onPath
        )
        GlassDock(
            accent = accent, main = main, sub = sub, surface = surface, stroke = stroke,
            selectedCount = selected.size, onNew = onNew, onPaste = onPaste,
            onSort = onSort, onSelectAll = onSelectAll, onMore = onMore
        )
        if (busy) {
            Row(
                Modifier.align(Alignment.Center).padding(18.dp)
                    .shadow(12.dp, RoundedCornerShape(20.dp))
                    .background(surface, RoundedCornerShape(20.dp))
                    .border(1.dp, stroke, RoundedCornerShape(20.dp))
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicText("◌", style = TextStyle(color = accent, fontSize = 20.sp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f, fill = false)) {
                    BasicText("Memproses", style = TextStyle(color = main, fontSize = 14.sp, fontWeight = FontWeight.SemiBold))
                    BasicText(progress ?: "Sedang membaca file…", style = TextStyle(color = sub, fontSize = 11.sp))
                }
                Spacer(Modifier.width(12.dp))
                BasicText(
                    "Batal",
                    Modifier.clip(CircleShape).background(accent.copy(alpha = .16f))
                        .combinedClickable(onClick = onCancel, onLongClick = onCancel)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    style = TextStyle(color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GlassHeader(
    title: String,
    path: String,
    query: String,
    main: Color,
    sub: Color,
    surface: Color,
    stroke: Color,
    onQuery: (String) -> Unit,
    onBack: () -> Unit,
    onPath: () -> Unit
) {
    Column(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)
            .shadow(12.dp, RoundedCornerShape(28.dp))
            .background(surface, RoundedCornerShape(28.dp))
            .border(1.dp, stroke, RoundedCornerShape(28.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlassMiniAction("‹", main, surface, stroke, onBack, 40)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                BasicText(title, style = TextStyle(color = main, fontSize = 21.sp, fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicText(
                    path.ifBlank { "Penyimpanan perangkat" },
                    Modifier.combinedClickable(onClick = onPath, onLongClick = onPath),
                    style = TextStyle(color = sub, fontSize = 10.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.height(9.dp))
        Row(
            Modifier.fillMaxWidth().clip(CircleShape)
                .background(if (surface == Color.Transparent) surface else surface.copy(alpha = .72f), CircleShape)
                .border(1.dp, stroke, CircleShape)
                .padding(horizontal = 13.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicText("⌕", style = TextStyle(color = sub, fontSize = 19.sp))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    BasicText("Cari file, folder, atau ekstensi…", style = TextStyle(color = sub.copy(alpha = .8f), fontSize = 13.sp))
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQuery,
                    singleLine = true,
                    textStyle = TextStyle(color = main, fontSize = 13.sp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (query.isNotEmpty()) {
                BasicText(
                    "×",
                    Modifier.combinedClickable(onClick = { onQuery("") }, onLongClick = { onQuery("") }),
                    style = TextStyle(color = sub, fontSize = 18.sp)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BoxScope.GlassDock(
    accent: Color,
    main: Color,
    sub: Color,
    surface: Color,
    stroke: Color,
    selectedCount: Int,
    onNew: () -> Unit,
    onPaste: () -> Unit,
    onSort: () -> Unit,
    onSelectAll: () -> Unit,
    onMore: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 9.dp)
            .align(Alignment.BottomCenter)
            .shadow(12.dp, RoundedCornerShape(28.dp))
            .background(surface, RoundedCornerShape(28.dp))
            .border(1.dp, stroke, RoundedCornerShape(28.dp))
            .padding(horizontal = 5.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DockAction("＋", "Baru", main, sub, onNew)
        DockAction("⇩", "Tempel", main, sub, onPaste)
        DockAction("↕", "Urut", main, sub, onSort)
        DockAction(if (selectedCount > 0) "✓" else "☷", if (selectedCount > 0) "$selectedCount" else "Pilih", main, sub, onSelectAll)
        DockAction("•••", "Lainnya", accent, sub, onMore)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RowScope.DockAction(icon: String, label: String, color: Color, sub: Color, onClick: () -> Unit) {
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(20.dp))
            .combinedClickable(onClick = onClick, onLongClick = onClick)
            .padding(vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        BasicText(icon, style = TextStyle(color = color, fontSize = 19.sp, fontWeight = FontWeight.SemiBold))
        BasicText(label, style = TextStyle(color = sub, fontSize = 10.sp, fontWeight = FontWeight.Medium), maxLines = 1)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GlassMiniAction(
    label: String,
    color: Color,
    surface: Color,
    stroke: Color,
    onClick: () -> Unit,
    size: Int = 34
) {
    Box(
        Modifier.size(size.dp).clip(CircleShape)
            .background(surface.copy(alpha = .82f))
            .border(1.dp, stroke, CircleShape)
            .combinedClickable(onClick = onClick, onLongClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        BasicText(label, style = TextStyle(color = color, fontSize = 18.sp, fontWeight = FontWeight.Bold))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GlassCheck(checked: Boolean, accent: Color, dark: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(32.dp).clip(CircleShape)
            .background(if (checked) accent else if (dark) Color.White.copy(alpha = .10f) else Color.White.copy(alpha = .7f))
            .combinedClickable(onClick = onClick, onLongClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (checked) BasicText("✓", style = TextStyle(color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold))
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
