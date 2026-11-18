package com.example.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.dsp.AutoEqState
import com.example.dsp.DspRackTab
import com.example.dsp.DynamicsState
import com.example.dsp.MeteringData
import com.example.dsp.StaticEqState
import com.example.dsp.UiModuleSize
import com.example.dsp.VisualizerMode
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.PlusJakartaFontFamily
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioBorderSubtle
import com.example.ui.theme.StudioCardAnthracite
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioGreenMeter
import com.example.ui.theme.StudioOledBlack
import com.example.ui.theme.StudioSignalRed
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioSurfaceGlass
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Adaptive Precision dBFS Peak/RMS & AGC Telemetry Module.
 * Scales seamlessly between COMPACT (slim ribbon), STANDARD (dual stereo meters),
 * and EXPANDED (full HiFi Nerd mastering bridge).
 */
@Composable
fun PrecisionMeterBar(
    metering: MeteringData,
    displaySize: UiModuleSize = UiModuleSize.STANDARD,
    primaryAccent: Color = StudioCyan,
    modifier: Modifier = Modifier
) {
    Surface(
        color = StudioCardAnthracite,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, StudioBorderSubtle, RoundedCornerShape(16.dp))
            .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
            .testTag("precision_meter_bar")
    ) {
        when (displaySize) {
            UiModuleSize.COMPACT -> CompactMeterRibbon(
                metering = metering,
                primaryAccent = primaryAccent
            )
            UiModuleSize.STANDARD -> StandardMeterBridge(
                metering = metering,
                primaryAccent = primaryAccent
            )
            UiModuleSize.EXPANDED -> ExpandedHiFiMeterBridge(
                metering = metering,
                primaryAccent = primaryAccent
            )
        }
    }
}

@Composable
private fun CompactMeterRibbon(
    metering: MeteringData,
    primaryAccent: Color
) {
    val maxPeak = max(metering.peakLeftDb, metering.peakRightDb)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Mini Stereo Peak Bar + Peak Value
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = "PEAK",
                color = StudioTextSecondary,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
            Canvas(
                modifier = Modifier
                    .width(64.dp)
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(StudioOledBlack)
            ) {
                val norm = ((maxPeak + 60f) / 60f).coerceIn(0f, 1f)
                val barColor = when {
                    norm > 0.92f -> StudioSignalRed
                    norm > 0.75f -> StudioAmber
                    else -> primaryAccent
                }
                drawRoundRect(
                    color = barColor,
                    size = Size(size.width * norm, size.height),
                    cornerRadius = CornerRadius(4f, 4f)
                )
            }
            Text(
                text = String.format(Locale.US, "%5.1f dB", maxPeak),
                color = StudioTextPrimary,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }

        // AGC Gain + Frozen badge
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = String.format(Locale.US, "AGC %+4.1fdB", metering.currentAgcGainDb),
                color = if (metering.currentAgcGainDb > 0.2f) StudioAmber else primaryAccent,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("agc_gain_value")
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (metering.isAgcFrozen) StudioAmber.copy(alpha = 0.2f) else StudioSurfaceElevated)
                    .padding(horizontal = 5.dp, vertical = 2.dp)
                    .testTag("agc_frozen_indicator")
            ) {
                Text(
                    text = if (metering.isAgcFrozen) "FROZEN" else "AUTO",
                    color = if (metering.isAgcFrozen) StudioAmber else StudioTextMuted,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        // Limiter GR
        Text(
            text = String.format(Locale.US, "GR %4.1fdB", metering.limiterGainReductionDb),
            color = if (metering.limiterGainReductionDb < -0.1f) StudioSignalRed else StudioTextSecondary,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag("limiter_gr_value")
        )
    }
}

