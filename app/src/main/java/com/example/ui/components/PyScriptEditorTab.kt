package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.python.PyValidationResult
import com.example.ui.theme.PyCodeTextStyle
import com.example.ui.theme.SlateOutline
import com.example.ui.theme.StatusOfflineBg
import com.example.ui.theme.StatusOfflineRed
import com.example.ui.theme.StatusOnlineBg
import com.example.ui.theme.StatusOnlineGreen
import com.example.ui.theme.TerminalBg

private data class PySnippet(val label: String, val code: String)

private val QuickSnippets =
  listOf(
    PySnippet(
      "@command",
      "@bot.message_handler(commands=['custom'])\ndef on_custom(message):\n    bot.reply_to(message, \"Triggered!\")",
    ),
    PySnippet("reply_to", "    bot.reply_to(message, f\"Hi {message.from_user.first_name}!\")"),
    PySnippet("if/else", "    if \"hello\" in message.text.lower():\n        bot.reply_to(message, \"Hey there!\")"),
    PySnippet("print()", "    print(f\"Handled: {message.text}\")"),
  )

@Composable
fun PyScriptEditorTab(
  script: String,
  validation: PyValidationResult?,
  isBusy: Boolean,
  onScriptChanged: (String) -> Unit,
  onInsertSnippet: (String) -> Unit,
  onValidate: () -> Unit,
  onSaveOnly: () -> Unit,
  onSaveAndDeploy: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val lineCount = script.lines().size.coerceAtLeast(1)

  Column(
    modifier = modifier.fillMaxSize().padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // Syntax validation status banner
    if (validation != null) {
      Surface(
        color = if (validation.isValid) StatusOnlineBg else StatusOfflineBg,
        shape = RoundedCornerShape(12.dp),
        modifier =
          Modifier
            .fillMaxWidth()
            .border(
              1.dp,
              if (validation.isValid) StatusOnlineGreen.copy(alpha = 0.5f)
              else StatusOfflineRed.copy(alpha = 0.6f),
              RoundedCornerShape(12.dp),
            ),
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector =
              if (validation.isValid) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
            contentDescription = null,
            tint = if (validation.isValid) StatusOnlineGreen else StatusOfflineRed,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text =
              if (validation.isValid) {
                "Python syntax valid • ${validation.handlerCount} handler(s) ready • $lineCount lines"
              } else {
                validation.errorMessage ?: "Python syntax error"
              },
            style = MaterialTheme.typography.labelMedium,
            color = if (validation.isValid) StatusOnlineGreen else StatusOfflineRed,
          )
        }
      }
    }

    // Quick-insert Python Telegram snippets
    LazyRow(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      contentPadding = PaddingValues(vertical = 2.dp),
    ) {
      items(QuickSnippets) { snippet ->
        AssistChip(
          onClick = { onInsertSnippet(snippet.code) },
          label = { Text("+ ${snippet.label}", style = MaterialTheme.typography.labelSmall) },
        )
      }
    }

    // Line-numbered Monospace Python Editor
    Box(
      modifier =
        Modifier
          .weight(1f)
          .fillMaxWidth()
          .background(TerminalBg, RoundedCornerShape(16.dp))
          .border(1.dp, SlateOutline, RoundedCornerShape(16.dp))
          .verticalScroll(rememberScrollState())
          .padding(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Column(horizontalAlignment = Alignment.End) {
          for (lineNum in 1..lineCount) {
            Text(
              text = lineNum.toString(),
              style = PyCodeTextStyle,
              color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
            )
          }
        }
        BasicTextField(
          value = script,
          onValueChange = onScriptChanged,
          textStyle = PyCodeTextStyle.copy(color = MaterialTheme.colorScheme.onSurface),
          cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
          modifier = Modifier.weight(1f).testTag("python_code_editor"),
        )
      }
    }

    // Action Bar: Validate / Save / Save & Deploy
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      OutlinedButton(
        onClick = onValidate,
        enabled = !isBusy,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.height(48.dp).testTag("validate_py_button"),
      ) {
        Text(stringResource(R.string.action_validate_py))
      }

      OutlinedButton(
        onClick = onSaveOnly,
        enabled = !isBusy,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.weight(1f).height(48.dp).testTag("save_py_button"),
      ) {
        Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(stringResource(R.string.action_save_script))
      }

      Button(
        onClick = onSaveAndDeploy,
        enabled = !isBusy,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.weight(1.3f).height(48.dp).testTag("save_deploy_button"),
      ) {
        Icon(Icons.Rounded.RocketLaunch, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(stringResource(R.string.action_save_deploy), fontWeight = FontWeight.Bold)
      }
    }
  }
}
