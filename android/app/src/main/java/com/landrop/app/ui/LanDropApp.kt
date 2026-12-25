package com.landrop.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.landrop.app.model.ActiveTransferItem
import com.landrop.app.model.ClipboardMessage
import com.landrop.app.model.IncomingOffer
import com.landrop.app.model.PairedServer
import com.landrop.app.model.TransferDirection
import com.landrop.app.model.TransferHistoryItem
import com.landrop.app.model.TransferStatus
import com.landrop.app.model.formatByteSize
import com.landrop.app.ui.theme.LanDropTheme
import com.landrop.app.ui.theme.LocalLanDropColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class StreamFilter(val label: String) {
    ALL("全部"),
    FILE("文件"),
    TEXT("文本")
}

private sealed class StreamEntry(val entryKey: String, val timestamp: Long) {
    data class LiveFile(val item: ActiveTransferItem) : StreamEntry("live:${item.key}", item.timestamp)
    data class HistoryFile(val item: TransferHistoryItem) : StreamEntry("hist:${item.id}", item.timestamp)
    data class TextMsg(val item: ClipboardMessage) : StreamEntry("msg:${item.id}", item.timestamp)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanDropApp(viewModel: LanDropViewModel) {
    val state by viewModel.uiState.collectAsState()

    LanDropTheme(darkTheme = state.isDarkTheme) {
        val colors = LocalLanDropColors.current
        val snackbarHostState = remember { SnackbarHostState() }
        val context = LocalContext.current

        var showScanner by remember { mutableStateOf(false) }
        var showSettings by remember { mutableStateOf(false) }
        var browseHistoryOffline by remember { mutableStateOf(false) }
        var filter by remember { mutableStateOf(StreamFilter.ALL) }

        val cameraPermissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                viewModel.clearScanFeedback()
                showScanner = true
            }
        }