@Composable
private fun StandardMeterBridge(
    metering: MeteringData,
    primaryAccent: Color
) {
    Column(
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StereoChannelLedRow(
            channelLabel = "L",
            peakDb = metering.peakLeftDb,
            rmsDb = metering.rmsLeftDb,
            segments = 32,
            primaryAccent = primaryAccent
        )
        StereoChannelLedRow(
            channelLabel = "R",
            peakDb = metering.peakRightDb,
            rmsDb = metering.rmsRightDb,
            segments = 32,
            primaryAccent = primaryAccent
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "AGC GAIN",
                    color = StudioTextSecondary,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = String.format(Locale.US, "%+5.1f dB", metering.currentAgcGainDb),
                    color = if (metering.currentAgcGainDb > 0.2f) StudioAmber else primaryAccent,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("agc_gain_value")
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (metering.isAgcFrozen) StudioAmber.copy(alpha = 0.22f) else StudioSurfaceElevated)
                        .border(
                            1.dp,
                            if (metering.isAgcFrozen) StudioAmber else StudioBorderSubtle,
                            RoundedCornerShape(6.dp)
                        )
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                        .testTag("agc_frozen_indicator")
                ) {
                    Text(
                        text = if (metering.isAgcFrozen) "FROZEN" else "TRACKING",
                        color = if (metering.isAgcFrozen) StudioAmber else StudioTextMuted,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "LIM GR",
                    color = StudioTextSecondary,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
                Canvas(
                    modifier = Modifier
                        .width(68.dp)
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(StudioOledBlack)
                ) {
                    val grAbs = abs(metering.limiterGainReductionDb).coerceIn(0f, 12f)
                    val fraction = (grAbs / 12f).coerceIn(0f, 1f)
                    val barWidth = size.width * fraction
                    drawRect(
                        color = StudioSignalRed,
                        topLeft = Offset(size.width - barWidth, 0f),
                        size = Size(barWidth, size.height)
                    )
                }
                Text(
                    text = String.format(Locale.US, "%5.1f dB", metering.limiterGainReductionDb),
                    color = if (metering.limiterGainReductionDb < -0.1f) StudioSignalRed else StudioTextSecondary,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("limiter_gr_value")
                )
            }
        }
    }
}

@Composable
private fun ExpandedHiFiMeterBridge(
    metering: MeteringData,
    primaryAccent: Color
) {
    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "MASTERING TELEMETRY BRIDGE · 64-BIT FLOAT32",
                color = primaryAccent,
                fontFamily = SpaceGroteskFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
            Text(
                text = String.format(Locale.US, "SUB 20-80Hz: %5.1f dBFS", metering.subBassEnergyDb),
                color = StudioAmber,
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp
            )
        }

        StereoChannelLedRow(
            channelLabel = "L",
            peakDb = metering.peakLeftDb,
            rmsDb = metering.rmsLeftDb,
            segments = 44,
            primaryAccent = primaryAccent
        )
        StereoChannelLedRow(
            channelLabel = "R",
            peakDb = metering.peakRightDb,
            rmsDb = metering.rmsRightDb,
            segments = 44,
            primaryAccent = primaryAccent
        )

        // dBFS Scale Markers
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 18.dp, end = 136.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf("-60", "-48", "-36", "-24", "-12", "-6", "0 dBFS").forEach { tick ->
                Text(
                    text = tick,
                    color = StudioTextMuted,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 9.sp
                )
            }
        }

        // Expanded Telemetry Readout Cards
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Card 1: K-Weighted AGC Gain
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(StudioOledBlack)
                    .border(1.dp, StudioBorderSubtle, RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "K-AGC MAKEUP",
                        color = StudioTextSecondary,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.sp
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (metering.isAgcFrozen) StudioAmber.copy(alpha = 0.22f) else StudioSurfaceElevated)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .testTag("agc_frozen_indicator")
                    ) {
                        Text(
                            text = if (metering.isAgcFrozen) "FROZEN" else "TRACKING",
                            color = if (metering.isAgcFrozen) StudioAmber else primaryAccent,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Text(
                    text = String.format(Locale.US, "%+5.1f dB", metering.currentAgcGainDb),
                    color = if (metering.currentAgcGainDb >= 0f) StudioAmber else primaryAccent,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("agc_gain_value")
                )
            }

            // Card 2: True-Stereo Brickwall Limiter Attenuation
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(StudioOledBlack)
                    .border(1.dp, StudioBorderSubtle, RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "BRICKWALL GR",
                        color = StudioTextSecondary,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.sp
                    )
                    Text(
                        text = String.format(Locale.US, "%5.1f dB", metering.limiterGainReductionDb),
                        color = if (metering.limiterGainReductionDb < -0.1f) StudioSignalRed else StudioTextPrimary,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("limiter_gr_value")
                    )
                }
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(StudioSurfaceElevated)
                ) {
                    val grAbs = abs(metering.limiterGainReductionDb).coerceIn(0f, 12f)
                    val fraction = (grAbs / 12f).coerceIn(0f, 1f)
                    val barWidth = size.width * fraction
                    drawRect(
                        color = StudioSignalRed,
                        topLeft = Offset(size.width - barWidth, 0f),
                        size = Size(barWidth, size.height)
                    )
                }
            }
        }
    }
}

