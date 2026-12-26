package com.noman.device_monitor.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.noman.device_monitor.domain.DeviceId
import com.noman.device_monitor.domain.DeviceState

@Composable
fun DetailScreen(
    deviceId: DeviceId,
    state: DeviceState,
    onBack: () -> Unit,
) {
    val detail = DisplayMapper.mapDetail(deviceId, state)

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
    ) {
        TextButton(onClick = onBack) {
            Text("\u2190 Back to Overview")
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (detail.hadOverflow) {
            Surface(
                color = AppColors.criticalBanner,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            ) {
                Text(
                    text = "CRITICAL: Buffer Overflow \u2014 Data Loss Detected",
                    color = Color.White,
                    modifier = Modifier.padding(12.dp),
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Column {
                Text(detail.id, style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold)
                Text("${detail.type}  \u00B7  ${detail.unit}  \u00B7  Range: ${detail.rangeMin}\u2013${detail.rangeMax}",
                    fontSize = 13.sp, color = Color.Gray)
            }
            val (_, border) = severityColors(detail.severity)
            Text(detail.connectionLabel, fontSize = 13.sp, color = border,
                fontWeight = FontWeight.Medium)
        }

        Spacer(modifier = Modifier.height(16.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(
                modifier = Modifier.padding(16.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Current Value", fontSize = 12.sp, color = Color.Gray)
                Text(
                    text = detail.valueText,
                    fontSize = 36.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (detail.isStale) AppColors.staleText else Color.Unspecified,
                )
                if (detail.isOutOfRange) {
                    Text("OUT OF RANGE", fontSize = 12.sp, color = AppColors.outOfRangeBadge,
                        fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text("30-Second Window", style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(4.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            StatBox("Min", detail.statsMin)
            StatBox("Avg", detail.statsAvg)
            StatBox("Max", detail.statsMax)
            StatBox("Samples", detail.sampleCount.toString())
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text("Counters", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(4.dp))

        val rows = listOf(
            "Received" to detail.counters.received,
            "Out of Range" to detail.counters.outOfRange,
            "INFO" to detail.counters.info,
            "WARN" to detail.counters.warn,
            "ERROR" to detail.counters.error,
            "Broken" to detail.counters.broken,
            "Lost" to detail.counters.lost,
            "Reconnects" to detail.counters.reconnects,
            "Restarts" to detail.counters.restarts,
            "Missing" to detail.counters.missing,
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

@Composable
private fun StatBox(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, fontSize = 11.sp, color = Color.Gray)
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

private fun severityColors(severity: DisplayMapper.Severity): Pair<Color, Color> = when (severity) {
    DisplayMapper.Severity.NORMAL -> AppColors.normalBg to AppColors.normalBorder
    DisplayMapper.Severity.WARNING -> AppColors.warningBg to AppColors.warningBorder
    DisplayMapper.Severity.CRITICAL -> AppColors.criticalBg to AppColors.criticalBorder
}
