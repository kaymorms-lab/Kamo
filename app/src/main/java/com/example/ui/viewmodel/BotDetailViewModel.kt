package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.BotRepository
import com.example.model.BotLogEntry
import com.example.model.BotStatus
import com.example.model.LogLevel
import com.example.model.LogSource
import com.example.model.TelegramBot
import com.example.python.PyBotInterpreter
import com.example.python.PyValidationResult
import com.example.service.BotHostingManager
import com.example.service.LiveBotSession
import com.example.telegram.TelegramIncomingMessage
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

data class SandboxMessageItem(
  val id: Long,
  val isFromUser: Boolean,
  val text: String,
  val stdout: List<String> = emptyList(),
  val matchedHandler: String? = null,
  val isError: Boolean = false,
)

sealed interface BotDetailEvent {
  data class ShowMessage(val text: String, val isError: Boolean = false) : BotDetailEvent
  data object Deleted : BotDetailEvent
}

class BotDetailViewModel(
  private val repository: BotRepository,
  private val hostingManager: BotHostingManager,
  private val interpreter: PyBotInterpreter,
  private val currentUserId: String,
  private val botId: String,
) : ViewModel() {

  val botState: StateFlow<UiState<TelegramBot?>> =
    repository
      .observeBot(currentUserId, botId)
      .onEach { bot ->
        if (bot != null) {
          hostingManager.updateBotSnapshot(bot)
          if (!_editorInitialized.value) {
            _draftName.value = bot.name
            _draftUsername.value = bot.username
            _draftDescription.value = bot.description
            _draftToken.value = bot.botToken
            _draftScript.value = bot.pythonScript
            _validationResult.value = interpreter.validate(bot.pythonScript)
            _editorInitialized.value = true
          }
        }
      }
      .map<TelegramBot?, UiState<TelegramBot?>> { UiState.Success(it) }
      .catch { error ->
        val firestoreError =
          generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val rootError = firestoreError ?: error
        Log.w(TAG, "Error observing bot $botId", rootError)
        emit(UiState.Error(rootError.message ?: "Failed to load bot"))
      }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = UiState.Loading,
      )

  val logsState: StateFlow<UiState<List<BotLogEntry>>> =
    repository
      .observeLogs(currentUserId, botId)
      .map<List<BotLogEntry>, UiState<List<BotLogEntry>>> { UiState.Success(it) }
      .catch { error ->
        val firestoreError =
          generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val rootError = firestoreError ?: error
        Log.w(TAG, "Error observing logs for $botId", rootError)
        emit(UiState.Error(rootError.message ?: "Failed to load console logs"))
      }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = UiState.Loading,
      )

  val liveSessions: StateFlow<Map<String, LiveBotSession>> = hostingManager.liveSessions

  private val _editorInitialized = MutableStateFlow(false)

  private val _draftName = MutableStateFlow("")
  val draftName: StateFlow<String> = _draftName.asStateFlow()

  private val _draftUsername = MutableStateFlow("")
  val draftUsername: StateFlow<String> = _draftUsername.asStateFlow()

  private val _draftDescription = MutableStateFlow("")
  val draftDescription: StateFlow<String> = _draftDescription.asStateFlow()

  private val _draftToken = MutableStateFlow("")
  val draftToken: StateFlow<String> = _draftToken.asStateFlow()

  private val _draftScript = MutableStateFlow("")
  val draftScript: StateFlow<String> = _draftScript.asStateFlow()

  private val _validationResult = MutableStateFlow<PyValidationResult?>(null)
  val validationResult: StateFlow<PyValidationResult?> = _validationResult.asStateFlow()

  private val _sandboxMessages = MutableStateFlow<List<SandboxMessageItem>>(emptyList())
  val sandboxMessages: StateFlow<List<SandboxMessageItem>> = _sandboxMessages.asStateFlow()

  private val _isBusy = MutableStateFlow(false)
  val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

  private val _events = MutableSharedFlow<BotDetailEvent>()
  val events: SharedFlow<BotDetailEvent> = _events.asSharedFlow()

  fun onNameChanged(value: String) {
    _draftName.value = value
  }

  fun onDescriptionChanged(value: String) {
    _draftDescription.value = value
  }

  fun onTokenChanged(value: String) {
    _draftToken.value = value
  }

  fun onScriptChanged(value: String) {
    _draftScript.value = value
    _validationResult.value = interpreter.validate(value)
  }

  fun insertSnippet(snippet: String) {
    val current = _draftScript.value
    val separator = if (current.isBlank() || current.endsWith("\n")) "" else "\n"
    onScriptChanged("$current$separator$snippet")
  }

  fun validateScript(): Boolean {
    val res = interpreter.validate(_draftScript.value)
    _validationResult.value = res
    viewModelScope.launch {
      if (res.isValid) {
        _events.emit(BotDetailEvent.ShowMessage("Python syntax OK (${res.handlerCount} handlers detected)"))
      } else {
        _events.emit(BotDetailEvent.ShowMessage(res.errorMessage ?: "Syntax error", isError = true))
      }
    }
    return res.isValid
  }

  fun saveChanges(andDeploy: Boolean) {
    val bot = (botState.value as? UiState.Success)?.data ?: return
    val validation = interpreter.validate(_draftScript.value)
    _validationResult.value = validation
    if (!validation.isValid) {
      viewModelScope.launch {
        _events.emit(BotDetailEvent.ShowMessage(validation.errorMessage ?: "Fix syntax errors before saving", isError = true))
      }
      return
    }

    val cleanName = _draftName.value.trim().ifBlank { bot.name }
    viewModelScope.launch {
      _isBusy.value = true
      val saveRes =
        repository.updateBotConfig(
          userId = currentUserId,
          botId = bot.id,
          name = cleanName,
          username = _draftUsername.value,
          description = _draftDescription.value,
          botToken = _draftToken.value,
          pythonScript = _draftScript.value,
          templateId = bot.templateId,
        )
      saveRes.fold(
        onSuccess = {
          repository.appendLog(
            currentUserId,
            bot.id,
            LogLevel.INFO,
            LogSource.DEPLOY,
            "Saved script & config (${_draftScript.value.lines().size} lines).",
          )
          if (andDeploy) {
            val updatedBot =
              bot.copy(
                name = cleanName,
                username = _draftUsername.value.trim().removePrefix("@"),
                description = _draftDescription.value.trim(),
                botToken = _draftToken.value.trim(),
                pythonScript = _draftScript.value,
              )
            val startRes = hostingManager.deployAndStartBot(currentUserId, updatedBot, repository)
            startRes.fold(
              onSuccess = {
                _events.emit(BotDetailEvent.ShowMessage("Saved & deployed! Bot is ONLINE."))
              },
              onFailure = { err ->
                _events.emit(BotDetailEvent.ShowMessage(err.message ?: "Saved, but failed to go online", isError = true))
              },
            )
          } else {
            _events.emit(BotDetailEvent.ShowMessage("Changes saved to cloud"))
          }
        },
        onFailure = { err ->
          _events.emit(BotDetailEvent.ShowMessage(err.message ?: "Failed to save", isError = true))
        },
      )
      _isBusy.value = false
    }
  }

  fun toggleOnlineStatus() {
    val bot = (botState.value as? UiState.Success)?.data ?: return
    viewModelScope.launch {
      _isBusy.value = true
      val isOnline = bot.botStatus == BotStatus.ONLINE || hostingManager.isBotPolling(bot.id)
      if (isOnline) {
        hostingManager.stopBot(currentUserId, bot, repository)
        _events.emit(BotDetailEvent.ShowMessage("${bot.name} is now OFFLINE"))
      } else {
        val currentBot =
          bot.copy(
            name = _draftName.value.trim().ifBlank { bot.name },
            description = _draftDescription.value.trim(),
            botToken = _draftToken.value.trim(),
            pythonScript = _draftScript.value,
          )
        val res = hostingManager.deployAndStartBot(currentUserId, currentBot, repository)
        res.fold(
          onSuccess = {
            _events.emit(BotDetailEvent.ShowMessage("${currentBot.name} is ONLINE"))
          },
          onFailure = { err ->
            _events.emit(BotDetailEvent.ShowMessage(err.message ?: "Failed to start bot", isError = true))
          },
        )
      }
      _isBusy.value = false
    }
  }

  fun sendSandboxTestMessage(inputText: String) {
    val clean = inputText.trim()
    if (clean.isEmpty()) return
    val bot = (botState.value as? UiState.Success)?.data
    val scriptToRun = _draftScript.value.ifBlank { bot?.pythonScript.orEmpty() }
    val nowId = System.currentTimeMillis()
    val userEntry = SandboxMessageItem(id = nowId, isFromUser = true, text = clean)

    val simulatedMsg =
      TelegramIncomingMessage(
        updateId = nowId,
        messageId = nowId,
        chatId = 10001L,
        chatTitle = "Sandbox",
        fromUserId = 9001L,
        fromFirstName = "Developer",
        fromUsername = "dev_tester",
        text = clean,
      )
    val exec = interpreter.executeMessage(scriptToRun, simulatedMsg, bot?.username?.ifBlank { "pybot" } ?: "pybot")
    val botReplies =
      if (!exec.success) {
        listOf(
          SandboxMessageItem(
            id = nowId + 1,
            isFromUser = false,
            text = exec.errorMessage ?: "Python execution failed",
            stdout = exec.stdoutLines,
            isError = true,
          )
        )
      } else if (exec.replies.isEmpty()) {
        listOf(
          SandboxMessageItem(
            id = nowId + 1,
            isFromUser = false,
            text = "(No reply sent by handler '${exec.matchedHandler ?: "none"}')",
            stdout = exec.stdoutLines,
            matchedHandler = exec.matchedHandler,
          )
        )
      } else {
        exec.replies.mapIndexed { idx, reply ->
          SandboxMessageItem(
            id = nowId + 1 + idx,
            isFromUser = false,
            text = reply.text,
            stdout = if (idx == 0) exec.stdoutLines else emptyList(),
            matchedHandler = exec.matchedHandler,
          )
        }
      }

    _sandboxMessages.value = (_sandboxMessages.value + userEntry + botReplies).takeLast(30)

    viewModelScope.launch {
      repository.appendLog(
        currentUserId,
        botId,
        if (exec.success) LogLevel.INFO else LogLevel.ERROR,
        LogSource.PYTHON,
        "[Sandbox] Input \"$clean\" -> ${if (exec.success) exec.replies.firstOrNull()?.text ?: "OK" else exec.errorMessage}",
      )
    }
  }

  fun clearLogs() {
    viewModelScope.launch {
      repository.clearLogs(currentUserId, botId).fold(
        onSuccess = { _events.emit(BotDetailEvent.ShowMessage("Console logs cleared")) },
        onFailure = { err -> _events.emit(BotDetailEvent.ShowMessage(err.message ?: "Failed to clear logs", isError = true)) },
      )
    }
  }

  fun deleteBot() {
    val bot = (botState.value as? UiState.Success)?.data ?: return
    viewModelScope.launch {
      _isBusy.value = true
      hostingManager.stopBot(currentUserId, bot, repository)
      repository.deleteBot(currentUserId, botId).fold(
        onSuccess = { _events.emit(BotDetailEvent.Deleted) },
        onFailure = { err -> _events.emit(BotDetailEvent.ShowMessage(err.message ?: "Failed to delete bot", isError = true)) },
      )
      _isBusy.value = false
    }
  }

  private companion object {
    const val TAG = "BotDetailVM"
  }
}
