package com.linkly.app.ui.files

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linkly.app.net.FileTransferItem
import com.linkly.app.net.FileTransferStatus
import com.linkly.app.net.LatencySnapshot
import com.linkly.app.net.LinklyTransportManager
import com.linkly.app.net.OverwriteChoice
import com.linkly.app.net.TransferDirection
import com.linkly.app.ui.glass.GlassCard
import com.linkly.app.ui.hud.LatencyHudOverlay
import com.linkly.app.ui.theme.LinklyPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class FileTab(val label: String) {
    ALL("All"),
    RECEIVED("Received"),
    SENT("Sent"),
    HISTORY("History")
}

@Composable
fun FileShareScreen(
    transportManager: LinklyTransportManager,
    showLatencyHud: Boolean,
    latency: LatencySnapshot,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val transportState by transportManager.state.collectAsState()
    val transfers by transportManager.fileTransfers.collectAsState()
    val pendingOverwrite by transportManager.pendingOverwrite.collectAsState()
    var activeTab by remember { mutableStateOf(FileTab.ALL) }

    val filteredTransfers = remember(transfers, activeTab) {
        when (activeTab) {
            FileTab.ALL -> transfers
            FileTab.RECEIVED -> transfers.filter { it.direction == TransferDirection.PC_TO_PHONE }
            FileTab.SENT -> transfers.filter { it.direction == TransferDirection.PHONE_TO_PC }
            FileTab.HISTORY -> transfers.filter {
                it.status == FileTransferStatus.COMPLETED ||
                    it.status == FileTransferStatus.CANCELLED ||
                    it.status == FileTransferStatus.FAILED
            }
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            transportManager.sendFilesToPc(uris)
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(LinklyPalette.ObsidianBg)
    ) {
        val horizontalPad = if (maxWidth >= 600.dp) 24.dp else 14.dp

        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = horizontalPad, vertical = 10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
                        }
                        Column {
                            Text("File Share", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                            Text(
                                text = if (transportState.connected) {
                                    "Connected · 64 KB Reliable TCP · SHA-256"
                                } else {
                                    "Disconnected — connect PC to send or receive"
                                },
                                color = if (transportState.connected) Color(0xFF4ADE80) else Color(0xFFFBBF24),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                if (showLatencyHud) {
                    Spacer(Modifier.height(6.dp))
                    LatencyHudOverlay(snapshot = latency)
                }

                Spacer(Modifier.height(10.dp))

                Button(
                    onClick = { filePicker.launch(arrayOf("*/*")) },
                    enabled = transportState.connected,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LinklyPalette.AccentBlue,
                        disabledContainerColor = Color(0xFF1E293B)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                ) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = null, tint = Color.White)
                    Spacer(Modifier.size(8.dp))
                    Text("Send Files to PC", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                }

                Spacer(Modifier.height(10.dp))

                GlassCard(
                    blurEnabled = false,
                    cornerRadius = 16.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = "Phone → PC saves to: Downloads\\Linkly Received",
                            color = Color(0xFF93C5FD),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        )
                        Text(
                            text = "PC → Phone saves to: Downloads/Linkly (SHA-256 checked)",
                            color = Color(0xFF94A3B8),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(FileTab.entries) { tab ->
                        FilterChip(
                            selected = activeTab == tab,
                            onClick = { activeTab = tab },
                            label = { Text(tab.label, fontSize = 12.sp) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                if (filteredTransfers.isEmpty()) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .background(Color(0xFF0B1220), RoundedCornerShape(18.dp))
                            .border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(18.dp))
                            .padding(24.dp)
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = if (!transportState.connected) {
                                    "Connect your Windows PC first to transfer files."
                                } else {
                                    "No transfers in ${activeTab.label}."
                                },
                                color = LinklyPalette.TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Tap 'Send Files to PC' or drop files onto the Linkly Windows Dashboard.",
                                color = Color(0xFF94A3B8),
                                fontSize = 12.sp
                            )
                        }
                    }
                } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                items(filteredTransfers, key = { "${it.direction.name}-${it.transferId}" }) { item ->
                    FileTransferCard(
                        item = item,
                        onPause = { transportManager.pauseTransfer(item.transferId) },
                        onResume = { transportManager.resumeTransfer(item.transferId) },
                        onCancel = { transportManager.cancelTransfer(item.transferId) },
                        onRetry = { transportManager.retryOutgoingTransfer(item.transferId) },
                        onOpen = {
                            val uri = item.savedUri ?: return@FileTransferCard
                            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(uri, item.mimeType.ifBlank { "*/*" })
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching { context.startActivity(viewIntent) }.onFailure {
                                Toast.makeText(context, "No app available to open ${item.fileName}", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onShare = {
                            val uri = item.savedUri ?: return@FileTransferCard
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = item.mimeType.ifBlank { "*/*" }
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching {
                                context.startActivity(Intent.createChooser(shareIntent, "Share ${item.fileName}"))
                            }
                        }
                    )
                }
            }
        }
            }
        }
    }

    pendingOverwrite?.let { prompt ->
        AlertDialog(
            onDismissRequest = { transportManager.resolveOverwritePrompt(OverwriteChoice.RENAME) },
            containerColor = Color(0xFF111827),
            titleContentColor = Color.White,
            textContentColor = Color(0xFFCBD5E1),
            title = { Text("File Already Exists") },
            text = {
                Text("${prompt.fileName} (${formatByteSize(prompt.totalBytes)}) already exists in Downloads/Linkly. Choose how to save:")
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { transportManager.resolveOverwritePrompt(OverwriteChoice.SKIP) }) {
                        Text("Skip", color = Color(0xFFFCA5A5))
                    }
                    TextButton(onClick = { transportManager.resolveOverwritePrompt(OverwriteChoice.RENAME) }) {
                        Text("Auto-Rename", color = Color(0xFF93C5FD))
                    }
                    Button(
                        onClick = { transportManager.resolveOverwritePrompt(OverwriteChoice.OVERWRITE) },
                        colors = ButtonDefaults.buttonColors(containerColor = LinklyPalette.AccentBlue)
                    ) {
                        Text("Overwrite", color = Color.White)
                    }
                }
            }
        )
    }
}

