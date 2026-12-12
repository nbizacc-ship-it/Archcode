package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.ProviderConfigEntity
import com.example.data.preferences.MessageStyle
import com.example.data.preferences.NavDockStyle
import com.example.data.preferences.RiceConfig
import com.example.data.preferences.RiceDensity
import com.example.data.preferences.RiceFontOption
import com.example.data.preferences.RicePreset
import com.example.data.preferences.RicePresets
import com.example.data.preferences.RiceWidgetId
import com.example.data.preferences.parseHexColor
import com.example.proxy.ProxyRuntimeState
import com.example.ui.theme.LocalRiceTokens
import com.example.ui.widgets.RiceAnimatedWidget
import com.example.ui.widgets.WidgetTelemetry

@Composable
fun RiceStudioScreen(
    riceConfig: RiceConfig,
    proxyState: ProxyRuntimeState,
    providers: List<ProviderConfigEntity>,
    totalTokens: Int,
    onUpdateRice: ((RiceConfig) -> RiceConfig) -> Unit,
    onApplyPreset: (RicePreset) -> Unit,
    onImportDotfiles: (String) -> Result<Unit>,
    onNotify: (String) -> Unit
) {
    val tokens = LocalRiceTokens.current
    val clipboard = LocalClipboardManager.current
    val shape = RoundedCornerShape(tokens.cornerRadius)

    var showDotfilesDialog by remember { mutableStateOf(false) }
    var showHexDialog by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf("All") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(tokens.background),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(tokens.sectionGap)
    ) {
        // Live Preview Header
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "RICE STUDIO // ~/.config/archcode",
                    fontFamily = tokens.codeFont,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = tokens.accent
                )
                RiceAnimatedWidget(
                    widgetId = RiceWidgetId.fromId(riceConfig.activeWidgetId),
                    telemetry = WidgetTelemetry(
                        proxyState = proxyState,
                        isStreaming = true,
                        activeModel = riceConfig.activeModelId,
                        totalTokens = totalTokens,
                        providers = providers
                    )
                )
            }
        }

        // 12 Preloaded Animated Widgets Gallery
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(tokens.surface)
                    .then(if (tokens.borderWidth > 0.dp) Modifier.border(tokens.borderWidth, tokens.border, shape) else Modifier)
                    .padding(tokens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Animated Widgets (${RiceWidgetId.entries.size} Preloaded)",
                            fontFamily = tokens.uiFont,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = "Claude Crab, Lakeside ASCII, 3D Donut, Asciiquarium, Fireplace + 30 more",
                            fontFamily = tokens.uiFont,
                            fontSize = 11.5.sp,
                            color = tokens.textMuted
                        )
                    }
                    Switch(
                        checked = riceConfig.showWidgetDock,
                        onCheckedChange = { show -> onUpdateRice { it.copy(showWidgetDock = show) } }
                    )
                }

                // Category filter chips for 35 widgets
                val categories = remember {
                    listOf("All") + RiceWidgetId.entries.map { it.category }.distinct()
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    categories.forEach { cat ->
                        val isActive = selectedCategory == cat
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (isActive) tokens.accent.copy(alpha = 0.2f) else tokens.surfaceAlt)
                                .border(1.dp, if (isActive) tokens.accent else tokens.border, RoundedCornerShape(999.dp))
                                .clickable { selectedCategory = cat }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = cat,
                                fontFamily = tokens.codeFont,
                                fontSize = 10.5.sp,
                                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                                color = if (isActive) tokens.accent else tokens.textMuted
                            )
                        }
                    }
                }

                val filteredWidgets = remember(selectedCategory) {
                    if (selectedCategory == "All") RiceWidgetId.entries
                    else RiceWidgetId.entries.filter { it.category == selectedCategory }
                }
                val chunked = filteredWidgets.chunked(2)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    chunked.forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            pair.forEach { widget ->
                                val selected = riceConfig.activeWidgetId == widget.id
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(shape)
                                        .background(if (selected) tokens.accent.copy(alpha = 0.16f) else tokens.surfaceAlt)
                                        .border(
                                            if (selected) 1.5.dp else 1.dp,
                                            if (selected) tokens.accent else tokens.border,
                                            shape
                                        )
                                        .clickable {
                                            onUpdateRice { it.copy(activeWidgetId = widget.id, showWidgetDock = true) }
                                        }
                                        .padding(10.dp)
                                        .testTag("widget_option_${widget.id}"),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = widget.category.uppercase(),
                                            fontFamily = tokens.codeFont,
                                            fontSize = 9.sp,
                                            color = if (selected) tokens.secondaryAccent else tokens.textMuted
                                        )
                                        if (selected) {
                                            Box(
                                                modifier = Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(tokens.statusGreen)
                                            )
                                        }
                                    }
                                    Text(
                                        text = widget.title,
                                        fontFamily = tokens.uiFont,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 12.5.sp,
                                        color = if (selected) tokens.accent else tokens.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = widget.subtitle,
                                        fontFamily = tokens.uiFont,
                                        fontSize = 10.sp,
                                        color = tokens.textMuted,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // Colorschemes + Custom Hex Overrides
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(tokens.surface)
                    .then(if (tokens.borderWidth > 0.dp) Modifier.border(tokens.borderWidth, tokens.border, shape) else Modifier)
                    .padding(tokens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Colorschemes & Custom Tokens",
                        fontFamily = tokens.uiFont,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = tokens.textPrimary
                    )
                    TextButton(onClick = { showHexDialog = true }) {
                        Text("Edit Hex", fontFamily = tokens.codeFont, fontSize = 11.5.sp, color = tokens.accent)
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RicePresets.all.forEach { preset ->
                        val active = riceConfig.presetId == preset.id
                        Column(
                            modifier = Modifier
                                .width(132.dp)
                                .clip(shape)
                                .background(parseHexColor(preset.surfaceHex))
                                .border(
                                    if (active) 2.dp else 1.dp,
                                    if (active) parseHexColor(preset.accentHex) else parseHexColor(preset.borderHex),
                                    shape
                                )
                                .clickable { onApplyPreset(preset) }
                                .padding(10.dp)
                                .testTag("preset_${preset.id}"),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Box(Modifier.size(14.dp).clip(CircleShape).background(parseHexColor(preset.backgroundHex)))
                                Box(Modifier.size(14.dp).clip(CircleShape).background(parseHexColor(preset.accentHex)))
                                Box(Modifier.size(14.dp).clip(CircleShape).background(parseHexColor(preset.secondaryAccentHex)))
                            }
                            Text(
                                text = preset.name,
                                fontFamily = tokens.codeFont,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = parseHexColor(preset.textPrimaryHex),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Typography & Font Scale
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(tokens.surface)
                    .then(if (tokens.borderWidth > 0.dp) Modifier.border(tokens.borderWidth, tokens.border, shape) else Modifier)
                    .padding(tokens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Typography & Font Pairing",
                    fontFamily = tokens.uiFont,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = tokens.textPrimary
                )
                Text("UI Font", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.textMuted)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RiceFontOption.entries.forEach { font ->
                        ChipSelect(
                            label = font.label,
                            selected = riceConfig.uiFontId == font.id,
                            onClick = { onUpdateRice { it.copy(uiFontId = font.id) } }
                        )
                    }
                }
                Text("Code & Terminal Font", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.textMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(RiceFontOption.JETBRAINS_MONO, RiceFontOption.IBM_PLEX_MONO).forEach { font ->
                        ChipSelect(
                            label = font.label,
                            selected = riceConfig.codeFontId == font.id,
                            onClick = { onUpdateRice { it.copy(codeFontId = font.id) } }
                        )
                    }
                }
                Text(
                    text = "Font Scale: ${"%.2f".format(riceConfig.fontScale)}x",
                    fontFamily = tokens.codeFont,
                    fontSize = 11.sp,
                    color = tokens.textMuted
                )
                Slider(
                    value = riceConfig.fontScale,
                    onValueChange = { s -> onUpdateRice { it.copy(fontScale = s) } },
                    valueRange = 0.85f..1.25f
                )
            }
        }

        // Hyprland WM Geometry & Layout Controls
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(tokens.surface)
                    .then(if (tokens.borderWidth > 0.dp) Modifier.border(tokens.borderWidth, tokens.border, shape) else Modifier)
                    .padding(tokens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "WM Geometry (Gaps, Borders, Radii)",
                    fontFamily = tokens.uiFont,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = tokens.textPrimary
                )
                Text(
                    text = "Corner Rounding: ${riceConfig.cornerRadiusDp.toInt()}dp",
                    fontFamily = tokens.codeFont,
                    fontSize = 11.sp,
                    color = tokens.textMuted
                )
                Slider(
                    value = riceConfig.cornerRadiusDp,
                    onValueChange = { r -> onUpdateRice { it.copy(cornerRadiusDp = r) } },
                    valueRange = 0f..20f
                )
                Text(
                    text = "Tile Border Stroke: ${"%.1f".format(riceConfig.borderWidthDp)}dp",
                    fontFamily = tokens.codeFont,
                    fontSize = 11.sp,
                    color = tokens.textMuted
                )
                Slider(
                    value = riceConfig.borderWidthDp,
                    onValueChange = { b -> onUpdateRice { it.copy(borderWidthDp = b) } },
                    valueRange = 0f..2.5f
                )

                Text("Spacing Density", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.textMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RiceDensity.entries.forEach { d ->
                        ChipSelect(
                            label = d.label,
                            selected = riceConfig.densityId == d.id,
                            onClick = { onUpdateRice { it.copy(densityId = d.id) } }
                        )
                    }
                }

                Text("Chat Bubble Style", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.textMuted)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MessageStyle.entries.forEach { m ->
                        ChipSelect(
                            label = m.label,
                            selected = riceConfig.messageStyleId == m.id,
                            onClick = { onUpdateRice { it.copy(messageStyleId = m.id) } }
                        )
                    }
                }

                Text("Bottom Dock Style", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.textMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NavDockStyle.entries.forEach { n ->
                        ChipSelect(
                            label = n.label,
                            selected = riceConfig.navStyleId == n.id,
                            onClick = { onUpdateRice { it.copy(navStyleId = n.id) } }
                        )
                    }
                }
            }
        }

        // Waybar Modules + Dotfiles JSON
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(tokens.surface)
                    .then(if (tokens.borderWidth > 0.dp) Modifier.border(tokens.borderWidth, tokens.border, shape) else Modifier)
                    .padding(tokens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Waybar Modules & Dotfiles",
                    fontFamily = tokens.uiFont,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = tokens.textPrimary
                )
                WaybarToggleRow("Show Ping Latency (ms)", riceConfig.showWaybarPing) { v ->
                    onUpdateRice { it.copy(showWaybarPing = v) }
                }
                WaybarToggleRow("Show Active Model Pill", riceConfig.showWaybarModel) { v ->
                    onUpdateRice { it.copy(showWaybarModel = v) }
                }
                WaybarToggleRow("Show Token Counter", riceConfig.showWaybarTokens) { v ->
                    onUpdateRice { it.copy(showWaybarTokens = v) }
                }
                WaybarToggleRow("Show Git Branch Badge", riceConfig.showWaybarBranch) { v ->
                    onUpdateRice { it.copy(showWaybarBranch = v) }
                }

                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(riceConfig.toDotfilesJson()))
                            onNotify("Copied Rice dotfiles JSON")
                        },
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = shape
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export JSON", fontFamily = tokens.codeFont, fontSize = 11.5.sp)
                    }
                    Button(
                        onClick = { showDotfilesDialog = true },
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = shape
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import JSON", fontFamily = tokens.codeFont, fontSize = 11.5.sp)
                    }
                }
            }
        }
    }

    if (showHexDialog) {
        CustomHexDialog(
            riceConfig = riceConfig,
            onDismiss = { showHexDialog = false },
            onApply = { bg, surface, accent, secondary, border ->
                onUpdateRice {
                    it.copy(
                        presetId = "custom",
                        backgroundHex = RiceConfig.sanitizeHex(bg, it.backgroundHex),
                        surfaceHex = RiceConfig.sanitizeHex(surface, it.surfaceHex),
                        accentHex = RiceConfig.sanitizeHex(accent, it.accentHex),
                        secondaryAccentHex = RiceConfig.sanitizeHex(secondary, it.secondaryAccentHex),
                        borderHex = RiceConfig.sanitizeHex(border, it.borderHex)
                    )
                }
                showHexDialog = false
            }
        )
    }

    if (showDotfilesDialog) {
        var jsonDraft by remember { mutableStateOf(riceConfig.toDotfilesJson()) }
        var importErr by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showDotfilesDialog = false },
            containerColor = tokens.surface,
            title = { Text("archcode-rice.json", fontFamily = tokens.codeFont, color = tokens.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = jsonDraft,
                        onValueChange = { jsonDraft = it },
                        minLines = 6,
                        maxLines = 12,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (importErr != null) {
                        Text(importErr!!, fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.statusRed)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    onImportDotfiles(jsonDraft)
                        .onSuccess {
                            showDotfilesDialog = false
                            onNotify("Dotfiles applied")
                        }
                        .onFailure { err ->
                            importErr = err.message ?: "Invalid JSON"
                        }
                }) { Text("Apply") }
            },
            dismissButton = {
                TextButton(onClick = { showDotfilesDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ChipSelect(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val tokens = LocalRiceTokens.current
    val shape = RoundedCornerShape(tokens.cornerRadius)
    Text(
        text = label,
        fontFamily = tokens.codeFont,
        fontSize = 11.sp,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        color = if (selected) tokens.background else tokens.textPrimary,
        modifier = Modifier
            .clip(shape)
            .background(if (selected) tokens.accent else tokens.surfaceAlt)
            .border(1.dp, if (selected) tokens.accent else tokens.border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp)
    )
}

@Composable
private fun WaybarToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val tokens = LocalRiceTokens.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontFamily = tokens.uiFont, fontSize = 13.sp, color = tokens.textPrimary)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun CustomHexDialog(
    riceConfig: RiceConfig,
    onDismiss: () -> Unit,
    onApply: (String, String, String, String, String) -> Unit
) {
    val tokens = LocalRiceTokens.current
    var bg by remember { mutableStateOf(riceConfig.backgroundHex) }
    var surface by remember { mutableStateOf(riceConfig.surfaceHex) }
    var accent by remember { mutableStateOf(riceConfig.accentHex) }
    var secondary by remember { mutableStateOf(riceConfig.secondaryAccentHex) }
    var border by remember { mutableStateOf(riceConfig.borderHex) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.surface,
        title = { Text("Custom Hex Palette", fontFamily = tokens.uiFont, color = tokens.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(bg, { bg = it }, label = { Text("Background #RRGGBB") }, singleLine = true)
                OutlinedTextField(surface, { surface = it }, label = { Text("Surface #RRGGBB") }, singleLine = true)
                OutlinedTextField(accent, { accent = it }, label = { Text("Accent #RRGGBB") }, singleLine = true)
                OutlinedTextField(secondary, { secondary = it }, label = { Text("Secondary #RRGGBB") }, singleLine = true)
                OutlinedTextField(border, { border = it }, label = { Text("Border #RRGGBB") }, singleLine = true)
            }
        },
        confirmButton = {
            Button(onClick = { onApply(bg, surface, accent, secondary, border) }) { Text("Apply") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
