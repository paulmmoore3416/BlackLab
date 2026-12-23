package com.blacklab.app.link

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.room.InvalidationTracker
import com.blacklab.app.AppContainer
import com.blacklab.app.R
import com.blacklab.app.app
import com.blacklab.app.assistant.Origin
import com.blacklab.app.assistant.Secrets
import com.blacklab.app.assistant.toPublicJson
import com.blacklab.app.core.SettingsSchema
import com.blacklab.app.core.Time
import com.blacklab.app.data.TaskEntity
import com.blacklab.app.data.TaskOps
import com.blacklab.app.reminders.Notifications
import com.blacklab.app.ui.tasks.QuickParse
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

/**
 * Change tracking + lifecycle for the desktop link. [rev] increases whenever data or settings
 * change so BlackLab Desktop can long-poll /api/changes and refresh immediately.
 */
class LinkHub(private val app: AppContainer) {
    /**
     * Starts at the wall clock, not 1: the desktop keeps its last rev across phone app restarts, and a counter
     * that restarted at 1 left it long-polling for a rev it wouldn't see for hours. Anything older than
     * [baseline] predates this process and gets a full reload.
     */
    val baseline = Time.now()
    val rev = AtomicLong(baseline)
    val revFlow = MutableStateFlow(baseline)
    val sections = SectionRevs(baseline)
    val running = MutableStateFlow(false)
    val clients = MutableStateFlow<Map<String, Long>>(emptyMap()) // address -> last seen
    private var server: LinkServer? = null
    private var cloudJob: Job? = null

    /** Something in [changed] (snapshot sections, see [Sections]) changed. */
    fun bump(changed: Set<String>) {
        val r = rev.incrementAndGet()
        sections.mark(changed, r)
        revFlow.value = r
        scheduleCloudPush()
    }

    fun watch() {
        app.db.invalidationTracker.addObserver(object : InvalidationTracker.Observer(Sections.TABLES.keys.toTypedArray()) {
            override fun onInvalidated(tables: Set<String>) = bump(Sections.forTables(tables))
        })
        app.appScope.launch { app.settings.state.drop(1).collect { bump(Sections.SETTINGS) } }
        app.appScope.launch { app.assistant.messages.drop(1).collect { bump(Sections.ASSISTANT) } }
        LinkWatch.stores().forEach { s -> LinkWatch.launch(app.appScope, listOf(s.state)) { bump(Sections.forStore(s.name)) } }
    }

    /**
     * Pushes the snapshot to Google Drive at most 45 s after the first unpushed change. Not a resetting debounce:
     * a steady stream of changes (a drive's live readings) would otherwise postpone the push forever.
     */
    private fun scheduleCloudPush() {
        if (!app.settings.current.cloudSync) return
        if (cloudJob?.isActive == true) return
        cloudJob = app.appScope.launch { delay(45_000); CloudSync.sync(app) }
    }

    @Synchronized
    fun startServer() {
        val s = app.settings.current
        if (server?.matches(s.linkPort, s.linkLan, s.linkTailnet) == true) return
        server?.stop()
        server = LinkServer(app, s.linkPort, s.linkLan, s.linkTailnet).also { it.start() }
        running.value = true
    }

    @Synchronized
    fun stopServer() { server?.stop(); server = null; running.value = false }

    fun lanAddress(): String? {
        val cm = app.context.getSystemService(ConnectivityManager::class.java) ?: return null
        val lp: LinkProperties = cm.getLinkProperties(cm.activeNetwork) ?: return null
        return lp.linkAddresses.map { it.address }.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
    }

    /** This phone's Tailscale IPv4 address while the Tailscale app is connected. */
    fun tailnetAddress(): String? = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && LinkAccess.isTailnet(it) }?.hostAddress
    }.getOrNull()
}

