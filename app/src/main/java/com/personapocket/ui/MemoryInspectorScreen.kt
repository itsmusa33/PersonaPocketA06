package com.personapocket.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.personapocket.data.db.MemoryFactEntity

@Composable
fun MemoryInspectorScreen(vm: MainViewModel) {
    val facts by vm.allFacts.collectAsState()
    val activePersona by vm.activePersona.collectAsState()
    var query by remember { mutableStateOf("") }
    var filterMode by remember { mutableStateOf("ALL") }
    var editingFact by remember { mutableStateOf<MemoryFactEntity?>(null) }
    var showAdd by remember { mutableStateOf(false) }

    val filtered = remember(facts, query, filterMode, activePersona) {
        facts.filter { f ->
            val scopeOk = when (filterMode) {
                "SHARED" -> f.personaId == null
                "PERSONA" -> f.personaId == activePersona?.id
                "PINNED" -> f.isPinned
                else -> true
            }
            val qOk = query.isBlank() ||
                f.content.contains(query, ignoreCase = true) ||
                f.subject.contains(query, ignoreCase = true) ||
                f.category.contains(query, ignoreCase = true)
            scopeOk && qOk
        }
    }

    Scaffold(
        floatingActionButton = {
            FloatingActionButton(onClick = { showAdd = true }) {
                Icon(Icons.Default.Add, contentDescription = "Add Memory Fact")
            }
        }
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(12.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search remembered facts...") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            ) {
                listOf("ALL" to "All", "SHARED" to "Shared", "PERSONA" to "Active Persona", "PINNED" to "Pinned").forEach { (k, lbl) ->
                    FilterChip(selected = filterMode == k, onClick = { filterMode = k }, label = { Text(lbl) })
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("${filtered.size} active atomic facts (Tier 2 SQLite + FTS5)", style = MaterialTheme.typography.labelSmall)
            Spacer(Modifier.height(6.dp))

            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                items(filtered, key = { it.id }) { f ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "[${f.category}] ${f.subject} · ${if (f.personaId == null) "Shared" else "Private"}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = { vm.togglePinFact(f) }) {
                                    Icon(
                                        if (f.isPinned) Icons.Default.PushPin else Icons.Default.OutlinedFlag,
                                        contentDescription = "Pin",
                                        tint = if (f.isPinned) MaterialTheme.colorScheme.primary else LocalContentColor.current
                                    )
                                }
                                IconButton(onClick = { editingFact = f }) { Icon(Icons.Default.Edit, contentDescription = "Edit") }
                                IconButton(onClick = { vm.deleteFact(f.id) }) { Icon(Icons.Default.Delete, contentDescription = "Delete") }
                            }
                            Text(f.content, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Source: ${f.source} · Recalled: ${f.accessCount}x · Importance: ${(f.importance * 100).toInt()}%",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAdd || editingFact != null) {
        FactEditorDialog(
            initial = editingFact,
            activePersonaId = activePersona?.id,
            onDismiss = { showAdd = false; editingFact = null },
            onSave = { personaId, cat, subj, content, imp, pinned ->
                vm.addOrUpdateFact(editingFact, personaId, cat, subj, content, imp, pinned)
                showAdd = false
                editingFact = null
            }
        )
    }
}

@Composable
private fun FactEditorDialog(
    initial: MemoryFactEntity?,
    activePersonaId: String?,
    onDismiss: () -> Unit,
    onSave: (String?, String, String, String, Float, Boolean) -> Unit
) {
    var category by remember { mutableStateOf(initial?.category ?: "PREFERENCE") }
    var subject by remember { mutableStateOf(initial?.subject ?: "") }
    var content by remember { mutableStateOf(initial?.content ?: "") }
    var isShared by remember { mutableStateOf(initial?.personaId == null) }
    var isPinned by remember { mutableStateOf(initial?.isPinned ?: false) }
    var importance by remember { mutableFloatStateOf(initial?.importance ?: 0.75f) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add Remembered Fact" else "Edit Memory Fact") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(category, { category = it.uppercase() }, label = { Text("Category (IDENTITY/PREFERENCE/PROJECT/LORE)") })
                OutlinedTextField(subject, { subject = it }, label = { Text("Subject Key (e.g. coffee, galaxy_a06)") })
                OutlinedTextField(content, { content = it }, label = { Text("Atomic Fact (<=25 words)") }, minLines = 2)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Shared Across Personas", Modifier.weight(1f))
                    Switch(checked = isShared, onCheckedChange = { isShared = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Pin (High-Priority Recall)", Modifier.weight(1f))
                    Switch(checked = isPinned, onCheckedChange = { isPinned = it })
                }
                Text("Importance: ${(importance * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                Slider(importance, { importance = it }, valueRange = 0.2f..1.0f)
            }
        },
        confirmButton = {
            Button(
                enabled = subject.isNotBlank() && content.isNotBlank(),
                onClick = {
                    val scopeId = if (isShared) null else (initial?.personaId ?: activePersonaId)
                    onSave(scopeId, category.ifBlank { "LORE" }, subject.trim().lowercase(), content.trim(), importance, isPinned)
                }
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
