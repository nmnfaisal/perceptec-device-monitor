package com.noman.device_monitor.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.noman.device_monitor.domain.*

@Composable
fun OverviewScreen(
    state: MonitorState,
    discoveredDevices: List<DeviceGateway.DeviceInfo>,
    summary: SessionSummary?,
    recordingStartedAt: Long?,
    now: Long,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onDeviceClick: (DeviceId) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {

        if (state.criticalError != null) {
            Surface(
                color = AppColors.criticalBanner,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            ) {
                Text(
                    text = state.criticalError.orEmpty(),
                    color = Color.White,
                    modifier = Modifier.padding(12.dp),
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        if (state.isRunning && recordingStartedAt != null) {
            val header = DisplayMapper.mapHeader(state, recordingStartedAt, now)
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Recording ${header.recordingTime}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((connState, count) in header.statusCounts) {
                        val color = when (connState) {
                            ConnectionState.LIVE -> AppColors.normalBorder
                            ConnectionState.SILENT, ConnectionState.RECONNECTING -> AppColors.warningBorder
                            ConnectionState.ERROR -> AppColors.criticalBorder
                            else -> Color.Gray
                        }
                        Text(
                            text = "${connState.name}: $count",
                            fontSize = 12.sp,
                            color = color,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
            HorizontalDivider(modifier = Modifier.padding(bottom = 8.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            if (!state.isRunning && discoveredDevices.isNotEmpty() && summary == null) {
                Button(onClick = onStart) { Text("Start") }
            }
            if (state.isRunning) {
                OutlinedButton(onClick = onStop) { Text("Stop") }
            }
            if (summary != null && !state.isRunning) {
                Button(onClick = onStart) { Text("New Session") }
            }
        }

        if (summary != null && !state.isRunning) {
            SummaryCard(summary)
            Spacer(modifier = Modifier.height(12.dp))
        }

        if (!state.isRunning && summary == null) {
            if (discoveredDevices.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Discovering devices...", style = MaterialTheme.typography.bodyLarge)
                }
            } else {
                Text("Discovered Devices", style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(bottom = 8.dp))
                discoveredDevices.forEach { info ->
                    Text("  ${info.id.value}", style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 2.dp))
                }
            }
        } else {
            val tileList = state.devices.map { (id, ds) -> id to DisplayMapper.mapTile(id, ds) }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 200.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(tileList, key = { it.first.value }) { (deviceId, tile) ->
                    DeviceTile(tile) { onDeviceClick(deviceId) }
                }
            }
        }
    }
}

@Composable
private fun DeviceTile(tile: DisplayMapper.TileDisplay, onClick: () -> Unit) {
    val (bg, border) = when (tile.severity) {
        DisplayMapper.Severity.NORMAL -> AppColors.normalBg to AppColors.normalBorder
        DisplayMapper.Severity.WARNING -> AppColors.warningBg to AppColors.warningBorder
        DisplayMapper.Severity.CRITICAL -> AppColors.criticalBg to AppColors.criticalBorder
    }

    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = bg),
        border = BorderStroke(1.dp, border),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(tile.id, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(tile.connectionLabel, fontSize = 11.sp, color = border)
            }
            if (tile.type.isNotEmpty()) {
                Text(tile.type, fontSize = 11.sp, color = Color.Gray)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = tile.valueText,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = if (tile.isStale) AppColors.staleText else Color.Unspecified,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
            if (tile.isOutOfRange) {
                Text("OUT OF RANGE", fontSize = 10.sp, color = AppColors.outOfRangeBadge,
                    fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center)
            }
            if (tile.hadOverflow) {
                Text("BUFFER OVERFLOW", fontSize = 10.sp, color = AppColors.criticalBanner,
                    fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun SummaryCard(summary: SessionSummary) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Session Summary", style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
            val rows = listOf(
                "Received" to summary.received,
                "Out of Range" to summary.outOfRange,
                "Lost" to summary.lost,
                "Missing" to summary.missing,
                "Broken" to summary.broken,
                "Restarts" to summary.restarts,
                "INFO" to summary.info,
                "WARN" to summary.warn,
                "ERROR" to summary.error,
            )
            for ((label, value) in rows) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(label, fontSize = 13.sp)
                    Text(value.toString(), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}
