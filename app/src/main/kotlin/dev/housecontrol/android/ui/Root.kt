package dev.housecontrol.android.ui

import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.viewinterop.AndroidView
import dev.housecontrol.android.AppModel
import dev.housecontrol.android.web.FnWeb

/**
 * The whole interface is the fnOS (飞牛) edition of House Control: its compiled page,
 * served from the app's assets and wired to the phone's own services. No native screens
 * come up over it — settings, connections, the editor and the 3D home are all the NAS
 * build's own UI.
 */
@Composable
fun Root(model: AppModel) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val safe = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val top = safe.getTop(density) / density.density
    val bottom = safe.getBottom(density) / density.density
    val left = safe.getLeft(density, direction) / density.density
    val right = safe.getRight(density, direction) / density.density
    val page = model.fnWeb
    LaunchedEffect(top, bottom, left, right, page) { page.setInsets(top, bottom, left, right) }
    LaunchedEffect(page) { page.load() }
    Box(Modifier.fillMaxSize().background(Palette.background).imePadding()) {
        FnHost(page, Modifier.fillMaxSize())
    }
}

/** The web view in the layout, plus the system file picker the page's `<input type=file>` needs. */
@Composable
private fun FnHost(web: FnWeb, modifier: Modifier = Modifier) {
    var pending by remember { mutableStateOf<((List<Uri>?) -> Unit)?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val done = pending
        pending = null
        done?.invoke(if (uri != null) listOf(uri) else null)
    }
    DisposableEffect(web) {
        web.onChooseFiles = { accept, done ->
            pending?.invoke(null)
            pending = done
            val types = when {
                accept.any { it.startsWith("image/") } -> arrayOf("image/*")
                accept.any { it.contains("json") } -> arrayOf("application/json", "text/plain", "application/octet-stream")
                else -> accept.firstOrNull { it.contains("/") }?.let { arrayOf(it) } ?: arrayOf("*/*")
            }
            try {
                picker.launch(types)
            } catch (_: Exception) {
                pending = null
                done(null)
            }
        }
        onDispose {
            web.onChooseFiles = null
            pending?.invoke(null)
            pending = null
        }
    }
    key(web.generation) {
        AndroidView(
            factory = { context -> web.webView(context).also { (it.parent as? ViewGroup)?.removeView(it) } },
            modifier = modifier,
        )
    }
}