@Composable
private fun StereoChannelLedRow(
    channelLabel: String,
    peakDb: Float,
    rmsDb: Float,
    segments: Int,
    primaryAccent: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = channelLabel,
            color = primaryAccent,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp,
            modifier = Modifier.width(12.dp)
        )

        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(10.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(StudioOledBlack)
        ) {
            val gap = 2.dp.toPx()
            val segWidth = (size.width - gap * (segments - 1)) / segments

            val rmsNorm = ((rmsDb + 60f) / 60f).coerceIn(0f, 1f)
            val peakNorm = ((peakDb + 60f) / 60f).coerceIn(0f, 1f)
            val rmsSeg = (rmsNorm * segments).toInt()
            val peakSeg = (peakNorm * segments).toInt().coerceAtMost(segments - 1)

            for (i in 0 until segments) {
                val segRatio = i.toFloat() / segments
                val segColor = when {
                    segRatio > 0.92f -> StudioSignalRed
                    segRatio > 0.76f -> StudioAmber
                    segRatio > 0.45f -> primaryAccent
                    else -> StudioGreenMeter
                }
                val isLitRms = i < rmsSeg
                val isPeakHold = i == peakSeg && peakDb > -59.0f
                val alpha = when {
                    isPeakHold -> 1.0f
                    isLitRms -> 0.88f
                    else -> 0.12f
                }
                val x = i * (segWidth + gap)
                drawRoundRect(
                    color = segColor.copy(alpha = alpha),
                    topLeft = Offset(x, 1f),
                    size = Size(segWidth, size.height - 2f),
                    cornerRadius = CornerRadius(2f, 2f)
                )
            }
        }

        Text(
            text = String.format(Locale.US, "PK %5.1f | RMS %5.1f", peakDb, rmsDb),
            color = StudioTextSecondary,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 10.sp,
            modifier = Modifier.width(130.dp)
        )
    }
}

/**
 * Adaptive Realtime Audio Visualizer Module (2048-FFT Spectrum + Auto-EQ overlay, Scope, Club Pulse, Off).
 * Dynamically adjusts its height and detail density according to [displaySize].
 */
