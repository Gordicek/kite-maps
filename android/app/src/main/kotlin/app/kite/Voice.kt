package app.kite

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice as TtsVoice
import android.util.Log
import app.kite.core.AiProfile
import app.kite.core.MapAssistant
import app.kite.core.SpokenText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** A selectable TTS voice entry shown in Settings → AI Assistant. */
data class VoiceOption(
    val id: String,
    val label: String,
    val localeTag: String,
    val quality: Int,
    val network: Boolean,
)

internal fun rankVoiceOptions(voices: List<VoiceOption>): List<VoiceOption> =
    voices.sortedWith(
        compareByDescending<VoiceOption> { it.quality }
            .thenByDescending { it.network }
            .thenBy { it.id }
    )

/**
 * Kite's voice: the phone's text-to-speech in the driver's English, turning other audio down
 * while it talks and handing it back after (music comes back up between instructions).
 */
object Voice {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var language: Locale? = null
    @Volatile private var activeTtsLocale: Locale? = null
    private var generation = 0
    private val pending = mutableListOf<String>()
    private val am by lazy { KiteApp.app.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private val main = Handler(Looper.getMainLooper())
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attrs).build()
    private var speaking = 0
    /** Screenshot runs: never a sound. */
    var silent = false
    /**
     * The phone has nothing to speak with: no text-to-speech app, or none with an English voice.
     * GrapheneOS can come like that. The drive screen says so, instead of a drive in silence.
     */
    var missing by mutableStateOf(false)
    /** Last Cloud Neural TTS failure for Settings diagnostics; null when the last attempt was healthy. */
    var lastCloudTtsError by mutableStateOf<String?>(null)
    /** True once a Cloud Neural utterance actually played through on this device. */
    var lastCloudTtsUsed by mutableStateOf(false)

    private fun defaultUiLocale(): Locale = if (czechUi) Locale.forLanguageTag("cs-CZ")
        else Locale.getDefault().takeIf { it.language == "en" } ?: if (Fmt.yards) Locale.UK else Locale.US

    fun warmUp() {
        val selected = defaultUiLocale()
        if (tts != null && language == selected) return
        if (tts != null) {
            stop()
            tts?.shutdown()
            ready = false
            activeTtsLocale = null
        }
        language = selected
        val request = ++generation
        tts = TextToSpeech(KiteApp.app) { status ->
            if (request != generation) return@TextToSpeech
            if (status != TextToSpeech.SUCCESS) { noVoice(); return@TextToSpeech }
            val t = tts ?: return@TextToSpeech
            // Off the main thread: this callback comes on it, and asking the speech app for its voices
            // can take several seconds (Google's sends back a long list). Done here it froze Kite at launch
            // long enough for Android to report it as not responding.
            Thread { setUp(t, selected, request) }.start()
        }
    }

