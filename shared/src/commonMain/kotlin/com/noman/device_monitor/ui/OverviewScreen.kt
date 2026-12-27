package com.noman.device_monitor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.noman.device_monitor.AppColors
import com.noman.device_monitor.Radii
import com.noman.device_monitor.domain.model.ConnectionState
import com.noman.device_monitor.domain.model.DeviceInfo
import com.noman.device_monitor.domain.model.SessionSummary
import com.noman.device_monitor.numericStyle
import com.noman.device_monitor.ui.common.Badge
import com.noman.device_monitor.ui.common.CountPill
import com.noman.device_monitor.ui.common.CriticalBanner
import com.noman.device_monitor.ui.common.DisplayMapper
import com.noman.device_monitor.ui.common.PrimaryButton
import com.noman.device_monitor.ui.common.RecordingPill
import com.noman.device_monitor.ui.common.SectionLabel
import com.noman.device_monitor.ui.common.StatCard
import com.noman.device_monitor.ui.common.StatusChip
import com.noman.device_monitor.ui.common.StopButton
import com.noman.device_monitor.ui.common.TopBar
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun OverviewScreen(
    uiState: AppUiState,
    onAction: (AppAction) -> Unit,
) {
    val subtitle = when (uiState) {
        is AppUiState.Recording -> uiState.subtitle
        is AppUiState.SessionComplete -> "Perceptec \u00B7 session ended"
        is AppUiState.Discovering -> "Perceptec \u00B7 not recording"
    }

    Column(modifier = Modifier.fillMaxSize().background(AppColors.bg)) {
        TopBar(subtitle = subtitle) {
            when (uiState) {
                is AppUiState.Recording -> {
                    for ((connState, count) in uiState.header.statusCounts) {
                        val dotColor = when (connState) {
                            ConnectionState.LIVE -> AppColors.live
                            ConnectionState.SILENT, ConnectionState.RECONNECTING -> AppColors.warn
                            ConnectionState.ERROR -> AppColors.crit
                            ConnectionState.CONNECTING -> AppColors.idle
                        }
                        CountPill(
                            label = connState.name.lowercase().replaceFirstChar { it.uppercase() },
                            count = count,
                            dotColor = dotColor,
                        )
                    }
                    RecordingPill(timeText = uiState.header.recordingTime)
                    StopButton(onClick = { onAction(AppAction.Stop) })
                }

                is AppUiState.SessionComplete -> {
                    PrimaryButton("View devices", onClick = { onAction(AppAction.ViewDevices) })
                    PrimaryButton("New session", onClick = { onAction(AppAction.Start) })
                }

                is AppUiState.Discovering -> {
                    if (uiState.devices.isNotEmpty()) {
                        StatusChip(ConnectionState.CONNECTING)
                        PrimaryButton("Start recording", onClick = { onAction(AppAction.Start) })
                    }
                }
            }
        }

        if (uiState is AppUiState.Recording && uiState.criticalError != null) {
            CriticalBanner(uiState.criticalError)
        }

        when (uiState) {
            is AppUiState.SessionComplete -> {
                SummaryView(uiState.summary, uiState.deviceCount, uiState.startedAt, uiState.endedAt)
            }
            is AppUiState.Discovering -> {
                DiscoveryView(uiState.devices)
            }
            is AppUiState.Recording -> {
                TileGrid(uiState.tiles, onAction)
            }
        }
    }
}

@Composable
private fun TileGrid(tiles: List<TileEntry>, onAction: (AppAction) -> Unit) {
    Column(modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp)) {
        SectionLabel("DEVICES")
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 236.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(tiles, key = { it.deviceId.value }) { entry ->
                DeviceTile(entry.display, entry.connectionState) {
                    onAction(AppAction.SelectDevice(entry.deviceId))
                }
            }
        }
    }
}

