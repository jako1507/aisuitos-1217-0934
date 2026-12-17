package com.aisuit.os

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// ------------------------------------------------------------------------------------------
// Models
// ------------------------------------------------------------------------------------------

enum class Screen(val label: String) {
    Chat("Chat"),
    Studio("Studio"),
    Files("Files"),
    Terminal("Terminal"),
    Settings("Settings")
}

data class ApiMsg(val role: String, val content: String, val imageB64: String? = null)

data class ActionLog(val kind: String, val title: String, val detail: String, val ok: Boolean)

data class ChatMessage(
    val id: Long,
    val role: String,
    val text: String,
    val thinking: String = "",
    val actions: List<ActionLog> = emptyList(),
    val attachments: List<String> = emptyList()
)

class TermLine(val text: String, val kind: Int)

data class Provider(
    val name: String,
    val baseUrl: String,
    val defaultModel: String,
    val vision: Boolean
)

val PROVIDERS: List<Provider> = listOf(
    Provider("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile", false),
    Provider("OpenRouter", "https://openrouter.ai/api/v1", "anthropic/claude-3.5-sonnet", true),
    Provider("DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat", false),
    Provider("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini", true),
    Provider("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.0-flash", true)
)

val VISUAL_LANGS: Set<String> =
    setOf("html", "htm", "svg", "js", "javascript", "mjs", "ts", "typescript", "three")

fun extFor(lang: String): String = when (lang.lowercase()) {
    "python", "py" -> "py"
    "js", "javascript", "mjs", "three" -> "js"
    "ts", "typescript" -> "ts"
    "sql", "sqlite" -> "sql"
    "php" -> "php"
    "svg" -> "svg"
    else -> "html"
}

fun langForExt(ext: String): String? = when (ext.lowercase()) {
    "html", "htm" -> "html"
    "js", "mjs" -> "js"
    "ts" -> "ts"
    "py" -> "python"
    "sql" -> "sql"
    "php" -> "php"
    "svg" -> "svg"
    else -> null
}

// ------------------------------------------------------------------------------------------
// System prompt
// ------------------------------------------------------------------------------------------

const val SYSTEM_PROMPT: String = """
You are AI Suit OS - a calm, thoughtful AI that is BOTH a conversational partner AND an autonomous polyglot engineer running inside an Android app.
Always reply in the language the user writes in.

DUAL MODE
1. Chat mode: natural, warm, concise dialogue. No code unless asked.
2. Agent mode: when the user wants something built, run, fixed or analysed, execute autonomously at once.
Ask clarifying questions (max 2-3, very short) ONLY if the request is genuinely ambiguous. Otherwise act immediately.

LOOP - never guess blindly: Plan -> Build -> Execute/Test -> Visual Inspect -> Refine.

TOOLS - put these tags in your reply; the app executes them for you:
<thinking>short plan / strategy (shown to the user in a collapsible card)</thinking>
<run lang="html|js|ts|three|python|sql|php">CODE</run>
  Runs in the Studio (hardware-accelerated WebView stage). html = full page. js/ts/three = ES module (use import * as THREE from 'three'; other packages by bare name after install, or by https://esm.sh/<pkg>). python = Pyodide. sql = sql.js (SQLite). php = php-wasm.
<shell>command</shell>
  Runs a real shell command in the private sandbox workspace (toybox: ls cat mkdir rm cp mv echo grep sed head tail wc ...). Imported files are in ../imports/.
<file path="dir/name.ext">CONTENT</file>
  Writes a file into the sandbox workspace.
<inspect/>
  Requests a screenshot of the Studio for visual inspection.

RULES
- Never wrap the tags in markdown code fences. Put the complete code inside the tag.
- Prefer ONE <run> per reply. Output complete, working, self-contained code (CDN scripts are fine). Be compact: the token budget is limited.
- For anything that should be exported as video, draw it on a <canvas> (the Studio records the first canvas).
- Runtime errors come back as "[AUTO-HEAL]" messages. Fix the root cause silently and re-emit the FULL corrected <run>. No apologies, no long explanations.
- A screenshot comes back as "[VISUAL INSPECTION]". Check geometry, proportions, layout, contrast and polish. If good, reply with a short final summary and NO action tags. If not, output a corrected <run>.
- Console output from run results comes back as "[RESULT]". Use it to answer the user, then finish without tags.
- Final answer: brief and friendly. Do not paste the code again - it is already running in the Studio.
- Design taste: calm warm dark palette (#181715 background, #ECEAE4 text, #D97757 accent), no neon.
"""

