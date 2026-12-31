package dev.housecontrol.android.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.housecontrol.android.AppModel
import dev.housecontrol.android.R
import dev.housecontrol.android.Route
import dev.housecontrol.android.core.objects
import dev.housecontrol.android.core.readable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/** "Where is it?" help: a title and text with **bold** parts. */
@Composable
fun HelpCard(title: String, text: String) {
    Card(padding = 16.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.lucide_circle_question_mark), null,
                    Modifier.size(17.dp), tint = Palette.text)
                androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp))
                Text(title, style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.text))
            }
            Text(bold(text), style = TextStyle(fontSize = 14.sp, color = Palette.muted, lineHeight = 19.sp))
        }
    }
}

/** Markdown's **bold**, and nothing else. */
fun bold(text: String) = buildAnnotatedString {
    text.split("**").forEachIndexed { i, part ->
        if (i % 2 == 1) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = Palette.text)) { append(part) } else append(part)
    }
}

/** Connects this phone to a Home Assistant server: found on the Wi-Fi by itself or typed in, plus a long-lived access token. */
@Composable
fun HomeAssistantScreen(model: AppModel, insideEditor: Boolean, open: (Route) -> Unit, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var found by remember { mutableStateOf(listOf<JSONObject>()) }
    var scanning by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Confirmation?>(null) }

    suspend fun scan() {
        scanning = true
        found = model.discovery.homeAssistants().objects()
        scanning = false
        if (url.isEmpty() && found.size == 1) url = found[0].optString("url")
    }
    fun connect() {
        busy = true
        problem = null
        scope.launch {
            try {
                model.connectHomeAssistant(url, token)
                token = ""
            } catch (error: Exception) {
                problem = error.readable
                model.web.haptic("error")
            }
            busy = false
        }
    }
    LaunchedEffect(Unit) { if (model.homeAssistantName == null) scan() }

    Screen("Home Assistant", onBack = back) {
        val name = model.homeAssistantName
        if (name != null) {
            Section("服务器") {
                Card {
                    val info = model.homeAssistantInfo
                    val line = listOfNotNull(info.optString("url"), info.optString("version").takeIf { it.isNotEmpty() }?.let { "版本 $it" })
                        .joinToString(" · ")
                    ListRow(R.drawable.lucide_house_wifi, name, line, Palette.homeAssistant, status = Palette.green)
                }
                if (!insideEditor) PrimaryButton("把设备链接到户型", icon = R.drawable.lucide_link_2) { open(Route.Devices) }
                SecondaryButton("断开连接", tint = Palette.red) {
                    confirm = Confirmation("断开 Home Assistant？", "它的设备将恢复为模拟状态（本机和已配对的电脑都一样）。",
                        "断开连接") { model.disconnect("homeassistant") }
                }
                Footnote("在这台手机或已配对的电脑上连接后，两端都能使用：它们会通过加密连接共享这份连接信息。")
            }
        } else {
            Section("同一 Wi-Fi 下") {
                Card {
                    when {
                        scanning -> Busy("正在寻找 Home Assistant…")
                        found.isEmpty() -> Text("没有自动找到。请在下方输入它的地址。", Modifier.padding(16.dp), style = Type.body)
                        else -> found.forEachIndexed { i, server ->
                            if (i > 0) RowDivider()
                            val address = server.optString("url")
                            ListRow(R.drawable.lucide_house_wifi, server.optString("name", "Home Assistant"), address, Palette.homeAssistant,
                                onClick = { url = address }) { Check(url == address) }
                        }
                    }
                }
                if (!scanning) TextLink("重新搜索", R.drawable.lucide_radar) { scope.launch { scan() } }
            }
            Section("连接") {
                Card(padding = 16.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        InputField("地址", url, { url = it }, "http://homeassistant.local:8123", keyboard = KeyboardType.Uri, imeAction = ImeAction.Next)
                        InputField("长期访问令牌", token, { token = it }, "粘贴到这里", secret = true, imeAction = ImeAction.Go,
                            onSubmit = { if (url.isNotBlank() && token.isNotBlank()) connect() })
                    }
                }
                problem?.let { Problem(it) }
                PrimaryButton("连接", enabled = url.isNotBlank() && token.isNotBlank(), busy = busy) { connect() }
                HelpCard("令牌在哪里？", "在 Home Assistant 中打开个人资料（侧边栏最下方的名字）→ **安全**。" +
                    "在 **长期访问令牌** 下点 **创建令牌**，名字填 “House Control”，然后复制。")
                Footnote("令牌加密保存在本机，密钥不会离开手机；也会通过加密连接发给你已配对的电脑，" +
                    "之后就可以把灯、开关、温控设备和温度传感器链接到户型里。")
            }
        }
    }
    confirm?.let { ConfirmDialog(it) { confirm = null } }
}

