package com.blacklab.app.assistant

import com.blacklab.app.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
 * The desktop's local AI (Ollama, through the BlackLab Desktop companion) as a brain for the phone.
 *
 * Transport: the companion listens on 127.0.0.1 only; `./daddyshome` (and the companion itself)
 * run `adb reverse tcp:8770 tcp:8770`, so the phone reaches it at http://127.0.0.1:8770 over USB —
 * or over Wi-Fi when the phone is paired with Wireless debugging. No network port is opened on the
 * computer. Every request carries a shared token that `./daddyshome` provisions into the encrypted
 * key store; the companion rejects anything without it.
 *
 * When it's reachable, every on-device AI feature (assistant, summaries, Talk, Ask my files,
 * meeting actions, Brainstorm tools) uses the bigger desktop model; when it isn't, they fall back
 * to Gemini Nano and then the offline rules — so the assistant always works.
 */
object DesktopAi {
    enum class State(val label: String) { NOT_PAIRED("Not paired — run ./daddyshome on the computer"), OFF("Turned off"), CHECKING("Checking…"), ONLINE("Connected"), OFFLINE("Computer not reachable") }

    /** [server]: the AI server's short name ("ff4") when the companion uses one on another machine, else blank;
     *  [serverLabel] what it is ("Alienware Area-51 R5"); [loaded] the models it has in memory right now. */
    data class Status(val state: State = State.CHECKING, val model: String = "", val models: List<String> = emptyList(), val host: String = "", val checkedAt: Long = 0, val latencyMs: Long = 0, val note: String = "",
                      val server: String = "", val serverLabel: String = "", val loaded: List<String> = emptyList())

    /** How the last local-AI reply went (server, model, tok/s, cold load) — shown under replies and in settings. */
    val speed = MutableStateFlow<AiSpeed?>(null)

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()
    @Volatile private var app: AppContainer? = null
    private val lock = Mutex()
    const val DEFAULT_URL = "http://127.0.0.1:8770"

