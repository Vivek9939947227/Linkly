package com.linkly.app.ui.pairing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.linkly.app.net.ConnectionPhase
import com.linkly.app.ui.theme.LinklyPalette
import com.linkly.protocol.ParsedLanPairing
import com.linkly.protocol.RemotePairingParser

typealias ParsedPairingInfo = ParsedLanPairing

fun parsePairingUri(raw: String): ParsedLanPairing? = RemotePairingParser.parseLanPairingUri(raw)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PairingSheet(
    currentStatus: String,
    phase: ConnectionPhase = ConnectionPhase.DISCONNECTED,
    isActiveOrReconnecting: Boolean = false,
    savedPairingUri: String = "",
    savedRelayUrl: String = "",
    hasSavedRemoteSession: Boolean = false,
    onConnectUsb: () -> Unit,
    onConnectWifi: (ParsedLanPairing) -> Unit,
    onConnectRemoteCode: (relayUrl: String, code: String, expectedFp: String, pcName: String) -> Unit = { _, _, _, _ -> },
    onSmartAutoFailover: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onDisconnect: () -> Unit = {},
    onUnpair: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var uriInput by remember { mutableStateOf(savedPairingUri) }
    var pairingCodeInput by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf("Status: $currentStatus") }
    var isScanning by remember { mutableStateOf(false) }
    var isErrorFeedback by remember { mutableStateOf(false) }
    val hasValidRelay = RemotePairingParser.isValidRelayWebSocketUrl(savedRelayUrl)

    fun handleRawScannedOrPastedUri(raw: String): Boolean {
        val remoteParsed = RemotePairingParser.parseRemotePairingUri(raw)
        if (remoteParsed != null) {
            uriInput = raw
            pairingCodeInput = remoteParsed.code
            isErrorFeedback = false
            onConnectRemoteCode(
                remoteParsed.relayUrl,
                remoteParsed.code,
                remoteParsed.fingerprintSha256,
                remoteParsed.pcName
            )
            onDismiss()
            return true
        }
        val lanParsed = RemotePairingParser.parseLanPairingUri(raw)
        if (lanParsed != null) {
            uriInput = raw
            isErrorFeedback = false
            onConnectWifi(lanParsed)
            onDismiss()
            return true
        }
        return false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = LinklyPalette.SheetBg,
        contentColor = LinklyPalette.TextPrimary,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            Text(
                text = "Pair Windows PC Agent",
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = LinklyPalette.TextPrimary
            )
            Spacer(Modifier.height(8.dp))

            val statusShape = RoundedCornerShape(999.dp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        if (isErrorFeedback) Color(0x2AEF4444) else Color(0x18FFFFFF),
                        statusShape
                    )
                    .border(
                        width = 1.dp,
                        brush = Brush.linearGradient(
                            colors = if (isErrorFeedback) {
                                listOf(Color(0x66EF4444), Color(0x28EF4444))
                            } else {
                                listOf(LinklyPalette.SpecularRimTopLeft, LinklyPalette.SpecularRimBottomRight)
                            }
                        ),
                        shape = statusShape
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                if (isScanning || phase == ConnectionPhase.CONNECTING || phase == ConnectionPhase.RECONNECTING) {
                    CircularProgressIndicator(
                        color = LinklyPalette.AccentCyan,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(14.dp)
                    )
                }
                Text(
                    text = feedback,
                    fontSize = 12.sp,
                    color = if (isErrorFeedback) Color(0xFFFCA5A5) else LinklyPalette.TextSecondary
                )
            }

            Spacer(Modifier.height(14.dp))
            Button(
                onClick = {
                    isScanning = true
                    isErrorFeedback = false
                    val options = GmsBarcodeScannerOptions.Builder()
                        .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                        .build()
                    GmsBarcodeScanning.getClient(context, options)
                        .startScan()
                        .addOnSuccessListener { barcode ->
                            isScanning = false
                            val raw = barcode.rawValue.orEmpty()
                            if (!handleRawScannedOrPastedUri(raw)) {
                                isErrorFeedback = true
                                feedback = "QR scanned, but it is not a Linkly pair or remote URI."
                            }
                        }
                        .addOnCanceledListener {
                            isScanning = false
                            isErrorFeedback = false
                            feedback = "QR scan canceled."
                        }
                        .addOnFailureListener { e ->
                            isScanning = false
                            isErrorFeedback = true
                            feedback = "QR scanner unavailable (${e.localizedMessage ?: "paste URI or code below"})."
                        }
                },
                enabled = !isScanning,
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(containerColor = LinklyPalette.AccentBlue),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
            ) {
                if (isScanning) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                } else {
                    Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, tint = Color.White)
                }
                Spacer(Modifier.width(8.dp))
                Text("Scan PC QR Code (LAN or Remote)", color = Color.White, fontWeight = FontWeight.SemiBold)
            }

            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                value = uriInput,
                onValueChange = { uriInput = it },
                label = { Text("linkly://pair?... or linkly://remote?... URI") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(12.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = {
                        onConnectUsb()
                        onDismiss()
                    },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text("Connect USB", color = LinklyPalette.TextPrimary)
                }

                Button(
                    onClick = {
                        if (!handleRawScannedOrPastedUri(uriInput)) {
                            isErrorFeedback = true
                            feedback = "Enter a valid linkly://pair?... or linkly://remote?... URI."
                        }
                    },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E3A8A)),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text("Connect URI", color = Color.White)
                }
            }

            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = Color(0x26FFFFFF))
            Spacer(Modifier.height(14.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Public, contentDescription = null, tint = LinklyPalette.AccentCyan)
                Text(
                    text = "Worldwide Relay · Enter Pairing Code",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = LinklyPalette.TextPrimary
                )
            }
            Spacer(Modifier.height(6.dp))

            if (!hasValidRelay) {
                Text(
                    text = "Relay not configured — open Settings to add your Relay URL (wss://...).",
                    fontSize = 12.sp,
                    color = LinklyPalette.WarningAmber
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onOpenSettings,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text("Open Settings to Configure Relay", color = LinklyPalette.TextPrimary)
                }
            } else {
                Text(
                    text = "Relay: $savedRelayUrl",
                    fontSize = 11.sp,
                    color = LinklyPalette.ConnectedEmerald
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = pairingCodeInput,
                    onValueChange = { pairingCodeInput = it.uppercase().filter { ch -> ch.isLetterOrDigit() }.take(8) },
                    label = { Text("8-char PC Pairing Code") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        val cleanCode = pairingCodeInput.trim().uppercase()
                        if (cleanCode.length < 6) {
                            isErrorFeedback = true
                            feedback = "Enter the 8-character pairing code shown in Windows Agent."
                        } else {
                            isErrorFeedback = false
                            onConnectRemoteCode(savedRelayUrl, cleanCode, "", "Remote PC")
                            onDismiss()
                        }
                    },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0E7490)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text("Request Remote Approval", color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }

            if (hasSavedRemoteSession || savedPairingUri.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = {
                        onSmartAutoFailover()
                        onDismiss()
                    },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text("Smart Connect (USB → Wi-Fi → Remote)", color = LinklyPalette.AccentCyan)
                }
            }

            if (isActiveOrReconnecting || savedPairingUri.isNotBlank() || hasSavedRemoteSession) {
                Spacer(Modifier.height(10.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isActiveOrReconnecting) {
                        OutlinedButton(
                            onClick = {
                                onDisconnect()
                                onDismiss()
                            },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        ) {
                            Text("Disconnect", color = LinklyPalette.ErrorRose)
                        }
                    }
                    if (savedPairingUri.isNotBlank() || hasSavedRemoteSession) {
                        OutlinedButton(
                            onClick = {
                                uriInput = ""
                                pairingCodeInput = ""
                                onUnpair()
                                onDismiss()
                            },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        ) {
                            Text("Unpair PC", color = LinklyPalette.WarningAmber)
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
