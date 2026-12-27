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
import com.personapocket.data.ThemeMode
import com.personapocket.data.db.ModelEntity
import com.personapocket.engine.CompatibilityLevel
import com.personapocket.engine.DeviceProfileHelper
import com.personapocket.engine.ModelDownloader

@Composable
fun ModelManagerScreen(vm: MainViewModel) {
    val models by vm.models.collectAsState()
    val loaded by vm.loadedModelState.collectAsState()
    val profile by vm.deviceProfile.collectAsState()
    val threads by vm.selectedThreads.collectAsState()
    val ctx by vm.selectedCtx.collectAsState()
    val ultraLowKv by vm.ultraLowKv.collectAsState()
    val themeMode by vm.themeMode.collectAsState()
    val busy by vm.isBusyLoading.collectAsState()
    val updateInfo by vm.availableUpdate.collectAsState()
    val benchRows by vm.benchmarkResults.collectAsState()
    val benchStatus by vm.benchmarkStatus.collectAsState()
    val dlProgress by vm.downloadProgress.collectAsState()

    var importAsLora by remember { mutableStateOf(false) }
    var overrideModel by remember { mutableStateOf<ModelEntity?>(null) }
    var confirmDelete by remember { mutableStateOf<ModelEntity?>(null) }
    var showDownloader by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }
    var customRepo by remember { mutableStateOf("") }
    var customFile by remember { mutableStateOf("") }

    val ggufPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importGgufFromUri(uri, importAsLora)
    }
    val backupExportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.exportBackupToUri(uri)
    }
    val backupImportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importBackupFromUri(uri)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Plain-language Phone Status & Theme Card (Phase 2.9)
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Phone Status (v${BuildConfig.VERSION_NAME})", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        TextButton(onClick = { vm.checkForAppUpdate() }, enabled = !busy) {
                            Icon(Icons.Default.SystemUpdate, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Check Update")
                        }
                    }
                    if (updateInfo?.isNewer == true) {
                        Button(onClick = { vm.installAvailableUpdate() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text("Install Update ${updateInfo!!.versionName} In-Place")
                        }
                    }
                    Text(
                        "Free RAM: ${profile.availRamMb}/${profile.totalRamMb} MB · Battery: ${profile.batteryPct}% (${profile.thermalStatusLabel}) · Free Storage: ${profile.freeStorageMb / 1024} GB",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Theme:", style = MaterialTheme.typography.labelMedium)
                        FilterChip(selected = themeMode == ThemeMode.SYSTEM, onClick = { vm.setThemeMode(ThemeMode.SYSTEM) }, label = { Text("Auto") })
                        FilterChip(selected = themeMode == ThemeMode.LIGHT, onClick = { vm.setThemeMode(ThemeMode.LIGHT) }, label = { Text("Light") })
                        FilterChip(selected = themeMode == ThemeMode.DARK, onClick = { vm.setThemeMode(ThemeMode.DARK) }, label = { Text("Dark") })
                    }
                }
            }
        }

        // Import & Hugging Face Download Actions
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { importAsLora = false; ggufPicker.launch(arrayOf("*/*")) },
                    enabled = !busy && dlProgress == null, modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.FileUpload, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Import File")
                }
                FilledTonalButton(
                    onClick = { showDownloader = !showDownloader },
                    enabled = !busy, modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.CloudDownload, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Download AI")
                }
            }
        }

        // Phase 5.1: Resumable Hugging Face Model Downloader
        if (showDownloader || dlProgress != null) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Download Offline Models (Hugging Face)", fontWeight = FontWeight.Bold)
                        Text("Uses internet only while downloading. Supports Pause & Resume and checks 2 GB spare storage.", style = MaterialTheme.typography.labelSmall)

                        dlProgress?.let { p ->
                            val readMb = p.bytesRead / (1024 * 1024)
                            val totalMb = p.totalBytes / (1024 * 1024)
                            Text("Downloading ${p.fileName}: $readMb / ${if (totalMb > 0) "$totalMb" else "?"} MB (${p.percent}%)", style = MaterialTheme.typography.bodySmall)
                            LinearProgressIndicator(progress = { p.percent / 100f }, modifier = Modifier.fillMaxWidth())
                            OutlinedButton(onClick = { vm.cancelModelDownload() }, modifier = Modifier.fillMaxWidth()) {
                                Text("Pause / Cancel (Resumable)")
                            }
                        }

                        ModelDownloader.curatedPresets.forEach { preset ->
                            Surface(tonalElevation = 2.dp, shape = MaterialTheme.shapes.small) {
                                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("${preset.displayName} (~${preset.approxMb} MB)", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                                        Text(preset.note, style = MaterialTheme.typography.labelSmall)
                                    }
                                    Button(
                                        onClick = { vm.downloadPresetModel(preset) },
                                        enabled = dlProgress == null && !busy
                                    ) { Text("Get") }
                                }
                            }
                        }

                        OutlinedTextField(
                            value = customRepo, onValueChange = { customRepo = it },
                            label = { Text("Custom HF Repo or Direct .gguf URL") },
                            placeholder = { Text("unsloth/Qwen3.5-0.8B-GGUF") },
                            singleLine = true, modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = customFile, onValueChange = { customFile = it },
                            label = { Text("Filename (if using HF Repo)") },
                            placeholder = { Text("Qwen3.5-0.8B-Q4_K_M.gguf") },
                            singleLine = true, modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedButton(
                            onClick = { vm.downloadCustomModel(customRepo, customFile) },
                            enabled = dlProgress == null && !busy && customRepo.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Download / Resume Custom GGUF") }
                    }
                }
            }
        }

        if (busy) {
            item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        }

        if (loaded != null) {
            item {
                OutlinedButton(onClick = { vm.unloadCurrentModel() }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Memory, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Unload Active Model & Free RAM")
                }
            }
        }

        // Installed Models List (with delete confirmation — Phase 2.2)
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
                                "${if (m.isLoraAdapter) "Style Add-on (LoRA)" else m.quantization} · $sizeMb MB",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Badge(
                            containerColor = when (compat) {
                                CompatibilityLevel.SAFE -> MaterialTheme.colorScheme.primaryContainer
                                CompatibilityLevel.TIGHT -> MaterialTheme.colorScheme.tertiaryContainer
                                CompatibilityLevel.OOM_RISK -> MaterialTheme.colorScheme.errorContainer
                            }
                        ) { Text(compat.name, Modifier.padding(horizontal = 6.dp, vertical = 2.dp)) }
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
                            ) { Text(if (isLoaded) "Active" else "Load") }
                        }
                        IconButton(onClick = { confirmDelete = m }, enabled = !busy) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete Model")
                        }
                    }
                }
            }
        }

        // Phase 2.9 + Phase 1.4 + Phase 3.1: Collapsible Advanced, Backup & Benchmark Section
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Advanced, Backup & Speed Test", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { showAdvanced = !showAdvanced }) {
                            Icon(if (showAdvanced) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = "Toggle Advanced")
                        }
                    }

                    if (showAdvanced) {
                        Text("Reply Speed (CPU Threads)", style = MaterialTheme.typography.labelMedium)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(selected = threads == 2, onClick = { vm.setThreads(2) }, label = { Text("Cool (2T)") })
                            FilterChip(selected = threads == 3, onClick = { vm.setThreads(3) }, label = { Text("Balanced (3T)") })
                            FilterChip(selected = threads == 4, onClick = { vm.setThreads(4) }, label = { Text("Fast (4T)") })
                            FilterChip(selected = ultraLowKv, onClick = { vm.toggleUltraLowKv() }, label = { Text("Ultra-Low KV") })
                        }

                        Text("Conversation Memory Window", style = MaterialTheme.typography.labelMedium)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(selected = ctx == 1024, onClick = { vm.setCtx(1024) }, label = { Text("Short (1024)") })
                            FilterChip(selected = ctx == 1536, onClick = { vm.setCtx(1536) }, label = { Text("Medium (1536)") })
                            FilterChip(selected = ctx == 2048, onClick = { vm.setCtx(2048) }, label = { Text("Long (2048)") })
                            if (profile.isSixGbOrHigher) {
                                FilterChip(selected = ctx == 3072, onClick = { vm.setCtx(3072) }, label = { Text("Extra (3072)") })
                            }
                        }

                        OutlinedButton(
                            onClick = { importAsLora = true; ggufPicker.launch(arrayOf("*/*")) },
                            enabled = !busy, modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Tune, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Import Style Add-on (LoRA .gguf)")
                        }

                        HorizontalDivider()
                        Text("Private Data Backup (Offline File)", style = MaterialTheme.typography.labelMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { backupExportPicker.launch("personapocket_backup.json") },
                                enabled = !busy, modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.SaveAlt, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Export")
                            }
                            OutlinedButton(
                                onClick = { backupImportPicker.launch(arrayOf("application/json", "*/*")) },
                                enabled = !busy, modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Restore, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Import")
                            }
                        }

                        HorizontalDivider()
                        Text("Speed Benchmark (2 / 3 / 4 Threads)", style = MaterialTheme.typography.labelMedium)
                        Button(
                            onClick = { vm.runThreadBenchmark() },
                            enabled = !busy && models.any { !it.isLoraAdapter },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Speed, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Run Speed Benchmark")
                        }
                        benchStatus?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
                        if (benchRows.isNotEmpty()) {
                            benchRows.forEach { r ->
                                Text(
                                    text = if (r.error != null) "${r.threads}T: ${r.error}"
                                    else "${r.threads}T -> Load: ${r.loadMs}ms · First token: ${r.ttftMs}ms · Speed: ${"%.1f".format(r.tokPerSec)} tok/s",
                                    style = MaterialTheme.typography.bodySmall
                                )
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
            text = { Text("${m.displayName} (${m.fileSizeBytes / (1024 * 1024)} MB) is large for your free RAM (${profile.availRamMb} MB). Load anyway?") },
            confirmButton = { TextButton(onClick = { vm.loadModel(m, forceOverride = true); overrideModel = null }) { Text("Load Anyway") } },
            dismissButton = { TextButton(onClick = { overrideModel = null }) { Text("Cancel") } }
        )
    }

    // Phase 2.2: Model Delete Confirmation
    confirmDelete?.let { m ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete Model?") },
            text = { Text("Remove ${m.displayName} (${m.fileSizeBytes / (1024 * 1024)} MB) from your phone storage?") },
            confirmButton = { Button(onClick = { vm.deleteModel(m); confirmDelete = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } }
        )
    }
}
