package com.harkenizer.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harkenizer.app.data.GeminiUsageSnapshot
import com.harkenizer.app.data.RecordingStorageSummary
import com.harkenizer.app.data.TranscriptEntity
import com.harkenizer.app.data.UsageChartAggregator
import com.harkenizer.app.data.UsageChartBucket
import com.harkenizer.app.data.UsageChartMetric
import com.harkenizer.app.data.UsagePeriod
import com.harkenizer.app.data.formatDurationShort
import com.harkenizer.app.data.formatHumanBytes
import com.harkenizer.app.ui.theme.AmberAccent
import java.util.Locale

/**
 * Compact circular pie/donut gauge placed in the top-right corner of the app,
 * showing how much of your monthly Google AI Pro Gemini credit remains.
 * Tap to open the detailed breakdown dialog.
 */
@Composable
fun CornerUsagePieBadge(
    usage: GeminiUsageSnapshot,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp
) {
    val activeColor = usageColorForFraction(usage.remainingFraction)
    val trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f),
        shape = CircleShape,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.size(size - 6.dp)) {
                val strokeWidth = 5.dp.toPx()
                val inset = strokeWidth / 2f
                val arcSize = Size(this.size.width - strokeWidth, this.size.height - strokeWidth)
                val topLeft = Offset(inset, inset)

                // Used portion (background track)
                drawArc(
                    color = trackColor,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokeWidth)
                )

                // Remaining credit slice
                val sweep = (usage.remainingFraction * 360f).coerceIn(0f, 360f)
                if (sweep > 0f) {
                    drawArc(
                        color = activeColor,
                        startAngle = -90f,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                    )
                }
            }

            Text(
                text = "${usage.remainingPercent}%",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = activeColor
            )
        }
    }
}

@Composable
fun UsageDetailsDialog(
    usage: GeminiUsageSnapshot,
    storageSummary: RecordingStorageSummary = RecordingStorageSummary(),
    transcripts: List<TranscriptEntity> = emptyList(),
    onUpdateBudget: (Double) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    var budgetText by remember(usage.monthlyBudgetUsd) {
        mutableStateOf("%.2f".format(Locale.US, usage.monthlyBudgetUsd))
    }
    var selectedPeriod by remember { mutableStateOf(UsagePeriod.DAILY) }
    var selectedMetric by remember { mutableStateOf(UsageChartMetric.SPEND) }

    val chartBuckets = remember(selectedPeriod, usage.dailyHistory, transcripts) {
        UsageChartAggregator.buildBuckets(
            period = selectedPeriod,
            dailyHistory = usage.dailyHistory,
            transcripts = transcripts
        )
    }

    val remainingColor = usageColorForFraction(usage.remainingFraction)
    val surfaceColor = MaterialTheme.colorScheme.surface
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val primaryColor = MaterialTheme.colorScheme.primary
    val subtleText = MaterialTheme.colorScheme.onSurfaceVariant
    val cardVariant = MaterialTheme.colorScheme.surfaceVariant

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                text = "Usage & Storage Statistics",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Big Pie Chart
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(136.dp)) {
                    Canvas(modifier = Modifier.size(128.dp)) {
                        val remainingSweep = (usage.remainingFraction * 360f).coerceIn(0f, 360f)
                        val usedSweep = 360f - remainingSweep

                        if (remainingSweep > 0f) {
                            drawArc(
                                color = remainingColor,
                                startAngle = -90f,
                                sweepAngle = remainingSweep,
                                useCenter = true
                            )
                        }
                        if (usedSweep > 0f) {
                            drawArc(
                                color = secondaryColor.copy(alpha = 0.35f),
                                startAngle = -90f + remainingSweep,
                                sweepAngle = usedSweep,
                                useCenter = true
                            )
                        }
                        drawCircle(
                            color = surfaceColor,
                            radius = size.minDimension * 0.33f
                        )
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "${usage.remainingPercent}%",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = remainingColor
                        )
                        Text(
                            text = "left",
                            style = MaterialTheme.typography.labelSmall,
                            color = subtleText
                        )
                    }
                }

                Text(
                    text = "$%.2f left of $%.2f (%s)".format(
                        Locale.US,
                        usage.remainingUsd,
                        usage.monthlyBudgetUsd,
                        usage.monthKey
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )

                // Stats breakdown (API + local storage)
                Surface(
                    color = cardVariant,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatRow(
                            label = "Estimated Used This Month",
                            value = "$%.4f".format(Locale.US, usage.estimatedSpendUsd),
                            valueColor = primaryColor
                        )
                        StatRow(
                            label = "Summaries Generated",
                            value = "${usage.summaryCalls} (${formatTokens(usage.summaryInputTokens + usage.summaryOutputTokens)} tok)"
                        )
                        StatRow(
                            label = "Gemini Live Voice",
                            value = "%.1f min".format(Locale.US, usage.totalLiveMinutes)
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                            modifier = Modifier.padding(vertical = 2.dp)
                        )
                        StatRow(
                            label = "Total Recordings Size",
                            value = "${formatHumanBytes(storageSummary.totalBytes)} (${storageSummary.totalRecordings} files)",
                            valueColor = secondaryColor
                        )
                        StatRow(
                            label = "Total Recorded Time",
                            value = formatDurationShort(storageSummary.totalDurationSeconds)
                        )
                    }
                }

                // Graphical Daily / Weekly / Monthly Usage Breakdown
                Surface(
                    color = cardVariant,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Usage Over Time",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            UsagePeriod.entries.forEach { period ->
                                FilterChip(
                                    selected = selectedPeriod == period,
                                    onClick = { selectedPeriod = period },
                                    label = { Text(period.label, fontSize = 12.sp) }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            UsageChartMetric.entries.forEach { metric ->
                                FilterChip(
                                    selected = selectedMetric == metric,
                                    onClick = { selectedMetric = metric },
                                    label = { Text(metric.label, fontSize = 12.sp) }
                                )
                            }
                        }

                        UsageBarChart(
                            buckets = chartBuckets,
                            metric = selectedMetric,
                            barColor = if (selectedMetric == UsageChartMetric.SPEND) primaryColor else secondaryColor
                        )

                        val windowSpend = chartBuckets.sumOf { it.spendUsd }
                        val windowMinutes = chartBuckets.sumOf { it.recordingMinutes }
                        Text(
                            text = "${selectedPeriod.label} window: $%.3f spend • %.1f min recorded".format(
                                Locale.US,
                                windowSpend,
                                windowMinutes
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = subtleText
                        )
                    }
                }

                HorizontalDivider(color = cardVariant)

                // Editable monthly credit amount (default $10 Google AI Pro monthly credit)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = budgetText,
                        onValueChange = { budgetText = it },
                        label = { Text("Monthly Credit ($)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            budgetText.toDoubleOrNull()?.let { onUpdateBudget(it) }
                        }
                    ) {
                        Text("Set")
                    }
                }

                Text(
                    text = "Google doesn't provide a direct balance lookup API for consumer Google AI Pro plans, so Harkenizer estimates your app tokens & voice minutes locally against your monthly budget (auto-resets on the 1st).",
                    style = MaterialTheme.typography.labelSmall,
                    color = subtleText
                )

                Spacer(Modifier.height(2.dp))
                OutlinedButton(
                    onClick = onReset,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Reset This Month's Counter")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        }
    )
}