/** Keeps the link server alive while BlackLab is in the background. */
class LinkService : Service() {
    companion object {
        fun sync(context: Context) {
            val i = Intent(context, LinkService::class.java)
            if (context.app.settings.current.linkEnabled) runCatching { ContextCompat.startForegroundService(context, i) }
            else context.stopService(i)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = applicationContext.app
        val s = app.settings.current
        if (!s.linkEnabled) { stopSelf(); return START_NOT_STICKY }
        val where = listOfNotNull(
            if (s.linkLan) app.link.lanAddress()?.let { "$it:${s.linkPort}" } ?: "Wi-Fi" else null,
            if (s.linkTailnet) app.link.tailnetAddress()?.let { "Tailscale $it:${s.linkPort}" } ?: "Tailscale" else null,
            "USB",
        ).joinToString(" · ").let { if (!s.linkLan && !s.linkTailnet) "USB (adb) only" else it }
        val n: Notification = NotificationCompat.Builder(this, Notifications.CH_LINK)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("BlackLab Desktop link")
            .setContentText("Listening on $where · pairing code in Settings")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(Notifications.openAppIntent(this, "settings", 7701))
            .build()
        startForeground(7701, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        app.link.startServer()
        return START_STICKY
    }

    override fun onDestroy() {
        applicationContext.app.link.stopServer()
        super.onDestroy()
    }
}

/**
 * A small HTTP/1.1 JSON API for BlackLab Desktop. Binds to localhost (reachable over USB with
 * `adb forward`) and, when allowed, to the Wi-Fi interface. Every call except /api/ping needs the
 * pairing code as a bearer token; repeated bad codes lock the client out for a minute.
 */
class LinkServer(private val app: AppContainer, private val port: Int, private val lan: Boolean, private val tailnet: Boolean = false) {
    private var socket: ServerSocket? = null
    // Bounded: long-polls hold a thread each, and a flood from the Wi-Fi side must not exhaust the phone
    private val pool = java.util.concurrent.ThreadPoolExecutor(2, 32, 30, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.SynchronousQueue())
    private val failures = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, Long>>()
    @Volatile private var stopped = false

    fun matches(port: Int, lan: Boolean, tailnet: Boolean) = !stopped && this.port == port && this.lan == lan && this.tailnet == tailnet

    fun start() {
        pool.execute {
            runCatching {
                val ss = ServerSocket()
                ss.reuseAddress = true
                // Tailscale's address can appear and change while we run, so bind everywhere and admit per connection
                ss.bind(InetSocketAddress(if (lan || tailnet) InetAddress.getByName("::") else InetAddress.getLoopbackAddress(), port))
                socket = ss
                while (!stopped) {
                    val c = ss.accept()
                    if (!LinkAccess.admit(c.inetAddress, c.localAddress, lan, tailnet)) { runCatching { c.close() }; continue }
                    try { pool.execute { runCatching { serve(c) }; runCatching { c.close() } } }
                    catch (_: java.util.concurrent.RejectedExecutionException) { runCatching { c.close() } }
                }
            }
        }
    }

    fun stop() {
        stopped = true
        runCatching { socket?.close() }
        pool.shutdownNow()
    }

    private class Req(val method: String, val path: String, val query: Map<String, String>, val headers: Map<String, String>, val body: String)

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
            if (sb.length > 8192) return null
        }
    }

