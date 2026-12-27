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
    var confirmDelete by remember { mutableStateOf<PersonaEntity?>(null) }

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
                val boundModelName = models.firstOrNull { it.id == p.boundModelId }?.displayName ?: "Default Active Model"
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
                            "Memory: ${if (p.shareUserMemory) "Shared with others" else "Private"} · Model: $boundModelName" +
                                (if (boundLoraName != null) " + $boundLoraName" else ""),
                            style = MaterialTheme.typography.labelSmall
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { vm.selectPersona(p.id) }, enabled = !isSelected) { Text("Use") }
                            OutlinedButton(onClick = { editing = p }) { Text("Edit") }
                            IconButton(onClick = { vm.resetLmsState(p.id) }) {
                                Icon(Icons.Default.Refresh, contentDescription = "Reset Mood")
                            }
                            if (personas.size > 1) {
                                IconButton(onClick = { confirmDelete = p }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete Persona")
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
            onSave = { vm.savePersona(it); showNew = false; editing = null }
        )
    }

    // Phase 2.2: Persona Delete Confirmation
    confirmDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete Persona?") },
            text = { Text("Delete \"${p.name}\" along with all of its private chats and private memories?") },
            confirmButton = { Button(onClick = { vm.deletePersona(p); confirmDelete = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } }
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
    var showTraits by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Create Persona" else "Edit ${initial.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(emoji, { emoji = it.take(4) }, label = { Text("Icon") }, modifier = Modifier.width(72.dp))
                    OutlinedTextField(name, { name = it }, label = { Text("Name") }, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(tagline, { tagline = it }, label = { Text("Short Role") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(tier0, { tier0 = it }, label = { Text("Who is this persona?") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(rules, { rules = it }, label = { Text("Speaking Style & Rules") }, minLines = 2, modifier = Modifier.fillMaxWidth())

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Share Your General Memories", Modifier.weight(1f))
                    Switch(checked = shareMem, onCheckedChange = { shareMem = it })
                }

                // Phase 2.7: Show ALL models and ALL LoRAs (no .take(4) cap!)
                if (baseModels.isNotEmpty()) {
                    Text("Dedicated Model (${baseModels.size} available)", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = boundModelId == null, onClick = { boundModelId = null }, label = { Text("Default Active") })
                        baseModels.forEach { m ->
                            FilterChip(selected = boundModelId == m.id, onClick = { boundModelId = m.id }, label = { Text(m.displayName) })
                        }
                    }
                }
                if (loraModels.isNotEmpty()) {
                    Text("Style Add-on / LoRA (${loraModels.size} available)", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = boundLoraId == null, onClick = { boundLoraId = null }, label = { Text("None") })
                        loraModels.forEach { l ->
                            FilterChip(selected = boundLoraId == l.id, onClick = { boundLoraId = l.id }, label = { Text(l.displayName) })
                        }
                    }
                }

                TextButton(onClick = { showTraits = !showTraits }) {
                    Text(if (showTraits) "Hide Advanced Personality Sliders" else "Show Advanced Personality Sliders")
                }
                if (showTraits) {
                    TraitSlider("Curiosity (Openness)", o) { o = it }
                    TraitSlider("Organization (Conscientiousness)", c) { c = it }
                    TraitSlider("Talkativeness (Extraversion)", e) { e = it }
                    TraitSlider("Warmth (Agreeableness)", a) { a = it }
                    TraitSlider("Sensitivity (Neuroticism)", n) { n = it }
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
