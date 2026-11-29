package com.example.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.model.BotStatus
import com.example.ui.theme.StatusDeployingAmber
import com.example.ui.theme.StatusDeployingBg
import com.example.ui.theme.StatusOfflineBg
import com.example.ui.theme.StatusOfflineRed
import com.example.ui.theme.StatusOnlineBg
import com.example.ui.theme.StatusOnlineGreen

@Composable
fun BotStatusDot(
  status: BotStatus,
  modifier: Modifier = Modifier,
  dotSize: Dp = 10.dp,
) {
  val dotColor =
    when (status) {
      BotStatus.ONLINE -> StatusOnlineGreen
      BotStatus.OFFLINE -> StatusOfflineRed
      BotStatus.ERROR -> StatusOfflineRed
      BotStatus.DEPLOYING -> StatusDeployingAmber
    }

  val shouldPulse = status == BotStatus.ONLINE || status == BotStatus.DEPLOYING
  val infiniteTransition = rememberInfiniteTransition(label = "status_pulse")
  val pulseScale by
    infiniteTransition.animateFloat(
      initialValue = 1f,
      targetValue = if (shouldPulse) 1.75f else 1f,
      animationSpec =
        infiniteRepeatable(
          animation = tween(durationMillis = 1200),
          repeatMode = RepeatMode.Restart,
        ),
      label = "pulse_scale",
    )
  val pulseAlpha by
    infiniteTransition.animateFloat(
      initialValue = if (shouldPulse) 0.55f else 0f,
      targetValue = 0f,
      animationSpec =
        infiniteRepeatable(
          animation = tween(durationMillis = 1200),
          repeatMode = RepeatMode.Restart,
        ),
      label = "pulse_alpha",
    )

  val statusDesc =
    when (status) {
      BotStatus.ONLINE -> "Bot status online"
      BotStatus.OFFLINE -> "Bot status offline"
      BotStatus.ERROR -> "Bot status error offline"
      BotStatus.DEPLOYING -> "Bot status deploying"
    }

  Box(
    contentAlignment = Alignment.Center,
    modifier =
      modifier
        .size(dotSize * 2)
        .semantics { contentDescription = statusDesc }
        .testTag("bot_status_dot_${status.name.lowercase()}"),
  ) {
    if (shouldPulse) {
      Box(
        modifier =
          Modifier
            .size(dotSize)
            .scale(pulseScale)
            .clip(CircleShape)
            .background(dotColor.copy(alpha = pulseAlpha))
      )
    }
    Box(
      modifier =
        Modifier
          .size(dotSize)
          .clip(CircleShape)
          .background(dotColor)
    )
  }
}

@Composable
fun BotStatusBadge(
  status: BotStatus,
  modifier: Modifier = Modifier,
) {
  val (dotColor, bgColor, labelText) =
    when (status) {
      BotStatus.ONLINE -> Triple(StatusOnlineGreen, StatusOnlineBg, "ONLINE")
      BotStatus.OFFLINE -> Triple(StatusOfflineRed, StatusOfflineBg, "OFFLINE")
      BotStatus.ERROR -> Triple(StatusOfflineRed, StatusOfflineBg, "ERROR")
      BotStatus.DEPLOYING -> Triple(StatusDeployingAmber, StatusDeployingBg, "DEPLOYING")
    }

  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
    modifier =
      modifier
        .clip(RoundedCornerShape(50))
        .background(bgColor.copy(alpha = 0.85f))
        .border(1.dp, dotColor.copy(alpha = 0.4f), RoundedCornerShape(50))
        .padding(horizontal = 10.dp, vertical = 4.dp)
        .testTag("bot_status_badge_${status.name.lowercase()}"),
  ) {
    BotStatusDot(status = status, dotSize = 8.dp)
    Text(
      text = labelText,
      style = MaterialTheme.typography.labelSmall,
      fontWeight = FontWeight.Bold,
      color = dotColor,
    )
  }
}