        val photoPickerLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.PickMultipleVisualMedia()
        ) { uris ->
            if (uris.isNotEmpty()) {
                viewModel.sendFiles(uris)
            }
        }

        val filePickerLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenMultipleDocuments()
        ) { uris ->
            if (uris.isNotEmpty()) {
                viewModel.sendFiles(uris)
            }
        }

        val folderPickerLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocumentTree()
        ) { uri ->
            if (uri != null) {
                viewModel.setSaveDirectoryTreeUri(uri)
            }
        }

        LaunchedEffect(state.statusBanner) {
            val msg = state.statusBanner
            if (!msg.isNullOrBlank()) {
                snackbarHostState.showSnackbar(msg)
                viewModel.clearBanner()
            }
        }

        fun launchQrScan() {
            val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
            if (hasPerm) {
                viewModel.clearScanFeedback()
                showScanner = true
            } else {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }

        if (showScanner) {
            QrScanFullScreen(
                isPairing = state.isPairing,
                feedback = state.scanFeedback,
                onClose = { showScanner = false },
                onScanned = { raw ->
                    viewModel.pairFromQrText(
                        rawText = raw,
                        onSuccess = { showScanner = false }
                    )
                }
            )
            return@LanDropTheme
        }

        if (showSettings) {
            SettingsFullScreen(
                state = state,
                onBack = { showSettings = false },
                onUpdateDeviceName = { viewModel.updateDeviceName(it) },
                onToggleAutoAccept = { viewModel.setAutoAccept(it) },
                onToggleTheme = { viewModel.toggleTheme() },
                onChooseSaveFolder = { folderPickerLauncher.launch(null) },
                onResetSaveFolder = { viewModel.setSaveDirectoryTreeUri(null) },
                onConnectServer = {
                    viewModel.connectToServer(it)
                    showSettings = false
                },
                onRemoveServer = { viewModel.removePairedServer(it) },
                onClearHistory = { viewModel.clearHistory() },
                onClearMessages = { viewModel.clearMessages() }
            )
            return@LanDropTheme
        }

        val isConnected = state.connectionState == ConnectionState.CONNECTED
        val showStream = isConnected || browseHistoryOffline

        Scaffold(
            containerColor = colors.canvas,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                Surface(
                    color = colors.surface,
                    shadowElevation = 0.dp
                ) {
                    Column {
                        TopAppBar(
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = colors.surface,
                                titleContentColor = colors.textPrimary
                            ),
                            title = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(colors.accent),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.SwapHoriz,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(9.dp))
                                    Column {
                                        Text(
                                            text = if (isConnected) {
                                                state.activeServer?.serverDeviceName ?: "LanDrop"
                                            } else {
                                                "LanDrop 快传"
                                            },
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 16.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Box(
                                                modifier = Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        when (state.connectionState) {
                                                            ConnectionState.CONNECTED -> colors.success
                                                            ConnectionState.CONNECTING -> colors.warning
                                                            ConnectionState.DISCONNECTED -> colors.textMuted
                                                        }
                                                    )
                                            )
                                            Spacer(Modifier.width(5.dp))
                                            Text(
                                                text = when (state.connectionState) {
                                                    ConnectionState.CONNECTED -> state.activeServer?.host ?: "局域网已连接"
                                                    ConnectionState.CONNECTING -> "正在连接电脑..."
                                                    ConnectionState.DISCONNECTED -> "等待扫码连接"
                                                },
                                                fontSize = 11.sp,
                                                color = colors.textMuted
                                            )
                                        }
                                    }
                                }
                            },
                            actions = {
                                IconButton(onClick = { launchQrScan() }) {
                                    Icon(
                                        imageVector = Icons.Default.QrCodeScanner,
                                        contentDescription = "扫码连接",
                                        tint = colors.accent
                                    )
                                }
                                IconButton(onClick = { viewModel.toggleTheme() }) {
                                    Icon(
                                        imageVector = if (state.isDarkTheme) Icons.Default.LightMode else Icons.Default.DarkMode,
                                        contentDescription = "切换主题",
                                        tint = colors.textSecondary
                                    )
                                }
                                IconButton(onClick = { showSettings = true }) {
                                    Icon(
                                        imageVector = Icons.Default.Settings,
                                        contentDescription = "设置",
                                        tint = colors.textSecondary
                                    )
                                }
                            }
                        )
                        HorizontalDivider(color = colors.hairline, thickness = 1.dp)
                    }
                }
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .imePadding()
            ) {
                // Pending incoming file offers pinned cleanly at top
                state.incomingOffers.forEach { offer ->
                    IncomingOfferBanner(
                        offer = offer,
                        onAccept = { viewModel.respondIncomingOffer(offer, true) },
                        onDecline = { viewModel.respondIncomingOffer(offer, false) }
                    )
                }

                if (!showStream) {
                    PairingWelcomeView(
                        state = state,
                        onScanQr = { launchQrScan() },
                        onManualPair = { raw -> viewModel.pairFromQrText(raw) },
                        onConnectServer = { viewModel.connectToServer(it) },
                        onBrowseHistory = { browseHistoryOffline = true }
                    )
                } else {
                    UnifiedStreamView(
                        state = state,
                        filter = filter,
                        onFilterChange = { filter = it },
                        onDisconnect = {
                            viewModel.disconnect(clearActive = false)
                            browseHistoryOffline = false
                        },
                        onBackToPair = { browseHistoryOffline = false },
                        onPickPhotos = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                            )
                        },
                        onPickFiles = { filePickerLauncher.launch(arrayOf("*/*")) },
                        onSendClipboard = { viewModel.sendPhoneClipboardNow() },
                        onSendText = { viewModel.sendClipboardText(it) },
                        onCopyText = { viewModel.copyToPhoneClipboard(it) },
                        onOpenFile = { uriStr, mime -> openSavedFile(context, uriStr, mime) }
                    )
                }
            }
        }
    }
}