@Composable
fun SwitchableVisualizerArea(
    metering: MeteringData,
    mode: VisualizerMode,
    isUiActive: Boolean,
    onModeCycle: (VisualizerMode) -> Unit,
    displaySize: UiModuleSize = UiModuleSize.STANDARD,
    primaryAccent: Color = StudioCyan,
    modifier: Modifier = Modifier
) {
    val targetHeight = when (displaySize) {
        UiModuleSize.COMPACT -> 108.dp
        UiModuleSize.STANDARD -> 182.dp
        UiModuleSize.EXPANDED -> 268.dp
    }

    Surface(
        color = StudioCardAnthracite,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .height(targetHeight)
            .border(1.dp, StudioBorderSubtle, RoundedCornerShape(16.dp))
            .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
            .testTag("visualizer_container")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Clean Header Bar with Mode Switcher Pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioSurfaceElevated.copy(alpha = 0.7f))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val modeIcon = when (mode) {
                        VisualizerMode.SPECTRUM_AUTO_EQ -> Icons.Filled.Equalizer
                        VisualizerMode.SCOPE_WAVE -> Icons.Filled.Waves
                        VisualizerMode.CLUB_PULSE -> Icons.Filled.GraphicEq
                        VisualizerMode.OFF -> Icons.Filled.PowerSettingsNew
                    }
                    Icon(
                        imageVector = modeIcon,
                        contentDescription = mode.displayName,
                        tint = if (mode == VisualizerMode.OFF) StudioTextMuted else primaryAccent,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = mode.displayName,
                        color = StudioTextPrimary,
                        fontFamily = SpaceGroteskFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    VisualizerMode.entries.forEach { entry ->
                        val selected = entry == mode
                        val pillBg = if (selected) primaryAccent.copy(alpha = 0.18f) else StudioOledBlack
                        val pillBorder = if (selected) primaryAccent else StudioBorderSubtle
                        val shortLabel = when (entry) {
                            VisualizerMode.SPECTRUM_AUTO_EQ -> "FFT+EQ"
                            VisualizerMode.SCOPE_WAVE -> "SCOPE"
                            VisualizerMode.CLUB_PULSE -> "PULSE"
                            VisualizerMode.OFF -> "OFF"
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(pillBg)
                                .border(1.dp, pillBorder, RoundedCornerShape(6.dp))
                                .clickable { onModeCycle(entry) }
                                .padding(horizontal = 9.dp, vertical = 4.dp)
                                .testTag("vis_mode_${entry.name.lowercase()}")
                        ) {
                            Text(
                                text = shortLabel,
                                color = if (selected) primaryAccent else StudioTextSecondary,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // Visualizer Canvas Area
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(StudioOledBlack)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                if (!isUiActive || mode == VisualizerMode.OFF) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "PURE AUDIO ENGINE · 0% GPU/FFT OVERHEAD",
                            color = StudioTextSecondary,
                            fontFamily = SpaceGroteskFontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (displaySize != UiModuleSize.COMPACT) {
                            Text(
                                text = "64-Bit Full-Range Biquads + Lookahead Limiter running in native PCM thread",
                                color = StudioTextMuted,
                                fontFamily = PlusJakartaFontFamily,
                                fontSize = 11.sp
                            )
                        }
                    }
                } else {
                    when (mode) {
                        VisualizerMode.SPECTRUM_AUTO_EQ -> SpectrumWithAutoEqCanvas(
                            metering = metering,
                            showExtendedLabels = displaySize != UiModuleSize.COMPACT,
                            primaryAccent = primaryAccent
                        )
                        VisualizerMode.SCOPE_WAVE -> StereoScopeCanvas(
                            metering = metering,
                            primaryAccent = primaryAccent
                        )
                        VisualizerMode.CLUB_PULSE -> ClubPulseCanvas(
                            metering = metering,
                            primaryAccent = primaryAccent
                        )
                        VisualizerMode.OFF -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun SpectrumWithAutoEqCanvas(
    metering: MeteringData,
    showExtendedLabels: Boolean,
    primaryAccent: Color
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            val gridSteps = if (showExtendedLabels) 4 else 2
            for (g in 1..gridSteps) {
                val y = h * (g.toFloat() / (gridSteps + 1))
                drawLine(
                    color = StudioBorderSubtle.copy(alpha = 0.4f),
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = 1f
                )
            }

            val bands = metering.fftMagnitudesDb
            val numBands = bands.size
            val gap = 2.5f
            val barWidth = max(2f, (w - gap * (numBands - 1)) / numBands)

            for (i in 0 until numBands) {
                val db = bands[i].coerceIn(-60f, 0f)
                val norm = (db + 60f) / 60f
                val barH = (norm * h * 0.90f).coerceAtLeast(2f)
                val x = i * (barWidth + gap)
                val y = h - barH

                val barColor = if (i < 12) {
                    primaryAccent.copy(alpha = 0.92f)
                } else {
                    primaryAccent.copy(alpha = 0.68f)
                }

                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(barColor, primaryAccent.copy(alpha = 0.12f)),
                        startY = y,
                        endY = h
                    ),
                    topLeft = Offset(x, y),
                    size = Size(barWidth, barH),
                    cornerRadius = CornerRadius(3f, 3f)
                )
            }

            // Dynamic Auto-EQ live curve overlay (5 anchor bands: 32Hz, 75Hz, 250Hz, 1.2kHz, 10kHz)
            val anchorXFractions = floatArrayOf(0.07f, 0.19f, 0.37f, 0.59f, 0.89f)
            val midY = h * 0.5f
            drawLine(
                color = StudioAmber.copy(alpha = 0.28f),
                start = Offset(0f, midY),
                end = Offset(w, midY),
                strokeWidth = 1.2f
            )

            val eqPath = Path()
            val dynGains = metering.dynamicEqGainsDb
            for (b in 0 until min(5, dynGains.size)) {
                val gainDb = dynGains[b].coerceIn(-10f, 8f)
                val x = w * anchorXFractions[b]
                val y = (midY - (gainDb / 10f) * (h * 0.40f)).coerceIn(6f, h - 6f)

                if (b == 0) eqPath.moveTo(x, y) else eqPath.lineTo(x, y)

                val nodeColor = if (gainDb >= 0f) StudioAmber else StudioSignalRed
                drawLine(
                    color = nodeColor.copy(alpha = 0.72f),
                    start = Offset(x, midY),
                    end = Offset(x, y),
                    strokeWidth = 3.5f,
                    cap = StrokeCap.Round
                )
                drawCircle(
                    color = nodeColor,
                    radius = 5f,
                    center = Offset(x, y)
                )
            }

            drawPath(
                path = eqPath,
                color = StudioAmber,
                style = Stroke(width = 2.4f, cap = StrokeCap.Round)
            )
        }

        if (showExtendedLabels) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                listOf("32Hz", "75Hz", "250Hz", "1.2kHz", "10kHz").forEachIndexed { idx, freq ->
                    val dynGain = metering.dynamicEqGainsDb.getOrElse(idx) { 0f }
                    val gainColor = when {
                        dynGain > 0.15f -> StudioAmber
                        dynGain < -0.15f -> StudioSignalRed
                        else -> StudioTextSecondary
                    }
                    Text(
                        text = String.format(Locale.US, "%s %+.1fdB", freq, dynGain),
                        color = gainColor,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun StereoScopeCanvas(
    metering: MeteringData,
    primaryAccent: Color
) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val midY = h * 0.5f

        drawLine(
            color = StudioBorderSubtle,
            start = Offset(0f, midY),
            end = Offset(w, midY),
            strokeWidth = 1f
        )

        val samples = metering.waveformSamples
        if (samples.isEmpty()) return@Canvas

        val path = Path()
        val stepX = w / (samples.size - 1).coerceAtLeast(1)
        for (i in samples.indices) {
            val x = i * stepX
            val y = (midY - samples[i].coerceIn(-1f, 1f) * (h * 0.44f)).coerceIn(2f, h - 2f)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }

        drawPath(
            path = path,
            color = primaryAccent,
            style = Stroke(width = 2.5f, cap = StrokeCap.Round)
        )
    }
}

@Composable
private fun ClubPulseCanvas(
    metering: MeteringData,
    primaryAccent: Color
) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val center = Offset(size.width * 0.5f, size.height * 0.5f)
        val maxRadius = min(size.width, size.height) * 0.45f
        val subNorm = ((metering.subBassEnergyDb + 60f) / 60f).coerceIn(0.08f, 1f)
        val peakNorm = ((max(metering.peakLeftDb, metering.peakRightDb) + 60f) / 60f).coerceIn(0.08f, 1f)

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    primaryAccent.copy(alpha = 0.35f * subNorm),
                    StudioAmber.copy(alpha = 0.18f * peakNorm),
                    Color.Transparent
                ),
                center = center,
                radius = maxRadius * (0.55f + 0.45f * subNorm)
            ),
            radius = maxRadius * (0.55f + 0.45f * subNorm),
            center = center
        )

        val spokes = 32
        for (i in 0 until spokes) {
            val angle = (2.0 * Math.PI * i / spokes).toFloat()
            val bandDb = metering.fftMagnitudesDb.getOrElse(i * 2) { -60f }
            val bandNorm = ((bandDb + 60f) / 60f).coerceIn(0.05f, 1f)
            val innerR = maxRadius * 0.28f
            val outerR = innerR + maxRadius * 0.68f * bandNorm
            val sx = center.x + cos(angle) * innerR
            val sy = center.y + sin(angle) * innerR
            val ex = center.x + cos(angle) * outerR
            val ey = center.y + sin(angle) * outerR
            drawLine(
                color = if (i < 6) StudioAmber else primaryAccent,
                start = Offset(sx, sy),
                end = Offset(ex, ey),
                strokeWidth = 3f,
                cap = StrokeCap.Round
            )
        }

        drawCircle(
            color = primaryAccent,
            radius = maxRadius * (0.22f + 0.18f * peakNorm),
            center = center,
            style = Stroke(width = 2.5f)
        )
    }
}

