package com.blacklab.app.assistant

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Gemini Nano through ML Kit's Prompt API. The model lives in the system's AICore service
 * (Pixel 9 / 10 and newer), so it adds nothing to the APK and runs with no network.
 */
object Nano {
    enum class Status(val label: String) {
        UNKNOWN("Checking…"), AVAILABLE("Ready · on-device"), DOWNLOADABLE("Model not downloaded"),
        DOWNLOADING("Downloading model…"), UNAVAILABLE("Not supported on this device"), ERROR("Unavailable")
    }

    private val _status = MutableStateFlow(Status.UNKNOWN)
    val status: StateFlow<Status> = _status.asStateFlow()
    val downloadProgress = MutableStateFlow(0L)
    var modelName: String = ""
        private set

    private var model: GenerativeModel? = null
    private val lock = Mutex()

    private fun client(): GenerativeModel = model ?: Generation.getClient().also { model = it }

    suspend fun refresh(): Status {
        val s = runCatching {
            when (client().checkStatus()) {
                FeatureStatus.AVAILABLE -> Status.AVAILABLE
                FeatureStatus.DOWNLOADABLE -> Status.DOWNLOADABLE
                FeatureStatus.DOWNLOADING -> Status.DOWNLOADING
                else -> Status.UNAVAILABLE
            }
        }.getOrDefault(Status.ERROR)
        _status.value = s
        if (s == Status.AVAILABLE && modelName.isBlank()) modelName = runCatching { client().getBaseModelName() }.getOrDefault("")
        return s
    }

    fun download(scope: CoroutineScope = CoroutineScope(Dispatchers.IO)) {
        scope.launch {
            runCatching {
                client().download().collect { st ->
                    when (st) {
                        is DownloadStatus.DownloadStarted -> _status.value = Status.DOWNLOADING
                        is DownloadStatus.DownloadProgress -> { _status.value = Status.DOWNLOADING; downloadProgress.value = st.totalBytesDownloaded }
                        is DownloadStatus.DownloadCompleted -> refresh()
                        is DownloadStatus.DownloadFailed -> _status.value = Status.ERROR
                    }
                }
            }.onFailure { _status.value = Status.ERROR }
        }
    }

    /** True when some model can answer: the desktop's local AI when reachable, the home AI server directly, else Gemini Nano on the phone. */
    val ready: Boolean get() = _status.value == Status.AVAILABLE || DesktopAi.usable || AiServer.usable || Gemini.textEnabled
    val onDevice: Boolean get() = _status.value == Status.AVAILABLE

    /** Which engine answers right now, for "source" labels. */
    val engine: String get() = when {
        DesktopAi.usable -> DesktopAi.status.value.let { d -> (if (d.server.isNotBlank()) d.server else "Desktop AI") + " · ${d.model.substringBefore(":latest").ifBlank { "local model" }}" }
        AiServer.usable -> AiServer.status.value.let { a -> "${a.name} (direct) · ${a.model.substringBefore(":latest").ifBlank { "local model" }}" }
        Gemini.prefer || (!onDevice && Gemini.textEnabled) -> Gemini.label
        else -> "Gemini Nano · on-device"
    }
    val engineShort: String get() = when {
        DesktopAi.usable -> DesktopAi.status.value.server.ifBlank { "Desktop AI" }
        AiServer.usable -> AiServer.status.value.name
        Gemini.prefer || (!onDevice && Gemini.textEnabled) -> "Gemini (cloud)"
        else -> "Gemini Nano"
    }

    /**
     * Single-turn generation: the desktop model when it's reachable (bigger, faster on a GPU), then
     * Gemini Nano on the phone. Returns null when neither is available or both time out.
     */
    suspend fun generate(prompt: String, temperature: Float = 0.3f, maxTokens: Int = 320, timeoutMs: Long = 25_000,
                         onText: ((String) -> Unit)? = null, onNote: (String?) -> Unit = {}): String? {
        if (DesktopAi.usable) (if (onText != null) DesktopAi.generateStream(prompt, temperature, maxTokens, onText, onNote)
                               else DesktopAi.generate(prompt, temperature, maxTokens))?.let { return it }
        // the computer is away: the home AI server (ff4) answers directly over Tailscale
        if (AiServer.usable) AiServer.generate(prompt, temperature, maxTokens, onText, onNote)?.let { return it }
        if (Gemini.prefer) Gemini.generate(prompt, temperature, maxTokens)?.let { return it }
        if (_status.value != Status.AVAILABLE && refresh() != Status.AVAILABLE) return if (Gemini.textEnabled) Gemini.generate(prompt, temperature, maxTokens) else null
        return lock.withLock {
            withTimeoutOrNull(timeoutMs) {
                runCatching {
                    val req = generateContentRequest(TextPart(prompt)) {
                        this.temperature = temperature
                        this.topK = 16
                        this.maxOutputTokens = maxTokens
                    }
                    client().generateContent(req).candidates.firstOrNull()?.text?.trim()
                }.getOrNull()
            }
        } ?: if (Gemini.textEnabled && !Gemini.prefer) Gemini.generate(prompt, temperature, maxTokens) else null
    }
}
