package dev.housecontrol.android.ui

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.housecontrol.android.AppModel
import dev.housecontrol.android.R
import dev.housecontrol.android.Route
import dev.housecontrol.android.core.objects
import kotlinx.coroutines.launch
import org.json.JSONObject

private val MJ_REGIONS = listOf(
    "cn" to "中国大陆", "de" to "欧洲", "us" to "美国",
    "sg" to "新加坡", "i2" to "印度", "ru" to "俄罗斯",
)

private val FieldLabel = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Palette.muted)

/** Connects this phone to a Xiaomi Mi Home account: password first, then a captcha / second-step code when asked. */
@Composable
fun MijiaScreen(model: AppModel, insideEditor: Boolean, open: (Route) -> Unit, back: () -> Unit) {
    val info = model.mijiaInfo
    if (info.optBoolean("connected")) MijiaConnected(model, info, insideEditor, open, back)
    else MijiaLogin(model, back)
}

@Composable
private fun MijiaConnected(model: AppModel, info: JSONObject, insideEditor: Boolean, open: (Route) -> Unit, back: () -> Unit) {
    var confirm by remember { mutableStateOf<Confirmation?>(null) }
    Screen("米家", onBack = back) {
        Section("账号") {
            Card {
                val region = info.optString("region")
                val devices = info.optInt("devices", 0)
                val line = listOf(region, "账号下 $devices 台设备").filter { it.isNotBlank() }.joinToString(" · ")
                ListRow(R.drawable.lucide_plug, info.optString("account").ifEmpty { "已登录" }, line, Palette.mijia, status = Palette.green)
            }
            if (!insideEditor) PrimaryButton("把设备链接到户型", icon = R.drawable.lucide_link_2) { open(Route.Devices) }
            SecondaryButton("断开连接", tint = Palette.red) {
                confirm = Confirmation("断开米家？", "米家的灯、空调和窗帘将恢复为模拟状态。", "断开连接") { model.disconnect("mijia") }
            }
            Footnote("米家走小米云端接口，和 Home Assistant 无关；需要联网，指令经小米服务器下发。" +
                "密码只在登录时用一次，不落盘；本机只保存会话令牌。")
        }
    }
    confirm?.let { ConfirmDialog(it) { confirm = null } }
}

