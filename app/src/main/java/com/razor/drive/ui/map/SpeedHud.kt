package com.razor.drive.ui.map

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.razor.drive.R
import kotlin.math.roundToInt

/** Values shown by the speed HUD: rounded MPH readout, posted limit, and over-speed state. */
data class SpeedHudState(
    val speedMph: Int,
    val speedLimitMph: Int?,
    val isOverSpeed: Boolean,
)

/**
 * Builds the HUD state from the current speed in miles per hour and the posted limit.
 *
 * The over-speed state needs the "Speed limit warning" switch on, a known limit, and a rounded
 * speed above that limit. A missing limit keeps the readout neutral and hides the sign badge.
 */
fun speedHudState(speedMph: Float, speedLimitMph: Int?, warningEnabled: Boolean): SpeedHudState {
    val speed = speedMph.roundToInt().coerceAtLeast(0)
    val limit = speedLimitMph?.takeIf { it > 0 }
    return SpeedHudState(
        speedMph = speed,
        speedLimitMph = limit,
        isOverSpeed = warningEnabled && limit != null && speed > limit,
    )
}

private val NormalBadgeColor = Color(0xFF1C1B1F)
private val NormalBorderColor = Color(0xFF4B5563)
private val NormalValueColor = Color.White
private val NormalLabelColor = Color(0xFFE5E7EB)
private val WarningColor = Color(0xFFDC2626)
private val WarningValueColor = Color(0xFFFFF5F5)
private val SignBackground = Color.White
private val SignTextColor = Color(0xFF111111)

/** Colors of the speed HUD for the current over-speed state. */
data class SpeedHudColors(
    val badgeColor: Color,
    val badgeBorderColor: Color,
    val badgeValueColor: Color,
    val badgeLabelColor: Color,
    val signBackgroundColor: Color,
    val signBorderColor: Color,
    val signHeaderColor: Color,
    val signLimitColor: Color,
)

/**
 * Returns the HUD colors for [isOverSpeed].
 *
 * Over-speed changes only the MPH speedometer badge (red circle). The US speed limit sign keeps
 * its white background, black border, and black text in every state.
 */
fun speedHudColors(isOverSpeed: Boolean): SpeedHudColors = SpeedHudColors(
    badgeColor = if (isOverSpeed) WarningColor else NormalBadgeColor,
    badgeBorderColor = if (isOverSpeed) WarningColor else NormalBorderColor,
    badgeValueColor = if (isOverSpeed) WarningValueColor else NormalValueColor,
    badgeLabelColor = if (isOverSpeed) WarningValueColor else NormalLabelColor,
    signBackgroundColor = SignBackground,
    signBorderColor = SignTextColor,
    signHeaderColor = SignTextColor,
    signLimitColor = SignTextColor,
)

/**
 * Waze-style speed HUD: a circular MPH readout next to a US speed limit sign.
 *
 * With the "Speed limit warning" switch on and a known limit, a speed above that limit turns the
 * MPH circle warning red. The speed limit sign never changes: it stays white with a black border
 * and black text. When no limit is known, only the MPH readout is drawn.
 */
@Composable
fun SpeedHud(
    state: SpeedHudState,
    modifier: Modifier = Modifier,
) {
    val colors = speedHudColors(state.isOverSpeed)
    val speedDescription = stringResource(R.string.speed_readout_description, state.speedMph)
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(
            modifier = Modifier
                .size(68.dp)
                .background(colors.badgeColor, CircleShape)
                .border(2.dp, colors.badgeBorderColor, CircleShape)
                .semantics { contentDescription = speedDescription },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = state.speedMph.toString(),
                color = colors.badgeValueColor,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
            Text(
                text = stringResource(R.string.speed_hud_mph),
                color = colors.badgeLabelColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
        val limit = state.speedLimitMph
        if (limit != null) {
            val limitDescription = stringResource(R.string.speed_limit_description, limit)
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = colors.signBackgroundColor,
                border = BorderStroke(width = 2.dp, color = colors.signBorderColor),
                modifier = Modifier
                    .size(width = 52.dp, height = 58.dp)
                    .semantics { contentDescription = limitDescription },
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = stringResource(R.string.speed_limit_sign_header),
                        color = colors.signHeaderColor,
                        fontSize = 7.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        lineHeight = 8.sp,
                        maxLines = 2,
                    )
                    Text(
                        text = limit.toString(),
                        color = colors.signLimitColor,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
