package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.BotRepository
import com.example.model.BotStatus
import com.example.model.BotTemplate
import com.example.model.BotTemplates
import com.example.model.LogLevel
import com.example.model.LogSource
import com.example.model.TelegramBot
import com.example.python.PyBotInterpreter
import com.example.service.BotHostingManager
import com.example.service.LiveBotSession
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class BotFilter {
  ALL,
  ONLINE,
  OFFLINE,
}

sealed interface DashboardEvent {
  data class ShowMessage(val text: String, val isError: Boolean = false) : DashboardEvent
  data class NavigateToBot(val botId: String, val initialTab: Int = 0) : DashboardEvent
}

class DashboardViewModel(
  private val repository: BotRepository,
  private val hostingManager: BotHostingManager,
  private val interpreter: PyBotInterpreter,
  private val currentUserId: String,
) : ViewModel() {

  private val reconciledIds = mutableSetOf<String>()

  val botsState: StateFlow<UiState<List<TelegramBot>>> =
    repository
      .observeBots(currentUserId)
      .onEach { bots ->
        bots.forEach { bot ->
          hostingManager.updateBotSnapshot(bot)
          if (bot.id.isNotBlank() && reconciledIds.add(bot.id)) {
            if (bot.botStatus == BotStatus.ONLINE && !hostingManager.isBotPolling(bot.id)) {
              if (bot.botToken.isNotBlank()) {
                viewModelScope.launch {
                  hostingManager.deployAndStartBot(currentUserId, bot, repository)
                }
              } else {
                viewModelScope.launch {
                  repository.updateBotRuntime(currentUserId, bot.id, BotStatus.OFFLINE)
                }
              }
            } else if (bot.botStatus == BotStatus.DEPLOYING && !hostingManager.isBotPolling(bot.id)) {
              viewModelScope.launch {
                repository.updateBotRuntime(currentUserId, bot.id, BotStatus.OFFLINE)
              }
            }
          }
        }
      }
      .map<List<TelegramBot>, UiState<List<TelegramBot>>> { UiState.Success(it) }
      .catch { error ->
        val firestoreError =
          generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val rootError = firestoreError ?: error
        Log.w(TAG, "Error observing bots", rootError)
        emit(UiState.Error(rootError.message ?: "Failed to load deployed bots"))
      }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = UiState.Loading,
      )

  val liveSessions: StateFlow<Map<String, LiveBotSession>> = hostingManager.liveSessions

  private val _searchQuery = MutableStateFlow("")
  val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

  private val _selectedFilter = MutableStateFlow(BotFilter.ALL)
  val selectedFilter: StateFlow<BotFilter> = _selectedFilter.asStateFlow()

  private val _isDeploying = MutableStateFlow(false)
  val isDeploying: StateFlow<Boolean> = _isDeploying.asStateFlow()

  private val _events = MutableSharedFlow<DashboardEvent>()
  val events: SharedFlow<DashboardEvent> = _events.asSharedFlow()

  fun onSearchQueryChanged(query: String) {
    _searchQuery.value = query
  }

  fun onFilterSelected(filter: BotFilter) {
    _selectedFilter.value = filter
  }

  fun createAndDeployBot(
    name: String,
    description: String,
    botToken: String,
    template: BotTemplate,
    startImmediately: Boolean,
  ) {
    val cleanName = name.trim().ifBlank { template.defaultName }
    val cleanDesc = description.trim().ifBlank { template.defaultDescription }
    val validation = interpreter.validate(template.script)
    if (!validation.isValid) {
      viewModelScope.launch {
        _events.emit(DashboardEvent.ShowMessage(validation.errorMessage ?: "Invalid script", isError = true))
      }
      return
    }

    viewModelScope.launch {
      _isDeploying.value = true
      val createRes =
        repository.createBot(
          userId = currentUserId,
          name = cleanName,
          username = "",
          description = cleanDesc,
          botToken = botToken.trim(),
          pythonScript = template.script,
          templateId = template.id,
        )
      createRes.fold(
        onSuccess = { newBotId ->
          repository.appendLog(
            currentUserId,
            newBotId,
            LogLevel.INFO,
            LogSource.DEPLOY,
            "Created bot '$cleanName' from '${template.title}' template.",
          )
          if (startImmediately && botToken.isNotBlank()) {
            val createdBot =
              TelegramBot(
                id = newBotId,
                userId = currentUserId,
                name = cleanName,
                description = cleanDesc,
                botToken = botToken.trim(),
                pythonScript = template.script,
                templateId = template.id,
                status = BotStatus.OFFLINE.name,
              )
            val startRes = hostingManager.deployAndStartBot(currentUserId, createdBot, repository)
            startRes.fold(
              onSuccess = {
                _events.emit(DashboardEvent.ShowMessage("'$cleanName' is ONLINE!"))
              },
              onFailure = { err ->
                _events.emit(DashboardEvent.ShowMessage(err.message ?: "Saved offline; check token", isError = true))
              },
            )
            _events.emit(DashboardEvent.NavigateToBot(newBotId, initialTab = 0))
          } else {
            _events.emit(DashboardEvent.ShowMessage("'$cleanName' created. Ready to code & deploy!"))
            _events.emit(DashboardEvent.NavigateToBot(newBotId, initialTab = 1))
          }
        },
        onFailure = { err ->
          _events.emit(DashboardEvent.ShowMessage(err.message ?: "Failed to create bot", isError = true))
        },
      )
      _isDeploying.value = false
    }
  }

  fun toggleBotOnline(bot: TelegramBot) {
    viewModelScope.launch {
      val currentlyOnline = bot.botStatus == BotStatus.ONLINE || hostingManager.isBotPolling(bot.id)
      if (currentlyOnline) {
        hostingManager.stopBot(currentUserId, bot, repository)
        _events.emit(DashboardEvent.ShowMessage("${bot.name} is now offline"))
      } else {
        if (bot.botToken.isBlank()) {
          _events.emit(
            DashboardEvent.ShowMessage(
              "Add a @BotFather token in Config to take ${bot.name} online",
              isError = true,
            )
          )
          _events.emit(DashboardEvent.NavigateToBot(bot.id, initialTab = 2))
          return@launch
        }
        val res = hostingManager.deployAndStartBot(currentUserId, bot, repository)
        res.fold(
          onSuccess = {
            _events.emit(DashboardEvent.ShowMessage("${bot.name} is ONLINE"))
          },
          onFailure = { err ->
            _events.emit(DashboardEvent.ShowMessage(err.message ?: "Failed to start bot", isError = true))
          },
        )
      }
    }
  }

  private companion object {
    const val TAG = "DashboardVM"
  }
}