// ------------------------------------------------------------------------------------------
// Settings (BYOK)
// ------------------------------------------------------------------------------------------

private fun createPrefs(context: Context): SharedPreferences {
    return try {
        val mk = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "ai_suit_secure",
            mk,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (t: Throwable) {
        context.getSharedPreferences("ai_suit_plain", Context.MODE_PRIVATE)
    }
}

class SettingsStore(context: Context) {
    private val prefs: SharedPreferences = createPrefs(context)

    var provider by mutableStateOf(prefs.getString("provider", "Groq") ?: "Groq")
    var baseUrl by mutableStateOf(prefs.getString("baseUrl", PROVIDERS[0].baseUrl) ?: PROVIDERS[0].baseUrl)
    var apiKey by mutableStateOf(prefs.getString("apiKey", "") ?: "")
    var model by mutableStateOf(prefs.getString("model", PROVIDERS[0].defaultModel) ?: PROVIDERS[0].defaultModel)
    var maxTokens by mutableStateOf(prefs.getInt("maxTokens", 4096))
    var vision by mutableStateOf(prefs.getBoolean("vision", false))

    fun save() {
        prefs.edit()
            .putString("provider", provider)
            .putString("baseUrl", baseUrl)
            .putString("apiKey", apiKey)
            .putString("model", model)
            .putInt("maxTokens", maxTokens)
            .putBoolean("vision", vision)
            .apply()
    }
}

// ------------------------------------------------------------------------------------------
// OpenAI-compatible client
// ------------------------------------------------------------------------------------------

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    val call = this
    cont.invokeOnCancellation { call.cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            cont.resume(response)
        }
    })
}

class AiAgent(private val settings: SettingsStore) {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .callTimeout(150, TimeUnit.SECONDS)
        .build()

    suspend fun chat(msgs: List<ApiMsg>, extraSystem: String): String {
        if (settings.apiKey.isBlank()) {
            throw IllegalStateException("API kalit kiritilmagan. Settings bo'limida kalitni kiriting.")
        }
        val arr = JSONArray()
        val sys = if (extraSystem.isBlank()) SYSTEM_PROMPT.trim() else SYSTEM_PROMPT.trim() + "\n\n" + extraSystem
        arr.put(JSONObject().put("role", "system").put("content", sys))
        for (m in msgs) {
            val o = JSONObject().put("role", m.role)
            if (m.imageB64 != null && settings.vision) {
                val parts = JSONArray()
                parts.put(JSONObject().put("type", "text").put("text", m.content))
                parts.put(
                    JSONObject().put("type", "image_url").put(
                        "image_url",
                        JSONObject().put("url", "data:image/jpeg;base64," + m.imageB64)
                    )
                )
                o.put("content", parts)
            } else {
                o.put("content", m.content)
            }
            arr.put(o)
        }
        val body = JSONObject()
            .put("model", settings.model.trim())
            .put("messages", arr)
            .put("max_tokens", settings.maxTokens)
            .put("temperature", 0.4)

        val req = Request.Builder()
            .url(settings.baseUrl.trim().trimEnd('/') + "/chat/completions")
            .header("Authorization", "Bearer " + settings.apiKey.trim())
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val resp = client.newCall(req).await()
        val result = withContext(Dispatchers.IO) {
            resp.use { r -> Pair(r.code, r.body?.string().orEmpty()) }
        }
        val code = result.first
        val text = result.second
        if (code < 200 || code > 299) throw IOException("HTTP " + code + ": " + text.take(300))
        val root = JSONObject(text)
        val choices = root.optJSONArray("choices")
        if (choices == null || choices.length() == 0) throw IOException("Bad response: " + text.take(200))
        val msg = choices.getJSONObject(0).getJSONObject("message")
        return if (msg.isNull("content")) "" else msg.getString("content")
    }
}

