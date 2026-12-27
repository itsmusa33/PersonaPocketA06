package com.personapocket.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.personapocket.data.db.*
import com.personapocket.engine.*
import com.personapocket.memory.MemoryEngine
import com.personapocket.memory.TrigramHasher
import com.personapocket.persona.LmsStateEngine
import com.personapocket.persona.PromptBudgetAssembler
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
    private val prefs = app.getSharedPreferences("personapocket_prefs", Context.MODE_PRIVATE)
    val engine = LlamaEngine(app)
    private val memoryEngine = MemoryEngine(db)

    val models: StateFlow<List<ModelEntity>> = dao.observeModels()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val personas: StateFlow<List<PersonaEntity>> = dao.observePersonas()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allFacts: StateFlow<List<MemoryFactEntity>> = dao.observeActiveFacts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _activePersonaId = MutableStateFlow("amina_mentor")
    val activePersonaId: StateFlow<String> = _activePersonaId

    val activePersona: StateFlow<PersonaEntity?> = combine(personas, _activePersonaId) { list, id ->
        list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val activeLmsState: StateFlow<PersonaLmsStateEntity?> = _activePersonaId.flatMapLatest { id ->
        dao.observeLmsState(id)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _activeSessionId = MutableStateFlow("")
    val messages: StateFlow<List<ChatMessageEntity>> = _activeSessionId.flatMapLatest { sid ->
        if (sid.isBlank()) flowOf(emptyList()) else dao.observeMessages(sid)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _loadedModelState = MutableStateFlow<LoadedModelState?>(null)
    val loadedModelState: StateFlow<LoadedModelState?> = _loadedModelState

    private val _deviceProfile = MutableStateFlow(DeviceProfileHelper.inspect(app))
    val deviceProfile: StateFlow<DeviceRamProfile> = _deviceProfile

    private val _selectedThreads = MutableStateFlow(2)
    val selectedThreads: StateFlow<Int> = _selectedThreads

    private val _selectedCtx = MutableStateFlow(_deviceProfile.value.defaultCtx)
    val selectedCtx: StateFlow<Int> = _selectedCtx

    private val _ultraLowKv = MutableStateFlow(true)
    val ultraLowKv: StateFlow<Boolean> = _ultraLowKv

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

    private val _forceArchiveSearch = MutableStateFlow(false)
    val forceArchiveSearch: StateFlow<Boolean> = _forceArchiveSearch

    private val _availableUpdate = MutableStateFlow<UpdateInfo?>(null)
    val availableUpdate: StateFlow<UpdateInfo?> = _availableUpdate

    private val _banner = MutableStateFlow<UiBanner?>(null)
    val banner: StateFlow<UiBanner?> = _banner

    private var backgroundUnloadJob: Job? = null

    init {
        viewModelScope.launch {
            personas.filter { it.isNotEmpty() }.first()
            selectPersona(_activePersonaId.value)
        }
    }

    fun refreshProfile() { _deviceProfile.value = DeviceProfileHelper.inspect(getApplication()) }
    fun clearBanner() { _banner.value = null }
    fun setThreads(t: Int) { _selectedThreads.value = t.coerceIn(2, 4) }
    fun setCtx(c: Int) { _selectedCtx.value = c }
    fun toggleUltraLowKv() { _ultraLowKv.value = !_ultraLowKv.value }
    fun toggleArchiveSearch() { _forceArchiveSearch.value = !_forceArchiveSearch.value }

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

    fun onAppForegrounded() {
        backgroundUnloadJob?.cancel()
        backgroundUnloadJob = null
        refreshProfile()
    }

    fun onAppBackgrounded() {
        if (_loadedModelState.value == null) return
        engine.stopGeneration()
        backgroundUnloadJob?.cancel()
        backgroundUnloadJob = viewModelScope.launch {
            engine.clearKvCache()
            delay(45_000L)
            engine.unloadModel()
            _loadedModelState.value = null
            refreshProfile()
        }
    }

    fun onMemoryTrimRequested(urgent: Boolean) {
        if (_loadedModelState.value == null) return
        viewModelScope.launch {
            if (urgent) {
                engine.stopGeneration()
                engine.unloadModel()
                _loadedModelState.value = null
                _banner.value = UiBanner("Auto-unloaded model to keep your Galaxy A06 smooth.")
            } else {
                engine.clearKvCache()
            }
            refreshProfile()
        }
    }

    override fun onCleared() {
        backgroundUnloadJob?.cancel()
        engine.stopGeneration()
        super.onCleared()
    }

    fun selectPersona(personaId: String) {
        viewModelScope.launch {
            _activePersonaId.value = personaId
            val persona = dao.getPersonaById(personaId) ?: return@launch
            ensureSession(persona)
            engine.clearKvCache()

            val cur = _loadedModelState.value
            val targetModelId = persona.boundModelId ?: cur?.modelId
            if (targetModelId != null && (cur?.modelId != targetModelId || cur.loraId != persona.boundLoraId)) {
                val m = dao.getModelById(targetModelId)
                val lora = persona.boundLoraId?.let { dao.getModelById(it) }
                if (m != null) loadModel(m, lora, persona.loraScale)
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
            _banner.value = UiBanner("Previous chat moved to Tier 3 Deep Archive.")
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
                if (!isLora) prefs.edit().putString("last_model_id", newModel.id).apply()
                _banner.value = UiBanner("Imported $displayName (${dest.length() / (1024 * 1024)} MB)")
            } catch (e: Exception) {
                _banner.value = UiBanner("Import failed: ${e.message}", isError = true)
            } finally {
                _isBusyLoading.value = false
                refreshProfile()
            }
        }
    }

    fun loadModel(model: ModelEntity, lora: ModelEntity? = null, loraScale: Float = 1.0f, forceOverride: Boolean = false) {
        viewModelScope.launch {
            loadModelSync(model, lora, loraScale, forceOverride)
        }
    }

    private suspend fun loadModelSync(
        model: ModelEntity, lora: ModelEntity? = null, loraScale: Float = 1.0f, forceOverride: Boolean = false
    ): Boolean {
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
            prefs.edit().putString("last_model_id", model.id).apply()
            _banner.value = UiBanner("Loaded ${model.displayName} (${it.nCtx} ctx, ${it.nThreads}T)")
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

    fun sendMessage(userText: String) {
        val clean = userText.trim()
        if (clean.isEmpty() || _isGenerating.value) return
        viewModelScope.launch {
            refreshProfile()
            _deviceProfile.value.safetyBlockReason()?.let { reason ->
                if (_deviceProfile.value.isLowMemory || _deviceProfile.value.availRamMb < 260L) {
                    engine.unloadModel()
                    _loadedModelState.value = null
                }
                _banner.value = UiBanner(reason, isError = true)
                return@launch
            }

            val persona = activePersona.value ?: return@launch

            // Auto-reload last model if background auto-unload freed RAM earlier!
            if (_loadedModelState.value == null) {
                val candidate = persona.boundModelId?.let { dao.getModelById(it) }
                    ?: prefs.getString("last_model_id", null)?.let { dao.getModelById(it) }
                    ?: dao.getFirstBaseModel()
                if (candidate == null) {
                    _banner.value = UiBanner("Import a .gguf model in the Models tab first.", isError = true)
                    return@launch
                }
                _statusHint.value = "Reloading ${candidate.displayName}..."
                val lora = persona.boundLoraId?.let { dao.getModelById(it) }
                val loadedOk = loadModelSync(candidate, lora, persona.loraScale)
                _statusHint.value = null
                if (!loadedOk) return@launch
            }

            val loaded = _loadedModelState.value ?: return@launch
            val model = dao.getModelById(loaded.modelId) ?: return@launch

            _isGenerating.value = true
            _streamingReply.value = ""
            val now = System.currentTimeMillis()
            val session = ensureSession(persona)

            dao.insertMessage(
                ChatMessageEntity(
                    sessionId = session.id, personaId = persona.id,
                    role = "USER", content = clean,
                    tokenEstimate = engine.countTokens(clean), createdAt = now
                )
            )

            if (LmsStateEngine.isCrisisDistress(clean)) {
                dao.insertMessage(
                    ChatMessageEntity(
                        sessionId = session.id, personaId = persona.id,
                        role = "ASSISTANT", content = LmsStateEngine.crisisSafeResponse(),
                        pcrRewritten = true, createdAt = System.currentTimeMillis()
                    )
                )
                _isGenerating.value = false
                return@launch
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
                currentUserMessage = clean, nCtx = loaded.nCtx
            )

            var genResult = engine.generate(
                prompt = assembled.formattedPrompt,
                maxTokens = assembled.reservedOutputTokens,
                temperature = persona.temperature,
                topP = persona.topP,
                repeatPenalty = persona.repeatPenalty,
                stopStrings = assembled.stopStrings
            ) { piece ->
                _streamingReply.value += piece
            }

            var pcrUsed = false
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
                    maxTokens = 160,
                    temperature = (persona.temperature - 0.12f).coerceAtLeast(0.35f),
                    topP = persona.topP,
                    repeatPenalty = 1.15f,
                    stopStrings = retryPrompt.stopStrings
                ) { piece ->
                    _streamingReply.value += piece
                }
            }

            _lastTokPerSec.value = genResult.tokensPerSecond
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

            // Autonomous self-deciding memory gate: runs every 2 turns OR immediately on personal disclosures
            val turns = session.turnsSinceConsolidation + 1
            refreshProfile()
            val prof = _deviceProfile.value
            val shouldEvaluate = (turns >= 2 || memoryEngine.looksWorthEvaluating(clean)) &&
                !prof.isThermallyThrottled && (prof.isCharging || prof.batteryPct > 18)

            var totalSaved = fastSaved
            if (shouldEvaluate) {
                _statusHint.value = "Auto-checking memory..."
                val recent = dao.getRecentMessagesDesc(session.id, 6).reversed()
                val outcome = memoryEngine.autoDecideAndConsolidateMemory(engine, model, persona, session, recent)
                totalSaved += outcome.factsSavedCount
                dao.upsertSession(session.copy(rollingSummary = outcome.newSummary, turnsSinceConsolidation = 0, updatedAt = System.currentTimeMillis()))
                _statusHint.value = null
            } else {
                dao.upsertSession(session.copy(turnsSinceConsolidation = turns, updatedAt = System.currentTimeMillis()))
            }

            if (totalSaved > 0) {
                _banner.value = UiBanner("Auto-remembered $totalSaved fact${if (totalSaved > 1) "s" else ""}.")
            }
            _isGenerating.value = false
            refreshProfile()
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
            _banner.value = UiBanner("Reset dynamic L/M/S state to baseline.")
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
