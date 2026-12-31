package dev.housecontrol.android.ui

import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.housecontrol.android.AppModel
import dev.housecontrol.android.R
import dev.housecontrol.android.web.FnWeb

/**
 * Android's own shell around the fnOS (飞牛) build: the native top bar, status/navigation
 * bar insets, back handling and file picker live here; the 3D home, settings tabs,
 * connections and plan editor inside the content area are the NAS edition's own code.
 */
@Composable
fun Root(model: AppModel) {
    val page = model.fnWeb
    val safe = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    LaunchedEffect(page) { page.load() }
    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.background)
            .windowInsetsPadding(safe)
            .imePadding()
    ) {
        FnTopBar(page)
        FnHost(page, Modifier.fillMaxSize().weight(1f))
    }
}

/** The Android-designed header: title and native actions above the fnOS content. */
@Composable
private fun FnTopBar(page: FnWeb) {
    Column(Modifier.fillMaxWidth().background(Color(0xFF101624))) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ShellIconButton(R.drawable.lucide_arrow_left, "返回") { page.back { } }
            Spacer(Modifier.width(8.dp))
            Text("家庭控制", color = Palette.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            ShellIconButton(R.drawable.lucide_settings_2, "设置") { page.openSettings() }
        }
        Spacer(Modifier.height(1.dp).fillMaxWidth().background(Palette.line))
    }
}

@Composable
private fun ShellIconButton(icon: Int, label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x14FFFFFF))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = label,
            tint = Palette.text,
            modifier = Modifier.size(20.dp),
        )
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
