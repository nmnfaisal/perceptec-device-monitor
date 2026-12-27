package com.noman.device_monitor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.noman.device_monitor.domain.ConnectionState
import com.noman.device_monitor.domain.DeviceId
import com.noman.device_monitor.domain.DeviceState

@Composable
fun DetailScreen(
    deviceId: DeviceId,
    state: DeviceState,
    isRecording: Boolean,
    recordingStartedAt: Long?,
    now: Long,
    deviceCount: Int,
    onBack: () -> Unit,
    onStop: () -> Unit,
) {
    val detail = DisplayMapper.mapDetail(deviceId, state)

    val subtitle = if (isRecording) "Perceptec \u00B7 $deviceCount devices connected"
    else "Perceptec \u00B7 not recording"

    Column(modifier = Modifier.fillMaxSize().background(AppColors.bg)) {
        TopBar(subtitle = subtitle) {
            if (isRecording && recordingStartedAt != null) {
                val elapsed = (now - recordingStartedAt).coerceAtLeast(0)
                val secs = (elapsed / 1000) % 60
                val mins = (elapsed / 60_000) % 60
                val hrs = elapsed / 3_600_000
                val timeStr = "%02d:%02d:%02d".format(hrs, mins, secs)
                RecordingPill(timeText = timeStr)
                StopButton(onClick = onStop)
            }
        }

        if (detail.hadOverflow) {
            CriticalBanner("CRITICAL: Buffer overflow \u2014 data loss detected")
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            BackLink(onClick = onBack)

            Spacer(Modifier.height(16.dp))

            // Header: ID + meta + chip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    androidx.compose.material3.Text(
                        text = detail.id,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.text,
                    )
                    Spacer(Modifier.height(2.dp))
                    androidx.compose.material3.Text(
                        text = "${detail.type} \u00B7 ${detail.unit} \u00B7 Range ${detail.rangeMin}\u2013${detail.rangeMax}",
                        fontSize = 13.sp,
                        color = AppColors.text2,
                    )
                }
                StatusChip(state.connectionState)
            }

            Spacer(Modifier.height(20.dp))

            // Readout card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AppColors.surface, RoundedCornerShape(Radii.largeCard))
                    .border(1.dp, AppColors.border, RoundedCornerShape(Radii.largeCard))
                    .padding(vertical = 28.dp, horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                androidx.compose.material3.Text(
                    text = "CURRENT VALUE",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                    color = AppColors.text3,
                )
                Spacer(Modifier.height(8.dp))
                if (detail.valueText == "--") {
                    androidx.compose.material3.Text(
                        text = "--",
                        style = numericStyle(48.sp, FontWeight.Bold, AppColors.stale),
                    )
                } else {
                    val parts = detail.valueText.split(" ", limit = 2)
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        androidx.compose.material3.Text(
                            text = parts[0],
                            style = numericStyle(
                                48.sp,
                                FontWeight.Bold,
                                if (detail.isStale) AppColors.stale else AppColors.text,
                            ),
                        )
                        if (parts.size > 1) {
                            androidx.compose.material3.Text(
                                text = parts[1],
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppColors.text2,
                            )
                        }
                    }
                }
                if (detail.oorDetail.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Badge(detail.oorDetail, AppColors.oorWeak, AppColors.oorInk)
                }
            }

            Spacer(Modifier.height(24.dp))

            // 30-second stats
            SectionLabel("LAST 30 SECONDS")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StatCard("Min", detail.statsMin, modifier = Modifier.weight(1f))
                StatCard("Avg", detail.statsAvg, modifier = Modifier.weight(1f))
                StatCard("Max", detail.statsMax, modifier = Modifier.weight(1f))
                StatCard("Samples", "%,d".format(detail.sampleCount), modifier = Modifier.weight(1f))
            }

            Spacer(Modifier.height(24.dp))

            // Counters
            SectionLabel("COUNTERS SINCE START")
            val counterRows = listOf(
                listOf(
                    Triple("Received", detail.counters.received, AppColors.text),
                    Triple("Out of Range", detail.counters.outOfRange, AppColors.oor),
                ),
                listOf(
                    Triple("Lost", detail.counters.lost, AppColors.warn),
                    Triple("Missing", detail.counters.missing, AppColors.crit),
                ),
                listOf(
                    Triple("Broken", detail.counters.broken, AppColors.text),
                    Triple("Reconnects", detail.counters.reconnects, AppColors.text),
                ),
                listOf(
                    Triple("Restarts", detail.counters.restarts, AppColors.text),
                    Triple("INFO", detail.counters.info, AppColors.text),
                ),
                listOf(
                    Triple("WARN", detail.counters.warn, AppColors.warn),
                    Triple("ERROR", detail.counters.error, AppColors.crit),
                ),
            )

            for (row in counterRows) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    for ((label, value, color) in row) {
                        CounterRow(
                            label = label,
                            value = value,
                            valueColor = color,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CounterRow(
    label: String,
    value: Long,
    valueColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .padding(vertical = 6.dp)
            .border(
                width = 0.dp,
                color = androidx.compose.ui.graphics.Color.Transparent,
                shape = RoundedCornerShape(0.dp),
            ),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Text(
            text = label,
            fontSize = 13.sp,
            color = AppColors.text2,
        )
        androidx.compose.material3.Text(
            text = "%,d".format(value),
            style = numericStyle(14.sp, FontWeight.Bold, valueColor),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