    private fun serve(c: Socket) {
        c.soTimeout = 60_000
        val input = BufferedInputStream(c.getInputStream())
        val out = c.getOutputStream()
        val first = readLine(input) ?: return
        val parts = first.split(' ')
        if (parts.size < 2) return
        val headers = HashMap<String, String>()
        var count = 0
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            if (++count > 100) return
            val i = line.indexOf(':')
            if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
        }
        val len = headers["content-length"]?.toIntOrNull()?.coerceAtMost(4_000_000) ?: 0
        val body = if (len > 0) String(input.readNBytes(len), Charsets.UTF_8) else ""
        val target = parts[1]
        val path = target.substringBefore('?')
        val query = target.substringAfter('?', "").split('&').filter { it.contains('=') }
            .associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        val req = Req(parts[0].uppercase(), path, query, headers, body)
        val local = c.inetAddress.isLoopbackAddress
        val rawOrigin = headers["origin"]
        // Browsers send Origin on cross-site requests; only BlackLab Desktop's pages may call the API
        val sameOrigin = rawOrigin != null && headers["host"] != null && rawOrigin.removePrefix("http://") == headers["host"]
        if (rawOrigin != null && !sameOrigin && !LinkAccess.originAllowed(rawOrigin)) { respond(out, 403, err("Origin not allowed"), null); return }
        val origin = rawOrigin?.takeIf { LinkAccess.originAllowed(it) }

        if (req.method == "OPTIONS") { respond(out, 204, "", origin); return }
        if (path.startsWith("/s/")) {
            // Live Share guest links carry their own scoped token instead of the pairing code
            val r = runCatching { runBlocking { com.blacklab.app.brainstorm.LiveShare.serve(app, req.method, path, body) } }
                .getOrElse { com.blacklab.app.brainstorm.LiveShare.Response(500, "application/json", err("error").toByteArray()) }
            respondRaw(out, r.code, r.type, r.body)
            return
        }
        if (path == "/api/ping") {
            respond(out, 200, JSONObject().put("app", "BlackLab").put("version", com.blacklab.app.BuildConfig.VERSION_NAME).put("pairing", true).toString(), origin); return
        }

        val addr = c.inetAddress.hostAddress ?: "?"
        failures[addr]?.let { (n, t) -> if (n >= 8 && Time.now() - t < 60_000) { respond(out, 429, err("Too many wrong pairing codes. Wait a minute."), origin); return } }
        val token = headers["authorization"]?.removePrefix("Bearer ")?.trim()
        if (token == null || !MessageDigest.isEqual(token.uppercase().toByteArray(), app.secrets.linkToken().toByteArray())) {
            val (n, _) = failures[addr] ?: (0 to 0L)
            failures[addr] = (n + 1) to Time.now()
            respond(out, 401, err("Pairing code required"), origin); return
        }
        failures.remove(addr)
        app.link.clients.value = app.link.clients.value + (addr to Time.now())

