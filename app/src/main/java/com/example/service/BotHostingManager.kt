package com.example.service

import android.content.Context
import com.example.data.BotRepository
import com.example.model.BotStatus
import com.example.model.LogLevel
import com.example.model.LogSource
import com.example.model.TelegramBot
import com.example.python.PyBotInterpreter
import com.example.telegram.TelegramBotApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

data class LiveBotSession(
  val botId: String,
  val botName: String,
  val sessionStartedAtMs: Long,
  val sessionUptimeSeconds: Long,
)

class BotHostingManager private constructor(
  private val appContext: Context,
  private val telegramApi: TelegramBotApiClient = TelegramBotApiClient(),
  private val interpreter: PyBotInterpreter = PyBotInterpreter(),
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val jobs = ConcurrentHashMap<String, Job>()
  private val latestBots = ConcurrentHashMap<String, TelegramBot>()

  private val _liveSessions = MutableStateFlow<Map<String, LiveBotSession>>(emptyMap())
  val liveSessions: StateFlow<Map<String, LiveBotSession>> = _liveSessions.asStateFlow()

  fun updateBotSnapshot(bot: TelegramBot) {
    if (bot.id.isNotBlank()) {
      latestBots[bot.id] = bot
    }
  }

  fun isBotPolling(botId: String): Boolean = jobs[botId]?.isActive == true

  suspend fun deployAndStartBot(
    userId: String,
    bot: TelegramBot,
    repository: BotRepository,
  ): Result<Unit> {
    latestBots[bot.id] = bot

    // 1. Validate Python script first
    val validation = interpreter.validate(bot.pythonScript)
    if (!validation.isValid) {
      val msg = validation.errorMessage ?: "Python syntax error"
      repository.updateBotRuntime(
        userId = userId,
        botId = bot.id,
        status = BotStatus.ERROR,
        errorCount = bot.errorCount + 1,
        lastError = msg,
      )
      repository.appendLog(userId, bot.id, LogLevel.ERROR, LogSource.PYTHON, "Syntax check failed: $msg")
      return Result.failure(IllegalArgumentException(msg))
    }

    // 2. Ensure BotFather token is configured for live Telegram hosting
    val token = bot.botToken.trim()
    if (token.isBlank()) {
      val msg = "Add a @BotFather token in Config to connect live to Telegram, or use the Interactive Py Sandbox below."
      repository.appendLog(userId, bot.id, LogLevel.WARN, LogSource.DEPLOY, msg)
      return Result.failure(IllegalStateException(msg))
    }

    // Cancel existing job if restarting
    jobs.remove(bot.id)?.cancel()

    // 3. Transition to DEPLOYING and verify token via real Telegram getMe API
    repository.updateBotRuntime(
      userId = userId,
      botId = bot.id,
      status = BotStatus.DEPLOYING,
      lastError = "",
    )
    repository.appendLog(
      userId,
      bot.id,
      LogLevel.INFO,
      LogSource.DEPLOY,
      "Python syntax OK (${validation.handlerCount} handlers). Connecting to api.telegram.org...",
    )

    val meResult = telegramApi.getMe(token)
    val identity =
      meResult.getOrElse { err ->
        val errMsg = err.message ?: "Failed to verify Telegram bot token"
        repository.updateBotRuntime(
          userId = userId,
          botId = bot.id,
          status = BotStatus.ERROR,
          errorCount = bot.errorCount + 1,
          lastError = errMsg,
        )
        repository.appendLog(userId, bot.id, LogLevel.ERROR, LogSource.TELEGRAM, errMsg)
        return Result.failure(err)
      }

    // Ensure webhook is cleared before long polling
    telegramApi.deleteWebhook(token)

    val resolvedUsername = identity.username.ifBlank { bot.username }
    var totalMessages = bot.messagesHandled
    var totalErrors = bot.errorCount
    val baseUptime = bot.uptimeSeconds
    val startedAtMs = System.currentTimeMillis()

    repository.updateBotRuntime(
      userId = userId,
      botId = bot.id,
      status = BotStatus.ONLINE,
      username = resolvedUsername,
      lastError = "",
      recordHeartbeat = true,
    )
    repository.appendLog(
      userId,
      bot.id,
      LogLevel.SUCCESS,
      LogSource.DEPLOY,
      "Bot @${resolvedUsername.ifBlank { bot.name }} is ONLINE. Long-polling Telegram updates.",
    )

    _liveSessions.update { current ->
      current + (bot.id to LiveBotSession(bot.id, bot.name, startedAtMs, 0L))
    }
    syncForegroundNotification()

    // 4. Launch real Telegram polling loop
    val pollingJob =
      scope.launch {
        var offset = 0L
        var lastUptimeSyncMs = startedAtMs
        try {
          while (isActive) {
            val activeBot = latestBots[bot.id] ?: bot
            val currentToken = activeBot.botToken.trim()
            val updatesResult = telegramApi.getUpdates(currentToken, offset = offset, timeoutSeconds = 12)
            updatesResult.fold(
              onSuccess = { updates ->
                for (msg in updates) {
                  offset = maxOf(offset, msg.updateId + 1)
                  repository.appendLog(
                    userId,
                    bot.id,
                    LogLevel.EVENT,
                    LogSource.TELEGRAM,
                    "Incoming from ${msg.fromFirstName}: \"${msg.text.take(120)}\"",
                  )
                  val scriptToRun = (latestBots[bot.id] ?: bot).pythonScript
                  val exec = interpreter.executeMessage(scriptToRun, msg, resolvedUsername)
                  exec.stdoutLines.forEach { stdoutLine ->
                    repository.appendLog(userId, bot.id, LogLevel.INFO, LogSource.PYTHON, stdoutLine)
                  }
                  if (!exec.success) {
                    totalErrors++
                    val pyErr = exec.errorMessage ?: "Python runtime error"
                    repository.appendLog(userId, bot.id, LogLevel.ERROR, LogSource.PYTHON, pyErr)
                    repository.updateBotRuntime(
                      userId = userId,
                      botId = bot.id,
                      status = BotStatus.ONLINE,
                      errorCount = totalErrors,
                      lastError = pyErr,
                    )
                  } else {
                    for (reply in exec.replies) {
                      val sendRes =
                        telegramApi.sendMessage(
                          token = currentToken,
                          chatId = reply.chatId,
                          text = reply.text,
                          replyToMessageId = reply.replyToMessageId,
                        )
                      sendRes.onSuccess {
                        repository.appendLog(
                          userId,
                          bot.id,
                          LogLevel.SUCCESS,
                          LogSource.TELEGRAM,
                          "Replied: \"${reply.text.take(120)}\"",
                        )
                      }.onFailure { sendErr ->
                        totalErrors++
                        repository.appendLog(
                          userId,
                          bot.id,
                          LogLevel.ERROR,
                          LogSource.TELEGRAM,
                          "sendMessage failed: ${sendErr.message}",
                        )
                      }
                    }
                    totalMessages++
                  }
                }

                val now = System.currentTimeMillis()
                val sessionSec = ((now - startedAtMs) / 1000L).coerceAtLeast(0L)
                _liveSessions.update { map ->
                  map[bot.id]?.let { existing ->
                    map + (bot.id to existing.copy(sessionUptimeSeconds = sessionSec))
                  } ?: map
                }
                if (updates.isNotEmpty() || now - lastUptimeSyncMs >= 15_000L) {
                  lastUptimeSyncMs = now
                  repository.updateBotRuntime(
                    userId = userId,
                    botId = bot.id,
                    status = BotStatus.ONLINE,
                    uptimeSeconds = baseUptime + sessionSec,
                    messagesHandled = totalMessages,
                    errorCount = totalErrors,
                    recordHeartbeat = true,
                  )
                }
              },
              onFailure = { pollErr ->
                totalErrors++
                val msg = pollErr.message ?: "Polling error"
                repository.appendLog(userId, bot.id, LogLevel.WARN, LogSource.TELEGRAM, "Poll retry: $msg")
                repository.updateBotRuntime(
                  userId = userId,
                  botId = bot.id,
                  status = BotStatus.ONLINE,
                  errorCount = totalErrors,
                  lastError = msg,
                )
                delay(4000L)
              },
            )
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          repository.updateBotRuntime(
            userId = userId,
            botId = bot.id,
            status = BotStatus.ERROR,
            errorCount = totalErrors + 1,
            lastError = e.message ?: "Hosting stopped unexpectedly",
          )
          repository.appendLog(
            userId,
            bot.id,
            LogLevel.ERROR,
            LogSource.SYSTEM,
            "Runtime crashed: ${e.message}",
          )
        } finally {
          jobs.remove(bot.id)
          _liveSessions.update { it - bot.id }
          syncForegroundNotification()
        }
      }

    jobs[bot.id] = pollingJob
    return Result.success(Unit)
  }

  suspend fun stopBot(userId: String, bot: TelegramBot, repository: BotRepository): Result<Unit> {
    val activeSession = _liveSessions.value[bot.id]
    jobs.remove(bot.id)?.cancel()
    _liveSessions.update { it - bot.id }
    syncForegroundNotification()

    val extraUptime =
      activeSession?.let { ((System.currentTimeMillis() - it.sessionStartedAtMs) / 1000L).coerceAtLeast(0L) } ?: 0L
    val res =
      repository.updateBotRuntime(
        userId = userId,
        botId = bot.id,
        status = BotStatus.OFFLINE,
        uptimeSeconds = bot.uptimeSeconds + extraUptime,
        lastError = "",
      )
    repository.appendLog(userId, bot.id, LogLevel.INFO, LogSource.DEPLOY, "Bot stopped and set OFFLINE.")
    return res
  }

  fun stopAllBots() {
    jobs.values.forEach { it.cancel() }
    jobs.clear()
    _liveSessions.value = emptyMap()
    syncForegroundNotification()
  }

  private fun syncForegroundNotification() {
    val sessions = _liveSessions.value.values.toList()
    BotHostingService.updateServiceState(
      context = appContext,
      onlineCount = sessions.size,
      botNames = sessions.map { it.botName },
    )
  }

  companion object {
    @Volatile private var instance: BotHostingManager? = null

    fun getInstance(context: Context): BotHostingManager {
      return instance
        ?: synchronized(this) {
          instance ?: BotHostingManager(context.applicationContext).also { instance = it }
        }
    }
  }
}
