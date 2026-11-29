package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.BotLogEntry
import com.example.model.BotStatus
import com.example.model.LogLevel
import com.example.model.TelegramBot
import com.example.service.LiveBotSession
import com.example.ui.screens.formatUptime
import com.example.ui.theme.LogLineTextStyle
import com.example.ui.theme.SlateOutline
import com.example.ui.theme.StatusDeployingAmber
import com.example.ui.theme.StatusOfflineRed
import com.example.ui.theme.StatusOnlineGreen
import com.example.ui.theme.TelegramCyan
import com.example.ui.theme.TerminalBg
import com.example.ui.viewmodel.SandboxMessageItem
import com.example.ui.viewmodel.UiState
import com.google.firebase.Timestamp
import java.text.SimpleDateFormat
import java.util.Locale

@Composable
fun BotMonitorTab(
  bot: TelegramBot,
  effectiveStatus: BotStatus,
  liveSession: LiveBotSession?,
  logsState: UiState<List<BotLogEntry>>,
  sandboxMessages: List<SandboxMessageItem>,
  onSendSandboxMessage: (String) -> Unit,
  onClearLogs: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var sandboxInput by remember { mutableStateOf("") }
  val totalUptime = bot.uptimeSeconds + (liveSession?.sessionUptimeSeconds ?: 0L)

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    // Telemetry Cards
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        MonitorStatTile(
          label = "Status",
          value = effectiveStatus.name,
          statusDot = effectiveStatus,
          modifier = Modifier.weight(1f),
        )
        MonitorStatTile(
          label = "Uptime",
          value = formatUptime(totalUptime),
          modifier = Modifier.weight(1f),
        )
        MonitorStatTile(
          label = "Updates",
          value = bot.messagesHandled.toString(),
          modifier = Modifier.weight(1f),
        )
        MonitorStatTile(
          label = "Errors",
          value = bot.errorCount.toString(),
          isWarning = bot.errorCount > 0L,
          modifier = Modifier.weight(1f),
        )
      }
    }

    if (bot.lastError.isNotBlank()) {
      item {
        Surface(
          color = MaterialTheme.colorScheme.errorContainer,
          shape = RoundedCornerShape(12.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = "Last Error: ${bot.lastError}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(12.dp),
          )
        }
      }
    }

    // Interactive Python Sandbox
    item {
      Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().border(1.dp, SlateOutline, RoundedCornerShape(16.dp)),
      ) {
        Column(
          modifier = Modifier.padding(14.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = stringResource(R.string.sandbox_title),
              style = MaterialTheme.typography.titleSmall,
              color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
              text = "Runs live Py script",
              style = MaterialTheme.typography.labelSmall,
              color = TelegramCyan,
            )
          }

          LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf("/start", "/help", "/ping", "Hello bot!")) { cmd ->
              AssistChip(
                onClick = { onSendSandboxMessage(cmd) },
                label = { Text(cmd, style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.testTag("sandbox_chip_$cmd"),
              )
            }
          }

          if (sandboxMessages.isNotEmpty()) {
            Column(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .background(TerminalBg, RoundedCornerShape(12.dp))
                  .border(1.dp, SlateOutline.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                  .padding(10.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              sandboxMessages.takeLast(6).forEach { msg ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                  Text(
                    text = if (msg.isFromUser) "you > ${msg.text}" else "bot < ${msg.text}",
                    style = LogLineTextStyle,
                    color =
                      when {
                        msg.isError -> StatusOfflineRed
                        msg.isFromUser -> TelegramCyan
                        else -> StatusOnlineGreen
                      },
                  )
                  msg.stdout.forEach { outLine ->
                    Text(
                      text = "  [stdout] $outLine",
                      style = LogLineTextStyle,
                      color = StatusDeployingAmber,
                    )
                  }
                }
              }
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedTextField(
              value = sandboxInput,
              onValueChange = { sandboxInput = it },
              placeholder = { Text(stringResource(R.string.sandbox_hint)) },
              singleLine = true,
              shape = RoundedCornerShape(12.dp),
              modifier = Modifier.weight(1f).testTag("sandbox_input"),
            )
            FilledIconButton(
              onClick = {
                if (sandboxInput.isNotBlank()) {
                  onSendSandboxMessage(sandboxInput)
                  sandboxInput = ""
                }
              },
              modifier = Modifier.size(48.dp).testTag("sandbox_send_button"),
            ) {
              Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Run sandbox test")
            }
          }
        }
      }
    }

    // Live Runtime Console Header
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.Terminal,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
          )
          Text(
            text = stringResource(R.string.logs_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
          )
        }
        TextButton(
          onClick = onClearLogs,
          modifier = Modifier.testTag("clear_logs_button"),
        ) {
          Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(modifier = Modifier.width(4.dp))
          Text(stringResource(R.string.clear_logs))
        }
      }
    }

    when (logsState) {
      UiState.Loading -> {
        item {
          Text(
            text = "Connecting to log stream…",
            style = LogLineTextStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      is UiState.Error -> {
        item {
          Text(
            text = logsState.message,
            style = LogLineTextStyle,
            color = StatusOfflineRed,
          )
        }
      }
      is UiState.Success -> {
        val logs = logsState.data
        if (logs.isEmpty()) {
          item {
            Surface(
              color = TerminalBg,
              shape = RoundedCornerShape(14.dp),
              modifier = Modifier.fillMaxWidth().border(1.dp, SlateOutline, RoundedCornerShape(14.dp)),
            ) {
              Text(
                text = "# Console ready. Deploy bot or test a command in the sandbox to inspect logs.",
                style = LogLineTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(14.dp),
              )
            }
          }
        } else {
          items(logs, key = { it.id }) { entry ->
            ConsoleLogRow(entry = entry)
          }
        }
      }
    }
  }
}

@Composable
private fun MonitorStatTile(
  label: String,
  value: String,
  modifier: Modifier = Modifier,
  statusDot: BotStatus? = null,
  isWarning: Boolean = false,
) {
  Surface(
    color = MaterialTheme.colorScheme.surface,
    shape = RoundedCornerShape(12.dp),
    modifier = modifier.border(1.dp, SlateOutline.copy(alpha = 0.7f), RoundedCornerShape(12.dp)),
  ) {
    Column(
      modifier = Modifier.padding(10.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        if (statusDot != null) {
          BotStatusDot(status = statusDot, dotSize = 7.dp)
        }
        Text(
          text = label,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Text(
        text = value,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        color = if (isWarning) StatusOfflineRed else MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
      )
    }
  }
}

@Composable
private fun ConsoleLogRow(entry: BotLogEntry) {
  val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
  val ts = (entry.createdAt ?: Timestamp.now()).toDate()
  val levelColor =
    when (entry.logLevel) {
      LogLevel.SUCCESS -> StatusOnlineGreen
      LogLevel.ERROR -> StatusOfflineRed
      LogLevel.WARN -> StatusDeployingAmber
      LogLevel.EVENT -> TelegramCyan
      LogLevel.INFO -> MaterialTheme.colorScheme.onSurface
    }

  Surface(
    color = TerminalBg,
    shape = RoundedCornerShape(10.dp),
    modifier = Modifier.fillMaxWidth().border(1.dp, SlateOutline.copy(alpha = 0.45f), RoundedCornerShape(10.dp)),
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = timeFormat.format(ts),
          style = LogLineTextStyle,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text = "[${entry.logSource.name}]",
          style = LogLineTextStyle,
          fontWeight = FontWeight.Bold,
          color = levelColor,
        )
      }
      Text(
        text = entry.message,
        style = LogLineTextStyle,
        color = levelColor.copy(alpha = 0.92f),
      )
    }
  }
}