@Composable
private fun PairingWelcomeView(
    state: LanDropUiState,
    onScanQr: () -> Unit,
    onManualPair: (String) -> Unit,
    onConnectServer: (PairedServer) -> Unit,
    onBrowseHistory: () -> Unit
) {
    val colors = LocalLanDropColors.current
    var showManual by remember { mutableStateOf(false) }
    var manualCode by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = colors.surface),
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, colors.hairline)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(60.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(colors.accentSoft),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.QrCodeScanner,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(30.dp)
                        )
                    }

                    Text(
                        text = "扫一扫连接电脑",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "确保手机与电脑连接在同一 Wi-Fi，扫描电脑端二维码即可双向高速传文件、照片和剪贴板。",
                        fontSize = 13.sp,
                        color = colors.textSecondary,
                        lineHeight = 19.sp
                    )

                    Spacer(Modifier.height(4.dp))

                    Button(
                        onClick = onScanQr,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent)
                    ) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("扫描电脑端二维码", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { showManual = !showManual },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, colors.hairline)
                        ) {
                            Text("粘贴配对码", color = colors.textPrimary)
                        }
                        if (state.history.isNotEmpty() || state.messages.isNotEmpty()) {
                            OutlinedButton(
                                onClick = onBrowseHistory,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, colors.hairline)
                            ) {
                                Text("历史记录", color = colors.textPrimary)
                            }
                        }
                    }

                    if (showManual) {
                        OutlinedTextField(
                            value = manualCode,
                            onValueChange = { manualCode = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("粘贴电脑端复制的配对码") },
                            maxLines = 4,
                            shape = RoundedCornerShape(12.dp)
                        )
                        Button(
                            onClick = {
                                onManualPair(manualCode)
                                manualCode = ""
                                showManual = false
                            },
                            enabled = manualCode.isNotBlank() && !state.isPairing,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(if (state.isPairing) "正在连接..." else "确认配对")
                        }
                    }
                }
            }
        }

        if (state.pairedServers.isNotEmpty()) {
            item {
                Text(
                    text = "最近连接过的电脑",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textMuted,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
            items(state.pairedServers, key = { it.serverDeviceId.ifBlank { "${it.host}:${it.port}" } }) { server ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = colors.surface),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, colors.hairline)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = server.serverDeviceName,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                            Text(
                                text = "${server.host}:${server.port}",
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                color = colors.textMuted
                            )
                        }
                        FilledTonalButton(
                            onClick = { onConnectServer(server) },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("重连")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IncomingOfferBanner(
    offer: IncomingOffer,
    onAccept: () -> Unit,
    onDecline: () -> Unit
) {
    val colors = LocalLanDropColors.current
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.5.dp, colors.warning)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "「${offer.senderName}」发来 ${offer.files.size} 个文件（${formatByteSize(offer.totalSize)}）",
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                fontSize = 14.sp
            )
            val preview = offer.files.take(3).joinToString("、") { it.name }
            Text(
                text = preview + if (offer.files.size > 3) " 等" else "",
                fontSize = 12.5.sp,
                color = colors.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onAccept,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.success, contentColor = Color.White),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("接收")
                }
                OutlinedButton(
                    onClick = onDecline,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.hairline),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("拒绝", color = colors.danger)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.UnifiedStreamView(
    state: LanDropUiState,
    filter: StreamFilter,
    onFilterChange: (StreamFilter) -> Unit,
    onDisconnect: () -> Unit,
    onBackToPair: () -> Unit,
    onPickPhotos: () -> Unit,
    onPickFiles: () -> Unit,
    onSendClipboard: () -> Unit,
    onSendText: (String) -> Unit,
    onCopyText: (String) -> Unit,
    onOpenFile: (String, String) -> Unit
) {
    val colors = LocalLanDropColors.current
    val isConnected = state.connectionState == ConnectionState.CONNECTED
    var textInput by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    val entries = remember(state.activeTransfers, state.history, state.messages, filter) {
        val list = mutableListOf<StreamEntry>()
        val activeKeys = state.activeTransfers.map { it.key }.toSet()
        if (filter == StreamFilter.ALL || filter == StreamFilter.FILE) {
            state.activeTransfers.forEach { list.add(StreamEntry.LiveFile(it)) }
            state.history
                .filterNot { "${it.transferId}:${it.fileId}" in activeKeys }
                .forEach { list.add(StreamEntry.HistoryFile(it)) }
        }
        if (filter == StreamFilter.ALL || filter == StreamFilter.TEXT) {
            state.messages.forEach { list.add(StreamEntry.TextMsg(it)) }
        }
        list.sortedBy { it.timestamp }
    }

    LaunchedEffect(entries.size) {
        if (entries.isNotEmpty()) {
            listState.animateScrollToItem(entries.lastIndex)
        }
    }

    // Filter + Quick Disconnect bar
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surfaceMuted)
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            StreamFilter.entries.forEach { tab ->
                val selected = tab == filter
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (selected) colors.surface else Color.Transparent)
                        .clickable { onFilterChange(tab) }
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = tab.label,
                        fontSize = 12.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) colors.textPrimary else colors.textMuted
                    )
                }
            }
        }

        TextButton(
            onClick = if (isConnected) onDisconnect else onBackToPair,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Text(
                text = if (isConnected) "断开连接" else "返回扫码",
                fontSize = 12.5.sp,
                color = colors.textMuted
            )
        }
    }
    HorizontalDivider(color = colors.hairline, thickness = 1.dp)

    // Conversation Stream
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f)
    ) {
        if (entries.isEmpty()) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(colors.accentSoft),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.SwapHoriz,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(26.dp)
                    )
                }
                Text(
                    text = "已就绪，随时收发",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    color = colors.textPrimary
                )
                Text(
                    text = "点击下方「照片/视频」「文件」或「剪贴板」即可极速发往电脑",
                    fontSize = 13.sp,
                    color = colors.textMuted
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(entries, key = { it.entryKey }) { entry ->
                    when (entry) {
                        is StreamEntry.TextMsg -> TextBubbleRow(
                            msg = entry.item,
                            onCopy = { onCopyText(entry.item.text) }
                        )

                        is StreamEntry.LiveFile -> LiveFileBubbleRow(entry.item)

                        is StreamEntry.HistoryFile -> HistoryFileBubbleRow(
                            item = entry.item,
                            onCopyHash = { onCopyText(entry.item.sha256) },
                            onOpen = { onOpenFile(entry.item.savedUri, entry.item.mimeType) }
                        )
                    }
                }
            }
        }
    }

    // Grounded Bottom Action + Composer Dock
    Surface(
        color = colors.surface,
        shadowElevation = 4.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // 1-Tap Quick Actions Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                QuickActionChip(
                    icon = Icons.Default.PhotoLibrary,
                    label = "照片/视频",
                    enabled = isConnected,
                    onClick = onPickPhotos,
                    modifier = Modifier.weight(1f)
                )
                QuickActionChip(
                    icon = Icons.Default.AttachFile,
                    label = "文件",
                    enabled = isConnected,
                    onClick = onPickFiles,
                    modifier = Modifier.weight(1f)
                )
                QuickActionChip(
                    icon = Icons.Default.ContentPaste,
                    label = "发剪贴板",
                    enabled = isConnected,
                    onClick = onSendClipboard,
                    modifier = Modifier.weight(1f)
                )
            }

            // Inline Text Composer
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = textInput,
                    onValueChange = { textInput = it },
                    modifier = Modifier.weight(1f),
                    placeholder = {
                        Text(
                            text = if (isConnected) "输入文本或链接发往电脑..." else "请先连接电脑端",
                            fontSize = 13.5.sp
                        )
                    },
                    maxLines = 4,
                    enabled = isConnected,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = colors.surfaceMuted,
                        unfocusedContainerColor = colors.surfaceMuted,
                        focusedBorderColor = colors.accent,
                        unfocusedBorderColor = Color.Transparent
                    )
                )
                IconButton(
                    onClick = {
                        onSendText(textInput)
                        textInput = ""
                    },
                    enabled = isConnected && textInput.isNotBlank(),
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (isConnected && textInput.isNotBlank()) colors.accent else colors.surfaceMuted
                        )
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "发送",
                        tint = if (isConnected && textInput.isNotBlank()) Color.White else colors.textMuted,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickActionChip(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalLanDropColors.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(11.dp))
            .background(if (enabled) colors.surfaceMuted else colors.surfaceMuted.copy(alpha = 0.5f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) colors.accent else colors.textMuted,
            modifier = Modifier.size(17.dp)
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) colors.textPrimary else colors.textMuted,
            maxLines = 1
        )
    }
}

