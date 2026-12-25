package com.landrop.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.landrop.app.ui.theme.BgDark
import com.landrop.app.ui.theme.DangerRed
import com.landrop.app.ui.theme.PrimaryBlue
import com.landrop.app.ui.theme.SecondaryCyan
import com.landrop.app.ui.theme.SuccessGreen
import com.landrop.app.ui.theme.SurfaceDark
import com.landrop.app.ui.theme.SurfaceVariantDark
import com.landrop.app.ui.theme.TextMuted
import com.landrop.app.ui.theme.TextPrimary
import com.landrop.app.ui.theme.WarningAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanDropApp(viewModel: LanDropViewModel) {
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    var selectedTab by remember { mutableIntStateOf(0) }
    var showScanner by remember { mutableStateOf(false) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            showScanner = true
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
            showScanner = true
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    if (showScanner) {
        QrScanFullScreen(
            isPairing = state.isPairing,
            onClose = { showScanner = false },
            onScanned = { raw ->
                viewModel.pairFromQrText(raw) {
                    showScanner = false
                }
            }
        )
        return
    }

    Scaffold(
        containerColor = BgDark,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = SurfaceDark,
                    titleContentColor = TextPrimary
                ),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("LanDrop 快传", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Spacer(Modifier.width(10.dp))
                        ConnectionBadge(state.connectionState, state.activeServer?.serverDeviceName)
                    }
                },
                actions = {
                    IconButton(onClick = { launchQrScan() }) {
                        Icon(
                            imageVector = Icons.Default.QrCodeScanner,
                            contentDescription = "扫码配对",
                            tint = PrimaryBlue
                        )
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(containerColor = SurfaceDark) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.SwapHoriz, contentDescription = null) },
                    label = { Text("文件互传") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.ContentPaste, contentDescription = null) },
                    label = { Text("剪贴板") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.History, contentDescription = null) },
                    label = { Text("历史") }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text("设置") }
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (selectedTab) {
                0 -> TransferTab(
                    state = state,
                    onScanQr = { launchQrScan() },
                    onManualPair = { raw -> viewModel.pairFromQrText(raw) },
                    onConnectServer = { viewModel.connectToServer(it) },
                    onDisconnect = { viewModel.disconnect(clearActive = false) },
                    onPickFiles = { filePickerLauncher.launch(arrayOf("*/*")) },
                    onAcceptOffer = { viewModel.respondIncomingOffer(it, true) },
                    onDeclineOffer = { viewModel.respondIncomingOffer(it, false) }
                )

                1 -> ClipboardTab(
                    state = state,
                    onSendText = { viewModel.sendClipboardText(it) },
                    onSendPhoneClipboard = { viewModel.sendPhoneClipboardNow() },
                    onCopyText = { viewModel.copyToPhoneClipboard(it) },
                    onClearMessages = { viewModel.clearMessages() }
                )

                2 -> HistoryTab(
                    history = state.history,
                    onCopyHash = { viewModel.copyToPhoneClipboard(it) },
                    onClearHistory = { viewModel.clearHistory() }
                )

                3 -> SettingsTab(
                    state = state,
                    onUpdateDeviceName = { viewModel.updateDeviceName(it) },
                    onToggleAutoAccept = { viewModel.setAutoAccept(it) },
                    onChooseSaveFolder = { folderPickerLauncher.launch(null) },
                    onResetSaveFolder = { viewModel.setSaveDirectoryTreeUri(null) },
                    onConnectServer = { viewModel.connectToServer(it) },
                    onRemoveServer = { viewModel.removePairedServer(it) }
                )
            }
        }
    }
}