@Composable
private fun MijiaLogin(model: AppModel, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    var account by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var region by remember { mutableStateOf("cn") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var captcha by remember { mutableStateOf<ImageBitmap?>(null) }
    var captchaInput by remember { mutableStateOf("") }
    var verify by remember { mutableStateOf(listOf<JSONObject>()) }
    var channel by remember { mutableStateOf(4) }
    var sent by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }

    suspend fun showCaptcha(path: String) {
        val image = runCatching { model.mijiaCaptcha(path) }.getOrNull()?.let(::decodeDataUrl)
        captcha = image
        if (image == null) problem = "取不到验证码图片，请重试"
    }

    fun connect() {
        if (busy) return
        busy = true
        problem = null
        scope.launch {
            val r = model.mijiaLogin(account.trim(), password, region, captchaInput.trim().takeIf { it.isNotEmpty() })
            val path = if (r.has("captcha") && !r.isNull("captcha")) r.optString("captcha") else null
            val channels = r.optJSONArray("verify").objects()
            when {
                r.has("error") -> {
                    problem = r.optString("error")
                    model.web.haptic("error")
                }
                path != null -> {
                    captchaInput = ""
                    showCaptcha(path)
                }
                channels.isNotEmpty() -> {
                    verify = channels
                    channel = channels.firstOrNull { it.optInt("flag") == 4 }?.optInt("flag") ?: channels.first().optInt("flag")
                    sent = false
                    code = ""
                    captchaInput = ""
                    captcha = null
                }
                // Otherwise signed in: `model.mijiaInfo` changed and this screen is replaced.
            }
            busy = false
        }
    }

    fun sendCode() {
        if (sending) return
        sending = true
        problem = null
        scope.launch {
            val r = model.mijiaSendCode(captchaInput.trim().takeIf { it.isNotEmpty() })
            val path = if (r.has("captcha") && !r.isNull("captcha")) r.optString("captcha") else null
            when {
                r.has("error") -> {
                    problem = r.optString("error")
                    model.web.haptic("error")
                }
                path != null -> {
                    captchaInput = ""
                    showCaptcha(path)
                }
                else -> {
                    sent = true
                    captcha = null
                    captchaInput = ""
                }
            }
            sending = false
        }
    }

    fun verifyCode() {
        if (verifying) return
        verifying = true
        problem = null
        scope.launch {
            val r = model.mijiaVerify(code.trim())
            if (r.has("error")) {
                problem = r.optString("error")
                model.web.haptic("error")
            }
            verifying = false
        }
    }

    val canConnect = account.isNotBlank() && password.isNotEmpty() && !busy

    Screen("米家", onBack = back) {
        if (verify.isNotEmpty()) {
            val where = if (channel == 4) "手机短信" else "绑定的小米账号邮箱"
            Section("二次验证") {
                Card(padding = 16.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("小米认为这次登录需要核实是你本人。选一种方式，验证码会发到你的$where，填在下面就行，不用打开浏览器。",
                            style = Type.body)
                        if (verify.size > 1) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("验证方式", style = FieldLabel)
                                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (v in verify) {
                                        val flag = v.optInt("flag")
                                        val label = if (flag == 4) "短信验证码" else "邮箱验证码"
                                        PillButton(label, tint = if (channel == flag) Palette.accent else Palette.muted) {
                                            if (channel != flag) {
                                                channel = flag
                                                sent = false
                                                code = ""
                                                captcha = null
                                                captchaInput = ""
                                                problem = null
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (captcha != null) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("先填图形验证码", style = FieldLabel)
                                CaptchaImage(captcha!!)
                                InputField("图片里的验证码", captchaInput, { captchaInput = it }, "输入图片中的字符",
                                    imeAction = ImeAction.Done)
                            }
                        }
                        PrimaryButton(
                            if (sending) "发送中…" else if (sent) "重新发送验证码" else "发送验证码",
                            enabled = !verifying, busy = sending,
                        ) { sendCode() }
                        if (sent) {
                            InputField("收到的验证码", code, { code = it }, "填入收到的验证码",
                                keyboard = KeyboardType.Number, imeAction = ImeAction.Done,
                                onSubmit = { if (code.isNotBlank()) verifyCode() })
                            PrimaryButton("验证并登录", enabled = code.isNotBlank(), busy = verifying) { verifyCode() }
                        }
                    }
                }
                problem?.let { Problem(it) }
                Footnote("发送验证码后小米有频率限制，短时间内点「重新发送」可能被拒；先等一两分钟，或者直接填刚收到的那条。")
                Footnote("收不到验证码：看看是不是在垃圾短信/邮件里；再不行就换另一种验证方式，或先在米家 App 里登录一次再回来。")
            }
        } else {
            Section("账号") {
                Card(padding = 16.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        InputField("小米账号", account, { account = it }, "手机号 / 邮箱 / ID", imeAction = ImeAction.Next)
                        InputField("密码", password, { password = it }, "只用于登录一次", secret = true,
                            imeAction = ImeAction.Done, onSubmit = { if (canConnect) connect() })
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("服务器地区", style = FieldLabel)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for ((code, label) in MJ_REGIONS) {
                                    PillButton(label, tint = if (region == code) Palette.accent else Palette.muted) { region = code }
                                }
                            }
                        }
                        if (captcha != null) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("验证码", style = FieldLabel)
                                CaptchaImage(captcha!!)
                                InputField("图片里的验证码", captchaInput, { captchaInput = it }, "输入图片中的字符",
                                    imeAction = ImeAction.Done, onSubmit = { if (canConnect) connect() })
                            }
                        }
                    }
                }
                problem?.let { Problem(it) }
                PrimaryButton(if (captcha != null) "提交验证码" else "连接", enabled = canConnect, busy = busy) { connect() }
                Footnote("走米家云端接口，和 Home Assistant 无关。灯、空调、窗帘都能控，连在网关下的蓝牙 Mesh、Zigbee 子设备也可以，" +
                    "代价是必须联网、指令会经小米服务器。密码只在登录时用一次，不落盘；留下的是会话令牌，存在这台设备上（和 Smart Life 一样）。")
            }
            Section("连不上时") {
                Footnote("一台设备都没有：多半是地区选错了。米家的账号数据按机房隔离，选错了就会看到 0 台。")
                Footnote("要图形验证码：图片会显示在密码下面，填一次再点连接。要求短信二次验证时会直接在页面里发码、填码，不用开浏览器。")
                Footnote("灯或空调没出现在列表里：说明它的型号在 MIoT-Spec 里没有对应到「灯 / 空调 / 窗帘」，可以在连接后看设备详情里的型号。")
            }
        }
    }
}

@Composable
private fun CaptchaImage(bitmap: ImageBitmap) {
    Image(bitmap, "米家验证码",
        Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(12.dp)),
        contentScale = ContentScale.Fit)
}

private fun decodeDataUrl(url: String): ImageBitmap? {
    val comma = url.indexOf(',')
    if (!url.startsWith("data:") || comma < 0) return null
    return runCatching {
        val bytes = Base64.decode(url.substring(comma + 1), Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }.getOrNull()
}
