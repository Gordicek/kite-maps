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

private fun dictationIntent(): Intent =
    Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE,
            if (AppSettings.czechVoiceSearch) "cs-CZ" else AppSettings.language.locale.toLanguageTag())
        .putExtra(RecognizerIntent.EXTRA_PROMPT, kt("Say an address or place", "Vyslovte adresu nebo název místa"))

internal class InlineDictation(private val context: Context, private val words: (String) -> Unit, private val error: () -> Unit) {
    var listening by mutableStateOf(false)
        private set
    private var recognizer: SpeechRecognizer? = null

    fun start(preferOnDevice: Boolean = true) {
        cancel()
        try {
            val onDevice = preferOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
            val speech = when {
                onDevice ->
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                SpeechRecognizer.isRecognitionAvailable(context) -> SpeechRecognizer.createSpeechRecognizer(context)
                else -> { error(); return }
            }
            recognizer = speech
            speech.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
                override fun onError(errorCode: Int) {
                    if (recognizer !== speech) return
                    if (onDevice && (errorCode == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                            errorCode == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) && SpeechRecognizer.isRecognitionAvailable(context)) {
                        start(preferOnDevice = false)
                    } else {
                        cancel()
                        error()
                    }
                }
                override fun onResults(results: Bundle?) {
                    if (recognizer !== speech) return
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim()
                    cancel()
                    if (!text.isNullOrEmpty()) words(text) else error()
                }
            })
            listening = true
            speech.startListening(dictationIntent())
        } catch (_: RuntimeException) {
            cancel()
            error()
        }
    }

    fun cancel() {
        val speech = recognizer
        recognizer = null
        listening = false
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
