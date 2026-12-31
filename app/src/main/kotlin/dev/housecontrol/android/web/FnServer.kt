package dev.housecontrol.android.web

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * The fnOS web UI talks to its own little HTTP server (`public/` + `/api/…`). On the phone
 * that server lives here: a loopback-only HTTP server that serves the compiled fnOS page
 * out of the app's assets and hands `/api/…` to [FnApi]. WebView then loads the page from
 * `http://127.0.0.1:<port>/index.html`, so relative fetches, images and downloads behave
 * exactly as they do on the NAS.
 */
class FnServer(private val context: Context, private val api: FnApi, private val boot: () -> JSONObject) {
    @Volatile private var socket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val pool = Executors.newFixedThreadPool(8)
    @Volatile var port: Int = 0
        private set

    /** Starts listening (once) and returns the port it listens on. */
    fun start(): Int {
        socket?.let { return port }
        synchronized(this) {
            socket?.let { return port }
            val server = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
            socket = server
            port = server.localPort
            acceptThread = Thread({ acceptLoop(server) }, "house-fn-http").apply {
                isDaemon = true
                start()
            }
            return port
        }
    }

    fun stop() {
        runCatching { socket?.close() }
        socket = null
        acceptThread?.interrupt()
        acceptThread = null
        pool.shutdownNow()
    }

    private fun acceptLoop(server: ServerSocket) {
        while (!server.isClosed) {
            val client = try {
                server.accept()
            } catch (_: Exception) {
                break
            }
            try {
                pool.execute { runCatching { handle(client) }.onFailure { Log.e(TAG, "request failed", it) } }
            } catch (_: Exception) {
                runCatching { client.close() }
            }
        }
    }

    private fun handle(client: Socket) {
        client.use { s ->
            s.soTimeout = 30_000
            val input = BufferedInputStream(s.getInputStream())
            val out = s.getOutputStream()
            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val target = parts[1]

            var contentLength = 0
            var contentEncoding = ""
            while (true) {
                val header = readLine(input) ?: break
                if (header.isEmpty()) break
                val colon = header.indexOf(':')
                if (colon <= 0) continue
                val name = header.substring(0, colon).trim().lowercase()
                val value = header.substring(colon + 1).trim()
                if (name == "content-length") contentLength = value.toIntOrNull() ?: 0
                if (name == "content-encoding") contentEncoding = value.lowercase()
            }
            val body = if (contentLength in 1..MAX_BODY) readExactly(input, contentLength) else ByteArray(0)
            if (contentEncoding.contains("gzip")) {
                respond(out, 400, "{\"error\":\"不支持的请求编码\"}".toByteArray(Charsets.UTF_8), "application/json; charset=utf-8")
                return
            }

            val path = target.substringBefore('?')
            val query = target.substringAfter('?', "")
            if (path == "/api" || path.startsWith("/api/")) {
                val reply = try {
                    api.handle(method, path, query, String(body, Charsets.UTF_8))
                } catch (error: Exception) {
                    Log.e(TAG, "api $method $path failed", error)
                    FnApi.Reply(500, JSONObject().put("error", error.message ?: "内部错误").toString())
                }
                respond(out, reply.status, reply.body.toByteArray(Charsets.UTF_8), "application/json; charset=utf-8")
                return
            }
            if (method != "GET" && method != "HEAD") {
                respond(out, 405, "Method Not Allowed".toByteArray(Charsets.UTF_8), "text/plain; charset=utf-8")
                return
            }
            serveFile(out, path, method == "HEAD")
        }
    }

    private fun serveFile(out: OutputStream, rawPath: String, headOnly: Boolean) {
        val decoded = runCatching { URLDecoder.decode(rawPath, "UTF-8") }.getOrDefault(rawPath)
        var relative = decoded.trimStart('/')
        if (relative.isEmpty()) relative = "index.html"
        if (relative.contains("..") || relative.contains('\u0000')) {
            respond(out, 400, "Bad Request".toByteArray(Charsets.UTF_8), "text/plain; charset=utf-8")
            return
        }
        if (relative == "plans/custom.json") {
            // "我的家" on the fnOS page: the saved home, or the bundled demo when nothing was saved yet.
            val plan = api.customPlan() ?: runCatching {
                JSONObject(context.assets.open("fnos/plans/myhome.json").use { String(it.readBytes(), Charsets.UTF_8) })
            }.getOrNull()
            if (plan == null) {
                respond(out, 404, "Not found".toByteArray(Charsets.UTF_8), "text/plain; charset=utf-8")
                return
            }
            val data = plan.toString(2).toByteArray(Charsets.UTF_8)
            respond(out, 200, if (headOnly) ByteArray(0) else data, "application/json; charset=utf-8", contentLength = data.size)
            return
        }
        val bytes = runCatching { context.assets.open("fnos/$relative").use { it.readBytes() } }.getOrNull()
        if (bytes == null) {
            respond(out, 404, "Not found".toByteArray(Charsets.UTF_8), "text/plain; charset=utf-8")
            return
        }
        val ext = relative.substringAfterLast('.', "").lowercase()
        val type = MIME[ext] ?: "application/octet-stream"
        val data = if (relative == "index.html") inject(String(bytes, Charsets.UTF_8)).toByteArray(Charsets.UTF_8) else bytes
        respond(out, 200, if (headOnly) ByteArray(0) else data, type, contentLength = data.size)
    }

