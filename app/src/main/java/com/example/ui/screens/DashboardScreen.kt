package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.model.BotStatus
import com.example.model.TelegramBot
import com.example.service.LiveBotSession
import com.example.ui.components.BotStatusBadge
import com.example.ui.components.BotStatusDot
import com.example.ui.components.DeployBotSheet
import com.example.ui.theme.SlateOutline
import com.example.ui.theme.StatusOfflineBg
import com.example.ui.theme.StatusOfflineRed
import com.example.ui.theme.StatusOnlineBg
import com.example.ui.theme.StatusOnlineGreen
import com.example.ui.viewmodel.BotFilter
import com.example.ui.viewmodel.DashboardEvent
import com.example.ui.viewmodel.DashboardViewModel
import com.example.ui.viewmodel.UiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
  viewModel: DashboardViewModel,
  userEmail: String?,
  onNavigateToBot: (botId: String, initialTab: Int) -> Unit,
  onSignOut: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val botsState by viewModel.botsState.collectAsStateWithLifecycle()
  val liveSessions by viewModel.liveSessions.collectAsStateWithLifecycle()
  val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
  val selectedFilter by viewModel.selectedFilter.collectAsStateWithLifecycle()
  val isDeploying by viewModel.isDeploying.collectAsStateWithLifecycle()

  val snackbarHostState = remember { SnackbarHostState() }
  var showDeploySheet by remember { mutableStateOf(false) }

  val context = LocalContext.current
  var pendingStartBot by remember { mutableStateOf<TelegramBot?>(null) }
  val notificationPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
      pendingStartBot?.let { bot ->
        viewModel.toggleBotOnline(bot)
        pendingStartBot = null
      }
    }

  fun requestToggleBot(bot: TelegramBot) {
    val goingOnline = bot.botStatus != BotStatus.ONLINE && !liveSessions.containsKey(bot.id)
    if (goingOnline &&
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
    ) {
      pendingStartBot = bot
      notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    } else {
      viewModel.toggleBotOnline(bot)
    }
  }

  LaunchedEffect(viewModel) {
    viewModel.events.collect { event ->
      when (event) {
        is DashboardEvent.ShowMessage -> snackbarHostState.showSnackbar(event.text)
        is DashboardEvent.NavigateToBot -> {
          showDeploySheet = false
          onNavigateToBot(event.botId, event.initialTab)
        }
      }
    }
  }

  Scaffold(
    modifier = modifier.fillMaxSize(),
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets.safeDrawing,
    snackbarHost = { SnackbarHost(snackbarHostState) },
    topBar = {
      TopAppBar(
        colors =
          TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
          ),
        title = {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(
              imageVector = Icons.Rounded.Terminal,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(26.dp),
            )
            Column {
              Text(
                text = stringResource(R.string.dashboard_title),
                style = MaterialTheme.typography.titleLarge,
              )
              if (!userEmail.isNullOrBlank()) {
                Text(
                  text = userEmail,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        },
        actions = {
          IconButton(
            onClick = onSignOut,
            modifier = Modifier.testTag("sign_out_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Rounded.Logout,
              contentDescription = stringResource(R.string.sign_out),
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        },
      )
    },
    floatingActionButton = {
      ExtendedFloatingActionButton(
        onClick = { showDeploySheet = true },
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
        text = { Text(stringResource(R.string.deploy_bot_cta), fontWeight = FontWeight.Bold) },
        modifier = Modifier.testTag("deploy_bot_fab"),
      )
    },
  ) { innerPadding ->
    Box(
      modifier = Modifier.fillMaxSize().padding(innerPadding),
      contentAlignment = Alignment.TopCenter,
    ) {
      when (val state = botsState) {
        UiState.Loading -> {
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
          }
        }
        is UiState.Error -> {
          Box(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            contentAlignment = Alignment.Center,
          ) {
            Surface(
              color = MaterialTheme.colorScheme.errorContainer,
              shape = RoundedCornerShape(16.dp),
            ) {
              Text(
                text = state.message,
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(16.dp),
              )
            }
          }
        }
        is UiState.Success -> {
          val allBots = state.data
          val onlineCount =
            allBots.count { it.botStatus == BotStatus.ONLINE || liveSessions.containsKey(it.id) }
          val offlineCount = allBots.size - onlineCount
          val totalMessages = allBots.sumOf { it.messagesHandled }

          val filteredBots =
            remember(allBots, searchQuery, selectedFilter, liveSessions) {
              allBots.filter { bot ->
                val isOnline = bot.botStatus == BotStatus.ONLINE || liveSessions.containsKey(bot.id)
                val matchesFilter =
                  when (selectedFilter) {
                    BotFilter.ALL -> true
                    BotFilter.ONLINE -> isOnline
                    BotFilter.OFFLINE -> !isOnline
                  }
                val q = searchQuery.trim()
                val matchesQuery =
                  q.isEmpty() ||
                    bot.name.contains(q, ignoreCase = true) ||
                    bot.username.contains(q, ignoreCase = true) ||
                    bot.description.contains(q, ignoreCase = true)
                matchesFilter && matchesQuery
              }
            }

          LazyColumn(
            modifier = Modifier.widthIn(max = 840.dp).fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            // Fleet summary bar
            item {
              FleetSummaryRow(
                onlineCount = onlineCount,
                offlineCount = offlineCount,
                totalMessages = totalMessages,
              )
            }

            if (allBots.isNotEmpty()) {
              item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                  OutlinedTextField(
                    value = searchQuery,
                    onValueChange = viewModel::onSearchQueryChanged,
                    placeholder = { Text("Search bots by name or @username…") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().testTag("search_bots_input"),
                  )
                  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                      selected = selectedFilter == BotFilter.ALL,
                      onClick = { viewModel.onFilterSelected(BotFilter.ALL) },
                      label = { Text("All (${allBots.size})") },
                      modifier = Modifier.testTag("filter_all"),
                    )
                    FilterChip(
                      selected = selectedFilter == BotFilter.ONLINE,
                      onClick = { viewModel.onFilterSelected(BotFilter.ONLINE) },
                      label = {
                        Row(
                          verticalAlignment = Alignment.CenterVertically,
                          horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                          Box(
                            modifier = Modifier.size(8.dp).clip(CircleShape).background(StatusOnlineGreen)
                          )
                          Text("Online ($onlineCount)")
                        }
                      },
                      colors =
                        FilterChipDefaults.filterChipColors(
                          selectedContainerColor = StatusOnlineBg,
                          selectedLabelColor = StatusOnlineGreen,
                        ),
                      modifier = Modifier.testTag("filter_online"),
                    )
                    FilterChip(
                      selected = selectedFilter == BotFilter.OFFLINE,
                      onClick = { viewModel.onFilterSelected(BotFilter.OFFLINE) },
                      label = {
                        Row(
                          verticalAlignment = Alignment.CenterVertically,
                          horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                          Box(
                            modifier = Modifier.size(8.dp).clip(CircleShape).background(StatusOfflineRed)
                          )
                          Text("Offline ($offlineCount)")
                        }
                      },
                      colors =
                        FilterChipDefaults.filterChipColors(
                          selectedContainerColor = StatusOfflineBg,
                          selectedLabelColor = StatusOfflineRed,
                        ),
                      modifier = Modifier.testTag("filter_offline"),
                    )
                  }
                }
              }
            }

            if (allBots.isEmpty()) {
              item {
                EmptyFleetCard(onDeployClick = { showDeploySheet = true })
              }
            } else if (filteredBots.isEmpty()) {
              item {
                Surface(
                  color = MaterialTheme.colorScheme.surface,
                  shape = RoundedCornerShape(16.dp),
                  modifier = Modifier.fillMaxWidth().border(1.dp, SlateOutline, RoundedCornerShape(16.dp)),
                ) {
                  Text(
                    text = "No bots match your current filter.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(20.dp),
                  )
                }
              }
            } else {
              items(filteredBots, key = { it.id }) { bot ->
                val session = liveSessions[bot.id]
                BotFleetCard(
                  bot = bot,
                  liveSession = session,
                  onOpenMonitor = { onNavigateToBot(bot.id, 0) },
                  onOpenEditor = { onNavigateToBot(bot.id, 1) },
                  onToggleOnline = { requestToggleBot(bot) },
                )
              }
            }
          }
        }
      }
    }
  }

  if (showDeploySheet) {
    DeployBotSheet(
      isDeploying = isDeploying,
      onDismiss = { showDeploySheet = false },
      onCreateBot = { name, desc, token, template, startNow ->
        viewModel.createAndDeployBot(name, desc, token, template, startNow)
      },
    )
  }
}