@Composable
private fun ConnectionBadge(state: ConnectionState, pcName: String?) {
    val (dotColor, label) = when (state) {
        ConnectionState.CONNECTED -> SuccessGreen to (pcName ?: "已连接")
        ConnectionState.CONNECTING -> WarningAmber to "连接中..."
        ConnectionState.DISCONNECTED -> TextMuted to "未连接"
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(SurfaceVariantDark)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            fontSize = 12.sp,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun QrScanFullScreen(
    isPairing: Boolean,
    onClose: () -> Unit,
    onScanned: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("扫描电脑端配对二维码", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = "关闭", tint = TextPrimary)
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            QrScannerView(
                modifier = Modifier.fillMaxSize(),
                onQrScanned = onScanned
            )
            if (isPairing) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x99000000)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = PrimaryBlue)
                        Spacer(Modifier.height(10.dp))
                        Text("正在配对连接电脑...", color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun TransferTab(
    state: LanDropUiState,
    onScanQr: () -> Unit,
    onManualPair: (String) -> Unit,
    onConnectServer: (PairedServer) -> Unit,
    onDisconnect: () -> Unit,
    onPickFiles: () -> Unit,
    onAcceptOffer: (IncomingOffer) -> Unit,
    onDeclineOffer: (IncomingOffer) -> Unit
) {
    var manualCode by remember { mutableStateOf("") }
    var showManualInput by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Connection / Pairing Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (state.connectionState == ConnectionState.CONNECTED && state.activeServer != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "已连接：${state.activeServer.serverDeviceName}",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                                Text(
                                    text = "${state.activeServer.host}:${state.activeServer.port}",
                                    color = TextMuted,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp
                                )
                            }
                            OutlinedButton(onClick = onDisconnect) {
                                Text("断开")
                            }
                        }

                        Button(
                            onClick = onPickFiles,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.UploadFile, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("选择文件发送到电脑（支持多选）")
                        }
                    } else {
                        Text("连接到电脑端", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            "请确保手机和电脑连接在同一局域网（Wi-Fi），扫描电脑端二维码完成配对。",
                            color = TextMuted,
                            fontSize = 13.sp
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = onScanQr,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.QrCodeScanner, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("扫码配对")
                            }
                            FilledTonalButton(
                                onClick = { showManualInput = !showManualInput },
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("粘贴配对码")
                            }
                        }

                        if (showManualInput) {
                            OutlinedTextField(
                                value = manualCode,
                                onValueChange = { manualCode = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("粘贴电脑端复制的 JSON 配对码") },
                                maxLines = 4
                            )
                            Button(
                                onClick = {
                                    onManualPair(manualCode)
                                    manualCode = ""
                                    showManualInput = false
                                },
                                enabled = manualCode.isNotBlank() && !state.isPairing,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (state.isPairing) "正在配对..." else "确认配对")
                            }
                        }

                        if (state.pairedServers.isNotEmpty()) {
                            Text("已配对的电脑（点击快速重连）", color = TextMuted, fontSize = 12.sp)
                            state.pairedServers.take(3).forEach { server ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(SurfaceVariantDark)
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(server.serverDeviceName, fontWeight = FontWeight.Medium)
                                        Text(
                                            "${server.host}:${server.port}",
                                            color = TextMuted,
                                            fontSize = 12.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                    FilledTonalButton(onClick = { onConnectServer(server) }) {
                                        Text("重连")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Pending Incoming Offers (PC -> Phone confirmation)
        items(state.incomingOffers, key = { it.transferId }) { offer ->
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1F2937)),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "收到来自「${offer.senderName}」的 ${offer.files.size} 个文件",
                        fontWeight = FontWeight.Bold,
                        color = WarningAmber
                    )
                    val preview = offer.files.take(3).joinToString("、") { it.name }
                    Text(
                        text = "$preview · 共 ${formatByteSize(offer.totalSize)}",
                        color = TextMuted,
                        fontSize = 13.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { onAcceptOffer(offer) },
                            colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen, contentColor = Color.Black),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("接收文件")
                        }
                        OutlinedButton(
                            onClick = { onDeclineOffer(offer) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("拒绝", color = DangerRed)
                        }
                    }
                }
            }
        }

        // Active Transfers
        item {
            Text("实时传输队列", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = TextPrimary)
        }

        if (state.activeTransfers.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("暂无传输任务，连接电脑后即可收发文件", color = TextMuted, fontSize = 13.sp)
                    }
                }
            }
        } else {
            items(state.activeTransfers, key = { it.key }) { item ->
                ActiveTransferCard(item)
            }
        }
    }
}

