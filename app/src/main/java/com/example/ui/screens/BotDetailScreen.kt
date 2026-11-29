package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.model.BotStatus
import com.example.ui.components.BotMonitorTab
import com.example.ui.components.BotStatusDot
import com.example.ui.components.PyScriptEditorTab
import com.example.ui.theme.SlateOutline
import com.example.ui.theme.StatusOfflineBg
import com.example.ui.theme.StatusOfflineRed
import com.example.ui.theme.StatusOnlineBg
import com.example.ui.theme.StatusOnlineGreen
import com.example.ui.viewmodel.BotDetailEvent
import com.example.ui.viewmodel.BotDetailViewModel
import com.example.ui.viewmodel.UiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BotDetailScreen(
  viewModel: BotDetailViewModel,
  initialTab: Int,
  onNavigateBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val botState by viewModel.botState.collectAsStateWithLifecycle()
  val logsState by viewModel.logsState.collectAsStateWithLifecycle()
  val liveSessions by viewModel.liveSessions.collectAsStateWithLifecycle()
  val draftName by viewModel.draftName.collectAsStateWithLifecycle()
  val draftDescription by viewModel.draftDescription.collectAsStateWithLifecycle()
  val draftToken by viewModel.draftToken.collectAsStateWithLifecycle()
  val draftScript by viewModel.draftScript.collectAsStateWithLifecycle()
  val validationResult by viewModel.validationResult.collectAsStateWithLifecycle()
  val sandboxMessages by viewModel.sandboxMessages.collectAsStateWithLifecycle()
  val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()

  var selectedTab by rememberSaveable { mutableIntStateOf(initialTab.coerceIn(0, 2)) }
  var showDeleteDialog by remember { mutableStateOf(false) }
  val snackbarHostState = remember { SnackbarHostState() }

  val context = LocalContext.current
  var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
  val notificationPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
      pendingAction?.invoke()
      pendingAction = null
    }

  fun runWithNotificationPermission(action: () -> Unit) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
    ) {
      pendingAction = action
      notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    } else {
      action()
    }
  }

  LaunchedEffect(viewModel) {
    viewModel.events.collect { event ->
      when (event) {
        is BotDetailEvent.ShowMessage -> snackbarHostState.showSnackbar(event.text)
        BotDetailEvent.Deleted -> onNavigateBack()
      }
    }
  }

  val loadedBot = (botState as? UiState.Success)?.data
  val effectiveStatus =
    when {
      loadedBot != null && liveSessions.containsKey(loadedBot.id) -> BotStatus.ONLINE
      loadedBot != null -> loadedBot.botStatus
      else -> BotStatus.OFFLINE
    }
  val isOnline = effectiveStatus == BotStatus.ONLINE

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
        navigationIcon = {
          IconButton(
            onClick = onNavigateBack,
            modifier = Modifier.testTag("back_to_dashboard_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
              contentDescription = "Back",
            )
          }
        },
        title = {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            BotStatusDot(status = effectiveStatus, dotSize = 10.dp)
            Column {
              Text(
                text = loadedBot?.name ?: "Loading…",
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              if (loadedBot != null) {
                Text(
                  text =
                    if (loadedBot.username.isNotBlank()) "@${loadedBot.username}"
                    else effectiveStatus.name,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.primary,
                )
              }
            }
          }
        },
        actions = {
          if (loadedBot != null) {
            Button(
              onClick = {
                if (isOnline) viewModel.toggleOnlineStatus()
                else runWithNotificationPermission { viewModel.toggleOnlineStatus() }
              },
              enabled = !isBusy,
              shape = RoundedCornerShape(12.dp),
              colors =
                ButtonDefaults.buttonColors(
                  containerColor = if (isOnline) StatusOfflineBg else StatusOnlineBg,
                  contentColor = if (isOnline) StatusOfflineRed else StatusOnlineGreen,
                ),
              modifier = Modifier.padding(end = 8.dp).height(40.dp).testTag("header_toggle_bot_button"),
            ) {
              Icon(
                imageVector = if (isOnline) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(4.dp))
              Text(
                text =
                  if (isOnline) stringResource(R.string.action_stop_bot)
                  else stringResource(R.string.action_start_bot),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
              )
            }
          }
        },
      )
    },
  ) { innerPadding ->
    Box(
      modifier = Modifier.fillMaxSize().padding(innerPadding),
      contentAlignment = Alignment.TopCenter,
    ) {
      when (val state = botState) {
        UiState.Loading -> {
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
          }
        }
        is UiState.Error -> {
          Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(text = state.message, color = MaterialTheme.colorScheme.error)
          }
        }
        is UiState.Success -> {
          val bot = state.data
          if (bot == null) {
            Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
              Text("Bot not found.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          } else {
            Column(modifier = Modifier.widthIn(max = 840.dp).fillMaxSize()) {
              TabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.background,
              ) {
                Tab(
                  selected = selectedTab == 0,
                  onClick = { selectedTab = 0 },
                  text = { Text(stringResource(R.string.tab_monitor)) },
                  modifier = Modifier.testTag("tab_monitor"),
                )
                Tab(
                  selected = selectedTab == 1,
                  onClick = { selectedTab = 1 },
                  text = { Text(stringResource(R.string.tab_script)) },
                  modifier = Modifier.testTag("tab_script"),
                )
                Tab(
                  selected = selectedTab == 2,
                  onClick = { selectedTab = 2 },
                  text = { Text(stringResource(R.string.tab_config)) },
                  modifier = Modifier.testTag("tab_config"),
                )
              }

              when (selectedTab) {
                0 -> {
                  BotMonitorTab(
                    bot = bot,
                    effectiveStatus = effectiveStatus,
                    liveSession = liveSessions[bot.id],
                    logsState = logsState,
                    sandboxMessages = sandboxMessages,
                    onSendSandboxMessage = viewModel::sendSandboxTestMessage,
                    onClearLogs = viewModel::clearLogs,
                  )
                }
                1 -> {
                  PyScriptEditorTab(
                    script = draftScript,
                    validation = validationResult,
                    isBusy = isBusy,
                    onScriptChanged = viewModel::onScriptChanged,
                    onInsertSnippet = viewModel::insertSnippet,
                    onValidate = { viewModel.validateScript() },
                    onSaveOnly = { viewModel.saveChanges(andDeploy = false) },
                    onSaveAndDeploy = {
                      runWithNotificationPermission { viewModel.saveChanges(andDeploy = true) }
                    },
                  )
                }
                2 -> {
                  BotConfigTab(
                    name = draftName,
                    description = draftDescription,
                    token = draftToken,
                    isBusy = isBusy,
                    onNameChanged = viewModel::onNameChanged,
                    onDescriptionChanged = viewModel::onDescriptionChanged,
                    onTokenChanged = viewModel::onTokenChanged,
                    onSaveConfig = { viewModel.saveChanges(andDeploy = false) },
                    onDeleteClick = { showDeleteDialog = true },
                  )
                }
              }
            }
          }
        }
      }
    }
  }

  if (showDeleteDialog) {
    AlertDialog(
      onDismissRequest = { showDeleteDialog = false },
      title = { Text("Delete Bot?") },
      text = {
        Text("This permanently deletes ${loadedBot?.name ?: "this bot"} and all its runtime logs.")
      },
      confirmButton = {
        TextButton(
          onClick = {
            showDeleteDialog = false
            viewModel.deleteBot()
          },
          modifier = Modifier.testTag("confirm_delete_bot_button"),
        ) {
          Text("Delete", color = StatusOfflineRed)
        }
      },
      dismissButton = {
        TextButton(onClick = { showDeleteDialog = false }) {
          Text("Cancel")
        }
      },
    )
  }
}