        if (!local && LinkAccess.usbOnly(req.method, path)) { respond(out, 403, err("That needs the USB link (adb), not Wi-Fi"), origin); return }
        if (req.method == "GET" && path == "/api/file") { sendFile(out, req.query["path"].orEmpty(), origin); return }
        val (code, json) = runCatching { runBlocking { handle(req, local) } }.getOrElse { 500 to err(it.message ?: "error") }
        respond(out, code, json, origin)
    }

    private fun err(m: String) = JSONObject().put("error", m).toString()

    private suspend fun handle(r: Req, local: Boolean): Pair<Int, String> {
        val body = if (r.body.isNotBlank()) runCatching { JSONObject(r.body) }.getOrDefault(JSONObject()) else JSONObject()
        return when {
            r.method == "GET" && r.path == "/api/info" -> 200 to Snapshot.info(app).toString()
            r.method == "GET" && r.path == "/api/schema" -> 200 to JSONObject().put("sections", SettingsSchema.toJson()).toString()
            r.method == "GET" && r.path == "/api/settings" -> 200 to SettingsSchema.values(app.settings.prefs).toString()
            (r.method == "PUT" || r.method == "POST") && r.path == "/api/settings" -> {
                val refused = if (local) emptyList() else body.keys().asSequence().filter { it in LinkAccess.usbOnlySettings }.toList()
                refused.forEach { body.remove(it) }
                val applied = SettingsSchema.apply(app.settings, body)
                app.requestReminderSync()
                LinkService.sync(app.context)
                200 to JSONObject().put("applied", JSONArray(applied)).put("refused", JSONArray(refused)).put("values", SettingsSchema.values(app.settings.prefs)).toString()
            }
            r.method == "GET" && r.path == "/api/snapshot" -> 200 to Snapshot.build(app, Sections.parse(r.query["sections"])).toString()
            r.method == "GET" && r.path == "/api/changes" -> {
                // Long-poll: answers as soon as anything changes after `since`, with which sections did
                // (`changed: null` = reload everything: the client's rev is from before this process).
                val hub = app.link
                val since = r.query["since"]?.toLongOrNull() ?: 0
                val wait = (r.query["wait"]?.toLongOrNull() ?: 25).coerceIn(0, 50) * 1000
                if (since >= hub.baseline && since >= hub.rev.get()) withTimeoutOrNull(wait) { hub.revFlow.first { it > since } }
                val now = hub.rev.get()
                val changed = if (since > now) null else hub.sections.changedSince(since)
                200 to JSONObject().put("rev", now).put("changed", changed?.let { JSONArray(it.sorted()) } ?: JSONObject.NULL).toString()
            }
            r.method == "POST" && r.path == "/api/assistant" -> {
                val reply = app.assistant.handle(body.optString("text"), Origin.DESKTOP)
                if (body.optBoolean("speakOnPhone")) app.speaker.speak(reply.text)
                200 to JSONObject().put("text", reply.text).put("source", reply.source)
                    .put("links", JSONArray().apply { reply.links.forEach { put(JSONObject().put("label", it.label).put("route", it.route ?: "").put("url", it.url ?: "")) } })
                    .toString()
            }
            r.method == "GET" && r.path == "/api/assistant" -> 200 to JSONObject().put("messages", JSONArray().apply { app.assistant.messages.value.forEach { put(it.toPublicJson()) } }).toString()
            r.method == "POST" && r.path == "/api/assistant/clear" -> { app.assistant.clearHistory(); 200 to "{}" }
            r.method == "POST" && r.path == "/api/tasks" -> {
                val p = QuickParse.parse(body.optString("text"))
                val profile = body.optString("profile").ifBlank { app.settings.current.activeProfile.name }
                val id = TaskOps.save(app, TaskEntity(profile = profile, title = p.title, dueDay = p.dueDay?.toEpochDay(), dueMinute = p.dueMinute,
                    reminderAt = if (p.dueDay != null && p.dueMinute != null) Time.millis(p.dueDay, p.dueMinute) else null,
                    priority = p.priority, important = p.important, tags = p.tags.joinToString(","), repeatRule = p.repeat))
                200 to JSONObject().put("id", id).toString()
            }
            r.method == "POST" && r.path.matches(Regex("/api/tasks/\\d+/(complete|reopen)")) -> {
                val id = r.path.split('/')[3].toLong()
                val t = app.db.tasks().get(id) ?: return 404 to err("No such task")
                TaskOps.setCompleted(app, t, r.path.endsWith("complete"))
                200 to "{}"
            }
            // Brainstorm notes from the desktop: a new note (text or checklist) and ticking checklist items
            r.method == "POST" && r.path == "/api/notes" -> {
                val profile = body.optString("profile").ifBlank { app.settings.current.activeProfile.name }
                val items = body.optJSONArray("items")?.let { a -> (0 until a.length()).map { com.blacklab.app.brainstorm.NoteItem(a.optString(it).take(500)) } }.orEmpty().filter { it.text.isNotBlank() }
                val title = body.optString("title").take(200); val text = body.optString("body").take(20_000)
                if (title.isBlank() && text.isBlank() && items.isEmpty()) return 400 to err("Empty note")
                val id = com.blacklab.app.brainstorm.NoteOps.save(app, com.blacklab.app.data.NoteEntity(profile = profile, title = title, body = text,
                    checklist = items.isNotEmpty(), items = com.blacklab.app.brainstorm.NoteOps.itemsJson(items)))
                200 to JSONObject().put("id", id).toString()
            }
            r.method == "POST" && r.path.matches(Regex("/api/notes/\\d+/item")) -> {
                val n = app.db.notes().get(r.path.split('/')[3].toLong()) ?: return 404 to err("No such note")
                val list = com.blacklab.app.brainstorm.NoteOps.items(n).toMutableList()
                val i = body.optInt("index", -1)
                if (i !in list.indices) return 400 to err("No such item")
                list[i] = list[i].copy(done = body.optBoolean("done"))
                com.blacklab.app.brainstorm.NoteOps.save(app, n.copy(items = com.blacklab.app.brainstorm.NoteOps.itemsJson(list)))
                200 to "{}"
            }
            r.method == "POST" && r.path == "/api/secrets" -> {
                val set = ArrayList<String>()
                body.keys().forEach { k -> if (k in Secrets.provisionable) { app.secrets.put(k, body.optString(k)); set += k } }
                200 to JSONObject().put("set", JSONArray(set)).toString()
            }
            r.method == "POST" && r.path == "/api/backup" -> 200 to JSONObject().put("file", app.backups.backupNow().name).toString()
            r.method == "POST" && r.path == "/api/sync/cloud" -> 200 to JSONObject().put("ok", CloudSync.sync(app)).toString()
            r.method == "GET" && r.path == "/api/files" -> {
                val dir = safeFile(r.query["path"].orEmpty()) ?: return 400 to err("Bad path")
                200 to JSONObject().put("path", app.storage.relative(dir)).put("files", JSONArray().apply {
                    (dir.listFiles() ?: emptyArray()).filter { !it.name.startsWith(".") }.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })).forEach { f ->
                        put(JSONObject().put("name", f.name).put("dir", f.isDirectory).put("size", if (f.isFile) f.length() else 0).put("modified", f.lastModified())
                            .put("path", app.storage.relative(f)))
                    }
                }).toString()
            }
            else -> 404 to err("Unknown endpoint ${r.method} ${r.path}")
        }
    }

    /** Resolves a path inside the BlackLab folder, refusing anything that escapes it. */
    private fun safeFile(rel: String): File? {
        val root = app.storage.root.canonicalFile
        val f = File(root, rel.trimStart('/')).canonicalFile
        return if (f.path == root.path || f.path.startsWith(root.path + File.separator)) f else null
    }

    private fun sendFile(out: OutputStream, rel: String, origin: String?) {
        val f = safeFile(rel)?.takeIf { it.isFile } ?: run { respond(out, 404, err("No such file"), origin); return }
        val head = StringBuilder("HTTP/1.1 200 OK\r\n")
            .append("Content-Type: ${com.blacklab.app.core.Files.mime(f)}\r\n")
            .append("Content-Length: ${f.length()}\r\n")
            .append("Content-Disposition: attachment; filename=\"${f.name.replace("\"", "")}\"\r\n")
            .append(cors(origin)).append("Connection: close\r\n\r\n")
        out.write(head.toString().toByteArray())
        f.inputStream().use { it.copyTo(out) }
        out.flush()
    }

    private fun cors(origin: String?) = if (origin == null) "Vary: Origin\r\n" else "Access-Control-Allow-Origin: $origin\r\nVary: Origin\r\n" +
        "Access-Control-Allow-Methods: GET, POST, PUT, OPTIONS\r\nAccess-Control-Allow-Headers: Authorization, Content-Type\r\n" +
        "Access-Control-Allow-Private-Network: true\r\nAccess-Control-Max-Age: 600\r\n"

    /** Same-origin response for Live Share pages (no CORS; strict CSP; never cached). */
    private fun respondRaw(out: OutputStream, code: Int, type: String, bytes: ByteArray) {
        val status = when (code) { 200 -> "OK"; 400 -> "Bad Request"; 403 -> "Forbidden"; 404 -> "Not Found"; 410 -> "Gone"; 429 -> "Too Many Requests"; else -> "Error" }
        val head = "HTTP/1.1 $code $status\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\n" +
            "Content-Security-Policy: default-src 'none'; img-src 'self' data:; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'\r\n" +
            "X-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray())
        out.write(bytes)
        out.flush()
    }

    private fun respond(out: OutputStream, code: Int, json: String, origin: String?) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        val status = when (code) { 200 -> "OK"; 204 -> "No Content"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 404 -> "Not Found"; 429 -> "Too Many Requests"; else -> "Error" }
        val head = "HTTP/1.1 $code $status\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\n" +
            cors(origin) + "Connection: close\r\n\r\n"
        out.write(head.toByteArray())
        out.write(bytes)
        out.flush()
    }
}

