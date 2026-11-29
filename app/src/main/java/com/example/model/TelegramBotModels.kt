package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class BotStatus {
  ONLINE,
  OFFLINE,
  DEPLOYING,
  ERROR;

  companion object {
    fun fromRaw(raw: String): BotStatus =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: OFFLINE
  }
}

enum class LogLevel {
  INFO,
  SUCCESS,
  WARN,
  ERROR,
  EVENT;

  companion object {
    fun fromRaw(raw: String): LogLevel =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: INFO
  }
}

enum class LogSource {
  DEPLOY,
  TELEGRAM,
  PYTHON,
  SYSTEM;

  companion object {
    fun fromRaw(raw: String): LogSource =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: SYSTEM
  }
}

@Keep
@IgnoreExtraProperties
data class TelegramBot(
  @DocumentId val id: String = "",
  val userId: String = "",
  val name: String = "",
  val username: String = "",
  val description: String = "",
  val botToken: String = "",
  val pythonScript: String = "",
  val status: String = BotStatus.OFFLINE.name,
  val templateId: String = "echo",
  val uptimeSeconds: Long = 0L,
  val messagesHandled: Long = 0L,
  val errorCount: Long = 0L,
  val lastError: String = "",
  val lastHeartbeatAt: Timestamp? = null,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
) {
  val botStatus: BotStatus
    get() = BotStatus.fromRaw(status)

  val hasToken: Boolean
    get() = botToken.isNotBlank()

  val maskedToken: String
    get() =
      if (botToken.length <= 12) {
        if (botToken.isBlank()) "Not configured" else "••••••••"
      } else {
        "${botToken.take(6)}••••••${botToken.takeLast(4)}"
      }
}

@Keep
@IgnoreExtraProperties
data class BotLogEntry(
  @DocumentId val id: String = "",
  val userId: String = "",
  val botId: String = "",
  val level: String = LogLevel.INFO.name,
  val source: String = LogSource.SYSTEM.name,
  val message: String = "",
  @ServerTimestamp val createdAt: Timestamp? = null,
) {
  val logLevel: LogLevel
    get() = LogLevel.fromRaw(level)

  val logSource: LogSource
    get() = LogSource.fromRaw(source)
}

data class BotTemplate(
  val id: String,
  val title: String,
  val subtitle: String,
  val defaultName: String,
  val defaultDescription: String,
  val script: String,
)

object BotTemplates {
  val all: List<BotTemplate> =
    listOf(
      BotTemplate(
        id = "echo",
        title = "Echo & Commands",
        subtitle = "Handles /start, /help, /ping and echoes messages",
        defaultName = "Echo Helper Bot",
        defaultDescription = "Replies to /start, /help, /ping and echoes user text.",
        script =
          """
import telebot

@bot.message_handler(commands=['start', 'help'])
def send_welcome(message):
    user = message.from_user.first_name
    print(f"Welcome sent to {user}")
    bot.reply_to(message, f"Hello {user}! I am live on PyBot Host.\nTry /ping or send any text!")

@bot.message_handler(commands=['ping'])
def send_ping(message):
    bot.reply_to(message, "pong! Bot runtime is healthy and online.")

@bot.message_handler(func=lambda m: True)
def echo_all(message):
    text = message.text.strip()
    chars = len(text)
    print(f"Echoing {chars} chars from {message.from_user.first_name}")
    bot.reply_to(message, f"Echo ({chars} chars): {text}")
          """.trimIndent(),
      ),
      BotTemplate(
        id = "support",
        title = "FAQ Support Desk",
        subtitle = "Auto-answers /hours, /pricing, and support keywords",
        defaultName = "Support Desk Bot",
        defaultDescription = "Automated FAQ responder for customer support chats.",
        script =
          """
import telebot

FAQ = {
    "hours": "Support is available Mon-Fri, 09:00 - 18:00 UTC.",
    "pricing": "Starter tier is 100% free with unlimited Python handlers.",
    "contact": "Reach our team anytime via /ticket or support@example.com."
}

@bot.message_handler(commands=['start', 'menu'])
def show_menu(message):
    bot.reply_to(message, "Support Desk Ready!\nCommands: /hours, /pricing, /contact")

@bot.message_handler(commands=['hours', 'pricing', 'contact'])
def answer_command(message):
    cmd = message.text.strip().lstrip("/").lower()
    answer = FAQ.get(cmd, "Topic not found.")
    print(f"Served FAQ topic: {cmd}")
    bot.reply_to(message, answer)

@bot.message_handler(func=lambda m: True)
def keyword_router(message):
    low = message.text.lower()
    if "price" in low or "cost" in low or "free" in low:
        bot.reply_to(message, FAQ["pricing"])
    elif "hour" in low or "open" in low:
        bot.reply_to(message, FAQ["hours"])
    else:
        bot.reply_to(message, "Thanks for reaching out! Type /menu to see available topics.")
          """.trimIndent(),
      ),
      BotTemplate(
        id = "quiz",
        title = "Python Quiz Bot",
        subtitle = "Interactive coding trivia with /quiz and /hint",
        defaultName = "PyTrivia Bot",
        defaultDescription = "Interactive Python trivia bot using lists and random choice.",
        script =
          """
import telebot
import random

QUESTIONS = [
    "Q: What keyword defines a function in Python? (Reply 'def')",
    "Q: Which built-in returns the length of a list? (Reply 'len')",
    "Q: What symbol starts a decorator in Python? (Reply '@')"
]

@bot.message_handler(commands=['start', 'quiz'])
def ask_question(message):
    q = random.choice(QUESTIONS)
    print(f"Sent quiz prompt to {message.from_user.first_name}")
    bot.reply_to(message, f"{q}\n\nType /hint if you get stuck!")

@bot.message_handler(commands=['hint'])
def send_hint(message):
    bot.reply_to(message, "Hint: Think of core Python syntax keywords (def, len, @).")

@bot.message_handler(func=lambda m: True)
def check_answer(message):
    ans = message.text.strip().lower()
    if ans in ["def", "len", "@", "len()"]:
        bot.reply_to(message, "Correct! Send /quiz for another question.")
    else:
        bot.reply_to(message, "Good try! Send /quiz to draw a question or /hint for a clue.")
          """.trimIndent(),
      ),
      BotTemplate(
        id = "custom",
        title = "Minimal Starter",
        subtitle = "Clean Python skeleton ready for custom code",
        defaultName = "Custom PyBot",
        defaultDescription = "Minimal Python Telegram bot template.",
        script =
          """
import telebot

@bot.message_handler(commands=['start'])
def handle_start(message):
    print("Received /start")
    bot.reply_to(message, "Custom PyBot is running!")

@bot.message_handler(func=lambda m: True)
def handle_message(message):
    bot.reply_to(message, f"Received: {message.text}")
          """.trimIndent(),
      ),
    )

  fun findById(id: String): BotTemplate = all.firstOrNull { it.id == id } ?: all.first()
}