@Composable
private fun BotConfigTab(
  name: String,
  description: String,
  token: String,
  isBusy: Boolean,
  onNameChanged: (String) -> Unit,
  onDescriptionChanged: (String) -> Unit,
  onTokenChanged: (String) -> Unit,
  onSaveConfig: () -> Unit,
  onDeleteClick: () -> Unit,
) {
  var showToken by remember { mutableStateOf(false) }

  Column(
    modifier =
      Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Surface(
      color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
      shape = RoundedCornerShape(14.dp),
      modifier = Modifier.fillMaxWidth().border(1.dp, SlateOutline, RoundedCornerShape(14.dp)),
    ) {
      Text(
        text = stringResource(R.string.botfather_guide),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(14.dp),
      )
    }

    OutlinedTextField(
      value = name,
      onValueChange = { onNameChanged(it.take(60)) },
      label = { Text("Bot Name") },
      singleLine = true,
      modifier = Modifier.fillMaxWidth().testTag("config_name_input"),
    )

    OutlinedTextField(
      value = description,
      onValueChange = { onDescriptionChanged(it.take(300)) },
      label = { Text("Description") },
      maxLines = 3,
      modifier = Modifier.fillMaxWidth().testTag("config_desc_input"),
    )

    OutlinedTextField(
      value = token,
      onValueChange = { onTokenChanged(it.take(120)) },
      label = { Text("@BotFather HTTP API Token") },
      placeholder = { Text("123456789:ABCdefGHIjklMNOpqrSTUvwxYZ") },
      singleLine = true,
      visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
      trailingIcon = {
        IconButton(onClick = { showToken = !showToken }) {
          Icon(
            imageVector = if (showToken) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
            contentDescription = if (showToken) "Hide token" else "Reveal token",
          )
        }
      },
      modifier = Modifier.fillMaxWidth().testTag("config_token_input"),
    )

    Button(
      onClick = onSaveConfig,
      enabled = !isBusy && name.isNotBlank(),
      shape = RoundedCornerShape(14.dp),
      modifier = Modifier.fillMaxWidth().height(50.dp).testTag("save_config_button"),
    ) {
      Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
      Spacer(modifier = Modifier.width(8.dp))
      Text("Save Configuration")
    }

    OutlinedButton(
      onClick = onDeleteClick,
      enabled = !isBusy,
      shape = RoundedCornerShape(14.dp),
      colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusOfflineRed),
      modifier = Modifier.fillMaxWidth().height(50.dp).testTag("delete_bot_button"),
    ) {
      Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
      Spacer(modifier = Modifier.width(8.dp))
      Text(stringResource(R.string.delete_bot))
    }
  }
}