@Composable
private fun TextBubbleRow(msg: ClipboardMessage, onCopy: () -> Unit) {
    val colors = LocalLanDropColors.current
    val isOut = msg.isOutgoing

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isOut) Alignment.End else Alignment.Start
    ) {
        Text(
            text = "${if (isOut) "本机" else msg.senderName.ifBlank { "电脑" }} · ${formatShortTime(msg.timestamp)}",
            fontSize = 11.sp,
            color = colors.textMuted,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
        )
        Card(
            modifier = Modifier.widthIn(min = 120.dp, max = 300.dp),
            colors = CardDefaults.cardColors(containerColor = if (isOut) colors.bubbleOut else colors.bubbleIn),
            shape = RoundedCornerShape(
                topStart = if (isOut) 16.dp else 4.dp,
                topEnd = if (isOut) 4.dp else 16.dp,
                bottomStart = 16.dp,
                bottomEnd = 16.dp
            ),
            border = BorderStroke(1.dp, colors.hairline)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = msg.text,
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (isOut) colors.accentSoft else colors.surfaceMuted)
                            .clickable(onClick = onCopy)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "复制",
                            tint = if (isOut) colors.accentInk else colors.textSecondary,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "复制",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isOut) colors.accentInk else colors.textSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveFileBubbleRow(item: ActiveTransferItem) {
    val colors = LocalLanDropColors.current
    val isOut = item.direction == TransferDirection.PHONE_TO_PC
    val statusText = when (item.status) {
        TransferStatus.WAITING_CONFIRM -> "等待电脑确认..."
        TransferStatus.TRANSFERRING -> "${(item.progress * 100).toInt()}% · ${formatByteSize(item.speedBps)}/s"
        else -> item.status.wire
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isOut) Alignment.End else Alignment.Start
    ) {
        Text(
            text = "${if (isOut) "发送到电脑" else "来自电脑"} · ${formatShortTime(item.timestamp)}",
            fontSize = 11.sp,
            color = colors.textMuted,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
        )
        Card(
            modifier = Modifier.widthIn(min = 240.dp, max = 300.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surface),
            shape = RoundedCornerShape(
                topStart = if (isOut) 16.dp else 4.dp,
                topEnd = if (isOut) 4.dp else 16.dp,
                bottomStart = 16.dp,
                bottomEnd = 16.dp
            ),
            border = BorderStroke(1.dp, colors.hairline)
        ) {
            Column(
                modifier = Modifier.padding(13.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FileHeaderRow(
                    fileName = item.fileName,
                    subtitle = "${formatByteSize(item.bytesTransferred)} / ${formatByteSize(item.totalBytes)}"
                )
                LinearProgressIndicator(
                    progress = { item.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = colors.accent,
                    trackColor = colors.surfaceMuted
                )
                Text(text = statusText, fontSize = 11.5.sp, color = colors.accentInk, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun HistoryFileBubbleRow(
    item: TransferHistoryItem,
    onCopyHash: () -> Unit,
    onOpen: () -> Unit
) {
    val colors = LocalLanDropColors.current
    val isOut = item.direction == TransferDirection.PHONE_TO_PC
    val isOk = item.status == TransferStatus.COMPLETED

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isOut) Alignment.End else Alignment.Start
    ) {
        Text(
            text = "${if (isOut) "已发至 ${item.peerName}" else "来自 ${item.peerName}"} · ${formatShortTime(item.timestamp)}",
            fontSize = 11.sp,
            color = colors.textMuted,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
        )
        Card(
            modifier = Modifier.widthIn(min = 240.dp, max = 300.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surface),
            shape = RoundedCornerShape(
                topStart = if (isOut) 16.dp else 4.dp,
                topEnd = if (isOut) 4.dp else 16.dp,
                bottomStart = 16.dp,
                bottomEnd = 16.dp
            ),
            border = BorderStroke(1.dp, colors.hairline)
        ) {
            Column(
                modifier = Modifier.padding(13.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FileHeaderRow(
                    fileName = item.fileName,
                    subtitle = formatByteSize(item.size)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isOk) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(colors.successSoft)
                                .clickable(enabled = item.sha256.isNotBlank(), onClick = onCopyHash)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = colors.success,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (item.verified) "SHA-256 已校验" else "已完成",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.success
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(colors.dangerSoft)
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = item.error.ifBlank { "失败" },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.danger,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (isOk && item.savedUri.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.surfaceMuted)
                                .clickable(onClick = onOpen)
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "打开",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FileHeaderRow(fileName: String, subtitle: String) {
    val colors = LocalLanDropColors.current
    val ext = fileName.substringAfterLast('.', "").uppercase().take(3).ifBlank { "FILE" }
    val (badgeBg, badgeFg) = when (ext) {
        "JPG", "JPE", "PNG", "GIF", "WEB", "HEI" -> colors.successSoft to colors.success
        "MP4", "MOV", "MKV", "AVI" -> Color(0x22D97706) to colors.warning
        else -> colors.accentSoft to colors.accentInk
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(badgeBg),
            contentAlignment = Alignment.Center
        ) {
            Text(text = ext, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = badgeFg)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = fileName,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.5.sp,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = colors.textMuted
            )
        }
    }
}

@Composable
private fun QrScanFullScreen(
    isPairing: Boolean,
    feedback: String?,
    onClose: () -> Unit,
    onScanned: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0E14))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "扫描电脑端配对二维码",
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = "关闭", tint = Color.White)
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            QrScannerView(
                modifier = Modifier.fillMaxSize(),
                isBusy = isPairing,
                feedbackMessage = feedback,
                onQrScanned = onScanned
            )
            if (isPairing) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0x99000000)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = Color.White)
                        Spacer(Modifier.height(10.dp))
                        Text("正在配对连接电脑...", color = Color.White, fontSize = 14.sp)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsFullScreen(
    state: LanDropUiState,
    onBack: () -> Unit,
    onUpdateDeviceName: (String) -> Unit,
    onToggleAutoAccept: (Boolean) -> Unit,
    onToggleTheme: () -> Unit,
    onChooseSaveFolder: () -> Unit,
    onResetSaveFolder: () -> Unit,
    onConnectServer: (PairedServer) -> Unit,
    onRemoveServer: (String) -> Unit,
    onClearHistory: () -> Unit,
    onClearMessages: () -> Unit
) {
    val colors = LocalLanDropColors.current
    var nameInput by remember(state.deviceName) { mutableStateOf(state.deviceName) }

    Scaffold(
        containerColor = colors.canvas,
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = colors.surface,
                        titleContentColor = colors.textPrimary
                    ),
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = colors.textPrimary)
                        }
                    },
                    title = { Text("设备与设置", fontWeight = FontWeight.Bold, fontSize = 17.sp) }
                )
                HorizontalDivider(color = colors.hairline, thickness = 1.dp)
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = colors.surface),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, colors.hairline)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text("本机与外观", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = colors.textPrimary)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = nameInput,
                                onValueChange = { nameInput = it },
                                modifier = Modifier.weight(1f),
                                label = { Text("本机显示名称") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp)
                            )
                            Button(
                                onClick = { onUpdateDeviceName(nameInput) },
                                enabled = nameInput.isNotBlank() && nameInput != state.deviceName,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("保存")
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("深色外观", fontWeight = FontWeight.Medium, color = colors.textPrimary)
                                Text("默认使用清爽浅色主题", fontSize = 12.sp, color = colors.textMuted)
                            }
                            Switch(checked = state.isDarkTheme, onCheckedChange = { onToggleTheme() })
                        }

                        HorizontalDivider(color = colors.hairline)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("自动接收电脑发来的文件", fontWeight = FontWeight.Medium, color = colors.textPrimary)
                                Text("关闭时每次接收需手动确认", fontSize = 12.sp, color = colors.textMuted)
                            }
                            Switch(checked = state.autoAccept, onCheckedChange = onToggleAutoAccept)
                        }

                        HorizontalDivider(color = colors.hairline)

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("文件保存目录", fontWeight = FontWeight.Medium, color = colors.textPrimary)
                            Text(
                                text = if (state.saveTreeUri.isNullOrBlank()) {
                                    "默认：Downloads/LanDrop"
                                } else {
                                    "自定义目录（已通过系统目录授权）"
                                },
                                fontSize = 12.sp,
                                color = colors.textMuted
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(onClick = onChooseSaveFolder, shape = RoundedCornerShape(10.dp)) {
                                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("更改目录")
                                }
                                if (!state.saveTreeUri.isNullOrBlank()) {
                                    TextButton(onClick = onResetSaveFolder) {
                                        Text("恢复默认")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    text = "已配对电脑 (${state.pairedServers.size})",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textMuted,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }

            if (state.pairedServers.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = colors.surface),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, colors.hairline)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("暂无已配对电脑", color = colors.textMuted, fontSize = 13.sp)
                        }
                    }
                }
            } else {
                items(state.pairedServers, key = { it.serverDeviceId.ifBlank { "${it.host}:${it.port}" } }) { server ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = colors.surface),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, colors.hairline)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(server.serverDeviceName, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
                                Text(
                                    "${server.host}:${server.port}",
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = colors.textMuted
                                )
                            }
                            FilledTonalButton(onClick = { onConnectServer(server) }, shape = RoundedCornerShape(10.dp)) {
                                Text("连接")
                            }
                            IconButton(onClick = { onRemoveServer(server.serverDeviceId) }) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "移除", tint = colors.danger)
                            }
                        }
                    }
                }
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = colors.surface),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, colors.hairline)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("本地记录管理", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = colors.textPrimary)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = onClearHistory,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, colors.hairline)
                            ) {
                                Text("清空文件记录", color = colors.textPrimary)
                            }
                            OutlinedButton(
                                onClick = onClearMessages,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, colors.hairline)
                            ) {
                                Text("清空文本记录", color = colors.textPrimary)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun openSavedFile(context: Context, uriString: String, mimeType: String) {
    if (uriString.isBlank()) return
    runCatching {
        val uri = Uri.parse(uriString)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "打开文件"))
    }
}

private fun formatShortTime(ts: Long): String {
    return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts))
}
