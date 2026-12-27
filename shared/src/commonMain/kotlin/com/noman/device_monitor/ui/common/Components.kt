package com.noman.device_monitor.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.noman.device_monitor.AppColors
import com.noman.device_monitor.Radii
import com.noman.device_monitor.domain.model.ConnectionState
import com.noman.device_monitor.numericStyle
import com.noman.device_monitor.sectionLabelStyle

@Composable
fun StatusChip(connectionState: ConnectionState) {
    val (bg, ink, dot, label) = when (connectionState) {
        ConnectionState.LIVE -> ChipColors(AppColors.liveWeak, AppColors.liveInk, AppColors.live, "Live")
        ConnectionState.SILENT -> ChipColors(AppColors.warnWeak, AppColors.warnInk, AppColors.warn, "Silent")
        ConnectionState.RECONNECTING -> ChipColors(AppColors.warnWeak, AppColors.warnInk, AppColors.warn, "Reconnecting")
        ConnectionState.ERROR -> ChipColors(AppColors.critWeak, AppColors.critInk, AppColors.crit, "Error")
        ConnectionState.CONNECTING -> ChipColors(AppColors.chipIdleBg, AppColors.text2, AppColors.idle, "Connecting")
    }
    Row(
        modifier = Modifier
            .background(bg, RoundedCornerShape(Radii.pill))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            Modifier
                .size(7.dp)
                .background(dot, CircleShape)
        )
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = ink,
            maxLines = 1,
        )
    }
}

private data class ChipColors(val bg: Color, val ink: Color, val dot: Color, val label: String)

@Composable
fun Badge(text: String, bgColor: Color, textColor: Color) {
    Text(
        text = text,
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.6.sp,
        color = textColor,
        maxLines = 1,
        modifier = Modifier
            .background(bgColor, RoundedCornerShape(Radii.badge))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
fun RecordingPill(timeText: String) {
    Row(
        modifier = Modifier
            .background(AppColors.critWeak, RoundedCornerShape(Radii.pill))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .size(8.dp)
                .background(AppColors.crit, CircleShape)
        )
        Text(
            text = "REC $timeText",
            style = numericStyle(11.sp, FontWeight.Bold, AppColors.critInk),
            maxLines = 1,
        )
    }
}

@Composable
fun CountPill(label: String, count: Int, dotColor: Color) {
    Row(
        modifier = Modifier
            .background(AppColors.surface, RoundedCornerShape(Radii.pill))
            .border(1.dp, AppColors.border, RoundedCornerShape(Radii.pill))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            Modifier
                .size(7.dp)
                .background(dotColor, CircleShape)
        )
        Text(
            text = label,
            fontSize = 11.sp,
            color = AppColors.text2,
            maxLines = 1,
        )
        Text(
            text = "$count",
            style = numericStyle(11.sp, FontWeight.Bold, AppColors.text),
            maxLines = 1,
        )
    }
}

@Composable
fun SectionLabel(text: String) {
    Text(
        text = text,
        style = sectionLabelStyle(),
        modifier = Modifier.padding(bottom = 10.dp),
    )
}

@Composable
fun StatCard(
    label: String,
    value: String,
    valueColor: Color = AppColors.text,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(AppColors.surface2, RoundedCornerShape(Radii.statCard))
            .border(1.dp, AppColors.border, RoundedCornerShape(Radii.statCard))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(
            text = label.uppercase(),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
            color = AppColors.text3,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = value,
            style = numericStyle(26.sp, FontWeight.Bold, valueColor),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun TopBar(
    subtitle: String,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppColors.surface)
            .border(width = 1.dp, color = AppColors.border, shape = RoundedCornerShape(0.dp))
            .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Brand icon
        Box(
            modifier = Modifier
                .size(32.dp)
                .background(AppColors.primary, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "DM",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                text = "Device Monitor",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = AppColors.text,
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = AppColors.text3,
            )
        }
        Spacer(Modifier.weight(1f))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = actions,
        )
    }
}

@Composable
fun CriticalBanner(message: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppColors.critWeak)
            .border(width = 1.dp, color = AppColors.critLine)
            .padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(8.dp)
                .background(AppColors.crit, CircleShape)
        )
        Text(
            text = message,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = AppColors.critInk,
        )
    }
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = AppColors.primary,
            contentColor = Color.White,
        ),
        shape = RoundedCornerShape(Radii.small),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
    ) {
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun StopButton(onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.crit),
        border = BorderStroke(1.dp, AppColors.critLine),
        shape = RoundedCornerShape(Radii.small),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
    ) {
        Text("Stop", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun BackLink(onClick: () -> Unit) {
    Text(
        text = "\u2190 All devices",
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = AppColors.primary,
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .padding(4.dp),
    )
}
