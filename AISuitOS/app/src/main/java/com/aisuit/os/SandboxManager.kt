package com.aisuit.os

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AColor
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** JNI bridge to libnative-lib.so (C++ engine). Falls back gracefully if the library is missing. */
object NativeBridge {
    @Volatile
    var loaded: Boolean = false

    init {
        loaded = try {
            System.loadLibrary("native-lib")
            true
        } catch (t: Throwable) {
            false
        }
    }

    external fun nativeExec(command: String, workDir: String, timeoutSec: Int): String
    external fun nativeFileStats(path: String): String
    external fun nativeVersion(): String
}

data class AttachedFile(
    val name: String,
    val path: String,
    val size: Long,
    val mime: String,
    val preview: String?,
    val imageB64: String?
)

data class RunResult(val logs: String, val errors: String) {
    val ok: Boolean get() = errors.isBlank()
}

fun bitmapToJpegB64(src: Bitmap, maxSide: Int = 512, quality: Int = 60): String {
    val scale = minOf(1f, maxSide.toFloat() / maxOf(src.width, src.height).toFloat())
    val w = maxOf(1, (src.width * scale).toInt())
    val h = maxOf(1, (src.height * scale).toInt())
    val scaled = if (scale < 1f) Bitmap.createScaledBitmap(src, w, h, true) else src
    val bos = ByteArrayOutputStream()
    scaled.compress(Bitmap.CompressFormat.JPEG, quality, bos)
    if (scaled !== src) scaled.recycle()
    return Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
}

class SandboxManager(private val context: Context) {

    val root: File = File(context.filesDir, "sandbox").also { it.mkdirs() }
    val workspace: File = File(root, "workspace").also { it.mkdirs() }
    val imports: File = File(root, "imports").also { it.mkdirs() }
    private val pkgDir: File = File(root, "packages").also { it.mkdirs() }
    private val pkgFile: File = File(root, "packages.json")

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .build()

    companion object {
        val KNOWN: Map<String, String> = mapOf(
            "three" to "https://esm.sh/three@0.160.0",
            "pyodide" to "https://cdn.jsdelivr.net/pyodide/v0.26.1/full/pyodide.js",
            "sqljs" to "https://cdnjs.cloudflare.com/ajax/libs/sql.js/1.10.3/sql-wasm.js",
            "php-wasm" to "https://cdn.jsdelivr.net/npm/php-wasm/PhpWeb.mjs",
            "chartjs" to "https://esm.sh/chart.js@4.4.3/auto",
            "d3" to "https://esm.sh/d3@7.9.0",
            "tone" to "https://esm.sh/tone@15.0.4",
            "gsap" to "https://esm.sh/gsap@3.12.5",
            "matter-js" to "https://esm.sh/matter-js@0.19.0"
        )

        val TEXT_EXT: Set<String> = setOf(
            "py", "php", "cpp", "c", "h", "java", "kt", "js", "mjs", "ts", "html", "htm", "css",
            "sql", "json", "csv", "txt", "md", "xml", "yaml", "yml", "sh", "obj", "svg", "log",
            "ini", "toml"
        )
    }

    // ---------- Package loader ----------

    private fun readRegistry(): JSONObject = try {
        JSONObject(pkgFile.readText())
    } catch (e: Exception) {
        JSONObject()
    }

