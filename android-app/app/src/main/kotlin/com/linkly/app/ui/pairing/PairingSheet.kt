package com.linkly.app.ui.pairing

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.linkly.app.ui.theme.LinklyPalette

data class ParsedPairingInfo(
    val host: String,
    val port: Int,
    val fingerprintSha256: String,
    val pcName: String
)

fun parsePairingUri(raw: String): ParsedPairingInfo? {
    val uri = runCatching { Uri.parse(raw.trim()) }.getOrNull() ?: return null
    if (uri.scheme != "linkly" || uri.host != "pair") return null
    val host = uri.getQueryParameter("host")?.takeIf { it.isNotBlank() } ?: return null
    val port = uri.getQueryParameter("port")?.toIntOrNull() ?: 48200
    val fp = uri.getQueryParameter("fp")?.takeIf { it.length >= 32 } ?: return null
    val name = uri.getQueryParameter("name") ?: "Windows PC"
    return ParsedPairingInfo(host, port, fp, name)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PairingSheet(
    currentStatus: String,
    isActiveOrReconnecting: Boolean = false,
    savedPairingUri: String = "",
    onConnectUsb: () -> Unit,
    onConnectWifi: (ParsedPairingInfo) -> Unit,
    onDisconnect: () -> Unit = {},
    onUnpair: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var uriInput by remember { mutableStateOf(savedPairingUri) }
    var feedback by remember { mutableStateOf("Active: $currentStatus · TLS 1.2+ SHA-256 Pinning") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0E1629),
        contentColor = LinklyPalette.TextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            Text(
                text = "Pair Windows PC Agent",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = LinklyPalette.TextPrimary
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = feedback,
                fontSize = 12.sp,
                color = LinklyPalette.TextSecondary
            )

            Spacer(Modifier.height(14.dp))
            Button(
                onClick = {
                    val options = GmsBarcodeScannerOptions.Builder()
                        .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                        .build()
                    GmsBarcodeScanning.getClient(context, options)
                        .startScan()
                        .addOnSuccessListener { barcode ->
                            val raw = barcode.rawValue.orEmpty()
                            val parsed = parsePairingUri(raw)
                            if (parsed != null) {
                                uriInput = raw
                                onConnectWifi(parsed)
                                onDismiss()
                            } else {
                                feedback = "QR scanned, but it is not a Linkly pairing code."
                            }
                        }
                        .addOnCanceledListener {
                            feedback = "QR scan canceled."
                        }
                        .addOnFailureListener { e ->
                            feedback = "QR scanner unavailable (${e.localizedMessage ?: "paste URI below"})."
                        }
                },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = LinklyPalette.AccentBlue),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, tint = Color.White)
                Spacer(Modifier.width(8.dp))
                Text("Scan PC QR Code", color = Color.White, fontWeight = FontWeight.SemiBold)
            }

            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                value = uriInput,
                onValueChange = { uriInput = it },
                label = { Text("Manual backup: linkly://pair?... URI") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(14.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = {
                        onConnectUsb()
                        onDismiss()
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Connect USB", color = LinklyPalette.TextPrimary)
                }

                Button(
                    onClick = {
                        val parsed = parsePairingUri(uriInput)
                        if (parsed != null) {
                            onConnectWifi(parsed)
                            onDismiss()
                        } else {
                            feedback = "Enter a valid linkly://pair?host=...&fp=... URI or tap Scan PC QR Code."
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E3A8A)),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Pair Wi-Fi", color = Color.White)
                }
            }

            if (isActiveOrReconnecting || savedPairingUri.isNotBlank()) {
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
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Disconnect", color = Color(0xFFFCA5A5))
                        }
                    }
                    if (savedPairingUri.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                uriInput = ""
                                onUnpair()
                                onDismiss()
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Unpair PC", color = Color(0xFFFBBF24))
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
