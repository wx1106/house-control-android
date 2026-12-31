package dev.housecontrol.android.web

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.MutableContextWrapper
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import dev.housecontrol.android.BuildConfig
import org.json.JSONObject
import java.io.File

/**
 * The whole interface: the fnOS (飞牛) build of House Control, its compiled `public/` page
 * served by [FnServer] from the app's assets. The WebView is only the shell — the page,
 * settings, connections, editor and 3D home are the NAS edition's own files.
 */
class FnWeb(context: Context, private val api: FnApi) {
    /** Set by the screen: opens the system file picker for an `<input type=file>` in the page. */
    var onChooseFiles: ((Array<String>, (List<Uri>?) -> Unit) -> Unit)? = null

    private val appContext = context.applicationContext
    private val host = MutableContextWrapper(appContext)
    private val main = Handler(Looper.getMainLooper())
    private val server = FnServer(appContext, api) { JSONObject().put("lang", "zh-CN") }
    private var view: WebView? = null
    private var loaded = false
    /** The system bars and the camera cutout (top, bottom, left, right), in CSS pixels. */
    private var insets = listOf(0f, 0f, 0f, 0f)
    /** Goes up when the WebView was replaced (its renderer died), so the screen shows the new one. */
    var generation by mutableIntStateOf(0)
        private set

    /** The web view, made the first time the screen shows it. */
    fun webView(activity: Context): WebView {
        host.baseContext = activity
        view?.let { return it }
        val webView = makeView()
        view = webView
        if (loaded) reload()
        return webView
    }

    /** Starts the page once the web view is on screen. */
    fun load() {
        if (loaded) return
        loaded = true
        reload()
    }

    fun reload() {
        val webView = view ?: return
        val port = server.start()
        webView.loadUrl("http://127.0.0.1:$port/index.html")
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun makeView(): WebView = WebView(host).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(Color.parseColor("#0a0e1a"))
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = true
            allowFileAccess = false
            allowContentAccess = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            textZoom = 100
            cacheMode = WebSettings.LOAD_NO_CACHE
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        addJavascriptInterface(Bridge(), "HouseFn")
        webViewClient = Client()
        webChromeClient = Chrome()
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
    }

    /** The system bars changed (rotation, gesture navigation): the page's safe areas follow. */
    fun setInsets(top: Float, bottom: Float, left: Float, right: Float) {
        val next = listOf(top, bottom, left, right)
        if (insets == next) return
        insets = next
        main.post { view?.evaluateJavascript(insetScript(), null) }
    }

    private fun insetScript(): String = buildString {
        for ((edge, value) in listOf("top", "bottom", "left", "right").zip(insets)) {
            append("document.documentElement.style.setProperty('--safe-$edge-preview','${value}px');")
        }
        append("window.dispatchEvent(new Event('resize'));")
    }

    /**
     * Android's back: the fnOS page closes its top-most sheet or settings window on Escape.
     * `done` gets true when the page consumed it, false when there was nothing to close.
     */
    fun back(done: (Boolean) -> Unit) {
        val webView = view
        if (webView == null) {
            done(false)
            return
        }
        webView.evaluateJavascript(BACK_SCRIPT) { result -> done(result?.contains("1") == true) }
    }

    /** Pauses the page's rendering while it is off screen. */
    fun setVisible(visible: Boolean) {
        val webView = view ?: return
        if (visible) {
            webView.onResume()
            webView.resumeTimers()
        } else {
            webView.onPause()
        }
    }

    fun destroy() {
        destroyQuietly()
        server.stop()
    }

    private fun destroyQuietly() {
        view?.let { v ->
            (v.parent as? ViewGroup)?.removeView(v)
            runCatching { v.destroy() }
        }
        view = null
    }

    /** What the page calls through `window.HouseFn.*`; runs on a binder thread. */
    inner class Bridge {
        /** `a[download]` on a blob: URL — save it where the person can find it, or hand it on. */
        @JavascriptInterface
        fun download(name: String, mime: String, base64: String) {
            val bytes = runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull() ?: return
            val safeName = name.substringAfterLast('/').replace(Regex("[\\\\:*?\"<>|]"), "_").ifEmpty { "house-control.json" }
            val type = mime.ifBlank { "application/octet-stream" }
            if (!saveToDownloads(safeName, type, bytes)) shareFile(safeName, type, bytes)
        }

        @JavascriptInterface
        fun log(text: String) {
            Log.d(TAG, "fn: $text")
        }
    }

