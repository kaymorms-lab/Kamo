package com.example.telegram

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class TelegramBotIdentity(
  val id: Long,
  val username: String,
  val firstName: String,
)

data class TelegramIncomingMessage(
  val updateId: Long,
  val messageId: Long,
  val chatId: Long,
  val chatTitle: String,
  val fromUserId: Long,
  val fromFirstName: String,
  val fromUsername: String,
  val text: String,
)

class TelegramBotApiClient(
  private val client: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(25, TimeUnit.SECONDS)
      .writeTimeout(15, TimeUnit.SECONDS)
      .build()
) {
  private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

  suspend fun getMe(token: String): Result<TelegramBotIdentity> =
    withContext(Dispatchers.IO) {
      val cleanToken = token.trim()
      if (cleanToken.isBlank()) {
        return@withContext Result.failure(IllegalArgumentException("Bot token cannot be blank"))
      }
      val request =
        Request.Builder()
          .url("https://api.telegram.org/bot$cleanToken/getMe")
          .get()
          .build()
      executeJsonCall(request) { resultJson ->
        val obj = resultJson.getJSONObject("result")
        TelegramBotIdentity(
          id = obj.optLong("id", 0L),
          username = obj.optString("username", ""),
          firstName = obj.optString("first_name", ""),
        )
      }
    }

  suspend fun deleteWebhook(token: String): Result<Unit> =
    withContext(Dispatchers.IO) {
      val cleanToken = token.trim()
      val body = JSONObject().put("drop_pending_updates", false).toString().toRequestBody(jsonMediaType)
      val request =
        Request.Builder()
          .url("https://api.telegram.org/bot$cleanToken/deleteWebhook")
          .post(body)
          .build()
      executeJsonCall(request) { Unit }
    }

  suspend fun getUpdates(
    token: String,
    offset: Long,
    timeoutSeconds: Int = 15,
  ): Result<List<TelegramIncomingMessage>> =
    withContext(Dispatchers.IO) {
      val cleanToken = token.trim()
      val url =
        "https://api.telegram.org/bot$cleanToken/getUpdates?offset=$offset&timeout=$timeoutSeconds&allowed_updates=%5B%22message%22%5D"
      val request = Request.Builder().url(url).get().build()
      executeJsonCall(request) { root ->
        val updatesArray = root.optJSONArray("result") ?: return@executeJsonCall emptyList()
        val messages = mutableListOf<TelegramIncomingMessage>()
        for (i in 0 until updatesArray.length()) {
          val update = updatesArray.optJSONObject(i) ?: continue
          val updateId = update.optLong("update_id", 0L)
          val msg = update.optJSONObject("message") ?: continue
          val chat = msg.optJSONObject("chat") ?: continue
          val from = msg.optJSONObject("from")
          val text = msg.optString("text", "")
          if (text.isBlank()) continue
          messages +=
            TelegramIncomingMessage(
              updateId = updateId,
              messageId = msg.optLong("message_id", 0L),
              chatId = chat.optLong("id", 0L),
              chatTitle = chat.optString("title", chat.optString("username", "Private")),
              fromUserId = from?.optLong("id", 0L) ?: 0L,
              fromFirstName = from?.optString("first_name", "User") ?: "User",
              fromUsername = from?.optString("username", "") ?: "",
              text = text,
            )
        }
        messages
      }
    }

  suspend fun sendMessage(
    token: String,
    chatId: Long,
    text: String,
    replyToMessageId: Long? = null,
  ): Result<Unit> =
    withContext(Dispatchers.IO) {
      val cleanToken = token.trim()
      val payload =
        JSONObject().apply {
          put("chat_id", chatId)
          put("text", text)
          if (replyToMessageId != null && replyToMessageId > 0L) {
            put("reply_to_message_id", replyToMessageId)
          }
        }
      val request =
        Request.Builder()
          .url("https://api.telegram.org/bot$cleanToken/sendMessage")
          .post(payload.toString().toRequestBody(jsonMediaType))
          .build()
      executeJsonCall(request) { Unit }
    }

  private fun <T> executeJsonCall(request: Request, mapper: (JSONObject) -> T): Result<T> {
    return try {
      client.newCall(request).execute().use { response ->
        val rawBody = response.body?.string().orEmpty()
        if (rawBody.isBlank()) {
          return Result.failure(IOException("Empty response from Telegram API (HTTP ${response.code})"))
        }
        val json = JSONObject(rawBody)
        val ok = json.optBoolean("ok", false)
        if (!response.isSuccessful || !ok) {
          val desc = json.optString("description", "HTTP ${response.code}")
          val code = json.optInt("error_code", response.code)
          return Result.failure(IOException("Telegram API $code: $desc"))
        }
        Result.success(mapper(json))
      }
    } catch (e: Exception) {
      Result.failure(e)
    }
  }
}