    fun installedPackages(): Map<String, String> {
        val obj = readRegistry()
        val out = LinkedHashMap<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            out[k] = obj.optString(k, "")
        }
        return out
    }

    fun packagesText(): String {
        val p = installedPackages()
        val sb = StringBuilder()
        sb.append("Installed packages:\n")
        if (p.isEmpty()) sb.append("  (none)\n")
        for ((k, v) in p) sb.append("  ").append(k).append("  ->  ").append(v).append('\n')
        sb.append("Built-in names: ").append(KNOWN.keys.joinToString(", "))
        return sb.toString()
    }

    /** Blocking. Call from Dispatchers.IO. */
    fun install(pkg: String): String {
        val name = pkg.trim()
        if (!Regex("^@?[A-Za-z0-9._-]+(/[A-Za-z0-9._-]+)?(@[A-Za-z0-9._-]+)?$").matches(name)) {
            return "install: invalid package name"
        }
        val url = KNOWN[name] ?: ("https://esm.sh/" + name)
        return try {
            val req = Request.Builder().url(url).header("User-Agent", "AiSuitOS/1.0").build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@use "install: " + name + " failed (HTTP " + resp.code + ")"
                }
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                File(pkgDir, safe + ".js").writeBytes(bytes)
                val obj = readRegistry()
                obj.put(name, url)
                pkgFile.writeText(obj.toString())
                "installed " + name + " (" + (bytes.size / 1024) + " KB) -> " + url
            }
        } catch (e: Exception) {
            "install: " + name + " failed: " + (e.message ?: e.toString())
        }
    }

    // ---------- Files ----------

    fun resolve(rel: String): File {
        val clean = rel.trim().trimStart('/')
        val f = File(workspace, clean).canonicalFile
        val base = workspace.canonicalPath
        if (f.path != base && !f.path.startsWith(base + File.separator)) {
            throw SecurityException("Path escapes sandbox: " + rel)
        }
        return f
    }

    fun writeFile(rel: String, content: String): File {
        val f = resolve(rel)
        f.parentFile?.mkdirs()
        f.writeText(content)
        return f
    }

    fun readFile(rel: String, max: Int = 20000): String {
        val f = resolve(rel)
        if (!f.exists() || !f.isFile) return "not found: " + rel
        return f.readText().take(max)
    }

    fun deleteFile(f: File) {
        f.deleteRecursively()
    }

    fun listAll(): List<File> {
        val a = workspace.walkTopDown().filter { it.isFile }.toList()
        val b = imports.walkTopDown().filter { it.isFile }.toList()
        return (a + b).sortedBy { it.name.lowercase() }
    }

    fun relPath(f: File): String = try {
        f.relativeTo(root).path
    } catch (e: Exception) {
        f.name
    }

    fun previewOf(f: File, max: Int = 4000): String {
        val ext = f.extension.lowercase()
        if (ext !in TEXT_EXT) return "(binary file, " + (f.length() / 1024) + " KB)"
        return try {
            f.readText().take(max)
        } catch (e: Exception) {
            "(cannot read: " + (e.message ?: "") + ")"
        }
    }

    /** Copies a picked document into the sandbox. Call from Dispatchers.IO. */
    fun importUri(uri: Uri): AttachedFile? {
        val resolver = context.contentResolver
        var name = "file_" + System.currentTimeMillis()
        resolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (ni >= 0) {
                    val n = c.getString(ni)
                    if (n != null) name = n
                }
            }
        }
        name = name.replace(Regex("[^A-Za-z0-9._ -]"), "_")
        val dest = File(imports, name)
        try {
            val input = resolver.openInputStream(uri) ?: return null
            input.use { ins ->
                dest.outputStream().use { outs -> ins.copyTo(outs) }
            }
        } catch (e: Exception) {
            return null
        }
        val ext = name.substringAfterLast('.', "").lowercase()
        val mime = resolver.getType(uri) ?: "application/octet-stream"
        var preview: String? = null
        if ((ext in TEXT_EXT || mime.startsWith("text/")) && dest.length() <= 2_000_000L) {
            preview = try {
                dest.readText().take(20000)
            } catch (e: Exception) {
                null
            }
        }
        var imageB64: String? = null
        if (mime.startsWith("image/")) {
            imageB64 = try {
                val opts = BitmapFactory.Options()
                opts.inJustDecodeBounds = true
                BitmapFactory.decodeFile(dest.absolutePath, opts)
                var sample = 1
                while (opts.outWidth / sample > 1024 || opts.outHeight / sample > 1024) sample *= 2
                val o2 = BitmapFactory.Options()
                o2.inSampleSize = sample
                val bmp = BitmapFactory.decodeFile(dest.absolutePath, o2)
                if (bmp != null) {
                    val r = bitmapToJpegB64(bmp)
                    bmp.recycle()
                    r
                } else null
            } catch (e: Throwable) {
                null
            }
        }
        return AttachedFile(name, dest.absolutePath, dest.length(), mime, preview, imageB64)
    }

    // ---------- Shell execution ----------

    /** Blocking. Native C++ engine first, ProcessBuilder as fallback. */
    fun exec(command: String, timeoutSec: Int = 20): String {
        if (command.length > 4000) return "command too long"
        if (NativeBridge.loaded) {
            try {
                return NativeBridge.nativeExec(command, workspace.absolutePath, timeoutSec)
            } catch (t: Throwable) {
                // fall through to ProcessBuilder
            }
        }
        return execProcessBuilder(command, timeoutSec)
    }

    fun execProcessBuilder(command: String, timeoutSec: Int = 20): String {
        val lower = command.lowercase()
        if (lower.contains("reboot") || lower.contains("rm -rf /*") || lower.contains("mkfs")) {
            return "command blocked by sandbox policy"
        }
        return try {
            val pb = ProcessBuilder("/system/bin/sh", "-c", command)
            pb.directory(workspace)
            pb.environment()["HOME"] = root.absolutePath
            pb.redirectErrorStream(true)
            val p = pb.start()
            val out = StringBuilder()
            val reader = Thread {
                try {
                    p.inputStream.bufferedReader().use { r ->
                        val buf = CharArray(4096)
                        while (true) {
                            val n = r.read(buf)
                            if (n < 0) break
                            if (out.length < 60000) out.append(buf, 0, n)
                        }
                    }
                } catch (e: Exception) {
                    // ignore
                }
            }
            reader.start()
            if (!p.waitFor(timeoutSec.toLong(), TimeUnit.SECONDS)) {
                p.destroyForcibly()
                out.append("\n[timeout after ").append(timeoutSec).append("s]")
            }
            reader.join(1000)
            out.toString()
        } catch (e: Exception) {
            "exec error: " + (e.message ?: e.toString())
        }
    }
}

