package com.example

import com.example.model.BotTemplates
import com.example.python.PyBotInterpreter
import com.example.telegram.TelegramIncomingMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PyBotInterpreterTest {
  private val interpreter = PyBotInterpreter()

  private fun sampleMsg(text: String) =
    TelegramIncomingMessage(
      updateId = 1L,
      messageId = 10L,
      chatId = 999L,
      chatTitle = "TestChat",
      fromUserId = 42L,
      fromFirstName = "Ada",
      fromUsername = "ada_dev",
      text = text,
    )

  @Test
  fun allStarterTemplatesValidateAndRespond() {
    for (template in BotTemplates.all) {
      val valRes = interpreter.validate(template.script)
      assertTrue("Template ${template.id} failed validation: ${valRes.errorMessage}", valRes.isValid)
      val exec = interpreter.executeMessage(template.script, sampleMsg("/start"))
      assertTrue("Template ${template.id} failed /start: ${exec.errorMessage}", exec.success)
      assertTrue(
        "Template ${template.id} produced no replies on /start (matched=${exec.matchedHandler}, stdout=${exec.stdoutLines}, err=${exec.errorMessage})",
        exec.replies.isNotEmpty(),
      )
    }
  }

  @Test
  fun echoTemplateFormatsUserAndCountsChars() {
    val echoScript = BotTemplates.findById("echo").script
    val startRes = interpreter.executeMessage(echoScript, sampleMsg("/start"))
    assertTrue(startRes.replies.first().text.contains("Ada"))
    assertTrue(startRes.stdoutLines.any { it.contains("Ada") })

    val textRes = interpreter.executeMessage(echoScript, sampleMsg("Hello!"))
    assertEquals("Echo (6 chars): Hello!", textRes.replies.first().text)
  }

  @Test
  fun syntaxErrorReportsExactLineNumber() {
    val badScript =
      """
      @bot.message_handler(commands=['start'])
      def start(message)
          bot.reply_to(message, "Missing colon")
      """.trimIndent()
    val res = interpreter.validate(badScript)
    assertFalse(res.isValid)
    assertEquals(2, res.errorLine)
  }
}
