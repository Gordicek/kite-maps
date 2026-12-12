package app.kite.ui

import android.Manifest
import android.content.Intent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import app.kite.AppSettings
import app.kite.kt

@Composable
internal fun rememberDictation(onWords: (String) -> Unit, onUnavailable: () -> Unit): () -> Unit {
    val currentResult = rememberUpdatedState(onWords)
    val currentFailure = rememberUpdatedState(onUnavailable)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val words = it.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!words.isNullOrBlank()) currentResult.value(words.trim())
    }
    return {
        runCatching { launcher.launch(dictationIntent()) }
            .onFailure { currentFailure.value() }
    }
}

internal fun bilingualAllowedLanguages(primaryTag: String): List<String> {
    val clean = normalizeDetectedSpeechLanguage(primaryTag) ?: "en-US"
    val ordered = linkedSetOf(clean)
    ordered.add("cs-CZ")
    ordered.add("en-US")
    return ordered.toList()
}

internal fun normalizeDetectedSpeechLanguage(rawTag: String?): String? {
    val trimmed = rawTag?.trim()?.replace('_', '-').orEmpty()
    if (trimmed.isEmpty()) return null
    return when {
        trimmed.startsWith("cs", ignoreCase = true) -> "cs-CZ"
        trimmed.startsWith("en", ignoreCase = true) -> "en-US"
        else -> trimmed
    }
}

internal data class DictationRetry(val preferOnDevice: Boolean, val keepAllowedLanguages: Boolean)

/**
 * Pure monotonic fallback for API 34+ multilingual / on-device speech recognition failures:
 * on-device bilingual -> network bilingual -> single-language -> give up (never loops).
 */
internal fun nextDictationRetry(
    onDevice: Boolean,
    hasAllowedLanguages: Boolean,
    errorCode: Int,
    hasNetworkRecognizer: Boolean,
): DictationRetry? {
    val recoverable = errorCode == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
        errorCode == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
        (errorCode == SpeechRecognizer.ERROR_CLIENT && (onDevice || hasAllowedLanguages))
    if (!recoverable) return null
    return when {
        onDevice && hasNetworkRecognizer -> DictationRetry(preferOnDevice = false, keepAllowedLanguages = hasAllowedLanguages)
        hasAllowedLanguages -> DictationRetry(preferOnDevice = onDevice, keepAllowedLanguages = false)
        else -> null
    }
}

/** Accepts absent confidence (< 0) or Android 14+ CONFIDENT (2) / HIGHLY_CONFIDENT (3); ignores UNKNOWN (0) / NOT_CONFIDENT (1). */
internal fun shouldAcceptLanguageDetectionConfidence(confidence: Int): Boolean =
    confidence < 0 || confidence >= 2

private fun dictationIntent(languageTag: String? = null, allowedLanguages: List<String> = emptyList()): Intent =
    Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(
            RecognizerIntent.EXTRA_LANGUAGE,
            languageTag?.takeIf(String::isNotBlank)
                ?: if (AppSettings.czechVoiceSearch) "cs-CZ" else AppSettings.language.locale.toLanguageTag(),
        )
        putExtra(RecognizerIntent.EXTRA_PROMPT, kt("Say an address or place", "Vyslovte adresu nebo název místa"))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && allowedLanguages.size > 1) {
            val list = ArrayList(allowedLanguages)
            putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
            putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, list)
            putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
            putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, list)
        }
    }