/**
 * Hardware accelerated WebView stage (the "Studio"): runs HTML / JS / TS / three.js / Python (Pyodide) /
 * SQL (sql.js) / PHP (php-wasm), captures errors for the self-healing loop, takes screenshots for visual
 * inspection and records the first <canvas> to a video file in Downloads.
 */
class StudioEngine(private val activity: Activity, private val sandbox: SandboxManager) {

    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val logBuf = StringBuilder()
    private val errBuf = StringBuilder()
    private val videoB64 = StringBuilder()
    private var errCount = 0

    @Volatile
    private var done: CompletableDeferred<Unit>? = null

    var status by mutableStateOf("Idle")
    var recording by mutableStateOf(false)
    var lastLogs by mutableStateOf("")
    var lastErrors by mutableStateOf("")
    var lastLang: String = "html"
    var lastCode: String = ""

    val webView: WebView = createWebView()

    private fun cut(s: String, n: Int = 300): String = if (s.length > n) s.substring(0, n) else s

    fun addLog(m: String) {
        synchronized(lock) {
            if (logBuf.length < 4000) logBuf.append(cut(m)).append('\n')
            lastLogs = logBuf.toString()
        }
    }

    fun addError(m: String) {
        synchronized(lock) {
            val c = cut(m)
            if (errCount < 6 && !errBuf.contains(c)) {
                errBuf.append(c).append('\n')
                errCount++
            }
            lastErrors = errBuf.toString()
        }
    }