    private fun saveToDownloads(name: String, mime: String, bytes: ByteArray): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        val resolver = appContext.contentResolver
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/House Control")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
            resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return false
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            main.post { Toast.makeText(appContext, "已保存到「下载/House Control/$name」", Toast.LENGTH_LONG).show() }
            true
        } catch (error: Exception) {
            Log.e(TAG, "saving download failed", error)
            false
        }
    }

    /** Older Android (or a Downloads folder that refused): offer the file to another app. */
    private fun shareFile(name: String, mime: String, bytes: ByteArray) {
        runCatching {
            val dir = File(appContext.cacheDir, "shared").apply { mkdirs() }
            val file = File(dir, name)
            file.writeBytes(bytes)
            val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.files", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            main.post {
                runCatching {
                    appContext.startActivity(Intent.createChooser(send, "保存$name").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onConsoleMessage(message: ConsoleMessage): Boolean {
            Log.d(TAG, "fn console: ${message.message()} (${message.sourceId()}:${message.lineNumber()})")
            return true
        }

        override fun onShowFileChooser(
            webView: WebView?,
            filePathCallback: ValueCallback<Array<Uri>>?,
            fileChooserParams: FileChooserParams?,
        ): Boolean {
            val callback = filePathCallback ?: return false
            val choose = onChooseFiles
            if (choose == null) {
                callback.onReceiveValue(null)
                return true
            }
            val accept = fileChooserParams?.acceptTypes?.filter { it.isNotBlank() }?.toTypedArray() ?: emptyArray()
            choose(accept) { uris -> callback.onReceiveValue(uris?.toTypedArray()) }
            return true
        }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url
            if (url.host == "127.0.0.1" || url.host == "localhost") return false
            if (url.scheme == "http" || url.scheme == "https" || url.scheme == "mailto" || url.scheme == "tel") {
                runCatching { view.context.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            return true
        }

        override fun onPageFinished(view: WebView, url: String) {
            view.evaluateJavascript(insetScript(), null)
        }

        /** The renderer was killed (memory pressure in the background): a new web view takes over. */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (view !== this@FnWeb.view) return true
            destroyQuietly()
            this@FnWeb.view = makeView()
            generation++
            if (loaded) reload()
            return true
        }
    }

    companion object {
        private const val TAG = "HouseControl"

        /**
         * Android's back, in the fnOS page's own terms: close an open device sheet, a sheet or
         * modal in the editor, the settings window (it listens for Escape), or leave the editor.
         * Returns '1' when something was closed, '0' when there is nothing left to go back from.
         */
        private const val BACK_SCRIPT = """(function(){try{
  var visible=function(el){if(!el||el.hidden)return false;var c=getComputedStyle(el);if(c.display==='none'||c.visibility==='hidden'||parseFloat(c.opacity||'1')<0.05||c.pointerEvents==='none')return false;return el.getClientRects().length>0};
  var sheet=[].slice.call(document.querySelectorAll('section.sheet')).filter(visible)[0];
  if(sheet){var back=sheet.querySelector('.sheet-head button[aria-label="返回"],.sheet-head button.round,button[aria-label="关闭"]');if(back){back.click();return '1'}}
  var modal=[].slice.call(document.querySelectorAll('.p-modal.open')).filter(visible)[0];
  if(modal){var mclose=modal.querySelector('.p-modal-head button.p-text,.p-modal-head button[aria-label="关闭"]');if(!mclose){var mbs=[].slice.call(modal.querySelectorAll('button'));mclose=mbs.filter(function(b){var t=(b.textContent||'').trim();return t==='完成'||t==='取消'})[0]}if(mclose){mclose.click();return '1'}}
  var esc=new KeyboardEvent('keydown',{key:'Escape',code:'Escape',keyCode:27,which:27,bubbles:true,cancelable:true});
  document.dispatchEvent(esc);
  if(esc.defaultPrevented)return '1';
  var bar=[].slice.call(document.querySelectorAll('header.p-bar')).filter(visible)[0];
  if(bar){var close=bar.querySelector('button[aria-label="关闭"]');if(close){close.click();return '1'}}
  return '0'
}catch(_){return '0'}})()"""
    }
}
