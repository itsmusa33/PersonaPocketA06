package com.personapocket.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import com.personapocket.BuildConfig
import com.personapocket.data.db.ModelEntity
import com.personapocket.engine.CompatibilityLevel
import com.personapocket.engine.DeviceProfileHelper

@Composable
fun ModelManagerScreen(vm: MainViewModel) {
    val models by vm.models.collectAsState()
    val loaded by vm.loadedModelState.collectAsState()
    val profile by vm.deviceProfile.collectAsState()
    val threads by vm.selectedThreads.collectAsState()
    val ctx by vm.selectedCtx.collectAsState()
    val ultraLowKv by vm.ultraLowKv.collectAsState()
    val busy by vm.isBusyLoading.collectAsState()
    val updateInfo by vm.availableUpdate.collectAsState()

    var importAsLora by remember { mutableStateOf(false) }
    var overrideModel by remember { mutableStateOf<ModelEntity?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importGgufFromUri(uri, importAsLora)
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Galaxy A06 Guard (v${BuildConfig.VERSION_NAME})", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.checkForAppUpdate() }, enabled = !busy) {
                        Icon(Icons.Default.SystemUpdate, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Check Update")
                    }
                }
                if (updateInfo?.isNewer == true) {
                    Button(
                        onClick = { vm.installAvailableUpdate() },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
                    ) {
                        Text("Install Update ${updateInfo!!.versionName} In-Place")
                    }
                }
                Text(
                    "Free RAM: ${profile.availRamMb}/${profile.totalRamMb} MB · App: ${profile.appRssMb} MB · Bat: ${profile.batteryPct}% (${profile.thermalStatusLabel})",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(selected = threads == 2, onClick = { vm.setThreads(2) }, label = { Text("2T Cool") })
                    FilterChip(selected = threads == 3, onClick = { vm.setThreads(3) }, label = { Text("3T Bal") })
                    FilterChip(selected = threads == 4, onClick = { vm.setThreads(4) }, label = { Text("4T Fast") })
                    FilterChip(selected = ultraLowKv, onClick = { vm.toggleUltraLowKv() }, label = { Text("Q4_0 KV") })
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Ctx:", style = MaterialTheme.typography.labelMedium)
                    FilterChip(selected = ctx == 1024, onClick = { vm.setCtx(1024) }, label = { Text("1024 Eco") })
                    FilterChip(selected = ctx == 1536, onClick = { vm.setCtx(1536) }, label = { Text("1536 Min") })
                    FilterChip(selected = ctx == 2048, onClick = { vm.setCtx(2048) }, label = { Text("2048") })
                    if (profile.isSixGbOrHigher) {
                        FilterChip(selected = ctx == 3072, onClick = { vm.setCtx(3072) }, label = { Text("3072") })
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = { importAsLora = false; picker.launch(arrayOf("*/*")) },
                enabled = !busy, modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.FileUpload, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Import GGUF")
            }
            OutlinedButton(
                onClick = { importAsLora = true; picker.launch(arrayOf("*/*")) },
                enabled = !busy, modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Tune, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Import LoRA")
            }
        }

        if (busy) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        if (loaded != null) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { vm.unloadCurrentModel() }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Memory, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Unload Active Model & Free All RAM")
            }
        }

        Spacer(Modifier.height(8.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
            items(models, key = { it.id }) { m ->
                val compat = if (m.isLoraAdapter) CompatibilityLevel.SAFE
                else DeviceProfileHelper.evaluateModel(m.fileSizeBytes, profile)
                val isLoaded = loaded?.modelId == m.id
                val sizeMb = m.fileSizeBytes / (1024 * 1024)

                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(m.displayName, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${if (m.isLoraAdapter) "LoRA" else "${m.quantization} · ${m.chatTemplateFamily}"} · $sizeMb MB",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Badge(
                                containerColor = when (compat) {
                                    CompatibilityLevel.SAFE -> MaterialTheme.colorScheme.primaryContainer
                                    CompatibilityLevel.TIGHT -> MaterialTheme.colorScheme.tertiaryContainer
                                    CompatibilityLevel.OOM_RISK -> MaterialTheme.colorScheme.errorContainer
                                }
                            ) {
                                Text(compat.name, Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!m.isLoraAdapter) {
                                Button(
                                    onClick = {
                                        if (compat == CompatibilityLevel.OOM_RISK) overrideModel = m
                                        else vm.loadModel(m)
                                    },
                                    enabled = !busy && !isLoaded
                                ) {
                                    Text(if (isLoaded) "Active in RAM" else "Load Model")
                                }
                            }
                            IconButton(onClick = { vm.deleteModel(m) }, enabled = !busy) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete")
                            }
                        }
                    }
                }
            }
        }
    }

    overrideModel?.let { m ->
        AlertDialog(
            onDismissRequest = { overrideModel = null },
            title = { Text("RAM Safety Warning") },
            text = { Text("${m.displayName} (${m.fileSizeBytes / (1024 * 1024)} MB) is too large for current free RAM (${profile.availRamMb} MB). Load anyway?") },
            confirmButton = {
                TextButton(onClick = { vm.loadModel(m, forceOverride = true); overrideModel = null }) { Text("Load Anyway") }
            },
            dismissButton = { TextButton(onClick = { overrideModel = null }) { Text("Cancel") } }
        )
    }
}