    inner class Bridge {
        @JavascriptInterface
        fun onLog(m: String?) {
            addLog(m ?: "")
        }

        @JavascriptInterface
        fun onError(m: String?) {
            addError(m ?: "")
        }

        @JavascriptInterface
        fun onDone() {
            done?.complete(Unit)
        }

        @JavascriptInterface
        fun resetVideo() {
            synchronized(videoB64) { videoB64.setLength(0) }
        }

        @JavascriptInterface
        fun chunk(p: String?) {
            if (p != null) synchronized(videoB64) { videoB64.append(p) }
        }

        @JavascriptInterface
        fun saveVideo(mime: String?) {
            Thread {
                try {
                    val data = synchronized(videoB64) { videoB64.toString() }
                    val bytes = Base64.decode(data, Base64.DEFAULT)
                    val where = saveVideoToDownloads(bytes, mime ?: "video/webm")
                    status = "Video saved: " + where
                } catch (e: Throwable) {
                    status = "Video save failed: " + (e.message ?: "")
                }
            }.start()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        val wv = WebView(activity)
        wv.setBackgroundColor(AColor.parseColor("#181715"))
        val s = wv.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        wv.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        wv.addJavascriptInterface(Bridge(), "AiBridge")
        wv.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean = true
        }
        wv.webViewClient = object : WebViewClient() {
            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                val u = request?.url?.toString() ?: ""
                if (request?.isForMainFrame == true) {
                    addError("Load error: " + (error?.description ?: ""))
                } else if (u.endsWith(".js") || u.endsWith(".mjs") || u.endsWith(".wasm")) {
                    addError("Resource failed: " + u.take(120))
                }
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: RenderProcessGoneDetail?
            ): Boolean {
                addError("WebView render process crashed")
                done?.complete(Unit)
                return true
            }
        }
        wv.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        return wv
    }

    // ---------- Running code ----------

    suspend fun run(
        lang: String,
        code: String,
        bringToFront: suspend () -> Unit = {},
        timeoutMs: Long = 25000L
    ): RunResult {
        bringToFront()
        lastLang = lang
        lastCode = code
        val d = CompletableDeferred<Unit>()
        withContext(Dispatchers.Main) {
            synchronized(lock) {
                logBuf.setLength(0)
                errBuf.setLength(0)
                errCount = 0
                lastLogs = ""
                lastErrors = ""
            }
            done = d
            status = "Running " + lang + "..."
            webView.loadDataWithBaseURL(
                "https://studio.local/",
                buildHtml(lang, code),
                "text/html",
                "utf-8",
                null
            )
        }
        val finished = withTimeoutOrNull(timeoutMs) {
            d.await()
            true
        } ?: false
        if (!finished) addError("Timeout: page did not finish in " + (timeoutMs / 1000) + "s")
        delay(300)
        val pair = synchronized(lock) { Pair(logBuf.toString(), errBuf.toString()) }
        status = if (pair.second.isBlank()) "Done" else "Errors detected"
        return RunResult(pair.first.trim(), pair.second.trim())
    }

    fun clear() {
        webView.loadUrl("about:blank")
        status = "Idle"
    }

    // ---------- HTML builders ----------

    private val prelude: String = """
(function(){
  var B = window.AiBridge;
  function cut(s){ s = String(s); return s.length > 300 ? s.substring(0,300) : s; }
  function str(a){ try { return typeof a === 'string' ? a : (a instanceof Error ? (a.stack || a.message) : JSON.stringify(a)); } catch(e){ return String(a); } }
  window.onerror = function(m, src, line, col, err){ B.onError(cut(m + ' @' + line + ':' + col)); };
  window.addEventListener('unhandledrejection', function(e){ B.onError(cut('Promise: ' + str(e.reason))); });
  ['log','info','warn'].forEach(function(k){
    var o = console[k];
    console[k] = function(){ var a = [].slice.call(arguments).map(str).join(' '); B.onLog(cut(a)); o.apply(console, arguments); };
  });
  var oe = console.error;
  console.error = function(){ var a = [].slice.call(arguments).map(str).join(' '); B.onError(cut('console.error: ' + a)); oe.apply(console, arguments); };
  var rec = null, chunks = [];
  window.__aiRecStart = function(){
    var c = document.querySelector('canvas');
    if (!c || !c.captureStream) { B.onError('No canvas to record'); return 'nocanvas'; }
    var s = c.captureStream(30);
    var mime = MediaRecorder.isTypeSupported('video/mp4') ? 'video/mp4' : (MediaRecorder.isTypeSupported('video/webm;codecs=vp9') ? 'video/webm;codecs=vp9' : 'video/webm');
    rec = new MediaRecorder(s, {mimeType: mime});
    chunks = [];
    rec.ondataavailable = function(e){ if (e.data && e.data.size) chunks.push(e.data); };
    rec.onstop = function(){
      var blob = new Blob(chunks, {type: mime});
      var fr = new FileReader();
      fr.onloadend = function(){
        var d = String(fr.result);
        var b64 = d.substring(d.indexOf(',') + 1);
        B.resetVideo();
        for (var i = 0; i < b64.length; i += 200000) { B.chunk(b64.substring(i, i + 200000)); }
        B.saveVideo(mime.indexOf('mp4') >= 0 ? 'video/mp4' : 'video/webm');
      };
      fr.readAsDataURL(blob);
    };
    rec.start(250);
    return 'ok';
  };
  window.__aiRecStop = function(){ if (rec && rec.state !== 'inactive') rec.stop(); };
  window.__aiDone = function(){ B.onDone(); };
})();
""".trimIndent()

    private fun importMapTag(): String {
        val imports = JSONObject()
        imports.put("three", "https://esm.sh/three@0.160.0")
        imports.put("three/addons/", "https://esm.sh/three@0.160.0/examples/jsm/")
        for ((k, v) in sandbox.installedPackages()) {
            if (v.startsWith("https://esm.sh/")) imports.put(k, v)
        }
        return "<script type=\"importmap\">" + JSONObject().put("imports", imports).toString() + "</script>"
    }

    private fun shell(body: String, withImportMap: Boolean = false): String {
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
            "<script>" + prelude + "</script>" +
            (if (withImportMap) importMapTag() else "") +
            "<style>html,body{margin:0;background:#181715;color:#ECEAE4;font-family:sans-serif}" +
            "pre{margin:0;padding:12px;white-space:pre-wrap;font-size:13px}" +
            "table{border-collapse:collapse;margin:12px}td,th{border:1px solid #2D2B27;padding:4px 8px}</style>" +
            "</head><body>" + body + "</body></html>"
    }

    private fun buildHtml(lang: String, code: String): String {
        val l = lang.lowercase().trim()
        val q = JSONObject.quote(code)
        return when (l) {
            "html", "htm", "svg" -> {
                val tail = "<script>window.addEventListener('load',function(){setTimeout(function(){window.__aiDone();},1500);});</script>"
                val inject = "<script>" + prelude + "</script>" + tail
                val src = if (l == "svg") {
                    "<!DOCTYPE html><html><body style=\"margin:0\">" + code + "</body></html>"
                } else code
                val headRe = Regex("<head[^>]*>", RegexOption.IGNORE_CASE)
                val htmlRe = Regex("<html[^>]*>", RegexOption.IGNORE_CASE)
                val hm = headRe.find(src)
                val tm = htmlRe.find(src)
                if (hm != null) {
                    val idx = hm.range.last + 1
                    src.substring(0, idx) + inject + src.substring(idx)
                } else if (tm != null) {
                    val idx = tm.range.last + 1
                    src.substring(0, idx) + "<head>" + inject + "</head>" + src.substring(idx)
                } else {
                    "<!DOCTYPE html><html><head><meta charset=\"utf-8\">" +
                        "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
                        inject + "</head><body>" + src + "</body></html>"
                }
            }

            "js", "javascript", "mjs", "ts", "typescript", "three" -> {
                val isTs = (l == "ts" || l == "typescript")
                val script = "<script type=\"module\">\n" +
                    "var SRC = " + q + ";\n" +
                    "var IS_TS = " + isTs + ";\n" +
                    "try {\n" +
                    "  var out = SRC;\n" +
                    "  if (IS_TS) { var sc = await import('https://esm.sh/sucrase@3.35.0'); out = sc.transform(SRC, {transforms:['typescript']}).code; }\n" +
                    "  var u = URL.createObjectURL(new Blob([out], {type:'text/javascript'}));\n" +
                    "  await import(u);\n" +
                    "} catch (e) { AiBridge.onError(String((e && (e.stack || e.message)) || e).substring(0,300)); }\n" +
                    "setTimeout(function(){ window.__aiDone(); }, 1800);\n" +
                    "</script>"
                shell(
                    "<style>html,body{height:100%;overflow:hidden}canvas{display:block}</style><div id=\"app\"></div>" + script,
                    true
                )
            }

            "py", "python" -> {
                val page = """
<pre id="o"></pre>
<script src="https://cdn.jsdelivr.net/pyodide/v0.26.1/full/pyodide.js"></script>
<script>
(async function(){
  var SRC = """.trimIndent() + q + """
;
  function tail(e){ var s = String((e && e.message) || e); return s.length > 300 ? s.slice(-300) : s; }
  try {
    var py = await loadPyodide();
    var o = document.getElementById('o');
    py.setStdout({batched: function(s){ o.textContent += s + '\n'; AiBridge.onLog(s); }});
    py.setStderr({batched: function(s){ o.textContent += s + '\n'; AiBridge.onLog(s); }});
    await py.loadPackagesFromImports(SRC);
    await py.runPythonAsync(SRC);
  } catch (e) { AiBridge.onError(tail(e)); }
  window.__aiDone();
})();
</script>
""".trimIndent()
                shell(page)
            }

            "sql", "sqlite" -> {
                val page = """
<div id="o"></div>
<script src="https://cdnjs.cloudflare.com/ajax/libs/sql.js/1.10.3/sql-wasm.js"></script>
<script>
(async function(){
  var SRC = """.trimIndent() + q + """
;
  try {
    var SQL = await initSqlJs({locateFile: function(f){ return 'https://cdnjs.cloudflare.com/ajax/libs/sql.js/1.10.3/' + f; }});
    var db = new SQL.Database();
    var res = db.exec(SRC);
    var o = document.getElementById('o');
    if (!res.length) { o.textContent = 'OK (no result rows)'; AiBridge.onLog('OK (no result rows)'); }
    res.forEach(function(r){
      var t = document.createElement('table');
      var h = document.createElement('tr');
      r.columns.forEach(function(c){ var th = document.createElement('th'); th.textContent = c; h.appendChild(th); });
      t.appendChild(h);
      r.values.forEach(function(row){
        var tr = document.createElement('tr');
        row.forEach(function(v){ var td = document.createElement('td'); td.textContent = String(v); tr.appendChild(td); });
        t.appendChild(tr);
      });
      o.appendChild(t);
    });
    AiBridge.onLog(JSON.stringify(res).substring(0, 300));
  } catch (e) { AiBridge.onError(String((e && e.message) || e).substring(0, 300)); }
  window.__aiDone();
})();
</script>
""".trimIndent()
                shell(page)
            }

            "php" -> {
                val page = """
<pre id="o"></pre>
<script type="module">
var SRC = """.trimIndent() + q + """
;
function flat(d){ return Array.isArray(d) ? d.join('') : String(d); }
try {
  var mod = await import('https://cdn.jsdelivr.net/npm/php-wasm/PhpWeb.mjs');
  var php = new mod.PhpWeb();
  var out = '';
  php.addEventListener('output', function(e){ out += flat(e.detail); });
  php.addEventListener('error', function(e){ AiBridge.onError('PHP: ' + flat(e.detail).substring(0, 280)); });
  await php.run(SRC);
  await new Promise(function(r){ setTimeout(r, 300); });
  document.getElementById('o').textContent = out;
  AiBridge.onLog(out.substring(0, 300));
} catch (e) { AiBridge.onError(String((e && e.message) || e).substring(0, 300)); }
window.__aiDone();
</script>
""".trimIndent()
                shell(page)
            }

            else -> shell("<pre>Unsupported language: " + l + "</pre><script>AiBridge.onError('Unsupported language: " + l.take(20).replace("'", "") + "'); window.__aiDone();</script>")
        }
    }

    // ---------- Visual inspection ("Eyes") ----------

    /** Captures the Studio view as a downscaled JPEG (max 512px, quality 60) encoded in Base64. */
    suspend fun capture(): String? = withContext(Dispatchers.Main) {
        val w = webView.width
        val h = webView.height
        if (w <= 0 || h <= 0) return@withContext null
        val full = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        var ok = false
        if (webView.isAttachedToWindow) {
            val loc = IntArray(2)
            webView.getLocationInWindow(loc)
            val rect = Rect(loc[0], loc[1], loc[0] + w, loc[1] + h)
            ok = suspendCancellableCoroutine<Boolean> { cont ->
                try {
                    PixelCopy.request(activity.window, rect, full, { result ->
                        if (cont.isActive) cont.resume(result == PixelCopy.SUCCESS)
                    }, main)
                } catch (t: Throwable) {
                    if (cont.isActive) cont.resume(false)
                }
            }
        }
        if (!ok) {
            webView.draw(Canvas(full))
        }
        val b64 = bitmapToJpegB64(full)
        full.recycle()
        b64
    }

    // ---------- Video export ----------

    fun startRecording() {
        webView.evaluateJavascript("(window.__aiRecStart ? window.__aiRecStart() : 'no-recorder')") { r ->
            if (r != null && r.contains("ok")) {
                recording = true
                status = "Recording..."
            } else {
                status = "Cannot record: " + (r ?: "")
            }
        }
    }

    fun stopRecording() {
        webView.evaluateJavascript("(window.__aiRecStop && window.__aiRecStop())", null)
        recording = false
        status = "Saving video..."
    }

    private fun saveVideoToDownloads(bytes: ByteArray, mime: String): String {
        val ext = if (mime.contains("mp4")) "mp4" else "webm"
        val name = "AISuit_" + System.currentTimeMillis() + "." + ext
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues()
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            values.put(MediaStore.MediaColumns.MIME_TYPE, mime)
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            values.put(MediaStore.MediaColumns.IS_PENDING, 1)
            val resolver = activity.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return "failed (MediaStore)"
            resolver.openOutputStream(uri)?.use { it.write(bytes) }
            val done = ContentValues()
            done.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, done, null, null)
            return "Downloads/" + name
        } else {
            @Suppress("DEPRECATION")
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            dir.mkdirs()
            File(dir, name).writeBytes(bytes)
            return "Downloads/" + name
        }
    }
}