    /** index.html with the page's boot data (the UI language) and the download/inset helpers in it. */
    private fun inject(html: String): String {
        val payload = boot().toString().replace("</", "<\\/")
        val script = "<script>window.__HOUSE_BOOT__=$payload;$PAGE_SCRIPT</script>"
        return if (html.contains("<head>")) html.replaceFirst("<head>", "<head>$script") else script + html
    }

    private fun readLine(input: InputStream): String? {
        val buffer = ByteArrayOutputStream()
        while (true) {
            val byte = input.read()
            if (byte == -1) return if (buffer.size() == 0) null else buffer.toString(Charsets.UTF_8.name())
            if (byte == '\n'.code) break
            if (byte != '\r'.code) buffer.write(byte)
            if (buffer.size() > 16_384) return null
        }
        return buffer.toString(Charsets.UTF_8.name())
    }

    private fun readExactly(input: InputStream, length: Int): ByteArray {
        val bytes = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(bytes, read, length - read)
            if (n < 0) break
            read += n
        }
        return if (read == length) bytes else bytes.copyOf(read)
    }

    private fun respond(out: OutputStream, status: Int, body: ByteArray, type: String, contentLength: Int = body.size) {
        val head = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason(status)).append("\r\n")
            append("Content-Type: ").append(type).append("\r\n")
            append("Content-Length: ").append(contentLength).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(Charsets.UTF_8)
        out.write(head)
        if (body.isNotEmpty()) out.write(body)
        out.flush()
    }

    private fun reason(status: Int) = when (status) {
        200 -> "OK"
        400 -> "Bad Request"
        403 -> "Forbidden"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        409 -> "Conflict"
        500 -> "Internal Server Error"
        else -> "OK"
    }

    companion object {
        private const val TAG = "HouseControl"
        private const val MAX_BODY = 8 * 1024 * 1024

        private val MIME = mapOf(
            "html" to "text/html; charset=utf-8",
            "js" to "text/javascript; charset=utf-8",
            "mjs" to "text/javascript; charset=utf-8",
            "css" to "text/css; charset=utf-8",
            "json" to "application/json; charset=utf-8",
            "svg" to "image/svg+xml",
            "png" to "image/png",
            "jpg" to "image/jpeg",
            "jpeg" to "image/jpeg",
            "webp" to "image/webp",
            "ico" to "image/x-icon",
            "woff2" to "font/woff2",
            "woff" to "font/woff",
        )

        /**
         * Runs before the page's own modules: safe-area variables (filled in by the native side),
         * and a hook for `<a download>` on blob: URLs, which Android's WebView cannot download itself.
         */
        private val PAGE_SCRIPT = """
(() => {
  const root = document.documentElement;
  if (root) {
    for (const edge of ['top','bottom','left','right']) {
      if (!root.style.getPropertyValue('--safe-' + edge + '-preview')) root.style.setProperty('--safe-' + edge + '-preview', '0px');
    }
  }
  // The fnOS page reserves the status bar for its home top bar and editor, but not for the
  // settings window's tab strip (`.set-side`), which ends up underneath Android's status bar
  // and cannot be tapped. Keep every top-level control below the system bars.
  const style = document.createElement('style');
  style.textContent = [
    '@media (width<=720px){',
    '.set-side{padding-top:calc(var(--safe-top-preview, 0px) + 10px) !important}',
    '.set-content{padding-bottom:calc(20px + var(--safe-bottom-preview, 0px)) !important}',
    '}',
    'html:not(.ios) .top{padding-top:calc(var(--safe-top-preview, 0px) + 20px) !important}'
  ].join('');
  function addSafeStyle() {
    const target = document.head || document.documentElement;
    if (!target) return false;
    target.appendChild(style);
    return true;
  }
  if (!addSafeStyle()) document.addEventListener('DOMContentLoaded', addSafeStyle);
  function send(name, href) {
    fetch(href).then((r) => r.blob()).then((blob) => {
      const reader = new FileReader();
      reader.onload = () => {
        const text = String(reader.result || '');
        const comma = text.indexOf(',');
        try { window.HouseFn && window.HouseFn.download(name || 'download', blob.type || 'application/octet-stream', comma >= 0 ? text.slice(comma + 1) : ''); } catch (_) {}
      };
      reader.readAsDataURL(blob);
    }).catch(() => {});
  }
  document.addEventListener('click', (event) => {
    const anchor = event.target && event.target.closest ? event.target.closest('a[download]') : null;
    if (!anchor) return;
    const href = anchor.href || '';
    if (!/^blob:/i.test(href)) return;
    event.preventDefault();
    event.stopPropagation();
    send(anchor.download || 'download', href);
  }, true);
  const originalClick = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    if (this.download && /^blob:/i.test(this.href || '')) { send(this.download || 'download', this.href); return; }
    return originalClick.call(this);
  };
})();
"""
    }
}