internal class InlineDictation(
    private val context: Context,
    private val words: (String) -> Unit,
    private val error: () -> Unit,
    private val onErrorCode: ((Int) -> Unit)? = null,
    private val onLanguageDetected: ((String) -> Unit)? = null,
) {
    var listening by mutableStateOf(false)
        private set
    var partialText by mutableStateOf("")
        private set
    var rmsLevel by mutableFloatStateOf(0f)
        private set
    var detectedLanguage by mutableStateOf<String?>(null)
        private set
    private var recognizer: SpeechRecognizer? = null

    fun start(
        preferOnDevice: Boolean = true,
        languageTag: String? = null,
        allowedLanguages: List<String> = emptyList(),
    ) {
        cancel()
        partialText = ""
        rmsLevel = 0f
        detectedLanguage = null
        try {
            val onDevice = preferOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
            val speech = when {
                onDevice ->
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                SpeechRecognizer.isRecognitionAvailable(context) -> SpeechRecognizer.createSpeechRecognizer(context)
                else -> { error(); onErrorCode?.invoke(SpeechRecognizer.ERROR_CLIENT); return }
            }
            recognizer = speech
            speech.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) {
                    if (recognizer === speech) rmsLevel = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                }
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() {
                    if (recognizer === speech) rmsLevel = 0f
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    if (recognizer !== speech) return
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim()
                    if (!partial.isNullOrEmpty()) partialText = partial
                }
                override fun onLanguageDetection(results: Bundle) {
                    if (recognizer !== speech) return
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        val confidence = results.getInt(SpeechRecognizer.LANGUAGE_DETECTION_CONFIDENCE_LEVEL, -1)
                        val lang = normalizeDetectedSpeechLanguage(results.getString(SpeechRecognizer.DETECTED_LANGUAGE))
                        if (lang != null && shouldAcceptLanguageDetectionConfidence(confidence)) {
                            detectedLanguage = lang
                            onLanguageDetected?.invoke(lang)
                        }
                    }
                }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
                override fun onError(errorCode: Int) {
                    if (recognizer !== speech) return
                    val retry = nextDictationRetry(
                        onDevice = onDevice,
                        hasAllowedLanguages = allowedLanguages.size > 1,
                        errorCode = errorCode,
                        hasNetworkRecognizer = SpeechRecognizer.isRecognitionAvailable(context),
                    )
                    if (retry != null) {
                        start(
                            preferOnDevice = retry.preferOnDevice,
                            languageTag = languageTag,
                            allowedLanguages = if (retry.keepAllowedLanguages) allowedLanguages else emptyList(),
                        )
                    } else {
                        cancel()
                        onErrorCode?.invoke(errorCode) ?: error()
                    }
                }
                override fun onResults(results: Bundle?) {
                    if (recognizer !== speech) return
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        val lang = normalizeDetectedSpeechLanguage(results?.getString(SpeechRecognizer.DETECTED_LANGUAGE))
                        if (lang != null) {
                            detectedLanguage = lang
                            onLanguageDetected?.invoke(lang)
                        }
                    }
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim()
                    cancel()
                    if (!text.isNullOrEmpty()) words(text) else (onErrorCode?.invoke(SpeechRecognizer.ERROR_NO_MATCH) ?: error())
                }
            })
            listening = true
            val intent = dictationIntent(languageTag, allowedLanguages).apply {
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
            speech.startListening(intent)
        } catch (_: RuntimeException) {
            cancel()
            onErrorCode?.invoke(SpeechRecognizer.ERROR_CLIENT) ?: error()
        }
    }

    fun cancel() {
        val speech = recognizer
        recognizer = null
        listening = false
        rmsLevel = 0f
        speech?.cancel()
        speech?.destroy()
    }
}

@Composable
internal fun rememberInlineDictation(onWords: (String) -> Unit, onError: () -> Unit): Pair<Boolean, () -> Unit> {
    val context = LocalContext.current
    val currentWords = rememberUpdatedState(onWords)
    val currentError = rememberUpdatedState(onError)
    val speech = remember(context) { InlineDictation(context, { currentWords.value(it) }, { currentError.value() }) }
    val requestPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) speech.start() else currentError.value()
    }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(speech, lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) speech.cancel()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            speech.cancel()
        }
    }
    LaunchedEffect(speech.listening) {
        if (speech.listening) {
            kotlinx.coroutines.delay(12_000)
            speech.cancel()
            currentError.value()
        }
    }
    return speech.listening to {
        when {
            speech.listening -> speech.cancel()
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED ->
                speech.start()
            else -> requestPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}
