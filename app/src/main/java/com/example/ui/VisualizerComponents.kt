package com.example.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.dsp.AutoEqState
import com.example.dsp.DspRackTab
import com.example.dsp.DspMath
import com.example.dsp.OutputMeterStatus
import com.example.dsp.DynamicsState
import com.example.dsp.MeteringData
import com.example.dsp.StaticEqState
import com.example.dsp.UiModuleSize
import com.example.dsp.VisualizerMode
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.PlusJakartaFontFamily
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.ui.theme.StudioBorderSubtle
import com.example.ui.theme.StudioCardAnthracite
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioCyanBright
import com.example.ui.theme.StudioGreenMeter
import com.example.ui.theme.StudioOledBlack
import com.example.ui.theme.StudioPurple
import com.example.ui.theme.StudioPurpleBright
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private const val METER_MIN_DB = -60.0f
private const val METER_MAX_DB = 6.0f
private const val METER_SPAN_DB = METER_MAX_DB - METER_MIN_DB // 66.0 dB total (-60 .. +6 dBFS)
private const val ZERO_DB_NORM = (0.0f - METER_MIN_DB) / METER_SPAN_DB // 60 / 66 = 0.9090909f

private val BAND_SHORT_NAMES = arrayOf("32Hz SUB", "75Hz KICK", "250Hz LOW", "1.2k MID", "10k HIGH")

private fun Float.safeCoerceIn(minVal: Float, maxVal: Float): Float {
    return if (maxVal <= minVal) minVal else this.coerceIn(minVal, maxVal)
}

private fun dbToMeterFraction(db: Float): Float {
    return ((db - METER_MIN_DB) / METER_SPAN_DB).safeCoerceIn(0.0f, 1.0f)
}

private fun outputLevelFraction(db: Float): Float =
    ((db + 60.0f) / 60.0f).safeCoerceIn(0.0f, 1.0f)

/**
 * Summarizes whether specific frequency bands or all bands are overdriving (> 0.0 dBFS pre-limiter).
 */
private fun buildOverloadDiagnosisText(metering: MeteringData): Pair<Boolean, String> {
    val overloadedBands = mutableListOf<String>()
    for (b in 0 until min(5, metering.bandPeakHoldDb.size)) {
        val bandHold = max(metering.bandPeakDb.getOrElse(b) { -60f }, metering.bandPeakHoldDb.getOrElse(b) { -60f })
        if (bandHold >= 0.0f) {
            overloadedBands.add(
                String.format(Locale.US, "%s (%+.1fdB)", BAND_SHORT_NAMES[b], bandHold)
            )
        }
    }
    val maxPrePeak = max(
        max(metering.preLimiterPeakLeftDb, metering.preLimiterPeakRightDb),
        max(metering.peakHoldLeftDb, metering.peakHoldRightDb)
    )
    return when {
        overloadedBands.size >= 4 -> true to String.format(
            Locale.US,
            "ALL-BAND OVERDRIVE (%+.1f dBFS)",
            maxPrePeak
        )
        overloadedBands.isNotEmpty() -> true to "BAND CLIP: ${overloadedBands.joinToString(" · ")}"
        maxPrePeak >= 0.0f -> true to String.format(
            Locale.US,
            "CLIP / PRE-LIMITER %+.2f dBFS",
            maxPrePeak
        )
        else -> false to String.format(
            Locale.US,
            "HEADROOM OK (PEAK %6.2f dBFS)",
            maxPrePeak
        )
    }
}

/**
 * Calibrated Classic Studio Level Meter & 5-Band Frequency Overload Bridge.
 * Collects [meteringFlow] locally so 45-fps updates never recompose parent layouts.
 */
@Composable
fun PrecisionMeterBar(
    meteringFlow: StateFlow<MeteringData>,
    displaySize: UiModuleSize = UiModuleSize.STANDARD,
    primaryAccent: Color = StudioCyan,
    modifier: Modifier = Modifier
) {
    val metering by meteringFlow.collectAsStateWithLifecycle()

    Surface(
        color = StudioCardAnthracite,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, StudioBorderSubtle, RoundedCornerShape(16.dp))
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
    val maxOutPeak = max(metering.peakLeftDb, metering.peakRightDb)
    val maxPrePeak = max(metering.preLimiterPeakLeftDb, metering.preLimiterPeakRightDb)
    val maxHold = max(metering.peakHoldLeftDb, metering.peakHoldRightDb)
    val (isOver, diagText) = buildOverloadDiagnosisText(metering)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = "L/R",
                    color = primaryAccent,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
                CalibratedHorizontalLevelBar(
                    rmsDb = max(metering.rmsLeftDb, metering.rmsRightDb),
                    outPeakDb = maxOutPeak,
                    preLimiterPeakDb = maxPrePeak,
                    peakHoldDb = maxHold,
                    primaryAccent = primaryAccent,
                    modifier = Modifier
                        .weight(1f)
                        .height(10.dp)
                )
                Text(
                    text = String.format(Locale.US, "%+6.2f dBFS", maxPrePeak),
                    color = if (maxPrePeak > 0.0f) StudioPurpleBright else StudioTextPrimary,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Text(
                text = String.format(Locale.US, "AGC %+4.1fdB", metering.currentAgcGainDb),
                color = if (metering.currentAgcGainDb > 0.2f) StudioPurple else primaryAccent,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("agc_gain_value")
            )

            Spacer(modifier = Modifier.width(6.dp))

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (metering.isAgcFrozen) StudioPurple.copy(alpha = 0.22f) else StudioSurfaceElevated)
                    .padding(horizontal = 5.dp, vertical = 2.dp)
                    .testTag("agc_frozen_indicator")
            ) {
                Text(
                    text = if (metering.isAgcFrozen) "FROZEN" else "AUTO",
                    color = if (metering.isAgcFrozen) StudioPurple else StudioTextMuted,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            Text(
                text = String.format(Locale.US, "GR %4.1fdB", metering.limiterGainReductionDb),
                color = if (metering.limiterGainReductionDb < -0.1f) StudioCyan else StudioTextSecondary,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("limiter_gr_value")
            )
        }

        Text(
            text = diagText,
            color = if (isOver) StudioPurpleBright else StudioTextMuted,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("overload_diagnosis_banner")
        )
    }
}