    /** Language, best voice, speed and listener, on a background thread; then queued words are spoken. */
    private fun setUp(t: TextToSpeech, lang: Locale, request: Int) {
        runCatching {
            t.setAudioAttributes(attrs)
            val ok = runCatching {
                t.setLanguage(lang) >= TextToSpeech.LANG_AVAILABLE ||
                    lang.language == "en" && (t.setLanguage(Locale.UK) >= TextToSpeech.LANG_AVAILABLE ||
                        t.setLanguage(Locale.US) >= TextToSpeech.LANG_AVAILABLE)
            }.getOrDefault(false)
            if (!ok) { noVoice(request); return }
            activeTtsLocale = lang
            // The best-sounding voice installed for that language that works offline.
            runCatching {
                t.voices?.filter { it.locale == t.voice?.locale && !it.isNetworkConnectionRequired && "notinstalled" !in it.features }
                    ?.maxByOrNull { it.quality }?.let { t.voice = it }
            }
            t.setSpeechRate(0.97f)
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) { main.post { speakingNow = true } }
                override fun onDone(id: String?) = finished(id)
                @Deprecated("old API") override fun onError(id: String?) = finished(id)
                override fun onStop(id: String?, interrupted: Boolean) = finished(id)
            })
        }.onFailure { noVoice(request); return }
        main.post {
            // Kite may have given up on this one meanwhile (no voice found): only the current one counts.
            if (tts !== t) return@post
            missing = false
            ready = true
            val waiting = pending.toList()
            pending.clear()
            waiting.forEach { say(it) }
        }
    }

    /** Nothing to speak with: say so on screen, and try again from scratch next time (one may be installed by then). */
    private fun noVoice(request: Int = generation) {
        main.post {
            if (request != generation) return@post
            Log.i("KiteVoice", "no text-to-speech voice")
            runCatching { tts?.shutdown() }
            tts = null
            ready = false
            pending.clear()
            missing = true
        }
    }

    /** The phone's own page for choosing a text-to-speech voice. */
    fun openSettings(c: Context) {
        val open = { action: String -> runCatching { c.startActivity(android.content.Intent(action).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess }
        if (!open("com.android.settings.TTS_SETTINGS")) open(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
    }

    var speakingNow by mutableStateOf(false)
        private set
    private val waiters = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.CompletableDeferred<Unit>>()

    private fun finished(utteranceId: String? = null) {
        utteranceId?.let { waiters.remove(it)?.complete(Unit) }
        main.postDelayed({
            speaking = maxOf(0, speaking - 1)
            if (speaking == 0 && tts?.isSpeaking != true) {
                speakingNow = false
                am.abandonAudioFocusRequest(focus)
            }
        }, 300)
    }

    val isSpeaking: Boolean get() = tts?.isSpeaking == true

    private val audioExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()

    @Volatile private var activeAudioTrack: AudioTrack? = null
    @Volatile private var activeMediaPlayer: MediaPlayer? = null
    @Volatile private var cloudSpeaking = false

    /** Lists all installed & Google Neural/Network voices for [languagePrefix] (e.g. "cs" or "en"). */
    fun availableVoices(languagePrefix: String): List<VoiceOption> {
        val t = tts ?: return emptyList()
        val lang = languagePrefix.lowercase(Locale.ROOT)
        val raw = runCatching { t.voices }.getOrNull().orEmpty()
            .filter { v ->
                v.locale?.language.equals(lang, ignoreCase = true) &&
                    "notinstalled" !in v.features
            }
            .sortedWith(
                compareByDescending<TtsVoice> { it.quality }
                    .thenByDescending { it.isNetworkConnectionRequired }
                    .thenBy { it.name }
            )
        var neuralIdx = 0
        var offlineIdx = 0
        val langLabel = when (lang) {
            "cs" -> kt("Czech", "Čeština")
            "en" -> kt("English", "Angličtina")
            else -> lang.uppercase(Locale.ROOT)
        }
        return raw.map { v ->
            val neural = v.isNetworkConnectionRequired || v.quality >= TtsVoice.QUALITY_HIGH
            val kind = if (v.isNetworkConnectionRequired) {
                neuralIdx++
                "Neural $neuralIdx"
            } else {
                offlineIdx++
                val qualityTag = if (v.quality >= TtsVoice.QUALITY_HIGH) "HD" else "Offline"
                "$qualityTag $offlineIdx"
            }
            val region = v.locale?.country?.takeIf(String::isNotBlank)?.let { " ($it)" }.orEmpty()
            VoiceOption(
                id = v.name,
                label = "$langLabel$region · $kind",
                localeTag = v.locale?.toLanguageTag().orEmpty(),
                quality = v.quality,
                network = v.isNetworkConnectionRequired,
            )
        }
    }

    private fun pickBestTtsVoice(t: TextToSpeech, target: Locale, preferredId: String?, allowNetwork: Boolean): TtsVoice? {
        val voices = runCatching { t.voices }.getOrNull().orEmpty()
            .filter { "notinstalled" !in it.features }
        if (!preferredId.isNullOrBlank()) {
            voices.firstOrNull { it.name == preferredId }?.let { return it }
        }
        val langVoices = voices.filter { it.locale?.language.equals(target.language, ignoreCase = true) }
        val pool = if (allowNetwork) langVoices else langVoices.filter { !it.isNetworkConnectionRequired }
        return pool.sortedWith(
            compareByDescending<TtsVoice> { it.quality }
                .thenByDescending { it.isNetworkConnectionRequired }
                .thenByDescending { it.locale?.country.equals(target.country, ignoreCase = true) }
        ).firstOrNull() ?: langVoices.maxByOrNull { it.quality }
    }

    private fun applyTtsLocale(t: TextToSpeech, target: Locale, forAi: Boolean = false) {
        val preferredId = if (forAi) {
            runCatching {
                if (target.language == "cs") AppSettings.aiSystemVoiceCs else AppSettings.aiSystemVoiceEn
            }.getOrDefault("")
        } else ""
        if (activeTtsLocale?.language != target.language || forAi) {
            val res = runCatching { t.setLanguage(target) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
            if (res >= TextToSpeech.LANG_AVAILABLE) {
                runCatching {
                    pickBestTtsVoice(t, target, preferredId, allowNetwork = forAi)?.let { t.voice = it }
                }
                activeTtsLocale = target
            }
        }
        runCatching {
            if (forAi) {
                t.setSpeechRate(AppSettings.aiVoiceRate.coerceIn(0.80f, 1.30f))
                t.setPitch(AppSettings.aiVoicePitch.coerceIn(0.85f, 1.15f))
            } else {
                t.setSpeechRate(0.97f)
                t.setPitch(1.0f)
            }
        }
    }

    private suspend fun playCloudAudio(audio: MapAssistant.SynthesizedAudio): Boolean = withContext(Dispatchers.IO) {
        val isPcm = audio.mimeType.contains("pcm", ignoreCase = true) || audio.mimeType.contains("L16", ignoreCase = true)
        cloudSpeaking = true
        main.post { speakingNow = true }
        am.requestAudioFocus(focus)
        try {
            if (isPcm) {
                val sampleRate = audio.sampleRateHz.coerceIn(8000, 48000)
                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(4096)
                // A modest buffer (2× minimum): the old 256 KB buffer was drained in ~5 s of 2 ms writes
                // and stop() fired while ~85 ms of speech was still queued, clipping the end of words.
                val bufBytes = (minBuf * 2).coerceAtLeast(8192)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                activeAudioTrack = track
                track.play()
                var offset = 0
                val chunk = 4096
                while (offset < audio.bytes.size && cloudSpeaking) {
                    val len = minOf(chunk, audio.bytes.size - offset)
                    val written = track.write(audio.bytes, offset, len)
                    if (written <= 0) break
                    offset += written
                }
                // Drain fully: wait until every queued 16-bit frame has actually played (with a safety
                // timeout), plus a small tail, so speech never cuts off mid-word.
                if (cloudSpeaking) {
                    val totalFrames = offset / 2
                    val drainTimeoutMs = ((totalFrames.toLong() * 1000L) / sampleRate) + 1500L
                    val deadline = System.currentTimeMillis() + drainTimeoutMs
                    while (cloudSpeaking && track.playbackHeadPosition < totalFrames && System.currentTimeMillis() < deadline) {
                        kotlinx.coroutines.delay(35L)
                    }
                    kotlinx.coroutines.delay(120L)
                }
                runCatching { track.stop() }
                runCatching { track.release() }
                activeAudioTrack = null
                true
            } else {
                val tmp = File.createTempFile("kite_tts_", ".mp3", KiteApp.app.cacheDir)
                try {
                    tmp.writeBytes(audio.bytes)
                    val done = kotlinx.coroutines.CompletableDeferred<Boolean>()
                    val mp = MediaPlayer().apply {
                        setAudioAttributes(attrs)
                        setDataSource(tmp.absolutePath)
                        setOnCompletionListener { done.complete(true) }
                        setOnErrorListener { _, _, _ -> done.complete(false); true }
                        prepare()
                        start()
                    }
                    activeMediaPlayer = mp
                    val ok = kotlinx.coroutines.withTimeoutOrNull(40_000L) { done.await() } ?: false
                    runCatching { mp.stop() }
                    runCatching { mp.release() }
                    activeMediaPlayer = null
                    ok
                } finally {
                    runCatching { tmp.delete() }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("KiteVoice", "Cloud neural TTS playback failed, falling back to system TTS", e)
            false
        } finally {
            cloudSpeaking = false
            activeAudioTrack?.let { runCatching { it.stop(); it.release() } }
            activeAudioTrack = null
            activeMediaPlayer?.let { runCatching { it.stop(); it.release() } }
            activeMediaPlayer = null
            main.post {
                if (speaking == 0 && tts?.isSpeaking != true) {
                    speakingNow = false
                    am.abandonAudioFocusRequest(focus)
                }
            }
        }
    }

    /** Says [text] and suspends until speech finishes (or is interrupted) — used by Conversational Voice AI. */
    suspend fun sayAndWait(
        text: String,
        urgent: Boolean = true,
        languageTag: String? = null,
        aiProfile: AiProfile? = null,
    ) {
        val clean = text.trim()
        if (clean.isEmpty() || silent) return
        val useCloud = runCatching { AppSettings.aiVoiceEngine == AiVoiceEngine.CLOUD_NEURAL }.getOrDefault(false)
        if (useCloud && aiProfile != null && aiProfile.valid) {
            val cloudVoice = runCatching { AppSettings.aiCloudVoiceName }.getOrDefault("Aoede")
            val res = withContext(Dispatchers.IO) {
                MapAssistant.synthesizeSpeechDetailed(aiProfile, clean, cloudVoice)
            }
            val audio = res.audio
            if (audio != null && playCloudAudio(audio)) {
                main.post {
                    lastCloudTtsUsed = true
                    lastCloudTtsError = null
                }
                return
            } else {
                main.post {
                    lastCloudTtsUsed = false
                    lastCloudTtsError = res.error ?: "Cloud audio playback failed"
                }
            }
        }
        val requestedLocale = languageTag?.takeIf(String::isNotBlank)?.let { tag ->
            when {
                tag.startsWith("cs", ignoreCase = true) -> Locale.forLanguageTag("cs-CZ")
                tag.startsWith("en", ignoreCase = true) -> if (Fmt.yards) Locale.UK else Locale.US
                else -> Locale.forLanguageTag(tag)
            }
        }
        warmUp()
        // Wait briefly for TTS engine to initialize on cold start.
        var tries = 0
        while (!ready && !missing && tries < 25) {
            kotlinx.coroutines.delay(100)
            tries++
        }
        val t = tts
        if (t == null || !ready) return
        val targetLocale = requestedLocale ?: defaultUiLocale()
        val effectiveCzech = targetLocale.language == "cs"
        val said = if (effectiveCzech) clean else SpokenText.forVoice(clean)
        val id = "kite${System.nanoTime()}"
        val done = kotlinx.coroutines.CompletableDeferred<Unit>()
        waiters[id] = done
        speaking++
        main.post { speakingNow = true }
        val mode = if (urgent) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        audioExecutor.execute {
            runCatching {
                applyTtsLocale(t, targetLocale, forAi = true)
                am.requestAudioFocus(focus)
                val status = t.speak(said, mode, null, id)
                if (status != TextToSpeech.SUCCESS) {
                    finished(id)
                }
            }.onFailure {
                finished(id)
            }
        }
        try {
            kotlinx.coroutines.withTimeoutOrNull(35_000L) { done.await() }
        } finally {
            waiters.remove(id)
        }
    }

    /** Says [text]; [urgent] cuts off whatever is being said first. */
    fun say(text: String, urgent: Boolean = false) {
        val said = if (czechUi) text else SpokenText.forVoice(text)
        // Logged even when silent, so a test drive can be checked afterwards.
        Log.i("KiteVoice", "say: $said")
        if (silent) return
        warmUp()
        val t = tts
        if (t == null || !ready) { pending.add(text); return }
        val targetLocale = defaultUiLocale()
        speaking++
        val mode = if (urgent) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val id = "kite${System.nanoTime()}"
        audioExecutor.execute {
            runCatching {
                applyTtsLocale(t, targetLocale)
                am.requestAudioFocus(focus)
                t.speak(said, mode, null, id)
            }
        }
    }

    fun stop() {
        pending.clear()
        cloudSpeaking = false
        activeAudioTrack?.let { runCatching { it.pause(); it.flush(); it.stop(); it.release() } }
        activeAudioTrack = null
        activeMediaPlayer?.let { runCatching { it.stop(); it.release() } }
        activeMediaPlayer = null
        tts?.stop()
        speaking = 0
        speakingNow = false
        waiters.values.forEach { it.complete(Unit) }
        waiters.clear()
        am.abandonAudioFocusRequest(focus)
    }

    /** A phone (or WhatsApp, Signal...) call is going on. */
    val onCall: Boolean
        get() = am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION || am.mode == AudioManager.MODE_RINGTONE

    private val tone by lazy { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 85) }.getOrNull() }

    /** A short tone before a camera warning, the way Waze does it. */
    fun chime() {
        if (silent) return
        am.requestAudioFocus(focus)
        tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 220)
        main.postDelayed({ if (!isSpeaking) am.abandonAudioFocusRequest(focus) }, 600)
    }

    /** A warning buzz, like the iPhone's. */
    fun buzz() {
        val v = KiteApp.app.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        if (Build.VERSION.SDK_INT >= 29) v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK))
        else v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 40, 80, 40), -1))
    }
}