@Composable
private fun FleetSummaryRow(
  onlineCount: Int,
  offlineCount: Int,
  totalMessages: Long,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    SummaryMetricCard(
      label = "Online",
      value = onlineCount.toString(),
      accentDotStatus = BotStatus.ONLINE,
      modifier = Modifier.weight(1f),
    )
    SummaryMetricCard(
      label = "Offline",
      value = offlineCount.toString(),
      accentDotStatus = BotStatus.OFFLINE,
      modifier = Modifier.weight(1f),
    )
    SummaryMetricCard(
      label = "Updates",
      value = totalMessages.toString(),
      accentDotStatus = null,
      modifier = Modifier.weight(1f),
    )
  }
}

@Composable
private fun SummaryMetricCard(
  label: String,
  value: String,
  accentDotStatus: BotStatus?,
  modifier: Modifier = Modifier,
) {
  Surface(
    color = MaterialTheme.colorScheme.surface,
    shape = RoundedCornerShape(16.dp),
    modifier = modifier.border(1.dp, SlateOutline.copy(alpha = 0.7f), RoundedCornerShape(16.dp)),
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        if (accentDotStatus != null) {
          BotStatusDot(status = accentDotStatus, dotSize = 8.dp)
        }
        Text(
          text = label,
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Text(
        text = value,
        style = MaterialTheme.typography.headlineMedium,
        color = MaterialTheme.colorScheme.onSurface,
      )
    }
  }
}

