package dev.housecontrol.android.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import dev.housecontrol.android.AppModel
import dev.housecontrol.android.R
import dev.housecontrol.android.sync.SyncPairing

/** Pairs this phone with House Control on a Mac: scan the code the Mac shows, or paste its link. */
@Composable
fun PairingScreen(model: AppModel, back: () -> Unit) {
    val context = LocalContext.current
    var problem by remember { mutableStateOf<String?>(null) }

    fun take(link: String?) {
        val pairing = link?.let(SyncPairing::parse)
        if (pairing == null) {
            problem = "这不是 House Control 的配对码。"
            model.web.haptic("error")
            return
        }
        problem = null
        model.pair(pairing)
    }
    val scan = rememberLauncherForActivityResult(ScanContract()) { result -> result.contents?.let(::take) }

    Screen("与 Mac 或 PC 配对", onBack = back) {
        val name = model.macName
        if (name != null) {
            Column(Modifier.fillMaxWidth().padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Icon(painterResource(R.drawable.lucide_circle_check), null, Modifier.size(72.dp), tint = Palette.green)
                Text("已与 $name 配对", style = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Palette.text, textAlign = TextAlign.Center))
                Text("两台设备在同一 Wi-Fi 且应用打开时，任一端保存的户型会很快同步到另一端。",
                    Modifier.padding(horizontal = 16.dp), style = TextStyle(fontSize = 15.sp, color = Palette.muted, textAlign = TextAlign.Center))
                PrimaryButton("完成", onClick = back)
            }
        } else {
            Card(padding = 16.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("在电脑上", style = Type.title)
                    Numbered(1, "用鼠标右键点击小房子图标——Mac 在菜单栏，PC 在任务栏托盘——选择 **配对手机…**（旧版本为 **配对 iPhone…**），会出现一个二维码。")
                    Numbered(2, "首次使用时，macOS 或 Windows 会询问是否允许 House Control 使用本地网络：请选择允许。")
                    Numbered(3, "用这台手机扫描二维码。")
                }
            }
            PrimaryButton("扫描二维码", icon = R.drawable.lucide_scan_qr_code) {
                scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("对准电脑上的二维码")
                    .setBeepEnabled(false).setOrientationLocked(false))
            }
            SecondaryButton("粘贴配对链接", icon = R.drawable.lucide_clipboard_paste) {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                take(clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString())
            }
            problem?.let { Problem(it) }
            Footnote("也可以在电脑上点「复制配对链接」，发送到这台手机后粘贴到这里。全程不经过服务器：" +
                "两台设备只在你的 Wi-Fi 内通信，密钥只包含在配对码里。")
        }
    }
}

@Composable
fun Numbered(number: Int, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Text("$number", Modifier.width(22.dp), style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Palette.accent))
        Spacer(Modifier.width(6.dp))
        Text(bold(text), style = TextStyle(fontSize = 15.sp, color = Palette.muted, lineHeight = 20.sp))
    }
}
