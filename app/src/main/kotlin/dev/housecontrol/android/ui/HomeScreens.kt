package dev.housecontrol.android.ui

import dev.housecontrol.android.BuildConfig
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.housecontrol.android.AppModel
import dev.housecontrol.android.R

/** Shown once, over the demo home that is already running behind it. */
@Composable
fun WelcomeScreen(model: AppModel) {
    Column(
        Modifier.fillMaxSize().background(Palette.background).windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 10.dp)
            .wrapContentWidth().widthIn(max = 520.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.padding(top = 36.dp).size(76.dp).shadow(22.dp, RoundedCornerShape(20.dp), spotColor = Palette.warm)
                .clip(RoundedCornerShape(20.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFF5C3D85), Color(0xFF21295C), Color(0xFF0D1229)))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.lucide_house), null, Modifier.size(36.dp), tint = Color(0xFFFFF2DB))
        }
        Text("欢迎使用 House Control", Modifier.padding(top = 20.dp),
            style = TextStyle(fontSize = 27.sp, fontWeight = FontWeight.Bold, color = Palette.text, textAlign = TextAlign.Center))
        Text("把家装进口袋，实时 3D 呈现。", Modifier.padding(top = 6.dp),
            style = TextStyle(fontSize = 16.sp, color = Palette.muted, textAlign = TextAlign.Center))
        Column(Modifier.padding(vertical = 34.dp), verticalArrangement = Arrangement.spacedBy(26.dp)) {
            Feature(R.drawable.lucide_pointer, Palette.warm, "点灯开关，拖动调光",
                "灯、颜色、空调和场景，直接在户型图上操作。")
            Feature(R.drawable.lucide_pencil_ruler, Palette.accent, "在这台手机上画，或在电脑上画",
                "房间、灯具、空调都能在这台手机上编辑。随时可与 Mac / PC 配对，两端保持同步。")
            Feature(R.drawable.lucide_lightbulb, Palette.green, "接入真实设备",
                (if (BuildConfig.SMART_LIFE) "支持 Smart Life、Home Assistant 和 Philips Hue。" else "支持 Home Assistant 和 Philips Hue。") +
                    " 在连接之前，所有设备都是模拟的。")
        }
        PrimaryButton("创建我的家", icon = R.drawable.lucide_house) { model.finishWelcome(AppModel.WelcomeChoice.SetUpHere) }
        Spacer(Modifier.size(10.dp))
        SecondaryButton("与 Mac 或 PC 配对", icon = R.drawable.lucide_laptop) { model.finishWelcome(AppModel.WelcomeChoice.Pair) }
        Spacer(Modifier.size(4.dp))
        TextLink("先逛逛示例户型", color = Palette.muted) { model.finishWelcome(AppModel.WelcomeChoice.Demo) }
    }
}

@Composable
private fun Feature(icon: Int, tint: Color, title: String, detail: String) {
    Row(verticalAlignment = Alignment.Top) {
        IconBadge(icon, tint, 44.dp)
        Spacer(Modifier.width(16.dp))
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Palette.text))
            Text(detail, style = TextStyle(fontSize = 14.5.sp, color = Palette.muted, lineHeight = 20.sp))
        }
    }
}

/** Starts the user's own home on this phone: a name and something to start drawing from. */
@Composable
fun NewHomeScreen(model: AppModel, close: () -> Unit) {
    var name by remember { mutableStateOf("我的家") }
    var template by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Confirmation?>(null) }
    val templates = listOf(
        Triple<String?, String, String>(null, "单个房间", "其余部分自己画，或者把已有设备加进来"),
        Triple("myhome", "示例户型（中文）", "示例户型 · 8 个房间，含窗帘与中文设备名"),
        Triple("studio", "单间布局", "3 个房间，带家具，可自行调整"),
        Triple("home", "公寓布局", "5 个房间，带家具，可自行调整"),
        Triple("house", "两层住宅", "10 个房间和楼梯，可自行调整"),
    )
    fun create() = model.createHome(name.trim(), template)

    Screen("新建家", onClose = close, closeLabel = "取消") {
        Section("名称") {
            Card(padding = 16.dp) { InputField("给它起个名字？", name, { name = it }, "我的家") }
        }
        Section("从以下开始") {
            Card {
                templates.forEachIndexed { i, (id, title, detail) ->
                    if (i > 0) RowDivider()
                    ListRow(
                        when (id) {
                            null -> R.drawable.lucide_square_dashed
                            "studio" -> R.drawable.lucide_layout_grid
                            "myhome", "house" -> R.drawable.lucide_house
                            else -> R.drawable.lucide_building_2
                        },
                        title, detail, if (id == null) Palette.warm else Palette.accent, onClick = { template = id },
                    ) { Check(template == id) }
                }
            }
            Footnote("接下来会打开编辑器：用手指拖动房间和灯具，双指缩放。" +
                "在链接真实设备之前，灯具和空调都是模拟的。")
        }
        PrimaryButton("创建并编辑", icon = R.drawable.lucide_pencil_ruler, enabled = name.isNotBlank()) {
            if (model.hasCustomPlan) {
                confirm = Confirmation("替换「${model.customPlanName ?: "你的家"}」？",
                    if (model.macName == null) "本机只保留一个自己的家。如果想保留当前的家，请先从编辑器导出。"
                    else "本机只保留一个自己的家，${model.macName} 也会同步到新的家。", "替换") { create() }
            } else create()
        }
    }
    confirm?.let { ConfirmDialog(it) { confirm = null } }
}

/** Which scenes, lamps and "all lights off" the app icon's menu offers. */
@Composable
fun ShortcutsScreen(model: AppModel, back: () -> Unit) {
    val quick = model.quickActions
    Screen("应用快捷方式", onBack = back) {
        if (quick.options.isEmpty()) {
            Footnote("打开一次主界面后，场景和灯具就会出现在这里。")
        }
        val active = quick.active.map { it.id }.toSet()
        for ((title, prefix) in listOf("场景" to "scene:", "灯" to "")) {
            val list = quick.options.filter { if (prefix.isEmpty()) !it.id.startsWith("scene:") else it.id.startsWith(prefix) }
            if (list.isEmpty()) continue
            Section(title) {
                Card {
                    list.forEachIndexed { i, option ->
                        if (i > 0) RowDivider()
                        ListRow(option.icon, option.title, null, Palette.warm, onClick = { quick.toggle(option.id) }) { Check(option.id in active) }
                    }
                }
            }
        }
        Footnote("最多四个。长按主屏幕上的 House Control 图标即可使用；也可以拖一个出来常驻主屏幕。")
    }
}