@Composable
private fun ActiveTransferCard(item: ActiveTransferItem) {
    val directionLabel = if (item.direction == TransferDirection.PHONE_TO_PC) "手机 → 电脑" else "电脑 → 手机"
    val statusText = when (item.status) {
        TransferStatus.WAITING_CONFIRM -> "等待对方确认..."
        TransferStatus.TRANSFERRING -> "${(item.progress * 100).toInt()}% · ${formatByteSize(item.speedBps)}/s"
        TransferStatus.COMPLETED -> if (item.verified) "✓ SHA-256 校验通过" else "传输完成"
        TransferStatus.DECLINED -> item.error.ifBlank { "已拒绝" }
        TransferStatus.FAILED -> item.error.ifBlank { "传输失败" }
    }
    val progressColor = when (item.status) {
        TransferStatus.COMPLETED -> SuccessGreen
        TransferStatus.FAILED, TransferStatus.DECLINED -> DangerRed
        else -> PrimaryBlue
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.fileName,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = directionLabel,
                    fontSize = 11.sp,
                    color = SecondaryCyan
                )
            }
            LinearProgressIndicator(
                progress = { item.progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(999.dp)),
                color = progressColor,
                trackColor = SurfaceVariantDark
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${formatByteSize(item.bytesTransferred)} / ${formatByteSize(item.totalBytes)}",
                    fontSize = 12.sp,
                    color = TextMuted
                )
                Text(
                    text = statusText,
                    fontSize = 12.sp,
                    color = if (item.status == TransferStatus.COMPLETED) SuccessGreen else TextMuted
                )
            }
        }
    }
}

@Composable
private fun ClipboardTab(
    state: LanDropUiState,
    onSendText: (String) -> Unit,
    onSendPhoneClipboard: () -> Unit,
    onCopyText: (String) -> Unit,
    onClearMessages: () -> Unit
) {
    var textInput by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = textInput,
                    onValueChange = { textInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("输入要发送到电脑的文本或链接") },
                    minLines = 2,
                    maxLines = 5
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledTonalButton(
                        onClick = onSendPhoneClipboard,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("发当前剪贴板")
                    }
                    Button(
                        onClick = {
                            onSendText(textInput)
                            textInput = ""
                        },
                        enabled = textInput.isNotBlank(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("发送文本")
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("文本与剪贴板记录", fontWeight = FontWeight.Bold)
            if (state.messages.isNotEmpty()) {
                TextButton(onClick = onClearMessages) {
                    Text("清空", color = TextMuted)
                }
            }
        }

        if (state.messages.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text("暂无文本消息", color = TextMuted)
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(state.messages, key = { it.id.ifBlank { "${it.timestamp}-${it.text.hashCode()}" } }) { msg ->
                    ClipboardMessageCard(msg = msg, onCopy = { onCopyText(msg.text) })
                }
            }
        }
    }
}

@Composable
private fun ClipboardMessageCard(msg: ClipboardMessage, onCopy: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${if (msg.isOutgoing) "本机发出" else "来自电脑"} · ${formatTimestamp(msg.timestamp)}",
                    fontSize = 12.sp,
                    color = if (msg.isOutgoing) PrimaryBlue else SecondaryCyan
                )
                IconButton(onClick = onCopy, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "复制",
                        tint = TextPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Text(text = msg.text, color = TextPrimary, fontSize = 14.sp)
        }
    }
}

