package com.personapocket.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.personapocket.data.db.ChatMessageEntity

@Composable
fun ChatScreen(vm: MainViewModel) {
    val persona by vm.activePersona.collectAsState()
    val lms by vm.activeLmsState.collectAsState()
    val messages by vm.messages.collectAsState()
    val streaming by vm.streamingReply.collectAsState()
    val isGenerating by vm.isGenerating.collectAsState()
    val statusHint by vm.statusHint.collectAsState()
    val loaded by vm.loadedModelState.collectAsState()
    val profile by vm.deviceProfile.collectAsState()
    val tokSec by vm.lastTokPerSec.collectAsState()
    val archiveOn by vm.forceArchiveSearch.collectAsState()

    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    fun submitCurrent() {
        val text = input.trim()
        if (text.isNotEmpty() && !isGenerating) {
            input = ""
            vm.sendMessage(text)
        }
    }

    LaunchedEffect(messages.size, streaming.length) {
        val total = messages.size + if (streaming.isNotEmpty()) 1 else 0
        if (total > 0) listState.animateScrollToItem(total - 1)
    }

    // imePadding ensures input bar & Send button always float cleanly ABOVE Samsung keyboard
    Column(Modifier.fillMaxSize().imePadding()) {
        Surface(tonalElevation = 3.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "${persona?.avatarEmoji ?: "🧠"} ${persona?.name ?: "No Persona"}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { vm.startNewSession() }, enabled = !isGenerating) {
                        Icon(Icons.Default.AddComment, contentDescription = "Archive & New Chat")
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                ) {
                    AssistChip(
                        onClick = {},
                        label = { Text(if (loaded != null) "${"%.1f".format(tokSec)} tok/s · RSS ${profile.appRssMb}MB" else "Auto-load ready") }
                    )
                    lms?.let {
                        AssistChip(
                            onClick = {},
                            label = { Text("${it.currentMoodLabel} · M:${"%.1f".format(it.mMeaning)} S:${"%.1f".format(it.mStrain)}") }
                        )
                    }
                }
                statusHint?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(messages, key = { it.id }) { msg -> MessageBubble(msg, persona?.name ?: "Agent") }
            if (streaming.isNotEmpty()) {
                item(key = "streaming") {
                    MessageBubble(
                        ChatMessageEntity(sessionId = "", personaId = "", role = "ASSISTANT", content = "$streaming▌", createdAt = 0L),
                        persona?.name ?: "Agent"
                    )
                }
            }
        }

        Surface(tonalElevation = 4.dp) {
            Column(Modifier.fillMaxWidth().padding(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(
                        selected = archiveOn,
                        onClick = { vm.toggleArchiveSearch() },
                        label = { Text("Tier 3 Archive") },
                        leadingIcon = { Icon(Icons.Default.History, null, Modifier.size(16.dp)) }
                    )
                    Spacer(Modifier.weight(1f))
                    Text("${profile.thermalStatusLabel} · ${profile.availRamMb}MB free", style = MaterialTheme.typography.labelSmall)
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = { Text("Message ${persona?.name ?: "persona"} offline...") },
                        modifier = Modifier.weight(1f),
                        maxLines = 4,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { submitCurrent() })
                    )
                    Spacer(Modifier.width(6.dp))
                    if (isGenerating) {
                        FilledTonalIconButton(onClick = { vm.stopGeneration() }) {
                            Icon(Icons.Default.Stop, contentDescription = "Stop")
                        }
                    } else {
                        FilledIconButton(
                            onClick = { submitCurrent() },
                            enabled = input.isNotBlank()
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(msg: ChatMessageEntity, personaName: String) {
    val isUser = msg.role == "USER"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (isUser) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant
            ),
            modifier = Modifier.widthIn(max = 310.dp)
        ) {
            Column(Modifier.padding(10.dp)) {
                Text(
                    text = if (isUser) "You" else personaName,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(msg.content, style = MaterialTheme.typography.bodyMedium)
                if (msg.pcrRewritten) {
                    Spacer(Modifier.height(4.dp))
                    Text("PCR coherence guard applied", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