@Composable
private fun FileTransferCard(
    item: FileTransferItem,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit
) {
    val isIncoming = item.direction == TransferDirection.PC_TO_PHONE
    val statusColor = when (item.status) {
        FileTransferStatus.COMPLETED -> Color(0xFF4ADE80)
        FileTransferStatus.FAILED, FileTransferStatus.CANCELLED -> Color(0xFFF87171)
        FileTransferStatus.PAUSED, FileTransferStatus.AWAITING_OVERWRITE -> Color(0xFFFBBF24)
        FileTransferStatus.TRANSFERRING -> Color(0xFF93C5FD)
    }
    val timeText = remember(item.timestampMs) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(item.timestampMs))
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF10192D), RoundedCornerShape(16.dp))
            .border(1.dp, Color(0x26FFFFFF), RoundedCornerShape(16.dp))
            .padding(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = if (isIncoming) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward,
                    contentDescription = item.direction.label,
                    tint = if (isIncoming) Color(0xFF38BDF8) else Color(0xFF818CF8),
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.fileName,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${item.direction.label} · ${formatByteSize(item.bytesTransferred)} / ${formatByteSize(item.totalBytes)} · $timeText",
                        color = Color(0xFF94A3B8),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }
            }
            Text(
                text = when (item.status) {
                    FileTransferStatus.COMPLETED -> "100%"
                    FileTransferStatus.PAUSED -> "Paused"
                    FileTransferStatus.CANCELLED -> "Cancelled"
                    FileTransferStatus.FAILED -> "Failed"
                    FileTransferStatus.AWAITING_OVERWRITE -> "Action"
                    FileTransferStatus.TRANSFERRING -> "${item.percent}%"
                },
                color = statusColor,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
        }

        LinearProgressIndicator(
            progress = { (item.percent.coerceIn(0, 100)) / 100f },
            color = statusColor,
            trackColor = Color(0xFF1E293B),
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
        )

        if (item.sha256Verified) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Icon(Icons.Rounded.VerifiedUser, contentDescription = "SHA-256 Verified", tint = Color(0xFF34D399), modifier = Modifier.size(14.dp))
                Text(
                    text = "SHA-256 Verified ${item.sha256Hex.take(12)}...",
                    color = Color(0xFF34D399),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp
                )
            }
        }

        if (item.error != null) {
            Text(
                text = item.error,
                color = Color(0xFFFCA5A5),
                fontSize = 11.sp
            )
        }

        if (item.status == FileTransferStatus.TRANSFERRING || item.status == FileTransferStatus.PAUSED) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = if (item.status == FileTransferStatus.PAUSED) onResume else onPause,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (item.status == FileTransferStatus.PAUSED) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(if (item.status == FileTransferStatus.PAUSED) "Resume" else "Pause", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = onCancel,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Cancel, contentDescription = null, tint = Color(0xFFFCA5A5), modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Cancel", color = Color(0xFFFCA5A5), fontSize = 12.sp)
                }
            }
        }

        if ((item.status == FileTransferStatus.FAILED || item.status == FileTransferStatus.CANCELLED) &&
            item.direction == TransferDirection.PHONE_TO_PC &&
            item.sourceUri != null
        ) {
            OutlinedButton(
                onClick = onRetry,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text("Retry Transfer", fontSize = 12.sp)
            }
        }

        if (isIncoming && item.completed && item.savedUri != null) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = onOpen,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Open", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = onShare,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Share", fontSize = 12.sp)
                }
            }
        }
    }
}

private fun formatByteSize(bytes: Long): String {
    if (bytes < 1024L) return "${bytes} B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return "%.1f MB".format(mb)
    return "%.2f GB".format(mb / 1024.0)
}
