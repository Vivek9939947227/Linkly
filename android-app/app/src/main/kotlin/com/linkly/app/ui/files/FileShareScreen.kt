package com.linkly.app.ui.files

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.linkly.app.net.LatencySnapshot
import com.linkly.app.net.LinklyTransportManager
import com.linkly.app.net.TransferDirection
import com.linkly.app.ui.hud.LatencyHudOverlay
import com.linkly.app.ui.theme.LinklyPalette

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

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            transportManager.sendFilesToPc(uris)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LinklyPalette.ObsidianBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Column {
                    Text("File Share", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                    Text(
                        text = if (transportState.connected) {
                            "Connected · 64 KB Reliable TCP"
                        } else {
                            "Connect to Windows PC to transfer files"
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

        Spacer(Modifier.height(12.dp))

        // Primary Phone -> PC Action Button (uses system Document Picker, zero storage permissions)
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
                .height(54.dp)
        ) {
            Icon(Icons.Rounded.UploadFile, contentDescription = null, tint = Color.White)
            Spacer(Modifier.size(8.dp))
            Text("Send Files to PC", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        }

        Spacer(Modifier.height(10.dp))

        // Destination Info Strip
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0E172A), RoundedCornerShape(14.dp))
                .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text(
                text = "Phone → PC saves to: Downloads\\Linkly Received",
                color = Color(0xFF93C5FD),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp
            )
            Text(
                text = "PC → Phone saves to: Downloads/Linkly (MediaStore)",
                color = Color(0xFF94A3B8),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp
            )
        }

        Spacer(Modifier.height(12.dp))

        Text(
            text = "Transfers (${transfers.size})",
            color = Color(0xFFCBD5E1),
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp
        )

        Spacer(Modifier.height(8.dp))

        if (transfers.isEmpty()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(Color(0xFF0B1220), RoundedCornerShape(18.dp))
                    .border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(18.dp))
                    .padding(24.dp)
            ) {
                Text(
                    text = "Tap \"Send Files to PC\" above or drag & drop files onto the Linkly Windows Dashboard to transfer bidirectionally.",
                    color = Color(0xFF64748B),
                    fontSize = 13.sp
                )
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                items(transfers, key = { it.transferId }) { item ->
                    FileTransferCard(
                        item = item,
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

@Composable
private fun FileTransferCard(
    item: FileTransferItem,
    onOpen: () -> Unit,
    onShare: () -> Unit
) {
    val isIncoming = item.direction == TransferDirection.PC_TO_PHONE
    val statusColor = when {
        item.error != null -> Color(0xFFF87171)
        item.completed -> Color(0xFF4ADE80)
        else -> Color(0xFF93C5FD)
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
                        text = "${item.direction.label} · ${formatByteSize(item.bytesTransferred)} / ${formatByteSize(item.totalBytes)}",
                        color = Color(0xFF94A3B8),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }
            }
            Text(
                text = when {
                    item.error != null -> "Error"
                    item.completed -> "100%"
                    else -> "${item.percent}%"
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

        if (item.error != null) {
            Text(
                text = item.error,
                color = Color(0xFFFCA5A5),
                fontSize = 11.sp
            )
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
