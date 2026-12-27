package com.personapocket.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.personapocket.data.*
import com.personapocket.data.db.*
import com.personapocket.engine.*
import com.personapocket.memory.MemoryEngine
import com.personapocket.memory.TrigramHasher
import com.personapocket.persona.LmsStateEngine
import com.personapocket.persona.PromptBudgetAssembler
import com.personapocket.voice.SentenceSplitter
import com.personapocket.voice.VoiceController
import com.personapocket.voice.VoiceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

data class UiBanner(val message: String, val isError: Boolean = false)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val db = AppDatabase.get(app)
    private val dao = db.dao()
    private val settingsStore = SettingsStore(app)
    val engine = LlamaEngine(app)
    private val memoryEngine = MemoryEngine(db)
    private val voiceController = VoiceController(app)

    private val _deviceProfile = MutableStateFlow(DeviceProfileHelper.inspect(app))
    val deviceProfile: StateFlow<DeviceRamProfile> = _deviceProfile

    private val initialSettings = settingsStore.load(_deviceProfile.value.defaultCtx)

    val models: StateFlow<List<ModelEntity>> = dao.observeModels()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val personas: StateFlow<List<PersonaEntity>> = dao.observePersonas()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allFacts: StateFlow<List<MemoryFactEntity>> = dao.observeActiveFacts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _activePersonaId = MutableStateFlow(initialSettings.lastPersonaId)
    val activePersonaId: StateFlow<String> = _activePersonaId

    val activePersona: StateFlow<PersonaEntity?> = combine(personas, _activePersonaId) { list, id ->
        list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val activeLmsState: StateFlow<PersonaLmsStateEntity?> = _activePersonaId.flatMapLatest { id ->
        dao.observeLmsState(id)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val personaSessions: StateFlow<List<ChatSessionEntity>> = _activePersonaId.flatMapLatest { id ->
        dao.observeSessionsForPersona(id)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _activeSessionId = MutableStateFlow("")
    val activeSessionId: StateFlow<String> = _activeSessionId

    val messages: StateFlow<List<ChatMessageEntity>> = _activeSessionId.flatMapLatest { sid ->
        if (sid.isBlank()) flowOf(emptyList()) else dao.observeMessages(sid)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _loadedModelState = MutableStateFlow<LoadedModelState?>(null)
    val loadedModelState: StateFlow<LoadedModelState?> = _loadedModelState

    private val _selectedThreads = MutableStateFlow(initialSettings.threads)
    val selectedThreads: StateFlow<Int> = _selectedThreads

    private val _selectedCtx = MutableStateFlow(initialSettings.ctx)
    val selectedCtx: StateFlow<Int> = _selectedCtx

    private val _ultraLowKv = MutableStateFlow(initialSettings.ultraLowKv)
    val ultraLowKv: StateFlow<Boolean> = _ultraLowKv

    private val _themeMode = MutableStateFlow(initialSettings.themeMode)
    val themeMode: StateFlow<ThemeMode> = _themeMode

    private val _streamingReply = MutableStateFlow("")
    val streamingReply: StateFlow<String> = _streamingReply

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating

    private val _isBusyLoading = MutableStateFlow(false)
    val isBusyLoading: StateFlow<Boolean> = _isBusyLoading

    private val _statusHint = MutableStateFlow<String?>(null)
    val statusHint: StateFlow<String?> = _statusHint

    private val _lastTokPerSec = MutableStateFlow(0f)
    val lastTokPerSec: StateFlow<Float> = _lastTokPerSec

    private val _lastTtftMs = MutableStateFlow(0L)
    val lastTtftMs: StateFlow<Long> = _lastTtftMs

    private val _forceArchiveSearch = MutableStateFlow(false)
    val forceArchiveSearch: StateFlow<Boolean> = _forceArchiveSearch

    private val _availableUpdate = MutableStateFlow<UpdateInfo?>(null)
    val availableUpdate: StateFlow<UpdateInfo?> = _availableUpdate

    private val _benchmarkResults = MutableStateFlow<List<BenchmarkRow>>(emptyList())
    val benchmarkResults: StateFlow<List<BenchmarkRow>> = _benchmarkResults

    private val _benchmarkStatus = MutableStateFlow<String?>(null)
    val benchmarkStatus: StateFlow<String?> = _benchmarkStatus

    private val _downloadProgress = MutableStateFlow<DownloadProgress?>(null)
    val downloadProgress: StateFlow<DownloadProgress?> = _downloadProgress

    // Phase 4: Offline Voice Mode state
    private val _voiceModeActive = MutableStateFlow(false)
    val voiceModeActive: StateFlow<Boolean> = _voiceModeActive

    private val _voiceState = MutableStateFlow(VoiceState.IDLE)
    val voiceState: StateFlow<VoiceState> = _voiceState

    private val _voicePartialText = MutableStateFlow("")
    val voicePartialText: StateFlow<String> = _voicePartialText

    private val _voiceTtfswMs = MutableStateFlow<Long?>(null)
    val voiceTtfswMs: StateFlow<Long?> = _voiceTtfswMs

    private val _banner = MutableStateFlow<UiBanner?>(null)
    val banner: StateFlow<UiBanner?> = _banner

    private var lastModelId: String? = initialSettings.lastModelId
    private var backgroundUnloadJob: Job? = null
    private var consolidationJob: Job? = null
    private var voiceHadTurns = false

    init {
        viewModelScope.launch {
            val list = personas.filter { it.isNotEmpty() }.first()
            val startId = if (list.any { it.id == _activePersonaId.value }) _activePersonaId.value else list.first().id
            selectPersona(startId)
        }
    }

    private fun persistSettings() {
        settingsStore.save(
            AppSettings(
                threads = _selectedThreads.value,
                ctx = _selectedCtx.value,
                ultraLowKv = _ultraLowKv.value,
                themeMode = _themeMode.value,
                lastPersonaId = _activePersonaId.value,
                lastModelId = lastModelId
            )
        )
    }

    fun refreshProfile() { _deviceProfile.value = DeviceProfileHelper.inspect(getApplication()) }
    fun clearBanner() { _banner.value = null }
    fun toggleArchiveSearch() { _forceArchiveSearch.value = !_forceArchiveSearch.value }

    fun setThreads(t: Int) { _selectedThreads.value = t.coerceIn(2, 4); persistSettings() }
    fun setCtx(c: Int) { _selectedCtx.value = c; persistSettings() }
    fun toggleUltraLowKv() { _ultraLowKv.value = !_ultraLowKv.value; persistSettings() }
    fun setThemeMode(mode: ThemeMode) { _themeMode.value = mode; persistSettings() }

    // --- Lifecycle & Mobile Protection (Phase 2.8 + Phase 4.7) ---
    fun onAppForegrounded() {
        backgroundUnloadJob?.cancel()
        backgroundUnloadJob = null
        refreshProfile()
    }

    fun onAppBackgrounded() {
        // Phase 4.7: ALWAYS stop mic and TTS immediately when backgrounded
        if (_voiceModeActive.value) stopVoiceMode(runPostConsolidation = false)
        consolidationJob?.cancel()

        if (_loadedModelState.value == null) return
        refreshProfile()
        val prof = _deviceProfile.value

        backgroundUnloadJob?.cancel()
        backgroundUnloadJob = viewModelScope.launch {
            if (_isGenerating.value) {
                // Phase 2.8: Let reply finish briefly (up to 15s) unless RAM is low or phone is hot
                if (prof.isLowMemory || prof.availRamMb < 320L || prof.isThermallyThrottled) {
                    engine.stopGeneration()
                } else {
                    var waited = 0L
                    while (_isGenerating.value && waited < 15_000L) {
                        delay(500L)
                        waited += 500L
                    }
                    if (_isGenerating.value) engine.stopGeneration()
                }
            }
            engine.clearKvCache()
            delay(45_000L)
            engine.unloadModel()
            _loadedModelState.value = null
            refreshProfile()
        }
    }

    fun onMemoryTrimRequested(urgent: Boolean) {
        if (_voiceModeActive.value) stopVoiceMode(runPostConsolidation = false)
        consolidationJob?.cancel()
        if (_loadedModelState.value == null) return
        viewModelScope.launch {
            if (urgent) {
                engine.stopGeneration()
                engine.unloadModel()
                _loadedModelState.value = null
                _banner.value = UiBanner("Auto-unloaded model to keep your Galaxy A06 smooth.")
            } else if (!_isGenerating.value) {
                engine.clearKvCache()
            }
            refreshProfile()
        }
    }

    override fun onCleared() {
        backgroundUnloadJob?.cancel()
        consolidationJob?.cancel()
        voiceController.shutdown()
        engine.stopGeneration()
        super.onCleared()
    }

    // --- Phase 1.4: Backup Export & Import ---
    fun exportBackupToUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            _isBusyLoading.value = true
            runCatching {
                val json = BackupManager.exportFromDb(db, settingsStore.load(_deviceProfile.value.defaultCtx))
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                } ?: error("Cannot write to selected file")
            }.onSuccess {
                _banner.value = UiBanner("Backup exported (chats, personas, memories & settings).")
            }.onFailure {
                _banner.value = UiBanner("Backup export failed: ${it.message}", isError = true)
            }
            _isBusyLoading.value = false
        }
    }

    fun importBackupFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            _isBusyLoading.value = true
            runCatching {
                val json = getApplication<Application>().contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: error("Cannot read selected file")
                BackupManager.importIntoDb(db, json).getOrThrow()
            }.onSuccess { summary ->
                summary.settings?.let { s ->
                    _selectedThreads.value = s.threads
                    _selectedCtx.value = s.ctx
                    _ultraLowKv.value = s.ultraLowKv
                    _themeMode.value = s.themeMode
                    persistSettings()
                }
                _banner.value = UiBanner("Restored ${summary.personas} personas, ${summary.sessions} chats, ${summary.facts} memories.")
            }.onFailure {
                _banner.value = UiBanner("Backup import failed: ${it.message}", isError = true)
            }
            _isBusyLoading.value = false
        }
    }

    // --- Phase 2.1: Chat History Management ---
    fun openSession(sessionId: String) {
        viewModelScope.launch {
            _activeSessionId.value = sessionId
            engine.clearKvCache()
        }
    }

    fun renameSession(sessionId: String, newTitle: String) {
        val clean = newTitle.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            dao.renameSession(sessionId, clean.take(60), System.currentTimeMillis())
        }
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            dao.deleteSessionById(sessionId)
            if (_activeSessionId.value == sessionId) {
                val persona = activePersona.value ?: return@launch
                ensureSession(persona)
                engine.clearKvCache()
            }
            _banner.value = UiBanner("Chat deleted.")
        }
    }

    suspend fun searchSessionIds(query: String): Set<String> {
        val pid = _activePersonaId.value
        val clean = query.trim()
        if (clean.isEmpty()) return emptySet()
        return dao.findSessionIdsMatchingMessage(pid, clean).toSet()
    }

    // --- Phase 2.4: Edit & Retry Messages ---
    fun editUserMessageAndRegenerate(msg: ChatMessageEntity, newText: String) {
        val clean = newText.trim()
        if (clean.isEmpty() || _isGenerating.value) return
        viewModelScope.launch {
            consolidationJob?.cancel()
            dao.deleteMessagesAfter(msg.sessionId, msg.id)
            dao.deleteMessageById(msg.id)
            engine.clearKvCache()
            sendMessageInternal(clean, isVoiceMode = false)
        }
    }

    fun retryAssistantMessage(assistantMsg: ChatMessageEntity) {
        if (_isGenerating.value) return
        viewModelScope.launch {
            consolidationJob?.cancel()
            val all = messages.value
            val idx = all.indexOfFirst { it.id == assistantMsg.id }
            if (idx <= 0) return@launch
            val prevUser = all.subList(0, idx).lastOrNull { it.role == "USER" } ?: return@launch
            dao.deleteMessagesAfter(assistantMsg.sessionId, prevUser.id)
            dao.deleteMessageById(prevUser.id)
            engine.clearKvCache()
            sendMessageInternal(prevUser.content, isVoiceMode = false)
        }
    }

    // --- Phase 3.1: 2 / 3 / 4 Thread Benchmark ---
    fun runThreadBenchmark() {
        if (_isGenerating.value || _isBusyLoading.value) return
        viewModelScope.launch {
            val loaded = _loadedModelState.value
            val target = loaded?.let { dao.getModelById(it.modelId) }
                ?: lastModelId?.let { dao.getModelById(it) }
                ?: dao.getFirstBaseModel()
            if (target == null) {
                _banner.value = UiBanner("Import a model first to run the benchmark.", isError = true)
                return@launch
            }
            consolidationJob?.cancel()
            _isBusyLoading.value = true
            _benchmarkResults.value = emptyList()
            val rows = engine.runBenchmark(
                modelId = target.id,
                modelPath = target.filePath,
                nCtx = _selectedCtx.value,
                ultraLowKv = _ultraLowKv.value,
                threadCounts = listOf(2, 3, 4)
            ) { msg -> _benchmarkStatus.value = msg }
            _benchmarkResults.value = rows
            _benchmarkStatus.value = null
            // Restore user's preferred thread setting
            loadModelSync(target)
            _isBusyLoading.value = false
        }
    }

    // --- Phase 5.1: Resumable Hugging Face GGUF Downloader ---
    fun downloadPresetModel(preset: PresetModel) {
        startModelDownload(preset.downloadUrl(), preset.fileName, preset.approxMb.toLong() * 1024L * 1024L)
    }

    fun downloadCustomModel(repoOrUrl: String, fileName: String) {
        val (url, fname) = ModelDownloader.buildHfUrl(repoOrUrl, fileName)
        if (fname.isBlank() || !fname.endsWith(".gguf", true)) {
            _banner.value = UiBanner("Enter a valid Hugging Face repo + .gguf filename (or direct .gguf URL).", isError = true)
            return
        }
        startModelDownload(url, fname, 0L)
    }

    private fun startModelDownload(url: String, fileName: String, approxBytes: Long) {
        if (_downloadProgress.value != null) return
        viewModelScope.launch {
            _downloadProgress.value = DownloadProgress(fileName, 0L, approxBytes, 0)
            val res = ModelDownloader.downloadResumable(
                context = getApplication(),
                url = url,
                fileName = fileName,
                approxSizeBytes = approxBytes
            ) { p -> _downloadProgress.value = p }
            _downloadProgress.value = null
            res.onSuccess { file ->
                registerImportedFile(file, isLora = false)
            }.onFailure { err ->
                _banner.value = UiBanner(err.message ?: "Download failed", isError = true)
            }
            refreshProfile()
        }
    }

    fun cancelModelDownload() = ModelDownloader.cancel()

    // --- App Updater ---
    fun checkForAppUpdate() {
        viewModelScope.launch {
            _isBusyLoading.value = true
            AppUpdater.checkForUpdate().onSuccess { info ->
                if (info.isNewer) {
                    _availableUpdate.value = info
                    _banner.value = UiBanner("Update ready: ${info.versionName}")
                } else {
                    _availableUpdate.value = null
                    _banner.value = UiBanner("Already on latest version (${info.versionName}).")
                }
            }.onFailure {
                _banner.value = UiBanner("Update check failed: ${it.message}", isError = true)
            }
            _isBusyLoading.value = false
        }
    }

    fun installAvailableUpdate() {
        val info = _availableUpdate.value ?: return
        viewModelScope.launch {
            _isBusyLoading.value = true
            _banner.value = UiBanner("Downloading ${info.versionName}...")
            AppUpdater.downloadAndInstall(getApplication(), info.apkUrl).onFailure {
                _banner.value = UiBanner("Update download failed: ${it.message}", isError = true)
            }
            _isBusyLoading.value = false
        }
    }

    // --- Persona & Model Selection ---
    fun selectPersona(personaId: String) {
        viewModelScope.launch {
            _activePersonaId.value = personaId
            persistSettings()
            val persona = dao.getPersonaById(personaId) ?: return@launch
            ensureSession(persona)
            engine.clearKvCache()

            val cur = _loadedModelState.value
            val targetModelId = persona.boundModelId ?: cur?.modelId
            if (targetModelId != null && (cur?.modelId != targetModelId || cur.loraId != persona.boundLoraId)) {
                val m = dao.getModelById(targetModelId)
                val lora = persona.boundLoraId?.let { dao.getModelById(it) }
                if (m != null) loadModelSync(m, lora, persona.loraScale)
            }
        }
    }

    private suspend fun ensureSession(persona: PersonaEntity): ChatSessionEntity {
        val existing = dao.getActiveSession(persona.id)
        if (existing != null) {
            _activeSessionId.value = existing.id
            return existing
        }
        val now = System.currentTimeMillis()
        val created = ChatSessionEntity(
            id = UUID.randomUUID().toString(),
            personaId = persona.id,
            title = "Chat with ${persona.name}",
            createdAt = now,
            updatedAt = now
        )
        dao.upsertSession(created)
        _activeSessionId.value = created.id
        return created
    }

    fun startNewSession() {
        viewModelScope.launch {
            val persona = activePersona.value ?: return@launch
            val old = dao.getActiveSession(persona.id)
            if (old != null) {
                dao.upsertSession(old.copy(isArchived = true, updatedAt = System.currentTimeMillis()))
            }
            ensureSession(persona)
            engine.clearKvCache()
            _banner.value = UiBanner("Started new chat; previous chat saved in History.")
        }
    }

    fun importGgufFromUri(uri: Uri, isLora: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            _isBusyLoading.value = true
            try {
                val ctx = getApplication<Application>()
                var displayName = "model_${System.currentTimeMillis()}.gguf"
                var fileSize = 0L
                ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (c.moveToFirst()) {
                        if (nameIdx >= 0) displayName = c.getString(nameIdx)
                        if (sizeIdx >= 0) fileSize = c.getLong(sizeIdx)
                    }
                }
                if (!displayName.lowercase().endsWith(".gguf")) {
                    _banner.value = UiBanner("Please select a .gguf file.", isError = true)
                    return@launch
                }
                if (fileSize > 0 && !DeviceProfileHelper.hasSafeStorageHeadroom(ctx, fileSize)) {
                    _banner.value = UiBanner("Need at least 2 GB spare storage after import.", isError = true)
                    return@launch
                }

                val dir = File(ctx.getExternalFilesDir("models"), if (isLora) "loras" else "base").apply { mkdirs() }
                val dest = File(dir, displayName)
                ctx.contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { output -> input.copyTo(output, bufferSize = 256 * 1024) }
                } ?: throw IllegalStateException("Unable to read selected file")

                registerImportedFile(dest, isLora)
            } catch (e: Exception) {
                _banner.value = UiBanner("Import failed: ${e.message}", isError = true)
            } finally {
                _isBusyLoading.value = false
                refreshProfile()
            }
        }
    }

    private suspend fun registerImportedFile(dest: File, isLora: Boolean) {
        val displayName = dest.name
        val lower = displayName.lowercase()
        val quant = Regex("(iq4_xs|q4_k_m|q4_k_s|q4_0|q3_k_m|q3_k_s|q5_k_m|q6_k|q8_0)").find(lower)?.value?.uppercase() ?: "GGUF"
        val params = Regex("(\\d+(?:\\.\\d+)?)b").find(lower)?.groupValues?.get(1)?.toFloatOrNull()
            ?: (dest.length() / 700_000_000f).coerceAtLeast(0.5f)
        val (arch, family) = when {
            "gemma" in lower -> "gemma3" to "GEMMA3"
            "llama" in lower -> "llama3" to "LLAMA3"
            "qwen3.5" in lower || "qwen35" in lower -> "qwen35" to "CHATML"
            "qwen3" in lower -> "qwen3" to "CHATML"
            else -> "qwen2" to "CHATML"
        }

        val newModel = ModelEntity(
            id = UUID.randomUUID().toString(),
            displayName = displayName.removeSuffix(".gguf"),
            filePath = dest.absolutePath,
            fileSizeBytes = dest.length(),
            quantization = quant,
            paramBillions = params,
            architecture = arch,
            chatTemplateFamily = family,
            disableThinking = arch.contains("qwen3"),
            isLoraAdapter = isLora,
            recommendedCtx = _deviceProfile.value.defaultCtx,
            addedAt = System.currentTimeMillis()
        )
        dao.upsertModel(newModel)
        if (!isLora) { lastModelId = newModel.id; persistSettings() }
        _banner.value = UiBanner("Ready: ${newModel.displayName} (${dest.length() / (1024 * 1024)} MB)")
    }

    fun loadModel(model: ModelEntity, lora: ModelEntity? = null, loraScale: Float = 1.0f, forceOverride: Boolean = false) {
        viewModelScope.launch { loadModelSync(model, lora, loraScale, forceOverride) }
    }

    private suspend fun loadModelSync(
        model: ModelEntity, lora: ModelEntity? = null, loraScale: Float = 1.0f, forceOverride: Boolean = false
    ): Boolean {
        consolidationJob?.cancel()
        _isBusyLoading.value = true
        val res = engine.loadModel(
            modelId = model.id,
            modelPath = model.filePath,
            loraId = lora?.id,
            loraPath = lora?.filePath,
            loraScale = loraScale,
            requestedCtx = _selectedCtx.value,
            requestedThreads = _selectedThreads.value,
            ultraLowKv = _ultraLowKv.value,
            allowTightOverride = forceOverride
        )
        var ok = false
        res.onSuccess {
            _loadedModelState.value = it
            lastModelId = model.id
            persistSettings()
            _banner.value = UiBanner("Loaded ${model.displayName} (${it.loadTimeMs}ms)")
            ok = true
        }.onFailure {
            _banner.value = UiBanner(it.message ?: "Model load failed", isError = true)
        }
        _isBusyLoading.value = false
        refreshProfile()
        return ok
    }

    fun unloadCurrentModel() {
        viewModelScope.launch {
            if (_voiceModeActive.value) stopVoiceMode(runPostConsolidation = false)
            consolidationJob?.cancel()
            engine.unloadModel()
            _loadedModelState.value = null
            refreshProfile()
            _banner.value = UiBanner("Model unloaded; RAM freed.")
        }
    }

    fun deleteModel(model: ModelEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            if (_loadedModelState.value?.modelId == model.id || _loadedModelState.value?.loraId == model.id) {
                engine.unloadModel()
                _loadedModelState.value = null
            }
            File(model.filePath).delete()
            dao.deleteModel(model)
            refreshProfile()
        }
    }

    // --- Phase 4: Offline Voice Mode Loop (Listen -> Think -> Speak -> Listen) ---
    fun startVoiceMode() {
        if (_voiceModeActive.value) return
        viewModelScope.launch {
            if (!ensureModelLoadedForActivePersona()) return@launch
            _voiceModeActive.value = true
            voiceHadTurns = false
            _voiceTtfswMs.value = null
            voiceController.initTts { ready ->
                if (!ready) _banner.value = UiBanner("Offline text-to-speech engine not ready.", isError = true)
                if (_voiceModeActive.value) beginVoiceListening()
            }
        }
    }

    private fun beginVoiceListening() {
        if (!_voiceModeActive.value) return
        _voiceState.value = VoiceState.LISTENING
        _voicePartialText.value = ""
        voiceController.startListening(
            onPartial = { partial -> _voicePartialText.value = partial },
            onFinal = { spoken ->
                _voicePartialText.value = spoken
                viewModelScope.launch {
                    if (_voiceModeActive.value) {
                        voiceHadTurns = true
                        sendMessageInternal(spoken, isVoiceMode = true)
                    }
                }
            },
            onError = { msg ->
                _voicePartialText.value = msg
                viewModelScope.launch {
                    delay(1200L)
                    if (_voiceModeActive.value && _voiceState.value == VoiceState.LISTENING) {
                        beginVoiceListening()
                    }
                }
            }
        )
    }

    fun interruptVoiceAndListen() {
        if (!_voiceModeActive.value) return
        engine.stopGeneration()
        voiceController.interruptAll()
        beginVoiceListening()
    }

    fun stopVoiceMode(runPostConsolidation: Boolean = true) {
        _voiceModeActive.value = false
        _voiceState.value = VoiceState.IDLE
        _voicePartialText.value = ""
        engine.stopGeneration()
        voiceController.interruptAll()
        if (runPostConsolidation && voiceHadTurns) {
            voiceHadTurns = false
            scheduleIdleMemoryConsolidation(immediate = true)
        }
    }

    // --- Chat & Generation ---
    fun sendMessage(userText: String) {
        val clean = userText.trim()
        if (clean.isEmpty() || _isGenerating.value) return
        viewModelScope.launch { sendMessageInternal(clean, isVoiceMode = false) }
    }

    private suspend fun ensureModelLoadedForActivePersona(): Boolean {
        if (_loadedModelState.value != null) return true
        val persona = activePersona.value ?: return false
        val candidate = persona.boundModelId?.let { dao.getModelById(it) }
            ?: lastModelId?.let { dao.getModelById(it) }
            ?: dao.getFirstBaseModel()
        if (candidate == null) {
            _banner.value = UiBanner("Import or download a model in the Models tab first.", isError = true)
            return false
        }
        _statusHint.value = "Loading ${candidate.displayName}..."
        val lora = persona.boundLoraId?.let { dao.getModelById(it) }
        val ok = loadModelSync(candidate, lora, persona.loraScale)
        _statusHint.value = null
        return ok
    }

    private suspend fun sendMessageInternal(clean: String, isVoiceMode: Boolean) {
        // Phase 3.3: Cancel any background memory consolidation immediately so it NEVER delays user!
        if (consolidationJob?.isActive == true) {
            consolidationJob?.cancel()
            engine.stopGeneration()
        }

        refreshProfile()
        _deviceProfile.value.safetyBlockReason()?.let { reason ->
            if (_deviceProfile.value.isLowMemory || _deviceProfile.value.availRamMb < 260L) {
                engine.unloadModel()
                _loadedModelState.value = null
            }
            if (isVoiceMode) stopVoiceMode(runPostConsolidation = false)
            _banner.value = UiBanner(reason, isError = true)
            return
        }

        val persona = activePersona.value ?: return
        if (!ensureModelLoadedForActivePersona()) return
        val loaded = _loadedModelState.value ?: return
        val model = dao.getModelById(loaded.modelId) ?: return

        _isGenerating.value = true
        _streamingReply.value = ""
        val turnStartNs = System.nanoTime()
        if (isVoiceMode) _voiceState.value = VoiceState.THINKING

        val now = System.currentTimeMillis()
        val session = ensureSession(persona)

        // Auto-title fresh sessions from the user's first message
        val sessionTitle = if (session.title.startsWith("Chat with ") && messages.value.isEmpty()) {
            clean.take(36)
        } else session.title

        val userMsgId = dao.insertMessage(
            ChatMessageEntity(
                sessionId = session.id, personaId = persona.id,
                role = "USER", content = clean,
                tokenEstimate = engine.countTokens(clean), createdAt = now
            )
        )

        // Phase 5.2: English + Urdu + Roman Urdu Crisis Guardrail
        if (LmsStateEngine.isCrisisDistress(clean)) {
            val safe = LmsStateEngine.crisisSafeResponse()
            dao.insertMessage(
                ChatMessageEntity(
                    sessionId = session.id, personaId = persona.id,
                    role = "ASSISTANT", content = safe, pcrRewritten = true, createdAt = System.currentTimeMillis()
                )
            )
            if (isVoiceMode) {
                _voiceState.value = VoiceState.SPEAKING
                voiceController.prepareForSpeaking { _voiceTtfswMs.value = (System.nanoTime() - turnStartNs) / 1_000_000L }
                voiceController.speakSentence("You are not alone. Please reach out right now to someone you trust or call the Umang Helpline at 0 3 1 1, 7 7 8 6 2 6 4.")
                voiceController.markGenerationFinished { stopVoiceMode(runPostConsolidation = false) }
            }
            _isGenerating.value = false
            return
        }

        val fastSaved = memoryEngine.extractFastRuleFacts(clean, persona)
        val prevLms = dao.getLmsState(persona.id) ?: PersonaLmsStateEntity(persona.id, lastUpdatedAt = now)
        val nextLms = LmsStateEngine.updateAfterTurn(prevLms, clean, now)
        dao.upsertLmsState(nextLms)

        val retrieved = memoryEngine.retrieveForTurn(
            query = clean, persona = persona, sessionId = session.id,
            maxFacts = if (loaded.nCtx <= 1536) 4 else 6,
            forceArchiveSearch = _forceArchiveSearch.value
        )
        _forceArchiveSearch.value = false

        val historyAsc = dao.getRecentMessagesDesc(session.id, 12).drop(1).reversed()
        val assembled = PromptBudgetAssembler.build(
            engine = engine, model = model, persona = persona, lms = nextLms,
            session = session, recentMessagesAsc = historyAsc,
            tier2Facts = retrieved.tier2Facts, tier3Snippets = retrieved.tier3ArchiveSnippets,
            currentUserMessage = clean, nCtx = loaded.nCtx, isVoiceMode = isVoiceMode
        )

        // Phase 3.2: Persist exact promptText so future turns replay byte-identical KV prefix!
        dao.updateMessagePromptText(userMsgId, assembled.renderedUserMessage)

        val sentenceSplitter = if (isVoiceMode) SentenceSplitter() else null
        if (isVoiceMode) {
            voiceController.prepareForSpeaking {
                _voiceState.value = VoiceState.SPEAKING
                _voiceTtfswMs.value = (System.nanoTime() - turnStartNs) / 1_000_000L
            }
        }

        var genResult = engine.generate(
            prompt = assembled.formattedPrompt,
            maxTokens = assembled.reservedOutputTokens,
            temperature = persona.temperature,
            topP = persona.topP,
            repeatPenalty = persona.repeatPenalty,
            stopStrings = assembled.stopStrings
        ) { piece ->
            _streamingReply.value += piece
            if (isVoiceMode && sentenceSplitter != null) {
                sentenceSplitter.append(piece).forEach { sentence ->
                    _voiceState.value = VoiceState.SPEAKING
                    voiceController.speakSentence(sentence)
                }
            }
        }

        if (isVoiceMode && sentenceSplitter != null) {
            sentenceSplitter.flush()?.let { tail ->
                _voiceState.value = VoiceState.SPEAKING
                voiceController.speakSentence(tail)
            }
        }

        // Phase 4.5: Skip drift-guard regeneration in voice mode for ultra-low latency
        var pcrUsed = false
        if (!isVoiceMode) {
            val driftHit = LmsStateEngine.detectBoilerplateDrift(genResult.text, persona)
            refreshProfile()
            if (driftHit != null && genResult.text.isNotBlank() && !_deviceProfile.value.isThermalHardStop) {
                pcrUsed = true
                _streamingReply.value = ""
                val retryPrompt = PromptBudgetAssembler.build(
                    engine = engine, model = model, persona = persona, lms = nextLms,
                    session = session, recentMessagesAsc = historyAsc,
                    tier2Facts = retrieved.tier2Facts, tier3Snippets = retrieved.tier3ArchiveSnippets,
                    currentUserMessage = clean, nCtx = loaded.nCtx,
                    pcrCorrectionNote = "Stay strictly in character as ${persona.name}. Never say '$driftHit' or AI disclaimers."
                )
                genResult = engine.generate(
                    prompt = retryPrompt.formattedPrompt,
                    maxTokens = 140,
                    temperature = (persona.temperature - 0.12f).coerceAtLeast(0.35f),
                    topP = persona.topP,
                    repeatPenalty = 1.15f,
                    stopStrings = retryPrompt.stopStrings
                ) { piece -> _streamingReply.value += piece }
            }
        }

        _lastTokPerSec.value = genResult.tokensPerSecond
        _lastTtftMs.value = genResult.ttftMs
        val finalReply = genResult.text.ifBlank { "(Stopped before generating text.)" }
        dao.insertMessage(
            ChatMessageEntity(
                sessionId = session.id, personaId = persona.id,
                role = "ASSISTANT", content = finalReply,
                tokenEstimate = genResult.generatedTokens, pcrRewritten = pcrUsed,
                createdAt = System.currentTimeMillis()
            )
        )
        _streamingReply.value = ""

        val nextTurns = session.turnsSinceConsolidation + 1
        dao.upsertSession(
            session.copy(
                title = sessionTitle,
                turnsSinceConsolidation = nextTurns,
                updatedAt = System.currentTimeMillis()
            )
        )

        if (fastSaved > 0 && !isVoiceMode) {
            _banner.value = UiBanner("Remembered $fastSaved new detail${if (fastSaved > 1) "s" else ""}.")
        }

        // Phase 3.3: Unlock input IMMEDIATELY before any background memory consolidation!
        _isGenerating.value = false
        refreshProfile()

        if (isVoiceMode) {
            // Phase 4.3 & 4.5: Wait for TTS to finish, then resume Listening (consolidate after session ends)
            voiceController.markGenerationFinished {
                if (_voiceModeActive.value) beginVoiceListening()
            }
        } else if (nextTurns >= 4) {
            scheduleIdleMemoryConsolidation(immediate = false)
        }
    }

    // Phase 3.3: Non-blocking idle background consolidation (cancels instantly if user sends a message)
    private fun scheduleIdleMemoryConsolidation(immediate: Boolean) {
        consolidationJob?.cancel()
        consolidationJob = viewModelScope.launch {
            if (!immediate) delay(4_000L)
            if (_isGenerating.value || _voiceModeActive.value) return@launch
            refreshProfile()
            val prof = _deviceProfile.value
            if (prof.isThermallyThrottled || (!prof.isCharging && prof.batteryPct <= 18)) return@launch

            val persona = activePersona.value ?: return@launch
            val loaded = _loadedModelState.value ?: return@launch
            val model = dao.getModelById(loaded.modelId) ?: return@launch
            val session = dao.getSessionById(_activeSessionId.value) ?: return@launch
            val recent = dao.getRecentMessagesDesc(session.id, 6).reversed()
            if (recent.isEmpty()) return@launch

            val outcome = memoryEngine.autoDecideAndConsolidateMemory(engine, model, persona, session, recent)
            dao.upsertSession(
                session.copy(
                    rollingSummary = outcome.newSummary,
                    turnsSinceConsolidation = 0,
                    updatedAt = System.currentTimeMillis()
                )
            )
            if (outcome.factsSavedCount > 0) {
                _banner.value = UiBanner("Auto-saved ${outcome.factsSavedCount} new memor${if (outcome.factsSavedCount > 1) "ies" else "y"}.")
            }
        }
    }

    fun stopGeneration() = engine.stopGeneration()

    fun savePersona(persona: PersonaEntity) {
        viewModelScope.launch {
            dao.upsertPersona(persona)
            if (dao.getLmsState(persona.id) == null) {
                dao.upsertLmsState(PersonaLmsStateEntity(persona.id, lastUpdatedAt = System.currentTimeMillis()))
            }
            _banner.value = UiBanner("Saved persona ${persona.name}")
        }
    }

    fun deletePersona(persona: PersonaEntity) {
        viewModelScope.launch {
            dao.deletePersona(persona)
            personas.value.firstOrNull { it.id != persona.id }?.let { selectPersona(it.id) }
        }
    }

    fun resetLmsState(personaId: String) {
        viewModelScope.launch {
            dao.upsertLmsState(PersonaLmsStateEntity(personaId = personaId, lastUpdatedAt = System.currentTimeMillis()))
            _banner.value = UiBanner("Reset mood state to baseline.")
        }
    }

    fun addOrUpdateFact(existing: MemoryFactEntity?, personaId: String?, category: String, subject: String, content: String, importance: Float, isPinned: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val sig = TrigramHasher.computeSignature("$subject $content")
            val ents = TrigramHasher.extractEntities("$subject $content").joinToString(",")
            if (existing == null) {
                memoryEngine.upsertAtomicFact(personaId, category, subject, content, importance, isPinned, "USER_MANUAL")
            } else {
                dao.updateFact(
                    existing.copy(
                        personaId = personaId, category = category, subject = subject,
                        content = content, entitiesCsv = ents, trigramSig = sig,
                        importance = importance, isPinned = isPinned, lastAccessedAt = now
                    )
                )
            }
        }
    }

    fun togglePinFact(fact: MemoryFactEntity) {
        viewModelScope.launch(Dispatchers.IO) { dao.updateFact(fact.copy(isPinned = !fact.isPinned)) }
    }

    fun deleteFact(factId: Long) {
        viewModelScope.launch(Dispatchers.IO) { dao.deleteFactById(factId) }
    }
}
