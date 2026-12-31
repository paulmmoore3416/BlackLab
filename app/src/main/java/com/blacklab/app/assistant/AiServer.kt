package com.blacklab.app.assistant

import com.blacklab.app.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * The home AI server itself (ff4, the Alienware), straight over Tailscale — the assistant's brain when the
 * BlackLab computer can't be reached (laptop asleep, off, or away from it).
 *
 * The server runs `desktop/ai-gateway` (a tiny gateway in front of its Ollama and Kokoro, listening on its Tailscale
 * address only) with its own key, provisioned like the desktop's (BlackLab/.provision/keys.json: "ai_server",
 * "ai_server_url"). It only thinks and speaks: files, vault, jobs and tools stay with the computer, so
 * [DesktopAi.usable] is untouched and everything that needs the computer still says it's away.
 */
object AiServer {
    enum class State(val label: String) { NOT_SET("Not set up"), OFF("Turned off"), STANDBY("Standing by — the computer is answering"), ONLINE("Connected directly"), OFFLINE("Not reachable") }

    data class Status(val state: State = State.NOT_SET, val name: String = "", val label: String = "", val model: String = "", val latencyMs: Long = 0, val checkedAt: Long = 0)

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()
    @Volatile private var app: AppContainer? = null
    private val lock = Mutex()

    private fun url(): String? = app?.secrets?.get(Secrets.AI_SERVER_URL)?.trim()?.trimEnd('/')?.takeIf { DesktopAi.isTailnetUrl(it) }
    private fun token(): String? = app?.secrets?.get(Secrets.AI_SERVER)
    private val enabled: Boolean get() = app?.settings?.current?.asstDesktopAi ?: false

    /** True when the assistant should think here: set up, reachable, and the computer isn't answering itself. */
    val usable: Boolean get() = enabled && !DesktopAi.usable && _status.value.state == State.ONLINE

    fun init(container: AppContainer) {
        if (app != null) return
        app = container
        container.appScope.launch {
            while (true) {
                probe()
                // only needed while the computer is away; then check often enough to notice the server coming back
                kotlinx.coroutines.delay(if (DesktopAi.usable) 60_000L else 20_000L)
            }
        }
    }

    suspend fun probe(): Status = withContext(Dispatchers.IO) {
        val u = url()
        val s = when {
            !enabled -> Status(State.OFF)
            u == null || token() == null -> Status(State.NOT_SET)
            DesktopAi.usable -> _status.value.copy(state = State.STANDBY)
            else -> {
                val t0 = System.currentTimeMillis()
                runCatching {
                    val c = URL("$u/phone/status").openConnection() as HttpURLConnection
                    try {
                        c.connectTimeout = 4_000
                        c.readTimeout = 4_000
                        c.setRequestProperty("Authorization", "Bearer " + token())
                        c.setRequestProperty("X-BlackLab-Phone", android.os.Build.MODEL ?: "phone")
                        if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
                        JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                    } finally { c.disconnect() }
                }.fold(
                    onSuccess = { j ->
                        val srv = j.optJSONObject("server")
                        if (j.optBoolean("ollama")) Status(State.ONLINE, srv?.optString("name").orEmpty().ifBlank { "AI server" }, srv?.optString("label").orEmpty(),
                            j.optString("model"), System.currentTimeMillis() - t0, System.currentTimeMillis())
                        else Status(State.OFFLINE, checkedAt = System.currentTimeMillis())
                    },
                    onFailure = { Status(State.OFFLINE, checkedAt = System.currentTimeMillis()) },
                )
            }
        }
        _status.value = s
        s
    }

    /** One reply from the server's model, streamed into [onText] when given. Null when it can't answer (callers fall back). */
    suspend fun generate(prompt: String, temperature: Float, maxTokens: Int, onText: ((String) -> Unit)? = null, onNote: (String?) -> Unit = {}): String? {
        if (!usable) return null
        val u = url() ?: return null
        return lock.withLock {
            withContext(Dispatchers.IO) {
                runCatching {
                    val body = JSONObject().put("prompt", prompt).put("temperature", temperature.toDouble()).put("max_tokens", maxTokens)
                    val j = AiWire.stream("$u/phone/generate", token(), body, 120_000, onText ?: {}, onNote)
                    AiWire.speedOf(j, _status.value.name)?.let { DesktopAi.speed.value = it.copy(route = "direct") }
                    j.optString("text").trim().takeIf { it.isNotBlank() }
                }.getOrElse { onNote(null); _status.value = _status.value.copy(state = State.OFFLINE); null }
            }
        }
    }

    /** The server's own voice (Kokoro): MP3 bytes, or null. */
    suspend fun speech(text: String, voice: String = ""): ByteArray? {
        if (!usable) return null
        val u = url() ?: return null
        return withContext(Dispatchers.IO) {
            AiWire.audio("$u/phone/tts", token(), JSONObject().put("text", text).apply { if (voice.isNotBlank()) put("voice", voice) }, 30_000)
        }
    }
}