/**
 * Quick DSP Signal Chain Status Strip Module (`QUICK_DSP_STRIP`).
 * Gives users a clean, uncluttered overview of the 3 decoupled DSP layers with one-tap bypass
 * and instant navigation to the corresponding rack tab.
 */
@Composable
fun QuickDspChainStrip(
    autoEqState: AutoEqState,
    staticEqState: StaticEqState,
    dynamicsState: DynamicsState,
    metering: MeteringData,
    displaySize: UiModuleSize,
    primaryAccent: Color,
    onToggleAutoEq: (Boolean) -> Unit,
    onToggleStaticEq: (Boolean) -> Unit,
    onToggleDynamics: (Boolean) -> Unit,
    onJumpToTab: (DspRackTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = StudioCardAnthracite,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, StudioBorderSubtle, RoundedCornerShape(16.dp))
            .testTag("quick_dsp_strip")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (displaySize == UiModuleSize.EXPANDED) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "SIGNAL CHAIN · 3Hz DC -> AUTO-EQ -> PARAMETRIC -> K-AGC & LIMITER",
                        color = StudioTextSecondary,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "64-BIT DOUBLE",
                        color = primaryAccent,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Stage 1: Dynamic Auto-EQ Pill
                val maxAutoDelta = metering.dynamicEqGainsDb.maxByOrNull { abs(it) } ?: 0f
                QuickStageCard(
                    stageNumber = "01",
                    title = "AUTO-EQ",
                    presetOrMetric = if (displaySize == UiModuleSize.COMPACT) {
                        String.format(Locale.US, "%+.1fdB", maxAutoDelta)
                    } else {
                        autoEqState.presetName
                    },
                    enabled = autoEqState.enabled,
                    accentColor = primaryAccent,
                    displaySize = displaySize,
                    onToggle = { onToggleAutoEq(!autoEqState.enabled) },
                    onCardClick = { onJumpToTab(DspRackTab.AUTO_EQ) },
                    modifier = Modifier.weight(1f)
                )

                // Stage 2: Static Parametric EQ Pill
                QuickStageCard(
                    stageNumber = "02",
                    title = "STATIC EQ",
                    presetOrMetric = if (displaySize == UiModuleSize.COMPACT) {
                        staticEqState.presetName.take(10)
                    } else {
                        staticEqState.presetName
                    },
                    enabled = staticEqState.enabled,
                    accentColor = StudioAmber,
                    displaySize = displaySize,
                    onToggle = { onToggleStaticEq(!staticEqState.enabled) },
                    onCardClick = { onJumpToTab(DspRackTab.STATIC_EQ) },
                    modifier = Modifier.weight(1f)
                )

                // Stage 3 & 4: Loudness AGC & Brickwall Limiter Pill
                QuickStageCard(
                    stageNumber = "03",
                    title = "LOUDNESS",
                    presetOrMetric = if (displaySize == UiModuleSize.COMPACT) {
                        String.format(Locale.US, "%+.1fdB", metering.currentAgcGainDb)
                    } else {
                        dynamicsState.presetName
                    },
                    enabled = dynamicsState.enabled,
                    accentColor = primaryAccent,
                    displaySize = displaySize,
                    onToggle = { onToggleDynamics(!dynamicsState.enabled) },
                    onCardClick = { onJumpToTab(DspRackTab.LOUDNESS) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun QuickStageCard(
    stageNumber: String,
    title: String,
    presetOrMetric: String,
    enabled: Boolean,
    accentColor: Color,
    displaySize: UiModuleSize,
    onToggle: () -> Unit,
    onCardClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderCol = if (enabled) accentColor.copy(alpha = 0.55f) else StudioBorderSubtle
    val bgCol = if (enabled) StudioSurfaceElevated else StudioOledBlack

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bgCol)
            .border(1.dp, borderCol, RoundedCornerShape(12.dp))
            .clickable { onCardClick() }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (displaySize == UiModuleSize.COMPACT) title else "$stageNumber · $title",
                color = if (enabled) StudioTextPrimary else StudioTextMuted,
                fontFamily = SpaceGroteskFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                maxLines = 1
            )

            // Status Dot / Quick Power Toggle
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(if (enabled) accentColor.copy(alpha = 0.22f) else StudioCardAnthracite)
                    .border(1.dp, if (enabled) accentColor else StudioTextMuted, CircleShape)
                    .clickable { onToggle() },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (enabled) accentColor else StudioTextMuted)
                )
            }
        }

        Text(
            text = if (enabled) presetOrMetric else "BYPASSED",
            color = if (enabled) accentColor else StudioTextMuted,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