@Composable
private fun BotFleetCard(
  bot: TelegramBot,
  liveSession: LiveBotSession?,
  onOpenMonitor: () -> Unit,
  onOpenEditor: () -> Unit,
  onToggleOnline: () -> Unit,
) {
  val effectiveStatus =
    when {
      liveSession != null -> BotStatus.ONLINE
      else -> bot.botStatus
    }
  val isOnline = effectiveStatus == BotStatus.ONLINE

  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    shape = RoundedCornerShape(18.dp),
    modifier =
      Modifier
        .fillMaxWidth()
        .border(
          width = 1.dp,
          color =
            if (isOnline) StatusOnlineGreen.copy(alpha = 0.45f)
            else SlateOutline.copy(alpha = 0.8f),
          shape = RoundedCornerShape(18.dp),
        )
        .clickable(onClick = onOpenMonitor)
        .testTag("bot_card_${bot.id}"),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(
          modifier = Modifier.weight(1f),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          // Visual green/red dot directly next to the deployed bot
          BotStatusDot(status = effectiveStatus, dotSize = 11.dp)
          Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
              text = bot.name,
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text =
                if (bot.username.isNotBlank()) "@${bot.username}"
                else if (bot.hasToken) "Token configured"
                else "Sandbox mode (no token)",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
            )
          }
        }
        BotStatusBadge(status = effectiveStatus)
      }

      if (bot.description.isNotBlank()) {
        Text(
          text = bot.description,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }

      if (bot.lastError.isNotBlank() && effectiveStatus == BotStatus.ERROR) {
        Surface(
          color = StatusOfflineBg,
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = bot.lastError,
            style = MaterialTheme.typography.labelSmall,
            color = StatusOfflineRed,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(8.dp),
          )
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        val totalUptime = bot.uptimeSeconds + (liveSession?.sessionUptimeSeconds ?: 0L)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
          MetricLabel(label = "Handled", value = bot.messagesHandled.toString())
          MetricLabel(label = "Uptime", value = formatUptime(totalUptime))
          MetricLabel(label = "Lang", value = "Python 3")
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilledTonalIconButton(
            onClick = onOpenEditor,
            modifier = Modifier.size(48.dp).testTag("edit_script_btn_${bot.id}"),
          ) {
            Icon(
              imageVector = Icons.Rounded.Code,
              contentDescription = "Edit Python script",
            )
          }

          FilledTonalIconButton(
            onClick = onToggleOnline,
            colors =
              IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = if (isOnline) StatusOfflineBg else StatusOnlineBg,
                contentColor = if (isOnline) StatusOfflineRed else StatusOnlineGreen,
              ),
            modifier = Modifier.size(48.dp).testTag("toggle_bot_btn_${bot.id}"),
          ) {
            Icon(
              imageVector = if (isOnline) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
              contentDescription = if (isOnline) "Stop bot" else "Start bot",
            )
          }
        }
      }
    }
  }
}

@Composable
private fun MetricLabel(label: String, value: String) {
  Column {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      text = value,
      style = MaterialTheme.typography.labelLarge,
      color = MaterialTheme.colorScheme.onSurface,
    )
  }
}

@Composable
private fun EmptyFleetCard(onDeployClick: () -> Unit) {
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    shape = RoundedCornerShape(22.dp),
    modifier = Modifier.fillMaxWidth().border(1.dp, SlateOutline, RoundedCornerShape(22.dp)),
  ) {
    Column(
      modifier = Modifier.padding(22.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Image(
        painter = painterResource(id = R.drawable.img_bot_console_hero),
        contentDescription = "Empty bot fleet illustration",
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(14.dp)),
      )
      Text(
        text = stringResource(R.string.empty_fleet_title),
        style = MaterialTheme.typography.headlineSmall,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text = stringResource(R.string.empty_fleet_subtitle),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Button(
        onClick = onDeployClick,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("empty_deploy_button"),
      ) {
        Icon(Icons.Rounded.Add, contentDescription = null)
        Spacer(modifier = Modifier.width(8.dp))
        Text(stringResource(R.string.deploy_bot_cta))
      }
    }
  }
}

fun formatUptime(seconds: Long): String {
  if (seconds < 60L) return "${seconds}s"
  val mins = seconds / 60L
  if (mins < 60L) return "${mins}m ${seconds % 60L}s"
  val hours = mins / 60L
  return "${hours}h ${mins % 60L}m"
}