@Composable
private fun StandardMeterBridge(
    metering: MeteringData,
    primaryAccent: Color
) {
    val (statusText, statusColor, statusBackground) = when (DspMath.outputMeterStatus(metering)) {
        OutputMeterStatus.OUTPUT_ABOVE_ZERO ->
            Triple("OUTPUT ABOVE 0 dBFS", Color(0xFFFF6B60), Color(0x33FF3B30))
        OutputMeterStatus.HIGH_PEAK_BEFORE_PROTECTION ->
            Triple("HIGH PEAK BEFORE PROTECTION", StudioAmber, Color(0x33FFB020))
        OutputMeterStatus.PEAK_PROTECTION_ACTIVE ->
            Triple("PEAK PROTECTION ACTIVE", StudioAmber, Color(0x33FFB020))
        OutputMeterStatus.HEADROOM_OK ->
            Triple("HEADROOM OK", StudioGreenMeter, StudioSurfaceElevated)
    }

    Column(
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "OUTPUT LEVEL",
                    color = StudioTextPrimary,
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
                Text(
                    text = "After peak protection · dBFS",
                    color = StudioTextMuted,
                    fontFamily = PlusJakartaFontFamily,
                    fontSize = 10.sp
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(statusBackground)
                    .padding(horizontal = 8.dp, vertical = 5.dp)
                    .testTag("overload_diagnosis_banner")
            ) {
                Text(
                    text = statusText,
                    color = statusColor,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 8.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        OutputMeterChannelRow(
            channelLabel = "L",
            rmsDb = metering.rmsLeftDb,
            peakDb = max(metering.peakLeftDb, metering.peakHoldLeftDb),
            primaryAccent = primaryAccent
        )
        OutputMeterChannelRow(
            channelLabel = "R",
            rmsDb = metering.rmsRightDb,
            peakDb = max(metering.peakRightDb, metering.peakHoldRightDb),
            primaryAccent = primaryAccent
        )
        OutputMeterRuler()

        Text(
            text = "Fill: average · marker: highest recent output peak",
            color = StudioTextMuted,
            fontFamily = PlusJakartaFontFamily,
            fontSize = 9.sp
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("AUTO VOLUME ADJUSTMENT", color = StudioTextMuted, fontFamily = JetBrainsMonoFontFamily, fontSize = 9.sp)
                Text(
                    text = String.format(Locale.US, "%+.1f dB", metering.currentAgcGainDb),
                    color = primaryAccent,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    modifier = Modifier.testTag("agc_gain_value")
                )
            }
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text("PEAK PROTECTION", color = StudioTextMuted, fontFamily = JetBrainsMonoFontFamily, fontSize = 9.sp)
                Text(
                    text = if (abs(metering.limiterGainReductionDb) < 0.1f) {
                        "Idle"
                    } else {
                        String.format(Locale.US, "%+.1f dB", metering.limiterGainReductionDb)
                    },
                    color = if (metering.limiterGainReductionDb < -0.1f) StudioAmber else StudioTextSecondary,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    modifier = Modifier.testTag("limiter_gr_value")
                )
            }
        }
    }
}