/** Who may call the link, and what stays USB-only. Pure so it is unit-tested. */
object LinkAccess {
    private val loopback = Regex("^http://(127\\.0\\.0\\.1|localhost)(:\\d{1,5})?$")

    private val tailnetV6 = byteArrayOf(0xfd.toByte(), 0x7a, 0x11, 0x5c, 0xa1.toByte(), 0xe0.toByte()) // fd7a:115c:a1e0::/48

    /** Tailscale's address ranges: CGNAT 100.64.0.0/10 (also as an IPv4-mapped IPv6 address) and fd7a:115c:a1e0::/48. */
    fun isTailnet(a: InetAddress): Boolean {
        val b = a.address
        val mapped = b.size == 16 && (0 until 10).all { b[it] == 0.toByte() } && b[10] == 0xff.toByte() && b[11] == 0xff.toByte()
        val v4 = if (b.size == 4) b else if (mapped) b.copyOfRange(12, 16) else null
        return if (v4 != null) (v4[0].toInt() and 0xFF) == 100 && (v4[1].toInt() and 0xC0) == 0x40
        else b.copyOfRange(0, 6).contentEquals(tailnetV6)
    }

    /**
     * Which connections the link server talks to at all: USB (adb forward arrives on loopback) always; Wi-Fi peers
     * when "Allow Wi-Fi" is on; Tailscale peers when "Allow Tailscale" is on and both ends are tailnet addresses —
     * replies to a spoofed 100.x source go back through the tunnel, so a LAN device can't complete the handshake.
     */
    fun admit(remote: InetAddress, local: InetAddress, lan: Boolean, tailnet: Boolean): Boolean = when {
        remote.isLoopbackAddress -> true
        lan -> true
        tailnet -> isTailnet(remote) && isTailnet(local)
        else -> false
    }