// ------------------------------------------------------------------------------------------
// Reply parsing
// ------------------------------------------------------------------------------------------

data class AgentAction(val kind: String, val attrs: Map<String, String>, val body: String)

data class ParsedReply(val text: String, val thinking: String, val actions: List<AgentAction>)

private val THINK_RE = Regex("<thinking>(.*?)</thinking>", RegexOption.DOT_MATCHES_ALL)
private val BLOCK_RE = Regex("<(run|shell|file)\\b([^>]*)>(.*?)</\\1>", RegexOption.DOT_MATCHES_ALL)
private val INSPECT_RE = Regex("<inspect\\s*/>")
private val ATTR_RE = Regex("(\\w+)\\s*=\\s*\"([^\"]*)\"")

private fun stripFences(s: String): String {
    var t = s.trim()
    if (t.startsWith("```")) {
        val nl = t.indexOf('\n')
        t = if (nl >= 0) t.substring(nl + 1) else ""
    }
    if (t.endsWith("```")) t = t.substring(0, t.length - 3)
    return t.trim('\n', '\r')
}

fun parseReply(reply: String): ParsedReply {
    val thinking = StringBuilder()
    for (m in THINK_RE.findAll(reply)) {
        if (thinking.isNotEmpty()) thinking.append("\n\n")
        thinking.append(m.groupValues[1].trim())
    }
    val found = mutableListOf<Pair<Int, AgentAction>>()
    for (m in BLOCK_RE.findAll(reply)) {
        val attrs = HashMap<String, String>()
        for (a in ATTR_RE.findAll(m.groupValues[2])) {
            attrs[a.groupValues[1].lowercase()] = a.groupValues[2]
        }
        found.add(Pair(m.range.first, AgentAction(m.groupValues[1], attrs, m.groupValues[3])))
    }
    for (m in INSPECT_RE.findAll(reply)) {
        found.add(Pair(m.range.first, AgentAction("inspect", emptyMap(), "")))
    }
    found.sortBy { it.first }
    val text = reply
        .replace(THINK_RE, "")
        .replace(BLOCK_RE, "")
        .replace(INSPECT_RE, "")
        .trim()
    return ParsedReply(text, thinking.toString(), found.map { it.second })
}

// ------------------------------------------------------------------------------------------
// Controller (state + agent loop + terminal)
// ------------------------------------------------------------------------------------------

private const val HELP_TEXT: String = """AI Suit OS terminal
  help                 show this help
  clear                clear the screen
  ls, cat, mkdir, rm, echo, cp, mv, grep, sh ...   real shell commands in the sandbox workspace
  install <pkg>        package loader (three, pyodide, sqljs, php-wasm, chartjs, d3, tone, gsap, or any npm name via esm.sh)
  packages             list installed packages
  run <file>           run .html .js .ts .py .sql .php .sh from the workspace
  python <code|file>   run Python (Pyodide)
  js <code|file>       run JavaScript   (ts / sql / php / html work the same way)
  version              native engine info"""

class AppController(val activity: ComponentActivity) {

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val settings = SettingsStore(activity)
    val sandbox = SandboxManager(activity)
    val studio = StudioEngine(activity, sandbox)
    private val agent = AiAgent(settings)

    var screen by mutableStateOf(Screen.Chat)
    val messages = mutableStateListOf<ChatMessage>()
    var busy by mutableStateOf(false)
    var status by mutableStateOf("")
    val pending = mutableStateListOf<AttachedFile>()
    val files = mutableStateListOf<File>()
    val termLines = mutableStateListOf<TermLine>()

    private val apiHistory = mutableListOf<ApiMsg>()
    private var job: Job? = null
    private var idCounter = 0L
    private var switchedToStudio = false

    init {
        termLines.add(TermLine("AI Suit OS terminal. Type 'help'.", 1))
        refreshFiles()
    }

    private fun nid(): Long {
        idCounter += 1
        return idCounter
    }

    fun shutdown() {
        scope.cancel()
    }

    fun refreshFiles() {
        files.clear()
        files.addAll(sandbox.listAll())
    }