@Composable
private fun OutputMeterChannelRow(
    channelLabel: String,
    rmsDb: Float,
    peakDb: Float,
    primaryAccent: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = channelLabel,
            color = primaryAccent,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            modifier = Modifier.width(16.dp)
        )
        Canvas(
            modifier = Modifier.weight(1f).height(18.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(StudioOledBlack)
                .border(1.dp, StudioBorderSubtle, RoundedCornerShape(4.dp))
        ) {
            val w = size.width
            val h = size.height
            val minus12 = w * outputLevelFraction(-12f)
            val minus3 = w * outputLevelFraction(-3f)
            drawRect(StudioGreenMeter.copy(alpha = 0.10f), Offset.Zero, Size(minus12, h))
            drawRect(StudioAmber.copy(alpha = 0.10f), Offset(minus12, 0f), Size(minus3 - minus12, h))
            drawRect(Color(0xFFFF3B30).copy(alpha = 0.10f), Offset(minus3, 0f), Size(w - minus3, h))
            for (db in floatArrayOf(-48f, -36f, -24f, -18f, -12f, -6f)) {
                val x = w * outputLevelFraction(db)
                drawLine(StudioBorderSubtle.copy(alpha = 0.75f), Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
            }

            val rmsX = (w * outputLevelFraction(rmsDb)).coerceIn(0f, w)
            if (rmsX > 0f) {
                drawRect(
                    brush = Brush.horizontalGradient(
                        colorStops = arrayOf(
                            0.0f to StudioGreenMeter,
                            outputLevelFraction(-12f) to StudioGreenMeter,
                            outputLevelFraction(-3f) to StudioAmber,
                            1.0f to Color(0xFFFF3B30)
                        ),
                        startX = 0f,
                        endX = w
                    ),
                    topLeft = Offset(0f, 1f),
                    size = Size(rmsX, h - 2f)
                )
            }
            val peakX = (w * outputLevelFraction(peakDb)).coerceIn(0f, w)
            drawLine(
                color = if (peakDb >= 0.0f) Color(0xFFFF3B30) else Color.White,
                start = Offset(peakX, 0f),
                end = Offset(peakX, h),
                strokeWidth = 2.2f,
                cap = StrokeCap.Round
            )
        }
        Column(
            modifier = Modifier.width(90.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            Text(
                text = String.format(Locale.US, "PEAK %6.2f dBFS", peakDb),
                color = StudioTextPrimary,
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 8.sp,
                maxLines = 1,
                softWrap = false
            )
            Text(
                text = String.format(Locale.US, "RMS %6.2f dBFS", rmsDb),
                color = StudioTextMuted,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 8.sp,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun OutputMeterRuler() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 98.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        listOf("-60", "-48", "-36", "-24", "-18", "-12", "-6", "0").forEach { label ->
            Text(
                text = label,
                color = if (label == "0") StudioTextPrimary else StudioTextMuted,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 8.sp,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ExpandedHiFiMeterBridge(
    metering: MeteringData,
    primaryAccent: Color
) {
    val (isOver, diagText) = buildOverloadDiagnosisText(metering)

    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "CALIBRATED MASTERING LEVEL & BAND OVERLOAD BRIDGE",
                color = primaryAccent,
                fontFamily = SpaceGroteskFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (isOver) StudioPurple.copy(alpha = 0.25f) else StudioOledBlack)
                    .border(
                        1.dp,
                        if (isOver) StudioPurpleBright else StudioBorderSubtle,
                        RoundedCornerShape(6.dp)
                    )
                    .padding(horizontal = 8.dp, vertical = 3.dp)
                    .testTag("overload_diagnosis_banner")
            ) {
                Text(
                    text = diagText,
                    color = if (isOver) StudioPurpleBright else StudioGreenMeter,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.sp
                )
            }
        }

        ClassicStereoChannelRow(
            channelLabel = "L",
            rmsDb = metering.rmsLeftDb,
            outPeakDb = metering.peakLeftDb,
            preLimiterPeakDb = metering.preLimiterPeakLeftDb,
            peakHoldDb = metering.peakHoldLeftDb,
            primaryAccent = primaryAccent,
            barHeightDp = 13
        )
        ClassicStereoChannelRow(
            channelLabel = "R",
            rmsDb = metering.rmsRightDb,
            outPeakDb = metering.peakRightDb,
            preLimiterPeakDb = metering.preLimiterPeakRightDb,
            peakHoldDb = metering.peakHoldRightDb,
            primaryAccent = primaryAccent,
            barHeightDp = 13
        )

        ClassicMeterDbfsRuler(
            startPaddingDp = 22.dp,
            endPaddingDp = 128.dp
        )

        // 5-Band Frequency Overload & Level Strip with per-band RMS, Peak, Hold & >0dBFS clip indicator
        FiveBandOverloadStrip(
            metering = metering,
            primaryAccent = primaryAccent
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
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
                            .background(if (metering.isAgcFrozen) StudioPurple.copy(alpha = 0.22f) else StudioSurfaceElevated)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .testTag("agc_frozen_indicator")
                    ) {
                        Text(
                            text = if (metering.isAgcFrozen) "FROZEN" else "TRACKING",
                            color = if (metering.isAgcFrozen) StudioPurple else primaryAccent,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Text(
                    text = String.format(Locale.US, "%+5.1f dB", metering.currentAgcGainDb),
                    color = if (metering.currentAgcGainDb >= 0f) StudioPurple else primaryAccent,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("agc_gain_value")
                )
            }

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
                        color = if (metering.limiterGainReductionDb < -0.1f) StudioCyan else StudioTextPrimary,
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
                        color = StudioCyan,
                        topLeft = Offset(size.width - barWidth, 0f),
                        size = Size(barWidth, size.height)
                    )
                }
            }
        }
    }
}

/**
 * Single Stereo Channel Row (L or R) with:
 * - Calibrated `-48 dBFS` to `+6 dBFS` scale bar
 * - Prominent `0.0 dBFS` Clip Threshold Line
 * - Pre-limiter overdrive zone (`0` to `+6 dBFS`) + Peak-Hold needle
 * - Live numeric readout (`PK` / `RMS` / `OVER`)
 */
