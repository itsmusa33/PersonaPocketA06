package com.personapocket.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

enum class VoiceState { IDLE, LISTENING, THINKING, SPEAKING }

class VoiceController(private val context: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    @Volatile private var ttsReady = false
    private val pendingUtterances = AtomicInteger(0)
    @Volatile private var generationDone = false
    @Volatile private var onAllSpokenCallback: (() -> Unit)? = null
    @Volatile private var onFirstWordCallback: (() -> Unit)? = null
    @Volatile private var firstWordFired = false

    fun initTts(onReady: (Boolean) -> Unit = {}) {
        if (tts != null) { onReady(ttsReady); return }
        tts = TextToSpeech(context.applicationContext) { status ->
            ttsReady = (status == TextToSpeech.SUCCESS)
            if (ttsReady) {
                selectOfflineVoice()
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        if (!firstWordFired) {
                            firstWordFired = true
                            mainHandler.post { onFirstWordCallback?.invoke() }
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        val rem = pendingUtterances.decrementAndGet().coerceAtLeast(0)
                        if (rem == 0 && generationDone) {
                            mainHandler.post {
                                val cb = onAllSpokenCallback
                                onAllSpokenCallback = null
                                cb?.invoke()
                            }
                        }
                    }

                    @Deprecated("Deprecated in Android API")
                    override fun onError(utteranceId: String?) { onDone(utteranceId) }
                })
            }
            mainHandler.post { onReady(ttsReady) }
        }
    }

    private fun selectOfflineVoice() {
        val engine = tts ?: return
        runCatching {
            val defaultLocale = Locale.getDefault()
            val voices = engine.voices ?: return
            val offlineDefault = voices.firstOrNull {
                !it.isNetworkConnectionRequired && it.locale.language == defaultLocale.language
            }
            val offlineEn = voices.firstOrNull {
                !it.isNetworkConnectionRequired && it.locale.language == Locale.ENGLISH.language
            }
            val chosen = offlineDefault ?: offlineEn
            if (chosen != null) {
                engine.voice = chosen
            } else {
                engine.language = Locale.US
            }
        }
    }

    fun startListening(
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        mainHandler.post {
            stopSpeakingOnly()
            destroyRecognizer()
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                onError("Offline speech recognition service not found on this phone.")
                return@post
            }

            val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
            ) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }
            recognizer = rec

            rec.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(eventType: Int, params: Bundle?) {}

                override fun onPartialResults(partialResults: Bundle?) {
                    val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!text.isNullOrBlank()) onPartial(text)
                }

                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                    if (text.isNotEmpty()) onFinal(text) else onError("Didn't catch that. Tap to speak again.")
                }

                override fun onError(error: Int) {
                    val msg = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected. Listening again..."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
                        else -> "Speech error ($error). Install offline speech language pack in Android Settings."
                    }
                    onError(msg)
                }
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            rec.startListening(intent)
        }
    }

    fun prepareForSpeaking(onFirstWordSpoken: () -> Unit) {
        firstWordFired = false
        generationDone = false
        pendingUtterances.set(0)
        onFirstWordCallback = onFirstWordSpoken
        onAllSpokenCallback = null
        mainHandler.post { destroyRecognizer() } // NEVER listen while speaking!
    }

    fun speakSentence(sentence: String) {
        if (!ttsReady || sentence.isBlank()) return
        val id = UUID.randomUUID().toString()
        pendingUtterances.incrementAndGet()
        mainHandler.post {
            val params = Bundle().apply {
                putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, id)
            }
            tts?.speak(sentence, TextToSpeech.QUEUE_ADD, params, id)
        }
    }

    fun markGenerationFinished(onAllSpoken: () -> Unit) {
        generationDone = true
        if (pendingUtterances.get() <= 0) {
            mainHandler.post { onAllSpoken() }
        } else {
            onAllSpokenCallback = onAllSpoken
        }
    }

    fun interruptAll() {
        mainHandler.post {
            onAllSpokenCallback = null
            onFirstWordCallback = null
            pendingUtterances.set(0)
            destroyRecognizer()
            stopSpeakingOnly()
        }
    }

    private fun stopSpeakingOnly() {
        runCatching { tts?.stop() }
    }

    private fun destroyRecognizer() {
        runCatching {
            recognizer?.cancel()
            recognizer?.destroy()
        }
        recognizer = null
    }

    fun shutdown() {
        interruptAll()
        mainHandler.post {
            runCatching { tts?.shutdown() }
            tts = null
            ttsReady = false
        }
    }
}