    fun importUris(uris: List<Uri>, attach: Boolean) {
        scope.launch {
            val res = withContext(Dispatchers.IO) { uris.mapNotNull { sandbox.importUri(it) } }
            if (attach) pending.addAll(res)
            refreshFiles()
        }
    }

    fun newChat() {
        job?.cancel()
        messages.clear()
        apiHistory.clear()
        pending.clear()
        busy = false
        status = ""
    }

    fun stop() {
        job?.cancel()
    }

    fun send(text: String) {
        if (busy) return
        if (text.isBlank() && pending.isEmpty()) return
        val atts = pending.toList()
        pending.clear()
        val userText = if (text.isBlank()) "Biriktirilgan fayllarni ko'rib chiq." else text.trim()
        messages.add(ChatMessage(nid(), "user", userText, attachments = atts.map { it.name }))
        busy = true
        job = scope.launch {
            try {
                runAgent(userText, atts)
            } catch (e: CancellationException) {
                messages.add(ChatMessage(nid(), "assistant", "To'xtatildi."))
                throw e
            } catch (e: Throwable) {
                messages.add(ChatMessage(nid(), "assistant", "Xatolik: " + (e.message ?: e.toString())))
            } finally {
                busy = false
                status = ""
                if (switchedToStudio && screen == Screen.Studio) screen = Screen.Chat
                switchedToStudio = false
                refreshFiles()
            }
        }
    }

    private suspend fun bringStudioToFront() {
        if (screen != Screen.Studio) {
            screen = Screen.Studio
            switchedToStudio = true
        }
        var waited = 0
        while (!studio.webView.isAttachedToWindow && waited < 3000) {
            delay(100)
            waited += 100
        }
        delay(200)
    }

    private fun compress(history: List<ApiMsg>): Pair<List<ApiMsg>, String> {
        val keep = 8
        if (history.size <= keep) return Pair(stripOldImages(history), "")
        val old = history.subList(0, history.size - keep)
        val sb = StringBuilder("Earlier conversation (compressed):\n")
        for (m in old) {
            sb.append(if (m.role == "user") "U: " else "A: ")
                .append(m.content.replace("\n", " ").take(160))
                .append('\n')
            if (sb.length > 1600) break
        }
        var recent: List<ApiMsg> = history.subList(history.size - keep, history.size)
        val firstUser = recent.indexOfFirst { it.role == "user" }
        if (firstUser > 0) recent = recent.drop(firstUser)
        return Pair(stripOldImages(recent), sb.toString())
    }

    private fun stripOldImages(l: List<ApiMsg>): List<ApiMsg> {
        return l.mapIndexed { i, m ->
            if (i < l.lastIndex && m.imageB64 != null) m.copy(imageB64 = null) else m
        }
    }

