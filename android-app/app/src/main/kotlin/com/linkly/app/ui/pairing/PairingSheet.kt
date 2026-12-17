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
    var feedback by remember { mutableStateOf(currentStatus) }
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
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            Text(
                text = "Pair Windows PC",
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
                color = LinklyPalette.TextPrimary
            )
            Spacer(Modifier.height(8.dp))

            val statusShape = RoundedCornerShape(8.dp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        if (isErrorFeedback) LinklyPalette.ErrorRose.copy(alpha = 0.14f) else LinklyPalette.PillSurfaceBg,
                        statusShape
                    )
                    .border(
                        width = 1.dp,
                        color = if (isErrorFeedback) LinklyPalette.ErrorRose else LinklyPalette.DividerColor,
                        shape = statusShape
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                if (isScanning || phase == ConnectionPhase.CONNECTING || phase == ConnectionPhase.RECONNECTING) {
                    CircularProgressIndicator(
                        color = LinklyPalette.AccentBlue,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(14.dp)
                    )
                }
                Text(
                    text = feedback,
                    fontSize = 12.5.sp,
                    color = if (isErrorFeedback) LinklyPalette.ErrorRose else LinklyPalette.TextSecondary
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
                                feedback = "QR code does not belong to Linkly."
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
                            feedback = "QR scanner unavailable (${e.localizedMessage ?: "paste pairing link or code below"})."
                        }
                },
                enabled = !isScanning,
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = LinklyPalette.AccentBlue,
                    contentColor = LinklyPalette.AccentOnBlue
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                if (isScanning) {
                    CircularProgressIndicator(color = LinklyPalette.AccentOnBlue, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                } else {
                    Icon(Icons.Rounded.QrCodeScanner, contentDescription = null)
                }
                Spacer(Modifier.width(8.dp))
                Text("Scan PC QR Code", fontWeight = FontWeight.SemiBold)
            }

            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = uriInput,
                onValueChange = { uriInput = it },
                label = { Text("Paste pairing link") },
                singleLine = true,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = {
                        onConnectUsb()
                        onDismiss()
                    },
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                ) {
                    Text("Connect USB", color = LinklyPalette.TextPrimary)
                }

                Button(
                    onClick = {
                        if (!handleRawScannedOrPastedUri(uriInput)) {
                            isErrorFeedback = true
                            feedback = "Enter a valid Linkly pairing link."
                        }
                    },
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LinklyPalette.AccentBlue,
                        contentColor = LinklyPalette.AccentOnBlue
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                ) {
                    Text("Connect Link", fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = LinklyPalette.DividerColor)
            Spacer(Modifier.height(14.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Public, contentDescription = null, tint = LinklyPalette.AccentBlue, modifier = Modifier.size(18.dp))
                Text(
                    text = "Worldwide Remote · Pairing Code",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = LinklyPalette.TextPrimary
                )
            }
            Spacer(Modifier.height(6.dp))

            if (!hasValidRelay) {
                Text(
                    text = "Remote relay not configured — open Settings to add your Relay address.",
                    fontSize = 12.sp,
                    color = LinklyPalette.WarningAmber
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onOpenSettings,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                ) {
                    Text("Open Settings", color = LinklyPalette.TextPrimary)
                }
            } else {
                Text(
                    text = "Relay configured",
                    fontSize = 11.5.sp,
                    color = LinklyPalette.ConnectedEmerald
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = pairingCodeInput,
                    onValueChange = { pairingCodeInput = it.uppercase().filter { ch -> ch.isLetterOrDigit() }.take(8) },
                    label = { Text("8-char PC Pairing Code") },
                    singleLine = true,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        val cleanCode = pairingCodeInput.trim().uppercase()
                        if (cleanCode.length < 6) {
                            isErrorFeedback = true
                            feedback = "Enter the 8-character pairing code shown on your PC."
                        } else {
                            isErrorFeedback = false
                            onConnectRemoteCode(savedRelayUrl, cleanCode, "", "Remote PC")
                            onDismiss()
                        }
                    },
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LinklyPalette.AccentBlue,
                        contentColor = LinklyPalette.AccentOnBlue
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                ) {
                    Text("Request Remote Approval", fontWeight = FontWeight.SemiBold)
                }
            }

            if (hasSavedRemoteSession || savedPairingUri.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = {
                        onSmartAutoFailover()
                        onDismiss()
                    },
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                ) {
                    Text("Smart Connect (USB → Wi-Fi → Remote)", color = LinklyPalette.AccentBlue)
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
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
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
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                        ) {
                            Text("Unpair PC", color = LinklyPalette.WarningAmber)
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}
