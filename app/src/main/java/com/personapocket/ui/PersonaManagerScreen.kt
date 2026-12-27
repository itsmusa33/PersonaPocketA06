package com.personapocket.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.personapocket.data.db.ModelEntity
import com.personapocket.data.db.PersonaEntity
import java.util.UUID
import kotlin.math.roundToInt

@Composable
fun PersonaManagerScreen(vm: MainViewModel) {
    val personas by vm.personas.collectAsState()
    val activeId by vm.activePersonaId.collectAsState()
    val models by vm.models.collectAsState()
    var editing by remember { mutableStateOf<PersonaEntity?>(null) }
    var showNew by remember { mutableStateOf(false) }

    Scaffold(
        floatingActionButton = {
            FloatingActionButton(onClick = { showNew = true }) {
                Icon(Icons.Default.Add, contentDescription = "New Persona")
            }
        }
    ) { pad ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(pad).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(personas, key = { it.id }) { p ->
                val isSelected = p.id == activeId
                val boundModelName = models.firstOrNull { it.id == p.boundModelId }?.displayName ?: "Current Active Model"
                val boundLoraName = models.firstOrNull { it.id == p.boundLoraId }?.displayName

                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (isSelected) MaterialTheme.colorScheme.secondaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${p.avatarEmoji} ${p.name}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            if (isSelected) Badge { Text("ACTIVE", Modifier.padding(4.dp)) }
                        }
                        Text(p.tagline, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "BFI-2: O=${p.bfiOpenness} C=${p.bfiConscientiousness} E=${p.bfiExtraversion} A=${p.bfiAgreeableness} N=${p.bfiNeuroticism} · " +
                                if (p.shareUserMemory) "Shared Memory" else "Isolated Memory",
                            style = MaterialTheme.typography.labelSmall
                        )
                        Text(
                            "Model: $boundModelName" + (if (boundLoraName != null) " + LoRA: $boundLoraName" else ""),
                            style = MaterialTheme.typography.labelSmall
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { vm.selectPersona(p.id) }, enabled = !isSelected) { Text("Switch") }
                            OutlinedButton(onClick = { editing = p }) { Text("Edit") }
                            IconButton(onClick = { vm.resetLmsState(p.id) }) {
                                Icon(Icons.Default.Refresh, contentDescription = "Reset L/M/S State")
                            }
                            if (personas.size > 1) {
                                IconButton(onClick = { vm.deletePersona(p) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNew || editing != null) {
        PersonaEditorDialog(
            initial = editing,
            baseModels = models.filter { !it.isLoraAdapter },
            loraModels = models.filter { it.isLoraAdapter },
            onDismiss = { showNew = false; editing = null },
            onSave = {
                vm.savePersona(it)
                showNew = false
                editing = null
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonaEditorDialog(
    initial: PersonaEntity?,
    baseModels: List<ModelEntity>,
    loraModels: List<ModelEntity>,
    onDismiss: () -> Unit,
    onSave: (PersonaEntity) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var tagline by remember { mutableStateOf(initial?.tagline ?: "") }
    var emoji by remember { mutableStateOf(initial?.avatarEmoji ?: "🧠") }
    var tier0 by remember { mutableStateOf(initial?.tier0IdentityAnchor ?: "") }
    var rules by remember { mutableStateOf(initial?.constitutionalRules ?: "Stay in first-person voice without AI disclaimers.") }
    var o by remember { mutableFloatStateOf((initial?.bfiOpenness ?: 55).toFloat()) }
    var c by remember { mutableFloatStateOf((initial?.bfiConscientiousness ?: 55).toFloat()) }
    var e by remember { mutableFloatStateOf((initial?.bfiExtraversion ?: 50).toFloat()) }
    var a by remember { mutableFloatStateOf((initial?.bfiAgreeableness ?: 60).toFloat()) }
    var n by remember { mutableFloatStateOf((initial?.bfiNeuroticism ?: 35).toFloat()) }
    var shareMem by remember { mutableStateOf(initial?.shareUserMemory ?: true) }
    var boundModelId by remember { mutableStateOf(initial?.boundModelId) }
    var boundLoraId by remember { mutableStateOf(initial?.boundLoraId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Create Persona" else "Edit ${initial.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(emoji, { emoji = it.take(4) }, label = { Text("Icon") }, modifier = Modifier.width(72.dp))
                    OutlinedTextField(name, { name = it }, label = { Text("Name") }, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(tagline, { tagline = it }, label = { Text("Short Tagline") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(tier0, { tier0 = it }, label = { Text("Tier 0 Identity Anchor (<=180 words)") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(rules, { rules = it }, label = { Text("Constitutional Rules (Anti-Boilerplate)") }, minLines = 2, modifier = Modifier.fillMaxWidth())

                Text("BFI-2-Expanded Traits (keep 25-75 for realistic nuance)", style = MaterialTheme.typography.labelSmall)
                TraitSlider("Openness", o) { o = it }
                TraitSlider("Conscientiousness", c) { c = it }
                TraitSlider("Extraversion", e) { e = it }
                TraitSlider("Agreeableness", a) { a = it }
                TraitSlider("Neuroticism", n) { n = it }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Share Global User Facts", Modifier.weight(1f))
                    Switch(checked = shareMem, onCheckedChange = { shareMem = it })
                }

                if (baseModels.isNotEmpty()) {
                    Text("Bind Dedicated Fine-Tuned GGUF (optional)", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = boundModelId == null, onClick = { boundModelId = null }, label = { Text("Any") })
                        baseModels.take(4).forEach { m ->
                            FilterChip(selected = boundModelId == m.id, onClick = { boundModelId = m.id }, label = { Text(m.displayName.take(14)) })
                        }
                    }
                }
                if (loraModels.isNotEmpty()) {
                    Text("Bind LoRA Adapter (optional)", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = boundLoraId == null, onClick = { boundLoraId = null }, label = { Text("None") })
                        loraModels.take(4).forEach { l ->
                            FilterChip(selected = boundLoraId == l.id, onClick = { boundLoraId = l.id }, label = { Text(l.displayName.take(14)) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank() && tier0.isNotBlank(),
                onClick = {
                    val now = System.currentTimeMillis()
                    onSave(
                        (initial ?: PersonaEntity(
                            id = UUID.randomUUID().toString(), name = name, tagline = tagline,
                            tier0IdentityAnchor = tier0, constitutionalRules = rules,
                            createdAt = now, updatedAt = now
                        )).copy(
                            name = name.trim(), tagline = tagline.trim(), avatarEmoji = emoji.ifBlank { "🧠" },
                            tier0IdentityAnchor = tier0.trim(), constitutionalRules = rules.trim(),
                            bfiOpenness = o.roundToInt(), bfiConscientiousness = c.roundToInt(),
                            bfiExtraversion = e.roundToInt(), bfiAgreeableness = a.roundToInt(),
                            bfiNeuroticism = n.roundToInt(), shareUserMemory = shareMem,
                            boundModelId = boundModelId, boundLoraId = boundLoraId, updatedAt = now
                        )
                    )
                }
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun TraitSlider(label: String, value: Float, onChange: (Float) -> Unit) {
    Column {
        Text("$label: ${value.roundToInt()}/100", style = MaterialTheme.typography.labelSmall)
        Slider(value = value, onValueChange = onChange, valueRange = 10f..90f)
    }
}