    /** BlackLab Desktop: the GitHub Pages site or the local companion page. */
    /** BlackLab Desktop is served only by the companion on this computer (loopback); no hosted copy is trusted. */
    fun originAllowed(origin: String): Boolean = loopback.matches(origin)

    /**
     * Over Wi-Fi the link is plain HTTP, so anyone on the network who captures the pairing code could replay it.
     * These calls read files, write API keys or make backups, and only work over the USB (adb) link.
     */
    fun usbOnly(method: String, path: String): Boolean = when {
        path == "/api/file" || path == "/api/files" -> true
        method == "POST" && (path == "/api/secrets" || path == "/api/backup") -> true
        else -> false
    }

    /** Settings that can turn off protections or reroute the link — changed only over USB or on the phone. */
    val usbOnlySettings: Set<String> = setOf(
        com.blacklab.app.core.Keys.APP_LOCK, com.blacklab.app.core.Keys.LOCK_PROFESSIONAL, com.blacklab.app.core.Keys.LOCK_TIMEOUT,
        com.blacklab.app.core.Keys.WIDGET_PRIVACY, com.blacklab.app.core.Keys.SIG_CONFIRM,
        com.blacklab.app.core.Keys.LINK_ENABLED, com.blacklab.app.core.Keys.LINK_LAN, com.blacklab.app.core.Keys.LINK_TAILNET, com.blacklab.app.core.Keys.LINK_PORT,
        com.blacklab.app.core.Keys.CLOUD_SYNC,
    )
}
