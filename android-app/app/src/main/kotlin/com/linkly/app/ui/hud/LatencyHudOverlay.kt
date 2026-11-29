package com.linkly.app.ui.hud

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linkly.app.net.LatencySnapshot

@Composable
fun LatencyHudOverlay(
    snapshot: LatencySnapshot,
    modifier: Modifier = Modifier
) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xD6080E1B), RoundedCornerShape(14.dp))
            .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            text = "RTT %.1fms · p95 %.1fms".format(snapshot.rttMs, snapshot.p95Ms),
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            color = Color(0xFF93C5FD)
        )
        Text(
            text = "%d pkt/s · drops %d".format(snapshot.packetsPerSec, snapshot.droppedPackets),
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            color = if (snapshot.droppedPackets == 0L) Color(0xFF34D399) else Color(0xFFFBBF24)
        )
    }
}
