package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.BotTemplate
import com.example.model.BotTemplates

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeployBotSheet(
  isDeploying: Boolean,
  onDismiss: () -> Unit,
  onCreateBot: (name: String, description: String, token: String, template: BotTemplate, startNow: Boolean) -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var selectedTemplate by remember { mutableStateOf(BotTemplates.all.first()) }
  var botName by remember { mutableStateOf(selectedTemplate.defaultName) }
  var description by remember { mutableStateOf(selectedTemplate.defaultDescription) }
  var botToken by remember { mutableStateOf("") }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = MaterialTheme.colorScheme.surface,
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 20.dp)
          .padding(bottom = 24.dp)
          .navigationBarsPadding(),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.RocketLaunch,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
        )
        Column {
          Text(
            text = "Deploy New Python Bot",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = "Choose a Python starter template and configure your Telegram bot.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = "Python Starter Template",
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
        )
        LazyRow(
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          contentPadding = PaddingValues(vertical = 2.dp),
        ) {
          items(BotTemplates.all, key = { it.id }) { template ->
            val isSelected = template.id == selectedTemplate.id
            Surface(
              shape = RoundedCornerShape(14.dp),
              color =
                if (isSelected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant,
              border =
                BorderStroke(
                  width = if (isSelected) 1.5.dp else 1.dp,
                  color =
                    if (isSelected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outline,
                ),
              modifier =
                Modifier
                  .width(196.dp)
                  .clickable {
                    if (botName == selectedTemplate.defaultName) {
                      botName = template.defaultName
                    }
                    if (description == selectedTemplate.defaultDescription) {
                      description = template.defaultDescription
                    }
                    selectedTemplate = template
                  }
                  .testTag("template_card_${template.id}"),
            ) {
              Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Icon(
                    imageVector = Icons.Rounded.Code,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                  )
                  Text(
                    text = template.title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                  )
                }
                Text(
                  text = template.subtitle,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 2,
                )
              }
            }
          }
        }
      }

      OutlinedTextField(
        value = botName,
        onValueChange = { botName = it.take(60) },
        label = { Text("Bot Display Name") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("new_bot_name_input"),
      )

      OutlinedTextField(
        value = description,
        onValueChange = { description = it.take(300) },
        label = { Text("Description (optional)") },
        maxLines = 2,
        modifier = Modifier.fillMaxWidth().testTag("new_bot_desc_input"),
      )

      OutlinedTextField(
        value = botToken,
        onValueChange = { botToken = it.take(120) },
        label = { Text("@BotFather HTTP API Token (optional to code first)") },
        placeholder = { Text("123456789:ABCdefGHIjklMNOpqrSTUvwxYZ") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("new_bot_token_input"),
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        OutlinedButton(
          onClick = {
            onCreateBot(botName, description, botToken, selectedTemplate, false)
          },
          enabled = !isDeploying && botName.isNotBlank(),
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.weight(1f).height(50.dp).testTag("create_and_code_button"),
        ) {
          Text("Create & Edit Py")
        }

        Button(
          onClick = {
            onCreateBot(botName, description, botToken, selectedTemplate, botToken.isNotBlank())
          },
          enabled = !isDeploying && botName.isNotBlank(),
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.weight(1f).height(50.dp).testTag("create_and_deploy_button"),
        ) {
          if (isDeploying) {
            CircularProgressIndicator(
              modifier = Modifier.size(18.dp),
              color = MaterialTheme.colorScheme.onPrimary,
              strokeWidth = 2.dp,
            )
            Spacer(modifier = Modifier.width(8.dp))
          }
          Text(if (botToken.isNotBlank()) "Deploy Live" else "Create Bot")
        }
      }
    }
  }
}