@Composable
private fun HistoryTab(
    history: List<TransferHistoryItem>,
    onCopyHash: (String) -> Unit,
    onClearHistory: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("文件传输历史 (${history.size})", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            if (history.isNotEmpty()) {
                TextButton(onClick = onClearHistory) {
                    Text("清空历史", color = TextMuted)
                }
            }
        }

        if (history.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text("暂无文件传输记录", color = TextMuted)
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(history, key = { it.id.ifBlank { "${it.timestamp}-${it.fileId}" } }) { item ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = item.fileName,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = if (item.direction == TransferDirection.PHONE_TO_PC) "手机→电脑" else "电脑→手机",
                                    fontSize = 11.sp,
                                    color = SecondaryCyan
                                )
                            }
                            Text(
                                text = "${formatByteSize(item.size)} · ${item.peerName} · ${formatTimestamp(item.timestamp)}",
                                fontSize = 12.sp,
                                color = TextMuted
                            )
                            if (item.savedDisplayPath.isNotBlank()) {
                                Text(
                                    text = "保存位置：${item.savedDisplayPath}",
                                    fontSize = 12.sp,
                                    color = TextMuted
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (item.status == TransferStatus.COMPLETED && item.verified) {
                                        Icon(
                                            Icons.Default.CheckCircle,
                                            contentDescription = null,
                                            tint = SuccessGreen,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text("SHA-256 校验通过", color = SuccessGreen, fontSize = 12.sp)
                                    } else if (item.status == TransferStatus.COMPLETED) {
                                        Text("传输完成", color = SuccessGreen, fontSize = 12.sp)
                                    } else {
                                        Text(item.error.ifBlank { item.status.wire }, color = DangerRed, fontSize = 12.sp)
                                    }
                                }
                                if (item.sha256.isNotBlank()) {
                                    TextButton(onClick = { onCopyHash(item.sha256) }) {
                                        Text(
                                            text = "SHA256: ${item.sha256.take(10)}...",
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsTab(
    state: LanDropUiState,
    onUpdateDeviceName: (String) -> Unit,
    onToggleAutoAccept: (Boolean) -> Unit,
    onChooseSaveFolder: () -> Unit,
    onResetSaveFolder: () -> Unit,
    onConnectServer: (PairedServer) -> Unit,
    onRemoveServer: (String) -> Unit
) {
    var nameInput by remember(state.deviceName) { mutableStateOf(state.deviceName) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("设备与接收设置", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("本机显示名称") },
                        singleLine = true
                    )
                    Button(
                        onClick = { onUpdateDeviceName(nameInput) },
                        enabled = nameInput.isNotBlank() && nameInput != state.deviceName
                    ) {
                        Text("保存名称")
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("自动接收电脑发来的文件", fontWeight = FontWeight.Medium)
                            Text(
                                "关闭时每次接收文件需手动确认",
                                fontSize = 12.sp,
                                color = TextMuted
                            )
                        }
                        Switch(
                            checked = state.autoAccept,
                            onCheckedChange = onToggleAutoAccept
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("接收文件保存目录", fontWeight = FontWeight.Medium)
                        Text(
                            text = if (state.saveTreeUri.isNullOrBlank()) {
                                "默认：Downloads/LanDrop"
                            } else {
                                "自定义目录（已授权 SAF 目录）"
                            },
                            fontSize = 12.sp,
                            color = TextMuted
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FilledTonalButton(onClick = onChooseSaveFolder) {
                                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("选择自定义目录")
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
            Text("已配对电脑 (${state.pairedServers.size})", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }

        if (state.pairedServers.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("暂无已配对电脑", color = TextMuted)
                    }
                }
            }
        } else {
            items(state.pairedServers, key = { it.serverDeviceId.ifBlank { "${it.host}:${it.port}" } }) { server ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(server.serverDeviceName, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${server.host}:${server.port}",
                                fontSize = 12.sp,
                                color = TextMuted,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        FilledTonalButton(onClick = { onConnectServer(server) }) {
                            Text("连接")
                        }
                        IconButton(onClick = { onRemoveServer(server.serverDeviceId) }) {
                            Icon(Icons.Default.Delete, contentDescription = "移除", tint = DangerRed)
                        }
                    }
                }
            }
        }
    }
}

private fun formatTimestamp(ts: Long): String {
    return SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(ts))
}