/** Pairs this phone with a Philips Hue Bridge: pick it, press its round button. */
@Composable
fun HueScreen(model: AppModel, insideEditor: Boolean, open: (Route) -> Unit, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf(listOf<JSONObject>()) }
    var scanning by remember { mutableStateOf(false) }
    var host by remember { mutableStateOf("") }
    var pairing by remember { mutableStateOf<JSONObject?>(null) }
    var secondsLeft by remember { mutableIntStateOf(0) }
    var problem by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Confirmation?>(null) }

    suspend fun scan() {
        scanning = true
        found = model.discovery.hueBridges().objects()
        scanning = false
    }
    fun start(bridge: JSONObject) {
        problem = null
        pairing = bridge
    }
    LaunchedEffect(Unit) { if (model.hueName == null) scan() }
    // While waiting for the button: ask the bridge every two seconds, for a minute.
    LaunchedEffect(pairing) {
        val bridge = pairing ?: return@LaunchedEffect
        for (left in 60 downTo 0 step 2) {
            secondsLeft = left
            try {
                if (model.pairHue(bridge.optString("host"), bridge.optString("bridgeId").ifEmpty { null }, bridge.optString("name").ifEmpty { null })) {
                    pairing = null
                    return@LaunchedEffect
                }
            } catch (error: Exception) {
                problem = error.readable
                pairing = null
                model.web.haptic("error")
                return@LaunchedEffect
            }
            delay(2000)
        }
        problem = "没有及时按下按钮。请再试一次。"
        pairing = null
    }

    Screen("Philips Hue", onBack = back) {
        val name = model.hueName
        val waiting = pairing
        when {
            name != null -> Section("桥接器") {
                Card { ListRow(R.drawable.lucide_lightbulb, name, model.hueInfo.optString("host"), Palette.hue, status = Palette.green) }
                if (!insideEditor) PrimaryButton("把设备链接到户型", icon = R.drawable.lucide_link_2) { open(Route.Devices) }
                SecondaryButton("断开连接", tint = Palette.red) {
                    confirm = Confirmation("断开 Hue 桥接器？", "它的灯将恢复为模拟状态（本机和已配对的电脑都一样）。",
                        "断开连接") { model.disconnect("hue") }
                }
            }
            waiting != null -> PressButton(waiting.optString("name", "Hue 桥接器"), secondsLeft) { pairing = null }
            else -> {
                Section("同一 Wi-Fi 下") {
                    Card {
                        when {
                            scanning -> Busy("正在寻找 Hue 桥接器…")
                            found.isEmpty() -> Text("没有自动找到桥接器。请在下方输入它的地址——Hue 应用里可在「" +
                                "设置 → 我的 Hue 系统」查看。", Modifier.padding(16.dp), style = Type.body)
                            else -> found.forEachIndexed { i, bridge ->
                                if (i > 0) RowDivider()
                                ListRow(R.drawable.lucide_lightbulb, bridge.optString("name", "Hue 桥接器"), bridge.optString("host"), Palette.hue) {
                                    PillButton("配对") { start(bridge) }
                                }
                            }
                        }
                    }
                    problem?.let { Problem(it) }
                    if (!scanning) TextLink("重新搜索", R.drawable.lucide_radar) { scope.launch { scan() } }
                }
                Section("或按地址连接") {
                    Card(padding = 16.dp) {
                        InputField("桥接器地址", host, { host = it }, "例如 192.168.1.20", keyboard = KeyboardType.Uri, imeAction = ImeAction.Go,
                            onSubmit = { if (host.isNotBlank()) start(JSONObject().put("host", host.trim()).put("name", "Hue 桥接器")) })
                    }
                    SecondaryButton("配对", enabled = host.isNotBlank()) { start(JSONObject().put("host", host.trim()).put("name", "Hue 桥接器")) }
                    Footnote("不需要账号：按下桥接器按钮后，它会放行一个应用。它给出的密钥保存在这台手机上，" +
                        "以及你已配对的电脑上。")
                }
            }
        }
    }
    confirm?.let { ConfirmDialog(it) { confirm = null } }
}

@Composable
private fun PressButton(name: String, secondsLeft: Int, cancel: () -> Unit) {
    val pulse = rememberInfiniteTransition(label = "pulse").animateFloat(1f, 1.12f, infiniteRepeatable(tween(1100), RepeatMode.Reverse), label = "pulse")
    Column(Modifier.fillMaxWidth().padding(top = 30.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(22.dp)) {
        Box(Modifier.size(150.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(150.dp).background(Palette.surfaceHigh, CircleShape))
            Box(Modifier.size(150.dp).scale(pulse.value).alpha(2 - pulse.value).border(3.dp, Palette.hue.copy(alpha = 0.7f), CircleShape))
            Box(Modifier.size(56.dp).shadow(18.dp, CircleShape, spotColor = Palette.hue).background(Color.White.copy(alpha = 0.9f), CircleShape))
        }
        Text("按下桥接器上的圆形按钮", style = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Palette.text,
            textAlign = TextAlign.Center))
        Text("$name · 还有 $secondsLeft 秒", style = TextStyle(fontSize = 15.sp, color = Palette.muted))
        SecondaryButton("取消", onClick = cancel)
    }
}