@Composable
private fun UsageBarChart(
    buckets: List<UsageChartBucket>,
    metric: UsageChartMetric,
    barColor: Color
) {
    if (buckets.isEmpty()) return
    val values = buckets.map {
        when (metric) {
            UsageChartMetric.SPEND -> it.spendUsd
            UsageChartMetric.RECORDING_MINUTES -> it.recordingMinutes
        }
    }
    val maxValue = (values.maxOrNull() ?: 0.0).coerceAtLeast(0.0001)
    val trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    val gridColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // Value labels above bars
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            values.forEach { v ->
                val text = when {
                    v <= 0.0 -> ""
                    metric == UsageChartMetric.SPEND && v < 0.01 -> String.format(Locale.US, "%.3f", v)
                    metric == UsageChartMetric.SPEND -> String.format(Locale.US, "$%.2f", v)
                    v >= 10.0 -> String.format(Locale.US, "%.0fm", v)
                    else -> String.format(Locale.US, "%.1fm", v)
                }
                Text(
                    text = text,
                    fontSize = 9.sp,
                    color = labelColor,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Bar canvas
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(92.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val count = buckets.size
                val slotWidth = size.width / count
                val barWidth = (slotWidth * 0.54f).coerceIn(8.dp.toPx(), 26.dp.toPx())
                val chartHeight = size.height - 2.dp.toPx()

                // Baseline + mid guideline
                drawLine(
                    color = gridColor,
                    start = Offset(0f, chartHeight),
                    end = Offset(size.width, chartHeight),
                    strokeWidth = 1.dp.toPx()
                )
                drawLine(
                    color = gridColor.copy(alpha = 0.5f),
                    start = Offset(0f, chartHeight * 0.5f),
                    end = Offset(size.width, chartHeight * 0.5f),
                    strokeWidth = 0.75.dp.toPx()
                )

                values.forEachIndexed { index, raw ->
                    val centerX = slotWidth * index + slotWidth / 2f
                    val left = centerX - barWidth / 2f

                    // Background track slot
                    drawRoundRect(
                        color = trackColor,
                        topLeft = Offset(left, 0f),
                        size = Size(barWidth, chartHeight),
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                    )

                    val fraction = (raw / maxValue).toFloat().coerceIn(0f, 1f)
                    if (raw > 0.0) {
                        val h = (chartHeight * fraction).coerceAtLeast(4.dp.toPx())
                        val activeColor = if (index == count - 1) barColor else barColor.copy(alpha = 0.78f)
                        drawRoundRect(
                            color = activeColor,
                            topLeft = Offset(left, chartHeight - h),
                            size = Size(barWidth, h),
                            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                        )
                    }
                }
            }
        }

        // X-axis labels
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            buckets.forEachIndexed { idx, bucket ->
                Text(
                    text = bucket.label,
                    fontSize = 10.sp,
                    fontWeight = if (idx == buckets.lastIndex) FontWeight.Bold else FontWeight.Normal,
                    color = if (idx == buckets.lastIndex) MaterialTheme.colorScheme.onSurface else labelColor,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun StatRow(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = valueColor)
    }
}

@Composable
private fun usageColorForFraction(remainingFraction: Float): Color {
    return when {
        remainingFraction > 0.40f -> MaterialTheme.colorScheme.tertiary
        remainingFraction > 0.15f -> AmberAccent
        else -> MaterialTheme.colorScheme.error
    }
}

private fun formatTokens(tokens: Long): String {
    return when {
        tokens >= 1_000_000L -> "%.1fM".format(Locale.US, tokens / 1_000_000.0)
        tokens >= 1_000L -> "%.1fK".format(Locale.US, tokens / 1_000.0)
        else -> tokens.toString()
    }
}