    /** Wakes the link check early (network change, app opened); the loop below does the work. */
    private val wake = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)

    fun init(container: AppContainer) {
        if (app != null) return
        app = container
        com.blacklab.app.link.AgentOps.load(container.context)
        container.appScope.launch {
            while (true) {
                val was = _status.value.state
                probe()
                if (_status.value.state == State.ONLINE) runCatching { DesktopJobs.sync(container) }
                if (_status.value.state == State.ONLINE) runCatching { com.blacklab.app.link.AgentOps.refresh(container) }
                if (was != State.ONLINE && _status.value.state == State.ONLINE) android.util.Log.i("DesktopAi", "computer reachable ${_status.value.note}")
                if ((was == State.ONLINE) != (_status.value.state == State.ONLINE)) com.blacklab.app.link.AgentOps.notifySurfaces(container.context)
                val wait = if (_status.value.state == State.ONLINE) (if (DesktopJobs.jobs.value.isNotEmpty() || DesktopJobs.outbox.value > 0) 20_000L else 60_000L) else 12_000L
                kotlinx.coroutines.withTimeoutOrNull(wait) { wake.receive() }
            }
        }
        // Wi-Fi, cellular or Tailscale coming up (or going away): check the computer right away
        runCatching {
            val cm = container.context.getSystemService(android.net.ConnectivityManager::class.java)
            cm.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) { kick() }
                override fun onLost(network: android.net.Network) { kick() }
                override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) { if (_status.value.state != State.ONLINE) kick() }
            })
        }
    }

    /** Re-check the computer now (and send anything waiting in the outbox once it answers). */
    fun kick() { wake.trySend(Unit) }

    private val enabled: Boolean get() = app?.settings?.current?.asstDesktopAi ?: false
    private fun token(): String? = app?.secrets?.get(Secrets.DESKTOP_AI)
    /** The address that answered last (USB or Tailscale); calls go there until a probe finds otherwise. */
    @Volatile private var active: String? = null
    private fun routes(): List<String> = candidates(app?.secrets?.get(Secrets.DESKTOP_AI_URL), app?.secrets?.get(Secrets.DESKTOP_AI_TAILNET_URL))
    private fun base(): String = active ?: routes().first()

    private val tailnetHost = Regex("^(100\\.(6[4-9]|[7-9]\\d|1[01]\\d|12[0-7])\\.\\d{1,3}\\.\\d{1,3}|[a-z0-9-]+(\\.[a-z0-9-]+)*\\.ts\\.net)$")

    /**
     * Where to look for the computer: the USB link (adb reverse) first, then its Tailscale address
     * (./daddyshome provisions it when the companion's tailnet listener is on). The shared key goes to
     * whichever answers, so the Tailscale URL is used only if it really names a tailnet host.
     */
    fun candidates(usbUrl: String?, tailnetUrl: String?): List<String> {
        val usb = (usbUrl?.takeIf { it.isNotBlank() } ?: DEFAULT_URL).trimEnd('/')
        val tail = tailnetUrl?.trim()?.trimEnd('/')?.takeIf { isTailnetUrl(it) }
        return listOfNotNull(usb, tail).distinct()
    }

    /** True for http://<Tailscale address or *.ts.net name>[:port] — the only remote places a BlackLab key is sent. */
    fun isTailnetUrl(u: String): Boolean =
        runCatching { java.net.URI(u) }.getOrNull()?.let { it.scheme == "http" && it.host != null && tailnetHost.matches(it.host.lowercase()) } == true

    private val handOff = Regex("^(?:on (?:my |the )?(?:desktop|computer|pc|laptop)\\b|(?:ask|tell|have) (?:my |the )?(?:desktop|computer|pc|laptop)\\b|(?:desktop|computer)[:,])")
    private val bare = Regex("^(?:what'?s|whats|how'?s|hows|check|show)?\\s*(?:the |my )?(?:desktop|computer|pc|laptop)(?:'?s)? (?:ai|brain|model|llm|assistant)(?: status| connection)?$|^(?:desktop|computer) (?:status|connection)$|^(?:is|are) (?:the |my )?(?:desktop|computer|pc|laptop)(?:'?s)? (?:ai )?(?:up|down)$")
    private val aiNoun = Regex("\\b(?:desktop|computer|pc|laptop)(?:'?s)? (?:ai|brain|model|llm|assistant|link|connection)\\b")
    private val noun = Regex("\\b(?:desktop|computer|pc|laptop)(?:'?s)?\\b")
    private val stateWord = Regex("\\b(?:status|state|connected|connection|online|offline|reachable|unreachable|working|running|linked|paired|available|up|down|alive|there|doing|ok|okay)\\b|\\b(?:what|which) model\\b")
    private val linkWord = Regex("\\b(?:connected|connection|online|offline|reachable|unreachable|linked|paired)\\b")
    private val machineTopic = Regex("\\b(?:disk|space|storage|files?|folders?|downloads?|cpu|ram|memory|gpu|battery|temp(?:erature)?|apps?|uptime|process(?:es)?)\\b")

    /**
     * True when [l] (lowercased, normalized) asks whether the desktop AI / link is up — "what's the status of
     * the desktop AI", "is my computer online" — rather than handing the computer a request
     * ("ask my desktop how much disk space is left").
     */
    fun isStatusQuestion(l: String): Boolean {
        val q = l.trim().trimEnd('?', '!', '.').trim()
        if (handOff.containsMatchIn(q)) return false
        if (bare.containsMatchIn(q)) return true
        if (aiNoun.containsMatchIn(q) && stateWord.containsMatchIn(q)) return true
        return noun.containsMatchIn(q) && linkWord.containsMatchIn(q) && !machineTopic.containsMatchIn(q)
    }

    /** True when requests should go to the desktop right now. */
    val usable: Boolean get() = enabled && _status.value.state == State.ONLINE

    suspend fun probe(): Status = withContext(Dispatchers.IO) {
        val s = when {
            !enabled -> Status(State.OFF)
            token() == null -> Status(State.NOT_PAIRED)
            else -> {
                val t0 = System.currentTimeMillis()
                // the first route that answers wins (USB, then Tailscale); a rejected key stops the search
                // USB answers in milliseconds; Tailscale over cellular can take a few seconds to wake
                val tried = routes().asSequence().map { url -> url to runCatching { call("GET", "/phone/status", null, if (url.contains("127.0.0.1") || url.contains("localhost")) 1_500 else 4_000, url) } }
                    .firstOrNull { (_, r) -> r.isSuccess || r.exceptionOrNull() is SecurityException } ?: (base() to Result.failure(java.io.IOException("unreachable")))
                if (tried.second.isSuccess) active = tried.first
                tried.second.fold(
                    onSuccess = { j ->
                        val models = j.optJSONArray("models")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
                        val srv = j.optJSONObject("server")
                        val loaded = srv?.optJSONArray("loaded")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("name") } }.orEmpty()
                        if (j.optBoolean("ollama")) Status(State.ONLINE, j.optString("model"), models, j.optString("host"), System.currentTimeMillis(), System.currentTimeMillis() - t0,
                            server = if (srv?.optBoolean("remote") == true) srv.optString("name") else "", serverLabel = srv?.optString("label").orEmpty(), loaded = loaded)
                            .let { st -> if (tried.first != routes().first()) st.copy(note = "via Tailscale") else st }
                        else Status(State.OFFLINE, note = "The companion is up but Ollama isn't — run ./daddyshome", checkedAt = System.currentTimeMillis())
                    },
                    onFailure = { e -> Status(State.OFFLINE, note = if (e is SecurityException) "The computer rejected this phone's key — run ./daddyshome again" else "", checkedAt = System.currentTimeMillis()) },
                )
            }
        }
        _status.value = s
        s
    }

    /** Single-turn generation on the desktop model. Null when it isn't reachable or fails (callers fall back). */
    suspend fun generate(prompt: String, temperature: Float, maxTokens: Int, timeoutMs: Long = 90_000): String? {
        if (!usable) return null
        return lock.withLock {
            withContext(Dispatchers.IO) {
                runCatching {
                    callAny("POST", "/phone/generate", JSONObject().put("prompt", prompt).put("temperature", temperature.toDouble()).put("max_tokens", maxTokens), timeoutMs.toInt())
                        .also { j -> AiWire.speedOf(j, _status.value.server)?.let { speed.value = it } }
                        .optString("text").trim().takeIf { it.isNotBlank() }
                }.getOrElse { kick(); null } // one slow or failed reply isn't "offline": re-check instead of guessing
            }
        }
    }

    /**
     * [generate], streamed: [onText] gets the visible reply so far as the computer writes it, [onNote] "Warming up…"
     * while the model loads. Null when the computer isn't reachable or fails (callers fall back, as with [generate]).
     */
    suspend fun generateStream(prompt: String, temperature: Float, maxTokens: Int, onText: (String) -> Unit, onNote: (String?) -> Unit,
                               timeoutMs: Long = 120_000): String? {
        if (!usable) return null
        return lock.withLock {
            withContext(Dispatchers.IO) {
                runCatching {
                    val body = JSONObject().put("prompt", prompt).put("temperature", temperature.toDouble()).put("max_tokens", maxTokens)
                    val j = AiWire.stream(base() + "/phone/generate", token(), body, timeoutMs.toInt(), onText, onNote)
                    AiWire.speedOf(j, _status.value.server)?.let { speed.value = it }
                    j.optString("text").trim().takeIf { it.isNotBlank() }
                }.getOrElse { onNote(null); kick(); null }
            }
        }
    }

    /** The AI server's own voice (Kokoro on ff4, through the companion): MP3 bytes, or null when there isn't one. */
    suspend fun speech(text: String, voice: String = ""): ByteArray? {
        if (!usable) return null
        return withContext(Dispatchers.IO) {
            AiWire.audio(base() + "/phone/tts", token(), JSONObject().put("text", text).apply { if (voice.isNotBlank()) put("voice", voice) }, 30_000)
        }
    }

    data class ModelReply(val text: String?, val label: String, val model: String, val error: String? = null)

    /**
     * One prompt to a model the user picked in the assistant's menu — Claude (through the computer's Claude
     * subscription) or one of the computer's local models. Never throws: a failure comes back as [ModelReply.error].
     */
    suspend fun generateWith(modelId: String, prompt: String, temperature: Float, maxTokens: Int, timeoutMs: Long = 200_000): ModelReply {
        if (!usable && probe().state != State.ONLINE) return ModelReply(null, Models.label(modelId), modelId, "your computer isn't reachable")
        return withContext(Dispatchers.IO) {
            runCatching {
                val j = callAny("POST", "/phone/generate", JSONObject().put("prompt", prompt).put("temperature", temperature.toDouble())
                    .put("max_tokens", maxTokens).put("model", modelId), timeoutMs.toInt())
                val text = j.optString("text").trim().takeIf { it.isNotBlank() }
                val model = j.optString("model")
                ModelReply(text, j.optString("label").ifBlank { if (modelId.startsWith("claude:")) Models.prettyClaude(model) else model.ifBlank { Models.label(modelId) } }, model,
                    if (text == null) "no reply" else null)
            }.getOrElse { e -> ModelReply(null, Models.label(modelId), modelId, e.message ?: e.javaClass.simpleName) }
        }
    }

    data class DesktopReply(val text: String, val source: String)

    /** Hands a request to the desktop assistant itself (files, apps, system status on the computer). */
    suspend fun ask(text: String): DesktopReply? {
        if (!usable && probe().state != State.ONLINE) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val j = callAny("POST", "/phone/ask", JSONObject().put("text", text), 180_000)
                DesktopReply(j.optString("text"), j.optString("source", "Desktop"))
            }.getOrNull()
        }
    }

    /** Executes a specific tool on the desktop assistant (execute_command, find_files, vault_search, nightjar_camera, etc.) */
    suspend fun executeTool(name: String, arguments: JSONObject = JSONObject()): JSONObject? {
        if (!usable && probe().state != State.ONLINE) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                callAny("POST", "/phone/tool", JSONObject().put("name", name).put("arguments", arguments), 120_000)
            }.getOrNull()
        }
    }


    /** How to SSH into the BlackLab computer (5.18 Terminal): its Tailscale address, login name and host name, from
     *  /phone/status. Null when the computer isn't reachable or its companion is older than 1.14. */
    data class SshInfo(val tailnetUrl: String, val user: String, val name: String)

    suspend fun sshInfo(): SshInfo? = withContext(Dispatchers.IO) {
        if (!enabled || token() == null) return@withContext null
        runCatching {
            val j = callAny("GET", "/phone/status", null, 6_000).optJSONObject("ssh") ?: return@runCatching null
            SshInfo(j.optString("tailnet"), j.optString("user"), j.optString("name")).takeIf { it.tailnetUrl.isNotBlank() && it.user.isNotBlank() }
        }.getOrNull()
    }

    /** For DesktopJobs: one authenticated call to the companion (throws on failure). */
    internal fun request(method: String, path: String, body: JSONObject?, timeoutMs: Int): JSONObject = callAny(method, path, body, timeoutMs)

    /**
     * [call] on the route that answered last, then on the other one if the connection itself failed (USB unplugged
     * mid-session while Tailscale is up, or the other way round). A rejected key or an HTTP error is not retried.
     */
    private fun callAny(method: String, path: String, body: JSONObject?, timeoutMs: Int): JSONObject {
        val first = base()
        try { return call(method, path, body, timeoutMs, first) } catch (e: java.io.IOException) {
            for (url in routes().filter { it != first }) {
                val r = runCatching { call(method, path, body, timeoutMs, url) }
                if (r.isSuccess) { active = url; kick(); return r.getOrThrow() }
                if (r.exceptionOrNull() is SecurityException) throw r.exceptionOrNull()!!
            }
            kick()
            throw e
        }
    }

    /** Streams a file to the companion's inbox and returns its upload id, or null if the computer refused it. */
    internal fun upload(file: java.io.File): String? {
        val c = URL(base() + "/phone/upload?name=" + java.net.URLEncoder.encode(file.name, "UTF-8")).openConnection() as HttpURLConnection
        return try {
            c.requestMethod = "POST"
            c.connectTimeout = 3_000
            c.readTimeout = 600_000
            c.doOutput = true
            c.setFixedLengthStreamingMode(file.length())
            c.setRequestProperty("Authorization", "Bearer " + (token() ?: ""))
            c.setRequestProperty("X-BlackLab-Phone", android.os.Build.MODEL ?: "phone")
            c.setRequestProperty("Content-Type", "application/octet-stream")
            file.inputStream().use { inp -> c.outputStream.use { inp.copyTo(it, 1 shl 16) } }
            if (c.responseCode !in 200..299) null
            else JSONObject(c.inputStream.bufferedReader().use { it.readText() }).optString("upload").takeIf { it.isNotBlank() }
        } finally {
            c.disconnect()
        }
    }

    private fun call(method: String, path: String, body: JSONObject?, timeoutMs: Int, at: String = base()): JSONObject {
        val c = URL(at + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = minOf(timeoutMs, 2_000)
            c.readTimeout = timeoutMs
            c.setRequestProperty("Authorization", "Bearer " + (token() ?: ""))
            c.setRequestProperty("X-BlackLab-Phone", android.os.Build.MODEL ?: "phone")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            if (code == 401 || code == 403) throw SecurityException("rejected")
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IllegalStateException(runCatching { JSONObject(text).optString("error") }.getOrNull()?.takeIf { it.isNotBlank() } ?: "HTTP $code")
            return JSONObject(text.ifBlank { "{}" })
        } finally {
            c.disconnect()
        }
    }
}
