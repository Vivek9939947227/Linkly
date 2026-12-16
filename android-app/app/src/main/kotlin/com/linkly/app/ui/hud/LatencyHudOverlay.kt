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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linkly.app.net.LatencySnapshot
import com.linkly.app.ui.theme.LinklyPalette

@Composable
fun LatencyHudOverlay(
    snapshot: LatencySnapshot,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(999.dp)
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.horizontalGradient(
                    colors = listOf(LinklyPalette.GlassFillTop, LinklyPalette.GlassFillBottom)
                ),
                shape
            )
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(LinklyPalette.SpecularRimTopLeft, LinklyPalette.SpecularRimBottomRight)
                ),
                shape = shape
            )
            .padding(horizontal = 16.dp, vertical = 9.dp)
    ) {
        Text(
            text = "RTT %.1fms · p95 %.1fms".format(snapshot.rttMs, snapshot.p95Ms),
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            color = LinklyPalette.TextSecondary
        )
        Text(
            text = "%d pkt/s · drops %d".format(snapshot.packetsPerSec, snapshot.droppedPackets),
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            color = if (snapshot.droppedPackets == 0L) LinklyPalette.ConnectedEmerald else LinklyPalette.WarningAmber
        )
    }
}