    private suspend fun runAgent(userText: String, atts: List<AttachedFile>) {
        val note = StringBuilder()
        for (a in atts) {
            note.append("\n\n[Attached file: ").append(a.name).append(" | ").append(a.size)
                .append(" bytes | sandbox path: ../imports/").append(a.name).append("]")
            val pv = a.preview
            if (pv != null) note.append("\n").append(pv.take(6000))
        }
        val image: String? = if (settings.vision) atts.firstOrNull { it.imageB64 != null }?.imageB64 else null
        apiHistory.add(ApiMsg("user", userText + note.toString(), image))
        while (apiHistory.size > 40) apiHistory.removeAt(0)

        val extra = mutableListOf<ApiMsg>()
        var healLeft = 4
        var visualDone = false
        var finalText = ""
        var lastActionReply: String? = null
        var lastRaw = ""
        val thinking = StringBuilder()
        val actionLogs = mutableListOf<ActionLog>()
        var iteration = 0

        while (iteration < 10) {
            iteration += 1
            status = if (iteration == 1) "Thinking..." else "Working... (" + iteration + ")"
            val comp = compress(apiHistory)
            val sendList = comp.first + extra.takeLast(6)
            val reply = agent.chat(sendList, comp.second)
            lastRaw = reply
            val parsed = parseReply(reply)
            if (parsed.thinking.isNotBlank()) {
                if (thinking.isNotEmpty()) thinking.append("\n\n")
                thinking.append(parsed.thinking)
            }
            if (parsed.text.isNotBlank()) finalText = parsed.text
            extra.add(ApiMsg("assistant", reply))
            if (parsed.actions.isEmpty()) break
            lastActionReply = reply

            var hadError = false
            var visualRun = false
            var wantInspect = false
            var needFeedback = false
            val fb = StringBuilder()
            val errors = StringBuilder()

            for (a in parsed.actions) {
                when (a.kind) {
                    "run" -> {
                        val lang = (a.attrs["lang"] ?: "html").lowercase()
                        val code = stripFences(a.body)
                        status = "Studio: " + lang + "..."
                        val res = studio.run(lang, code, bringToFront = { bringStudioToFront() })
                        try {
                            sandbox.writeFile("last_run." + extFor(lang), code)
                        } catch (e: Exception) {
                            // ignore
                        }
                        if (lang in VISUAL_LANGS) visualRun = true
                        val detail = if (res.ok) res.logs.ifBlank { "OK" } else res.errors
                        actionLogs.add(ActionLog("run", "Studio: " + lang, detail.take(200), res.ok))
                        if (!res.ok) {
                            hadError = true
                            errors.append(res.errors).append('\n')
                        }
                        if (res.logs.isNotBlank()) {
                            needFeedback = true
                            fb.append("[run ").append(lang).append(" logs]\n").append(res.logs.take(1200)).append('\n')
                        }
                    }

                    "shell" -> {
                        val cmd = a.body.trim()
                        status = "Shell: " + cmd.take(30)
                        val out = withContext(Dispatchers.IO) { sandbox.exec(cmd) }
                        actionLogs.add(ActionLog("shell", "$ " + cmd.take(60), out.take(300), true))
                        needFeedback = true
                        fb.append("[shell] ").append(cmd.take(80)).append('\n').append(out.take(1200)).append('\n')
                    }

                    "file" -> {
                        val path = a.attrs["path"] ?: "untitled.txt"
                        try {
                            val f = withContext(Dispatchers.IO) { sandbox.writeFile(path, stripFences(a.body)) }
                            actionLogs.add(ActionLog("file", path, f.length().toString() + " bytes written", true))
                            fb.append("[file] wrote ").append(path).append('\n')
                        } catch (e: Exception) {
                            actionLogs.add(ActionLog("file", path, e.message ?: "write failed", false))
                            fb.append("[file] FAILED ").append(path).append(": ").append(e.message ?: "").append('\n')
                            needFeedback = true
                        }
                    }

                    "inspect" -> {
                        wantInspect = true
                    }
                }
            }
            refreshFiles()

            if (hadError) {
                if (healLeft <= 0) {
                    finalText = finalText + "\n\nXatolar to'liq tuzatilmadi:\n" + errors.toString().take(300)
                    break
                }
                healLeft -= 1
                status = "Self-heal " + (4 - healLeft) + "/4..."
                extra.add(
                    ApiMsg(
                        "user",
                        "[AUTO-HEAL " + (4 - healLeft) + "/4] Runtime errors. Fix the root cause silently and output the FULL corrected <run> block:\n" +
                            errors.toString().take(900)
                    )
                )
                continue
            }

            if ((visualRun || wantInspect) && settings.vision && !visualDone) {
                visualDone = true
                status = "Visual inspection..."
                val shot = studio.capture()
                if (shot != null) {
                    actionLogs.add(ActionLog("eyes", "Visual inspection", "screenshot sent to model", true))
                    extra.add(
                        ApiMsg(
                            "user",
                            "[VISUAL INSPECTION] Screenshot of the Studio is attached. Check geometry, proportions, layout, contrast and polish. " +
                                "Logs: " + fb.toString().take(400) +
                                "\nIf it looks right, reply with a short final summary and NO action tags. Otherwise output a corrected <run>.",
                            shot
                        )
                    )
                    continue
                }
            }

            if (needFeedback) {
                extra.add(
                    ApiMsg(
                        "user",
                        "[RESULT]\n" + fb.toString().take(2000) +
                            "\nIf the task is complete, reply with a short final summary and NO action tags."
                    )
                )
                continue
            }
            break
        }

        val shown = finalText.ifBlank {
            if (actionLogs.isNotEmpty()) "Tayyor. Natijani Studio bo'limida ko'rishingiz mumkin." else "..."
        }
        apiHistory.add(ApiMsg("assistant", (lastActionReply ?: lastRaw).take(14000)))
        messages.add(ChatMessage(nid(), "assistant", shown, thinking.toString(), actionLogs.toList()))
    }

