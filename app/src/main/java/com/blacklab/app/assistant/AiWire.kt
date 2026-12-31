package com.blacklab.app.assistant

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** How the last local-AI reply went: which server and model answered, how fast, and whether it had to load first. */
data class AiSpeed(
    val server: String = "",
    val model: String = "",
    val tokPerSec: Double = 0.0,
    val seconds: Double = 0.0,
    val loadSeconds: Double = 0.0,
    val cold: Boolean = false,
    val route: String = "",
    val at: Long = 0,
) {
    /** "ff4 · ff4-chat · 31 tok/s" (+ "· warmed up in 38 s" after a cold load). */
    val label: String get() = listOfNotNull(
        server.takeIf { it.isNotBlank() },
        model.substringBefore(":latest").takeIf { it.isNotBlank() },
        tokPerSec.takeIf { it > 0 }?.let { "${it.toInt()} tok/s" },
        if (cold && loadSeconds > 0) "warmed up in ${loadSeconds.toInt()} s" else null,
        route.takeIf { it == "quick" || it == "deep" }?.let { "$it model" },
    ).joinToString(" · ")
}

/**
 * The wire format shared by BlackLab Desktop (the companion) and the AI gateway on an AI server (ff4):
 * a Bearer key, JSON in, and for streaming one JSON object per line —
 * {"model", "route", "loading"} first, then {"delta"}…, then {"done": true, "text", "tok_s", …} (or {"error"}).
 * An older companion that doesn't stream answers with one plain {"text"} object, which counts as done.
 */
internal object AiWire {

    fun speedOf(j: JSONObject, serverFallback: String = ""): AiSpeed? {
        if (!j.has("tok_s") && !j.has("seconds")) return null
        return AiSpeed(
            server = j.optString("server").ifBlank { serverFallback },
            model = j.optString("model"),
            tokPerSec = j.optDouble("tok_s", 0.0),
            seconds = j.optDouble("seconds", 0.0),
            loadSeconds = j.optDouble("load_s", 0.0),
            cold = j.optBoolean("cold"),
            route = j.optString("route"),
            at = System.currentTimeMillis(),
        )
    }

    /** What the user should see of a reply in progress: the answer after "ANSWER:", nothing for a "COMMAND:" line. */
    fun visible(raw: String): String {
        val t = raw.trimStart()
        if (t.isEmpty()) return ""
        if ("ANSWER:".startsWith(t.uppercase()) || "COMMAND:".startsWith(t.uppercase())) return "" // still deciding which it is
        if (t.uppercase().startsWith("COMMAND:")) return ""
        val i = t.indexOf("ANSWER:", ignoreCase = true)
        return (if (i >= 0) t.substring(i + 7) else t).trimStart()
    }

    private fun open(url: String, token: String?, connectMs: Int, readMs: Int): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = connectMs
            readTimeout = readMs
            setRequestProperty("Authorization", "Bearer " + (token ?: ""))
            setRequestProperty("X-BlackLab-Phone", android.os.Build.MODEL ?: "phone")
        }

    private fun check(c: HttpURLConnection): Int {
        val code = c.responseCode
        if (code == 401 || code == 403) throw SecurityException("rejected")
        return code
    }

    /**
     * POSTs [body] + "stream": true and reads the reply line by line. [onText] gets the whole visible reply so far
     * (not just the newest piece), [onNote] a status such as "Warming up ff4-chat…" (null clears it).
     * Returns the final object: {"text", "model", "tok_s", …}. Throws on a network error or an {"error"} line.
     */
    fun stream(url: String, token: String?, body: JSONObject, readTimeoutMs: Int, onText: (String) -> Unit, onNote: (String?) -> Unit): JSONObject {
        val c = open(url, token, 2_000, readTimeoutMs)
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.put("stream", true).toString().toByteArray()) }
            val code = check(c)
            if (code !in 200..299) {
                val err = c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw IllegalStateException(runCatching { JSONObject(err).optString("error") }.getOrNull()?.takeIf { it.isNotBlank() } ?: "HTTP $code")
            }
            val raw = StringBuilder()
            c.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (line.isBlank()) continue
                    val j = JSONObject(line)
                    when {
                        j.has("error") -> throw IllegalStateException(j.optString("error"))
                        j.has("delta") -> {
                            if (raw.isEmpty()) onNote(null)
                            raw.append(j.optString("delta"))
                            onText(visible(raw.toString()))
                        }
                        j.optBoolean("done") || (j.has("text") && !j.has("delta")) -> { onNote(null); return j }
                        j.optBoolean("loading") -> onNote("Warming up ${j.optString("model").substringBefore(":latest")}…")
                    }
                }
            }
            onNote(null)
            return JSONObject().put("text", raw.toString())
        } finally {
            c.disconnect()
        }
    }

    /** POSTs [body] and returns the audio bytes, or null when the server has no voice for it (204) or fails. */
    fun audio(url: String, token: String?, body: JSONObject, timeoutMs: Int): ByteArray? {
        val c = open(url, token, 2_000, timeoutMs)
        return try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            if (check(c) != 200) null else c.inputStream.use { it.readBytes() }.takeIf { it.size > 200 }
        } catch (e: java.io.IOException) {
            null
        } finally {
            c.disconnect()
        }
    }
}