@Composable
private fun ClassicStereoChannelRow(
    channelLabel: String,
    rmsDb: Float,
    outPeakDb: Float,
    preLimiterPeakDb: Float,
    peakHoldDb: Float,
    primaryAccent: Color,
    barHeightDp: Int = 11
) {
    val isChannelOver = preLimiterPeakDb >= 0.0f || peakHoldDb >= 0.0f
    val displayPeak = max(outPeakDb, preLimiterPeakDb)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = channelLabel,
            color = if (isChannelOver) StudioPurpleBright else primaryAccent,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp,
            modifier = Modifier.width(16.dp)
        )

        CalibratedHorizontalLevelBar(
            rmsDb = rmsDb,
            outPeakDb = outPeakDb,
            preLimiterPeakDb = preLimiterPeakDb,
            peakHoldDb = peakHoldDb,
            primaryAccent = primaryAccent,
            modifier = Modifier
                .weight(1f)
                .height(barHeightDp.dp)
        )

        Row(
            modifier = Modifier.width(122.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = String.format(Locale.US, "%+6.2f | RMS %6.2f", displayPeak, rmsDb),
                color = if (isChannelOver) Color(0xFFFF3B30) else StudioTextSecondary,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 9.sp,
                fontWeight = if (isChannelOver) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1
            )
            Spacer(modifier = Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (isChannelOver) Color(0xFFFF3B30) else StudioSurfaceElevated)
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            ) {
                Text(
                    text = if (isChannelOver) "CLIP" else "OK",
                    color = if (isChannelOver) Color.White else StudioTextMuted,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun CalibratedHorizontalLevelBar(
    rmsDb: Float,
    outPeakDb: Float,
    preLimiterPeakDb: Float,
    peakHoldDb: Float,
    primaryAccent: Color,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(StudioOledBlack)
            .border(1.dp, StudioBorderSubtle, RoundedCornerShape(4.dp))
    ) {
        val w = size.width
        val h = size.height
        if (w <= 4f || h <= 2f) return@Canvas
        val zeroDbX = w * ZERO_DB_NORM

        // Background overload zone (> 0 dBFS, right 11.1% of bar)
        drawRect(
            color = StudioPurple.copy(alpha = 0.14f),
            topLeft = Offset(zeroDbX, 0f),
            size = Size((w - zeroDbX).coerceAtLeast(0f), h)
        )

        // Scale tick grid lines (-36, -24, -12, -6, 0 dBFS)
        val tickDbs = floatArrayOf(-36f, -24f, -12f, -6f)
        for (tDb in tickDbs) {
            val tx = w * dbToMeterFraction(tDb)
            drawLine(
                color = StudioBorderSubtle.copy(alpha = 0.7f),
                start = Offset(tx, 0f),
                end = Offset(tx, h),
                strokeWidth = 1f
            )
        }

        // Traffic-light reference zones: green < -12 dBFS, amber -12..-3, red -3..0.
        val minus12X = w * dbToMeterFraction(-12f)
        val minus3X = w * dbToMeterFraction(-3f)
        drawRect(StudioGreenMeter.copy(alpha = 0.08f), Offset(0f, 0f), Size(minus12X, h))
        drawRect(StudioAmber.copy(alpha = 0.10f), Offset(minus12X, 0f), Size((minus3X - minus12X).coerceAtLeast(0f), h))
        drawRect(Color(0xFFFF3B30).copy(alpha = 0.10f), Offset(minus3X, 0f), Size((zeroDbX - minus3X).coerceAtLeast(0f), h))

        // 1. RMS fill uses the same fixed dBFS colour boundaries.
        val rmsFrac = dbToMeterFraction(rmsDb)
        val rmsWidth = (w * rmsFrac).coerceAtMost(zeroDbX)
        if (rmsWidth > 1f) {
            drawRect(
                brush = Brush.horizontalGradient(
                    colorStops = arrayOf(
                        0.0f to StudioGreenMeter.copy(alpha = 0.9f),
                        (dbToMeterFraction(-12f) / ZERO_DB_NORM).coerceIn(0f, 1f) to StudioGreenMeter,
                        (dbToMeterFraction(-3f) / ZERO_DB_NORM).coerceIn(0f, 1f) to StudioAmber,
                        1.0f to Color(0xFFFF3B30)
                    ),
                    startX = 0f,
                    endX = zeroDbX.coerceAtLeast(1f)
                ),
                topLeft = Offset(0f, 1.5f),
                size = Size(rmsWidth, (h - 3f).coerceAtLeast(1f))
            )
        }

        // 2. Output Peak bar up to 0 dBFS
        val outPeakFrac = dbToMeterFraction(outPeakDb)
        val outPeakX = (w * outPeakFrac).coerceAtMost(zeroDbX)
        if (outPeakX > rmsWidth) {
            drawRect(
                color = StudioCyanBright.copy(alpha = 0.55f),
                topLeft = Offset(rmsWidth, 1.5f),
                size = Size(outPeakX - rmsWidth, (h - 3f).coerceAtLeast(1f))
            )
        }

        // 3. Pre-Limiter Overdrive Zone (0.0 dBFS to +6.0 dBFS)
        if (preLimiterPeakDb >= 0.0f) {
            val overFrac = dbToMeterFraction(preLimiterPeakDb)
            val overX = (w * overFrac).safeCoerceIn(zeroDbX, w)
            drawRect(
                color = StudioPurpleBright,
                topLeft = Offset(zeroDbX, 1f),
                size = Size((overX - zeroDbX).coerceAtLeast(2f), (h - 2f).coerceAtLeast(1f))
            )
        }

        // 4. 0.0 dBFS Clip Threshold Reference Line
        drawLine(
            color = StudioTextPrimary,
            start = Offset(zeroDbX, 0f),
            end = Offset(zeroDbX, h),
            strokeWidth = 2.2f
        )

        // 5. Peak-Hold Needle (1.45s hold)
        if (peakHoldDb > -58.0f) {
            val holdX = (w * dbToMeterFraction(peakHoldDb)).safeCoerceIn(2f, w - 2f)
            val holdColor = if (peakHoldDb >= 0.0f) Color(0xFFFF3B30) else StudioTextPrimary
            drawLine(
                color = holdColor,
                start = Offset(holdX, 0f),
                end = Offset(holdX, h),
                strokeWidth = 2.6f
            )
        }
    }
}

@Composable
private fun ClassicMeterDbfsRuler(
    startPaddingDp: androidx.compose.ui.unit.Dp,
    endPaddingDp: androidx.compose.ui.unit.Dp
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = startPaddingDp, end = endPaddingDp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val ticks = listOf("-60", "-48", "-36", "-24", "-18", "-12", "-6", "-3", "0dB", "+6")
        ticks.forEach { label ->
            val isZero = label == "0dB"
            val isPlus = label.startsWith("+")
            Text(
                text = label,
                color = when {
                    isPlus -> StudioPurpleBright
                    isZero -> StudioTextPrimary
                    else -> StudioTextMuted
                },
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = if (isZero || isPlus) FontWeight.Bold else FontWeight.Normal,
                fontSize = 8.sp,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

/**
 * 5-Band Frequency Overload Strip (`32Hz SUB`, `75Hz KICK`, `250Hz LOW`, `1.2k MID`, `10k HIGH`).
 * Immediately reveals whether only specific bass bands (32Hz/75Hz) or all frequency ranges are overdriving (> 0 dBFS).
 */
@Composable
private fun FiveBandOverloadStrip(
    metering: MeteringData,
    primaryAccent: Color
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(StudioOledBlack)
            .border(1.dp, StudioBorderSubtle, RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 7.dp)
            .testTag("five_band_overload_strip"),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "5-BAND FREQUENCY LEVEL & OVERLOAD MONITOR (PRE-LIMITER dBFS)",
                color = StudioTextSecondary,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 8.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "0dBFS = CLIP",
                color = StudioPurpleBright,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 8.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            for (b in 0 until 5) {
                val peakDb = metering.bandPeakDb.getOrElse(b) { -60f }
                val rmsDb = metering.bandRmsDb.getOrElse(b) { -60f }
                val holdDb = metering.bandPeakHoldDb.getOrElse(b) { -60f }
                val maxBandDb = max(peakDb, holdDb)
                val isBandOver = maxBandDb >= 0.0f

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (isBandOver) StudioPurple.copy(alpha = 0.20f) else StudioCardAnthracite
                        )
                        .border(
                            1.dp,
                            if (isBandOver) StudioPurpleBright else StudioBorderSubtle,
                            RoundedCornerShape(6.dp)
                        )
                        .padding(horizontal = 5.dp, vertical = 4.dp)
                        .testTag("band_overload_cell_$b"),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = BAND_SHORT_NAMES[b],
                            color = if (isBandOver) StudioPurpleBright else StudioTextPrimary,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 8.sp,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Clip
                        )
                    }

                    // Mini horizontal calibrated bar (-48 to +6 dBFS) with 0 dBFS tick line
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(StudioOledBlack)
                    ) {
                        val w = size.width
                        val h = size.height
                        if (w <= 2f || h <= 2f) return@Canvas
                        val zeroX = w * ZERO_DB_NORM

                        val rmsW = (w * dbToMeterFraction(rmsDb)).coerceAtMost(zeroX)
                        val peakW = (w * dbToMeterFraction(peakDb)).coerceAtMost(zeroX)

                        if (rmsW > 0.5f) {
                            drawRect(
                                color = if (b <= 1) primaryAccent.copy(alpha = 0.85f) else StudioGreenMeter.copy(alpha = 0.85f),
                                topLeft = Offset(0f, 0f),
                                size = Size(rmsW, h)
                            )
                        }
                        if (peakW > rmsW) {
                            drawRect(
                                color = StudioCyanBright.copy(alpha = 0.65f),
                                topLeft = Offset(rmsW, 0f),
                                size = Size(peakW - rmsW, h)
                            )
                        }
                        if (maxBandDb >= 0.0f) {
                            val overW = (w * dbToMeterFraction(maxBandDb)).safeCoerceIn(zeroX, w)
                            drawRect(
                                color = StudioPurpleBright,
                                topLeft = Offset(zeroX, 0f),
                                size = Size((overW - zeroX).coerceAtLeast(1.5f), h)
                            )
                        }
                        // 0.0 dBFS threshold line
                        drawLine(
                            color = StudioTextPrimary,
                            start = Offset(zeroX, 0f),
                            end = Offset(zeroX, h),
                            strokeWidth = 1.6f
                        )
                        // Peak hold tick
                        if (holdDb > -58f) {
                            val hx = (w * dbToMeterFraction(holdDb)).safeCoerceIn(1f, w - 1f)
                            drawLine(
                                color = if (holdDb >= 0f) StudioPurpleBright else StudioTextPrimary,
                                start = Offset(hx, 0f),
                                end = Offset(hx, h),
                                strokeWidth = 1.8f
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (maxBandDb <= -58f) "-INF" else String.format(Locale.US, "%+.2f dBFS", maxBandDb),
                            color = if (isBandOver) StudioPurpleBright else StudioTextSecondary,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = if (isBandOver) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 8.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                        Text(
                            text = if (isBandOver) "OVER" else "OK",
                            color = if (isBandOver) StudioPurpleBright else StudioGreenMeter,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 7.5.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

/**
 * Calibrated Realtime Audio Analyzer & Level Console.
 * Collects [meteringFlow] locally inside the Canvas branch so surrounding UI never recomposes.
 */
@Composable
fun SwitchableVisualizerArea(
    meteringFlow: StateFlow<MeteringData>,
    mode: VisualizerMode,
    isUiActive: Boolean,
    onModeCycle: (VisualizerMode) -> Unit,
    displaySize: UiModuleSize = UiModuleSize.STANDARD,
    primaryAccent: Color = StudioCyan,
    modifier: Modifier = Modifier
) {
    val targetHeight = when (displaySize) {
        UiModuleSize.COMPACT -> 148.dp
        UiModuleSize.STANDARD -> 216.dp
        UiModuleSize.EXPANDED -> 288.dp
    }

    Surface(
        color = StudioCardAnthracite,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .height(targetHeight)
            .border(1.dp, StudioBorderSubtle, RoundedCornerShape(16.dp))
            .testTag("visualizer_container")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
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
                        VisualizerMode.CLASSIC_LEVEL_METER -> Icons.Filled.GraphicEq
                        VisualizerMode.SPECTRUM_AUTO_EQ -> Icons.Filled.Equalizer
                        VisualizerMode.SCOPE_WAVE -> Icons.Filled.Waves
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
                        fontSize = 11.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    VisualizerMode.entries.forEach { entry ->
                        val selected = entry == mode
                        val pillBg = if (selected) primaryAccent.copy(alpha = 0.18f) else StudioOledBlack
                        val pillBorder = if (selected) primaryAccent else StudioBorderSubtle
                        val shortLabel = when (entry) {
                            VisualizerMode.CLASSIC_LEVEL_METER -> "LEVELS"
                            VisualizerMode.SPECTRUM_AUTO_EQ -> "RTA+EQ"
                            VisualizerMode.SCOPE_WAVE -> "SCOPE"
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
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(StudioOledBlack)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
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
                    val metering by meteringFlow.collectAsStateWithLifecycle()
                    when (mode) {
                        VisualizerMode.CLASSIC_LEVEL_METER -> ClassicLevelAndBandMeterConsole(
                            metering = metering,
                            showExtendedLabels = displaySize != UiModuleSize.COMPACT,
                            primaryAccent = primaryAccent
                        )
                        VisualizerMode.SPECTRUM_AUTO_EQ -> SpectrumWithAutoEqCanvas(
                            metering = metering,
                            showExtendedLabels = displaySize != UiModuleSize.COMPACT,
                            primaryAccent = primaryAccent
                        )
                        VisualizerMode.SCOPE_WAVE -> StereoScopeCanvas(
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

/**
 * Mode 1: Classic Studio Level Meter & 5-Band Frequency Overload Console (`VisualizerMode.CLASSIC_LEVEL_METER`).
 * Left Pane: Vertical Calibrated L & R Master Meters with dBFS scale (`+6, 0, -6, -12, -24, -36, -48 dBFS`).
 * Right Pane: 5 Vertical Frequency-Band Level Meters (`32Hz SUB`, `75Hz KICK`, `250Hz LOW`, `1.2k MID`, `10k HIGH`)
 * sharing the exact same calibrated `+6 .. -48 dBFS` scale and `0.0 dBFS` clip threshold line.
 */
@Composable
private fun ClassicLevelAndBandMeterConsole(
    metering: MeteringData,
    showExtendedLabels: Boolean,
    primaryAccent: Color
) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .testTag("classic_level_meter_console"),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Left Side: Master Stereo L / R Vertical Studio Meters with dBFS Scale
        Row(
            modifier = Modifier
                .weight(0.36f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(10.dp))
                .background(StudioCardAnthracite)
                .border(1.dp, StudioBorderSubtle, RoundedCornerShape(10.dp))
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            VerticalDbfsScaleColumn(
                compact = !showExtendedLabels,
                modifier = Modifier.fillMaxHeight()
            )

            VerticalCalibratedMeterColumn(
                label = "L",
                rmsDb = metering.rmsLeftDb,
                peakDb = max(metering.peakLeftDb, metering.preLimiterPeakLeftDb),
                holdDb = metering.peakHoldLeftDb,
                primaryAccent = primaryAccent,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )

            VerticalCalibratedMeterColumn(
                label = "R",
                rmsDb = metering.rmsRightDb,
                peakDb = max(metering.peakRightDb, metering.preLimiterPeakRightDb),
                holdDb = metering.peakHoldRightDb,
                primaryAccent = primaryAccent,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
        }

        // Right Side: 5-Band Frequency-Specific Level & Overload Meters (32Hz, 75Hz, 250Hz, 1.2kHz, 10kHz)
        Row(
            modifier = Modifier
                .weight(0.64f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(10.dp))
                .background(StudioCardAnthracite)
                .border(1.dp, StudioBorderSubtle, RoundedCornerShape(10.dp))
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            val shortBandLabels = arrayOf("32Hz", "75Hz", "250Hz", "1.2k", "10k")
            for (b in 0 until 5) {
                val bRms = metering.bandRmsDb.getOrElse(b) { -60f }
                val bPeak = metering.bandPeakDb.getOrElse(b) { -60f }
                val bHold = metering.bandPeakHoldDb.getOrElse(b) { -60f }
                VerticalCalibratedMeterColumn(
                    label = shortBandLabels[b],
                    rmsDb = bRms,
                    peakDb = bPeak,
                    holdDb = bHold,
                    primaryAccent = if (b <= 1) StudioPurple else primaryAccent,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
            }
        }
    }
}

@Composable
private fun VerticalDbfsScaleColumn(
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val ticks = if (compact) {
        listOf("+6", "0dB", "-12", "-24", "-48")
    } else {
        listOf("+6", "0dB", "-6", "-12", "-24", "-36", "-48")
    }
    Column(
        modifier = modifier.padding(top = 12.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.End
    ) {
        ticks.forEach { tick ->
            Text(
                text = tick,
                color = when (tick) {
                    "+6" -> StudioPurpleBright
                    "0dB" -> StudioTextPrimary
                    else -> StudioTextMuted
                },
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = if (tick == "0dB" || tick == "+6") FontWeight.Bold else FontWeight.Normal,
                fontSize = 7.5.sp,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun VerticalCalibratedMeterColumn(
    label: String,
    rmsDb: Float,
    peakDb: Float,
    holdDb: Float,
    primaryAccent: Color,
    modifier: Modifier = Modifier
) {
    val maxLevel = max(peakDb, holdDb)
    val isOver = maxLevel > 0.0f

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        // Top OVER / dB badge
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(3.dp))
                .background(if (isOver) StudioPurpleBright else StudioOledBlack)
                .padding(vertical = 1.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (isOver) "OVER" else if (maxLevel <= -58f) "-INF" else String.format(Locale.US, "%+.0f", maxLevel),
                color = if (isOver) StudioOledBlack else StudioTextSecondary,
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 7.sp,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip
            )
        }

        // Vertical Bar Canvas (-48 dBFS at bottom, 0.0 dBFS at 88.9% height, +6 dBFS at top)
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(4.dp))
                .background(StudioOledBlack)
                .border(
                    1.dp,
                    if (isOver) StudioPurpleBright else StudioBorderSubtle,
                    RoundedCornerShape(4.dp)
                )
        ) {
            val w = size.width
            val h = size.height
            if (w <= 3f || h <= 3f) return@Canvas
            // y coordinate for 0.0 dBFS (from top): top is +6 dBFS (frac=1.0), bottom is -48 dBFS (frac=0.0)
            val zeroDbY = h * (1.0f - ZERO_DB_NORM)

            // Overload zone background (> 0 dBFS, top 11.1%)
            drawRect(
                color = StudioPurple.copy(alpha = 0.16f),
                topLeft = Offset(0f, 0f),
                size = Size(w, zeroDbY)
            )

            // Horizontal scale grid ticks (-36, -24, -12, -6 dBFS)
            for (tDb in floatArrayOf(-36f, -24f, -12f, -6f)) {
                val ty = h * (1.0f - dbToMeterFraction(tDb))
                drawLine(
                    color = StudioBorderSubtle.copy(alpha = 0.65f),
                    start = Offset(0f, ty),
                    end = Offset(w, ty),
                    strokeWidth = 1f
                )
            }

            // RMS bar (from bottom up to 0 dBFS)
            val rmsFrac = dbToMeterFraction(rmsDb)
            val rmsTopY = (h * (1.0f - rmsFrac)).coerceAtLeast(zeroDbY)
            if (h - rmsTopY > 1f) {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(primaryAccent, StudioGreenMeter.copy(alpha = 0.85f)),
                        startY = zeroDbY,
                        endY = h.coerceAtLeast(zeroDbY + 1f)
                    ),
                    topLeft = Offset(1.5f, rmsTopY),
                    size = Size((w - 3f).coerceAtLeast(1.5f), (h - rmsTopY).coerceAtLeast(1f))
                )
            }

            // Peak bar up to 0 dBFS
            val peakFrac = dbToMeterFraction(peakDb)
            val peakTopY = (h * (1.0f - peakFrac)).coerceAtLeast(zeroDbY)
            if (rmsTopY - peakTopY > 0.5f) {
                drawRect(
                    color = StudioCyanBright.copy(alpha = 0.65f),
                    topLeft = Offset(1.5f, peakTopY),
                    size = Size((w - 3f).coerceAtLeast(1.5f), (rmsTopY - peakTopY).coerceAtLeast(1f))
                )
            }

            // Overdrive fill above 0.0 dBFS (0 to +6 dBFS)
            if (maxLevel > 0.0f) {
                val overTopY = (h * (1.0f - dbToMeterFraction(maxLevel))).safeCoerceIn(0f, zeroDbY)
                drawRect(
                    color = StudioPurpleBright,
                    topLeft = Offset(1f, overTopY),
                    size = Size((w - 2f).coerceAtLeast(1.5f), (zeroDbY - overTopY).coerceAtLeast(1.5f))
                )
            }

            // 0.0 dBFS Clip Threshold Reference Line
            drawLine(
                color = StudioTextPrimary,
                start = Offset(0f, zeroDbY),
                end = Offset(w, zeroDbY),
                strokeWidth = 2.0f
            )

            // Peak-Hold Horizontal Needle
            if (holdDb > -58f) {
                val holdY = (h * (1.0f - dbToMeterFraction(holdDb))).safeCoerceIn(1.5f, h - 1.5f)
                drawLine(
                    color = if (holdDb > 0.0f) StudioPurpleBright else StudioTextPrimary,
                    start = Offset(0f, holdY),
                    end = Offset(w, holdY),
                    strokeWidth = 2.4f
                )
            }
        }

        // Bottom Channel / Frequency Band Label
        Text(
            text = label,
            color = if (isOver) StudioPurpleBright else StudioTextPrimary,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 8.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip
        )
    }
}

/**
 * Mode 2: Calibrated 64-Band RTA Spectrum Analyzer + Live Dynamic Auto-EQ Curve
 * with explicit dBFS vertical axis (`+6dB`, `0dB`, `-12dB`, `-24dB`, `-36dB`, `-48dB`),
 * horizontal `0.0 dBFS` overload threshold line, and frequency axis (`32Hz` .. `16kHz`).
 */
@Composable
private fun SpectrumWithAutoEqCanvas(
    metering: MeteringData,
    showExtendedLabels: Boolean,
    primaryAccent: Color
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // Left Vertical Calibrated dBFS Scale Axis
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .padding(vertical = 2.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                val yLabels = if (showExtendedLabels) {
                    listOf("+6dB", "0dB", "-12", "-24", "-36", "-48")
                } else {
                    listOf("+6dB", "0dB", "-24", "-48")
                }
                yLabels.forEach { lbl ->
                    Text(
                        text = lbl,
                        color = when (lbl) {
                            "+6dB" -> StudioPurpleBright
                            "0dB" -> StudioTextPrimary
                            else -> StudioTextMuted
                        },
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = if (lbl == "0dB" || lbl == "+6dB") FontWeight.Bold else FontWeight.Normal,
                        fontSize = 8.sp,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            // RTA Spectrum + Auto-EQ Curve Canvas
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    if (w <= 4f || h <= 4f) return@Canvas
                    val zeroDbY = h * (1.0f - ZERO_DB_NORM)

                    // Overload ceiling region (> 0 dBFS)
                    drawRect(
                        color = StudioPurple.copy(alpha = 0.12f),
                        topLeft = Offset(0f, 0f),
                        size = Size(w, zeroDbY)
                    )

                    // Calibrated horizontal dBFS grid lines (-36, -24, -12, 0 dBFS)
                    for (tDb in floatArrayOf(-36f, -24f, -12f)) {
                        val gy = h * (1.0f - dbToMeterFraction(tDb))
                        drawLine(
                            color = StudioBorderSubtle.copy(alpha = 0.45f),
                            start = Offset(0f, gy),
                            end = Offset(w, gy),
                            strokeWidth = 1f
                        )
                    }

                    // Prominent 0.0 dBFS Clip Threshold Line
                    drawLine(
                        color = StudioTextPrimary.copy(alpha = 0.75f),
                        start = Offset(0f, zeroDbY),
                        end = Offset(w, zeroDbY),
                        strokeWidth = 1.6f
                    )

                    val bands = metering.fftMagnitudesDb
                    val numBands = bands.size
                    val gap = 2.0f
                    val barWidth = max(2f, (w - gap * (numBands - 1)) / numBands)

                    for (i in 0 until numBands) {
                        val db = bands[i].safeCoerceIn(METER_MIN_DB, METER_MAX_DB)
                        val frac = dbToMeterFraction(db)
                        val barH = (frac * h).coerceAtLeast(2f)
                        val x = i * (barWidth + gap)
                        val y = h - barH
                        val isBandOverZero = db > 0.0f

                        val baseColor = when {
                            isBandOverZero -> StudioPurpleBright
                            i < 14 -> StudioPurple.copy(alpha = 0.90f)
                            else -> primaryAccent.copy(alpha = 0.78f)
                        }

                        drawRoundRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(baseColor, primaryAccent.copy(alpha = 0.15f)),
                                startY = y,
                                endY = h.coerceAtLeast(y + 1f)
                            ),
                            topLeft = Offset(x, y),
                            size = Size(barWidth, barH),
                            cornerRadius = CornerRadius(2.5f, 2.5f)
                        )
                    }

                    // Dynamic Auto-EQ live curve overlay
                    val anchorXFractions = floatArrayOf(0.07f, 0.20f, 0.39f, 0.63f, 0.90f)
                    val midY = h * 0.52f

                    val eqPath = Path()
                    val dynGains = metering.dynamicEqGainsDb
                    for (b in 0 until min(5, dynGains.size)) {
                        val gainDb = dynGains[b].safeCoerceIn(-10f, 8f)
                        val x = w * anchorXFractions[b]
                        val y = (midY - (gainDb / 10f) * (h * 0.36f)).safeCoerceIn(6f, h - 6f)

                        if (b == 0) eqPath.moveTo(x, y) else eqPath.lineTo(x, y)

                        val nodeColor = if (gainDb >= 0f) StudioPurpleBright else StudioCyanBright
                        drawCircle(
                            color = nodeColor,
                            radius = 4.5f,
                            center = Offset(x, y)
                        )
                    }

                    drawPath(
                        path = eqPath,
                        color = StudioPurpleBright,
                        style = Stroke(width = 2.2f, cap = StrokeCap.Round)
                    )
                }
            }
        }

        // Bottom Calibrated Frequency Axis (Hz) + Live Per-Band Peak dBFS
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 26.dp, top = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val freqLabels = listOf("32Hz", "75Hz", "250Hz", "1.2kHz", "10kHz")
            freqLabels.forEachIndexed { idx, freq ->
                val bandHold = max(
                    metering.bandPeakDb.getOrElse(idx) { -60f },
                    metering.bandPeakHoldDb.getOrElse(idx) { -60f }
                )
                val isOver = bandHold > 0.0f
                Text(
                    text = if (bandHold <= -58f) {
                        freq
                    } else {
                        String.format(Locale.US, "%s %+.1fdB", freq, bandHold)
                    },
                    color = if (isOver) StudioPurpleBright else StudioTextSecondary,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 8.5.sp,
                    fontWeight = if (isOver) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

/**
 * Mode 3: Calibrated Waveform & Clipping Scope with explicit 0.0 dBFS Ceiling and -6 dBFS Grid Lines.
 */
@Composable
private fun StereoScopeCanvas(
    metering: MeteringData,
    primaryAccent: Color
) {
    Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .padding(vertical = 2.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.End
        ) {
            listOf("+0dBFS", "-6dB", "-INF", "-6dB", "-0dBFS").forEach { lbl ->
                val isClip = lbl.contains("0dBFS")
                Text(
                    text = lbl,
                    color = if (isClip) StudioPurpleBright else StudioTextMuted,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = if (isClip) FontWeight.Bold else FontWeight.Normal,
                    fontSize = 8.sp,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        Canvas(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        ) {
            val w = size.width
            val h = size.height
            if (w <= 4f || h <= 4f) return@Canvas
            val midY = h * 0.5f
            val clipSpread = h * 0.44f
            val topClipY = midY - clipSpread
            val botClipY = midY + clipSpread
            val topHalfY = midY - clipSpread * 0.5f
            val botHalfY = midY + clipSpread * 0.5f

            // +0.0 dBFS & -0.0 dBFS Clipping Threshold Lines
            drawLine(
                color = StudioPurpleBright.copy(alpha = 0.65f),
                start = Offset(0f, topClipY),
                end = Offset(w, topClipY),
                strokeWidth = 1.4f
            )
            drawLine(
                color = StudioPurpleBright.copy(alpha = 0.65f),
                start = Offset(0f, botClipY),
                end = Offset(w, botClipY),
                strokeWidth = 1.4f
            )

            // -6 dBFS Reference Lines
            drawLine(
                color = StudioBorderSubtle.copy(alpha = 0.55f),
                start = Offset(0f, topHalfY),
                end = Offset(w, topHalfY),
                strokeWidth = 1f
            )
            drawLine(
                color = StudioBorderSubtle.copy(alpha = 0.55f),
                start = Offset(0f, botHalfY),
                end = Offset(w, botHalfY),
                strokeWidth = 1f
            )

            // Center 0.0 Zero-Crossing Line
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
                val y = (midY - samples[i].safeCoerceIn(-1f, 1f) * clipSpread).safeCoerceIn(2f, h - 2f)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }

            val isOver = max(metering.preLimiterPeakLeftDb, metering.preLimiterPeakRightDb) > 0.0f
            drawPath(
                path = path,
                color = if (isOver) StudioPurpleBright else primaryAccent,
                style = Stroke(width = 2.4f, cap = StrokeCap.Round)
            )
        }
    }
}

/**
 * Quick DSP Signal Chain Status Strip Module (`QUICK_DSP_STRIP`).
 */
@Composable
fun QuickDspChainStrip(
    autoEqState: AutoEqState,
    staticEqState: StaticEqState,
    dynamicsState: DynamicsState,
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
                QuickStageCard(
                    stageNumber = "01",
                    title = "AUTO-EQ",
                    presetOrMetric = autoEqState.presetName,
                    enabled = autoEqState.enabled,
                    accentColor = primaryAccent,
                    displaySize = displaySize,
                    onToggle = { onToggleAutoEq(!autoEqState.enabled) },
                    onCardClick = { onJumpToTab(DspRackTab.AUTO_EQ) },
                    modifier = Modifier.weight(1f)
                )

                QuickStageCard(
                    stageNumber = "02",
                    title = "STATIC EQ",
                    presetOrMetric = staticEqState.presetName,
                    enabled = staticEqState.enabled,
                    accentColor = StudioPurple,
                    displaySize = displaySize,
                    onToggle = { onToggleStaticEq(!staticEqState.enabled) },
                    onCardClick = { onJumpToTab(DspRackTab.STATIC_EQ) },
                    modifier = Modifier.weight(1f)
                )

                QuickStageCard(
                    stageNumber = "03",
                    title = "LOUDNESS",
                    presetOrMetric = dynamicsState.presetName,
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

            Box(
                modifier = Modifier
                    .size(20.dp)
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
