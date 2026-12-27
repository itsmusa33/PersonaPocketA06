package com.personapocket.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.personapocket.data.db.ChatMessageEntity
import com.personapocket.data.db.ChatSessionEntity
import com.personapocket.voice.VoiceState
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(vm: MainViewModel, onOpenModels: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    val persona by vm.activePersona.collectAsState()
    val lms by vm.activeLmsState.collectAsState()
    val models by vm.models.collectAsState()
    val sessions by vm.personaSessions.collectAsState()
    val activeSessionId by vm.activeSessionId.collectAsState()
    val messages by vm.messages.collectAsState()
    val streaming by vm.streamingReply.collectAsState()
    val isGenerating by vm.isGenerating.collectAsState()
    val statusHint by vm.statusHint.collectAsState()
    val loaded by vm.loadedModelState.collectAsState()
    val profile by vm.deviceProfile.collectAsState()
    val tokSec by vm.lastTokPerSec.collectAsState()
    val archiveOn by vm.forceArchiveSearch.collectAsState()

    val voiceActive by vm.voiceModeActive.collectAsState()
    val voiceState by vm.voiceState.collectAsState()
    val voicePartial by vm.voicePartialText.collectAsState()
    val voiceTtfsw by vm.voiceTtfswMs.collectAsState()

    var input by remember { mutableStateOf("") }
    var showHistory by remember { mutableStateOf(false) }
    var editingMsg by remember { mutableStateOf<ChatMessageEntity?>(null) }

    val listState = rememberLazyListState()
    val hasBaseModel = remember(models) { models.any { !it.isLoraAdapter } }

    // Phase 2.3: Smart auto-scroll ONLY when already at the bottom
    val isAtBottom by remember {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total == 0 || lastVisible >= total - 2
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.startVoiceMode()
    }

    fun submitCurrent() {
        val text = input.trim()
        if (text.isNotEmpty() && !isGenerating) {
            input = ""
            vm.sendMessage(text)
            scope.launch {
                val target = (messages.size).coerceAtLeast(0)
                listState.animateScrollToItem(target)
            }
        }
    }

    LaunchedEffect(messages.size, streaming.length) {
        val total = messages.size + if (streaming.isNotEmpty()) 1 else 0
        if (total > 0 && isAtBottom) {
            listState.scrollToItem(total - 1)
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        Surface(tonalElevation = 3.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "${persona?.avatarEmoji ?: "🧠"} ${persona?.name ?: "No Persona"}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    // Phase 4: Offline Voice Mode toggle
                    IconButton(onClick = {
                        if (voiceActive) {
                            vm.stopVoiceMode()
                        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                            vm.startVoiceMode()
                        } else {
                            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }) {
                        Icon(
                            if (voiceActive) Icons.Default.MicOff else Icons.Default.Mic,
                            contentDescription = "Voice Mode",
                            tint = if (voiceActive) MaterialTheme.colorScheme.error else LocalContentColor.current
                        )
                    }
                    // Phase 2.1: Chat History screen button
                    IconButton(onClick = { showHistory = true }) {
                        Icon(Icons.Default.History, contentDescription = "Chat History")
                    }
                    IconButton(onClick = { vm.startNewSession() }, enabled = !isGenerating) {
                        Icon(Icons.Default.AddComment, contentDescription = "New Chat")
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                ) {
                    AssistChip(
                        onClick = {},
                        label = {
                            Text(
                                if (loaded != null) {
                                    if (tokSec > 0f) "${"%.1f".format(tokSec)} tok/s · ${profile.appRssMb}MB"
                                    else "Ready · ${profile.appRssMb}MB"
                                } else if (hasBaseModel) "Ready (auto-load)" else "No model yet"
                            )
                        }
                    )
                    lms?.let {
                        AssistChip(onClick = {}, label = { Text("Mood: ${it.currentMoodLabel}") })
                    }
                }
                statusHint?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }

        // Phase 4: Offline Voice Mode Live Panel
        if (voiceActive) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .clickable { vm.interruptVoiceAndListen() }
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.GraphicEq, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        val stateLabel = when (voiceState) {
                            VoiceState.LISTENING -> "Listening..."
                            VoiceState.THINKING -> "Thinking..."
                            VoiceState.SPEAKING -> "Speaking..."
                            VoiceState.IDLE -> "Voice Ready"
                        }
                        Text(stateLabel, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        voiceTtfsw?.let {
                            Text("First word: ${it}ms", style = MaterialTheme.typography.labelSmall)
                        }
                        Spacer(Modifier.width(6.dp))
                        IconButton(onClick = { vm.stopVoiceMode() }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Exit Voice")
                        }
                    }
                    if (voicePartial.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text("\"$voicePartial\"", style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("Tap card anytime to interrupt and speak.", style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        // Phase 2.5: First-run onboarding card when no model is imported yet
        if (!hasBaseModel) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                modifier = Modifier.fillMaxWidth().padding(12.dp)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Welcome to PersonaPocket A06", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Everything runs 100% offline on your phone. Add a small (~400–550 MB) Qwen model once to start chatting.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Button(onClick = onOpenModels, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.FileUpload, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import or Download Model")
                    }
                }
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(messages, key = { it.id }) { msg ->
                MessageBubble(
                    msg = msg,
                    personaName = persona?.name ?: "Agent",
                    isBusy = isGenerating,
                    onCopy = { clipboard.setText(AnnotatedString(msg.content)) },
                    onEdit = { editingMsg = msg },
                    onRetry = { vm.retryAssistantMessage(msg) }
                )
            }
            if (streaming.isNotEmpty()) {
                item(key = "streaming") {
                    MessageBubble(
                        msg = ChatMessageEntity(sessionId = "", personaId = "", role = "ASSISTANT", content = "$streaming▌", createdAt = 0L),
                        personaName = persona?.name ?: "Agent",
                        isBusy = true,
                        onCopy = {}, onEdit = {}, onRetry = {}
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
                        label = { Text("Search Past Chats") },
                        leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(16.dp)) }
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

    // Phase 2.4: Edit message dialog
    editingMsg?.let { m ->
        var draft by remember(m.id) { mutableStateOf(m.content) }
        AlertDialog(
            onDismissRequest = { editingMsg = null },
            title = { Text("Edit Message & Regenerate") },
            text = {
                OutlinedTextField(
                    value = draft, onValueChange = { draft = it },
                    minLines = 2, maxLines = 6, modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    enabled = draft.isNotBlank(),
                    onClick = { vm.editUserMessageAndRegenerate(m, draft); editingMsg = null }
                ) { Text("Send Edited") }
            },
            dismissButton = { TextButton(onClick = { editingMsg = null }) { Text("Cancel") } }
        )
    }

    // Phase 2.1: Chat History Dialog (open, search, rename, delete with confirm)
    if (showHistory) {
        ChatHistoryDialog(
            sessions = sessions,
            activeSessionId = activeSessionId,
            vm = vm,
            onDismiss = { showHistory = false },
            onSelect = { vm.openSession(it); showHistory = false }
        )
    }
}

@Composable
private fun MessageBubble(
    msg: ChatMessageEntity,
    personaName: String,
    isBusy: Boolean,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onRetry: () -> Unit
) {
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
            modifier = Modifier.widthIn(max = 315.dp)
        ) {
            Column(Modifier.padding(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (isUser) "You" else personaName,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    if (msg.id > 0L) {
                        IconButton(onClick = onCopy, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy", modifier = Modifier.size(14.dp))
                        }
                        if (isUser && !isBusy) {
                            IconButton(onClick = onEdit, modifier = Modifier.size(26.dp)) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit", modifier = Modifier.size(14.dp))
                            }
                        }
                        if (!isUser && !isBusy) {
                            IconButton(onClick = onRetry, modifier = Modifier.size(26.dp)) {
                                Icon(Icons.Default.Refresh, contentDescription = "Retry", modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                if (isUser) {
                    Text(msg.content, style = MaterialTheme.typography.bodyMedium)
                } else {
                    MarkdownText(msg.content)
                }
            }
        }
    }
}

@Composable
private fun ChatHistoryDialog(
    sessions: List<ChatSessionEntity>,
    activeSessionId: String,
    vm: MainViewModel,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit
) {
    var search by remember { mutableStateOf("") }
    var msgMatches by remember { mutableStateOf<Set<String>>(emptySet()) }
    var renameTarget by remember { mutableStateOf<ChatSessionEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<ChatSessionEntity?>(null) }

    LaunchedEffect(search) {
        msgMatches = if (search.isBlank()) emptySet() else vm.searchSessionIds(search)
    }

    val visible = remember(sessions, search, msgMatches) {
        if (search.isBlank()) sessions
        else sessions.filter {
            it.title.contains(search, ignoreCase = true) ||
                it.rollingSummary.contains(search, ignoreCase = true) ||
                it.id in msgMatches
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Chat History (${sessions.size})") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = search, onValueChange = { search = it },
                    placeholder = { Text("Search chats or messages...") },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(visible, key = { it.id }) { s ->
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = if (s.id == activeSessionId) MaterialTheme.colorScheme.secondaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant
                            ),
                            modifier = Modifier.fillMaxWidth().clickable { onSelect(s.id) }
                        ) {
                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(s.title, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                    if (s.rollingSummary.isNotBlank()) {
                                        Text(s.rollingSummary, style = MaterialTheme.typography.labelSmall, maxLines = 2)
                                    }
                                }
                                IconButton(onClick = { renameTarget = s }) { Icon(Icons.Default.Edit, contentDescription = "Rename") }
                                IconButton(onClick = { deleteTarget = s }) { Icon(Icons.Default.Delete, contentDescription = "Delete") }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )

    renameTarget?.let { s ->
        var title by remember(s.id) { mutableStateOf(s.title) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename Chat") },
            text = { OutlinedTextField(title, { title = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { Button(onClick = { vm.renameSession(s.id, title); renameTarget = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } }
        )
    }

    deleteTarget?.let { s ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete Chat?") },
            text = { Text("Delete \"${s.title}\" and all its messages permanently?") },
            confirmButton = { Button(onClick = { vm.deleteSession(s.id); deleteTarget = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } }
        )
    }
}