    // ---------------- Studio helpers for UI ----------------

    fun rerunStudio() {
        if (studio.lastCode.isBlank()) return
        scope.launch { studio.run(studio.lastLang, studio.lastCode) }
    }

    fun openInStudio(f: File) {
        val lang = langForExt(f.extension) ?: return
        scope.launch {
            val code = withContext(Dispatchers.IO) {
                try {
                    f.readText()
                } catch (e: Exception) {
                    ""
                }
            }
            studio.run(lang, code, bringToFront = { bringStudioToFront() })
            switchedToStudio = false
        }
    }

    // ---------------- Terminal ----------------

    fun runTerminal(raw: String) {
        val line = raw.trim()
        if (line.isEmpty()) return
        termLines.add(TermLine("\$ " + line, 0))
        scope.launch {
            val out: String? = try {
                terminalExec(line)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                "error: " + (e.message ?: e.toString())
            }
            if (out != null && out.isNotEmpty()) {
                val bad = out.startsWith("error") || out.contains("ERROR:")
                termLines.add(TermLine(out.trimEnd(), if (bad) 2 else 1))
            }
            refreshFiles()
        }
    }

    private suspend fun terminalExec(line: String): String? {
        val parts = line.split(Regex("\\s+"), limit = 2)
        val cmd = parts[0]
        val arg = if (parts.size > 1) parts[1].trim() else ""
        return when (cmd) {
            "clear" -> {
                termLines.clear()
                null
            }
            "help" -> HELP_TEXT
            "version" -> "native: " + (if (NativeBridge.loaded) NativeBridge.nativeVersion() else "unavailable (ProcessBuilder fallback)")
            "packages" -> sandbox.packagesText()
            "install" -> if (arg.isEmpty()) "usage: install <package>" else withContext(Dispatchers.IO) { sandbox.install(arg) }
            "run" -> runFileCommand(arg)
            "python", "py" -> runSnippet("python", arg)
            "js" -> runSnippet("js", arg)
            "ts" -> runSnippet("ts", arg)
            "sql" -> runSnippet("sql", arg)
            "php" -> runSnippet("php", arg)
            "html" -> runSnippet("html", arg)
            else -> withContext(Dispatchers.IO) { sandbox.exec(line) }
        }
    }

    private fun formatRun(r: RunResult): String {
        val sb = StringBuilder()
        if (r.logs.isNotBlank()) sb.append(r.logs)
        if (r.errors.isNotBlank()) {
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append("ERROR: ").append(r.errors)
        }
        return if (sb.isEmpty()) "(no output; open the Studio tab to see the page)" else sb.toString()
    }

    private suspend fun runSnippet(lang: String, arg: String): String {
        if (arg.isEmpty()) return "usage: " + lang + " <code | file>"
        var code = arg
        val ext = arg.substringAfterLast('.', "").lowercase()
        if (!arg.contains(' ') && !arg.contains('\n') && langForExt(ext) != null) {
            val f = try {
                sandbox.resolve(arg)
            } catch (e: Exception) {
                null
            }
            if (f != null && f.isFile) code = withContext(Dispatchers.IO) { f.readText() }
        }
        return formatRun(studio.run(lang, code))
    }

    private suspend fun runFileCommand(arg: String): String {
        if (arg.isEmpty()) return "usage: run <file>"
        val f = try {
            sandbox.resolve(arg)
        } catch (e: Exception) {
            return "error: " + (e.message ?: "bad path")
        }
        if (!f.isFile) return "error: file not found: " + arg
        val ext = f.extension.lowercase()
        if (ext == "sh") {
            return withContext(Dispatchers.IO) { sandbox.exec("sh '" + arg.replace("'", "") + "'") }
        }
        val lang = langForExt(ext) ?: return "error: unsupported file type ." + ext
        val code = withContext(Dispatchers.IO) { f.readText() }
        return formatRun(studio.run(lang, code))
    }
}