@Composable
private fun DeviceTile(
    tile: DisplayMapper.TileDisplay,
    connectionState: ConnectionState,
    onClick: () -> Unit,
) {
    val accentColor = when (tile.severity) {
        DisplayMapper.Severity.CRITICAL -> AppColors.crit
        DisplayMapper.Severity.WARNING -> AppColors.warn
        DisplayMapper.Severity.NORMAL ->
            if (connectionState == ConnectionState.CONNECTING) AppColors.idle else AppColors.live
    }

    Box(
        modifier = Modifier
            .height(152.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radii.tile))
            .background(AppColors.surface)
            .border(1.dp, AppColors.border, RoundedCornerShape(Radii.tile))
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .fillMaxHeight()
                .background(accentColor)
                .align(Alignment.CenterStart)
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 15.dp, top = 14.dp, end = 16.dp, bottom = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = tile.id,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.text,
                        maxLines = 1,
                    )
                    if (tile.type.isNotEmpty()) {
                        Text(
                            text = tile.type.uppercase(),
                            fontSize = 10.5.sp,
                            color = AppColors.text3,
                            maxLines = 1,
                        )
                    }
                }
                StatusChip(connectionState)
            }

            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                if (tile.valueText == "--") {
                    Text(
                        text = "--",
                        style = numericStyle(34.sp, FontWeight.Bold, AppColors.stale),
                    )
                } else {
                    val parts = tile.valueText.split(" ", limit = 2)
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = parts[0],
                            style = numericStyle(
                                34.sp,
                                FontWeight.Bold,
                                if (tile.isStale) AppColors.stale else AppColors.text,
                            ),
                        )
                        if (parts.size > 1) {
                            Text(
                                text = parts[1],
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppColors.text2,
                            )
                        }
                    }
                }
            }

            Box(
                modifier = Modifier.height(24.dp).fillMaxWidth(),
                contentAlignment = Alignment.CenterStart,
            ) {
                when {
                    tile.hadOverflow -> Badge("BUFFER OVERFLOW", AppColors.critWeak, AppColors.critInk)
                    tile.isOutOfRange -> Badge("OUT OF RANGE", AppColors.oorWeak, AppColors.oorInk)
                    tile.footNote.isNotEmpty() -> Text(
                        text = tile.footNote,
                        fontSize = 11.sp,
                        color = AppColors.text3,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun DiscoveryView(devices: List<DeviceInfo>) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(80.dp))
        Text(
            text = "Ready to record",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            color = AppColors.text,
        )
        Spacer(Modifier.height(8.dp))
        if (devices.isEmpty()) {
            Text(
                text = "Discovering devices\u2026",
                fontSize = 14.sp,
                color = AppColors.text2,
            )
        } else {
            Text(
                text = "${devices.size} devices discovered. Connections open when you press Start \u2014 nothing is recorded until then.",
                fontSize = 14.sp,
                color = AppColors.text2,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 480.dp),
            )
            Spacer(Modifier.height(28.dp))
            SectionLabel("DISCOVERED DEVICES")
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.widthIn(max = 520.dp),
            ) {
                items(devices, key = { it.id.value }) { info ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(AppColors.surface, RoundedCornerShape(Radii.small))
                            .border(1.dp, AppColors.border, RoundedCornerShape(Radii.small))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(7.dp)
                                .background(AppColors.idle, CircleShape)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = info.id.value,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppColors.text,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = ":${info.port}",
                            fontSize = 12.sp,
                            color = AppColors.text3,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryView(
    summary: SessionSummary,
    deviceCount: Int,
    startedAt: Long?,
    endedAt: Long?,
) {
    val durationText = if (startedAt != null && endedAt != null) {
        val elapsed = (endedAt - startedAt).coerceAtLeast(0)
        val secs = (elapsed / 1000) % 60
        val mins = (elapsed / 60_000) % 60
        val hrs = elapsed / 3_600_000
        "%02d:%02d:%02d".format(hrs, mins, secs)
    } else "--:--:--"

    val endTimeText = if (endedAt != null) {
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        fmt.format(Date(endedAt))
    } else ""

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(48.dp))

        Column(
            modifier = Modifier
                .widthIn(max = 580.dp)
                .fillMaxWidth()
                .background(AppColors.surface, RoundedCornerShape(Radii.largeCard))
                .border(1.dp, AppColors.border, RoundedCornerShape(Radii.largeCard))
                .padding(28.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Session summary",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.text,
                )
                StatusChip(ConnectionState.LIVE)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Duration $durationText \u00B7 $deviceCount devices \u00B7 ended $endTimeText",
                fontSize = 13.sp,
                color = AppColors.text2,
            )
            Spacer(Modifier.height(24.dp))

            val stats = listOf(
                Triple("Received", "%,d".format(summary.received), AppColors.text),
                Triple("Out of Range", "%,d".format(summary.outOfRange), AppColors.oor),
                Triple("Lost", "%,d".format(summary.lost), AppColors.warn),
                Triple("Missing", "%,d".format(summary.missing), AppColors.crit),
                Triple("Broken", "%,d".format(summary.broken), AppColors.text),
                Triple("Restarts", "%,d".format(summary.restarts), AppColors.text),
                Triple("INFO", "%,d".format(summary.info), AppColors.text),
                Triple("WARN", "%,d".format(summary.warn), AppColors.warn),
                Triple("ERROR", "%,d".format(summary.error), AppColors.crit),
            )

            val rows = stats.chunked(3)
            for (row in rows) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    for ((label, value, color) in row) {
                        StatCard(
                            label = label,
                            value = value,
                            valueColor = color,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }

        Spacer(Modifier.height(16.dp))
        Text(
            text = "Saved to ~/.device-monitor/device-monitor.db \u00B7 every value, status and anomaly recorded before acknowledgement.",
            fontSize = 12.sp,
            color = AppColors.text3,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 580.dp),
        )
    }
}
