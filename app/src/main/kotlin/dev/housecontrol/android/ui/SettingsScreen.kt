package dev.housecontrol.android.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.housecontrol.android.AppModel
import dev.housecontrol.android.BuildConfig
import dev.housecontrol.android.R
import dev.housecontrol.android.Route

import androidx.compose.ui.graphics.Color as UiColor

/** Who makes House Control and where to find it. */
object About {
    const val DEVELOPER = "0xProbability"
    const val WEBSITE = "https://house-control-3d.vercel.app"
    const val PRIVACY = "https://house-control-3d.vercel.app/privacy"
    const val SUPPORT = "https://house-control-3d.vercel.app/support"
    const val X = "https://x.com/0xProbabillity"
    const val GITHUB = "https://github.com/0xProbabillity"
    const val SOURCE = "https://github.com/0xProbabillity/house-control-android"
}

/** Which home is shown, and the platform connections right on this screen. */
@Composable
fun SettingsScreen(model: AppModel, open: (Route) -> Unit, close: () -> Unit) {
    var confirm by remember { mutableStateOf<Confirmation?>(null) }
    Screen("设置", onClose = close) {
        HomeSection(model, open)
        EarlierSection(model) { confirm = it }
        ShortcutsSection(model, open)
        ConnectionsSection(model, open) { confirm = it }
        AboutSection()
    }
    confirm?.let { ConfirmDialog(it) { confirm = null } }
}

/** A question before something that cannot simply be undone. */
data class Confirmation(val title: String, val message: String, val action: String, val run: () -> Unit)

@Composable
fun ConfirmDialog(confirmation: Confirmation, dismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        containerColor = Palette.raised,
        title = { Text(confirmation.title, color = Palette.text) },
        text = { Text(confirmation.message, color = Palette.muted) },
        confirmButton = {
            TextButton({ dismiss(); confirmation.run() }) { Text(confirmation.action, color = Palette.red) }
        },
        dismissButton = { TextButton(dismiss) { Text("取消", color = Palette.accent) } },
    )
}

@Composable
private fun HomeSection(model: AppModel, open: (Route) -> Unit) {
    Section("家庭") {
        Card {
            if (model.hasCustomPlan) {
                val devices = when (model.linkedDevices) {
                    0 -> "未链接真实设备"
                    1 -> "已链接 1 台真实设备"
                    else -> "已链接 ${model.linkedDevices} 台真实设备"
                }
                PlanRow(model, "custom", model.customPlanName ?: "我的家", if (model.activePlan == "custom") devices else "你的家",
                    R.drawable.lucide_house, Palette.warm)
                RowDivider()
            }
            PlanRow(model, "myhome", "示例户型", "中文示例 · 8 个房间，含窗帘", R.drawable.lucide_house, Palette.accent)
            RowDivider()
            PlanRow(model, "home", "公寓", "示例 · 5 个房间，模拟设备", R.drawable.lucide_building_2, Palette.accent)
            RowDivider()
            PlanRow(model, "studio", "单间", "示例 · 3 个房间，模拟设备", R.drawable.lucide_layout_grid, Palette.accent)
            RowDivider()
            PlanRow(model, "house", "住宅", "示例 · 2 层，10 个房间，模拟设备", R.drawable.lucide_house, Palette.accent)
        }
        Card {
            LinkRow(R.drawable.lucide_pencil_ruler, "编辑户型", "房间、灯具、空调、家具") { model.openEditor() }
            RowDivider()
            LinkRow(R.drawable.lucide_link_2, "设备",
                if (model.linkedDevices == 0) "把户型里的设备接到真实设备" else "已链接 ${model.linkedDevices} 台真实设备",
                Palette.green) { open(Route.Devices) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("新建家", Modifier.weight(1f), R.drawable.lucide_plus) { model.showNewHome = true }
            SecondaryButton("导入文件", Modifier.weight(1f), R.drawable.lucide_download) { model.requestImport() }
        }
        if (!model.hasCustomPlan) {
            Footnote("在这里创建自己的家，或导入已有的户型文件。")
        }
    }
}

/** The copies of the home kept before something replaced it; a tap brings one back. */
@Composable
private fun EarlierSection(model: AppModel, confirm: (Confirmation) -> Unit) {
    val earlier = remember(model.activePlan, model.customPlanName) { model.earlierHomes() }
    if (earlier.isEmpty()) return
    val format = remember { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT) }
    Section("历史户型备份") {
        Card {
            earlier.take(8).forEachIndexed { i, home ->
                if (i > 0) RowDivider()
                val rooms = if (home.rooms == 1) "1 个房间" else "${home.rooms} 个房间"
                val devices = if (home.devices == 1) "1 台设备" else "${home.devices} 台设备"
                ListRow(R.drawable.lucide_refresh_ccw, home.name, "${format.format(java.util.Date(home.date))} · $rooms，$devices",
                    Palette.accent, onClick = {
                        confirm(Confirmation("恢复「${home.name}」？",
                            "它将成为本机上的家；当前的家也会在这里保留一份。",
                            "恢复") { model.restoreEarlier(home) })
                    })
            }
        }
        Footnote("当文件、编辑器或导入操作替换当前家之前，原来的家会在这里保留一份。")
    }
}

@Composable
private fun PlanRow(model: AppModel, id: String, name: String, detail: String, icon: Int, tint: androidx.compose.ui.graphics.Color) {
    ListRow(icon, name, detail, tint, onClick = { model.selectPlan(id) }) { Check(model.activePlan == id) }
}

@Composable
private fun ShortcutsSection(model: AppModel, open: (Route) -> Unit) {
    Section("快捷方式") {
        Card {
            val names = model.quickActions.active.joinToString(" · ") { it.title }.ifEmpty { "无" }
            LinkRow(R.drawable.lucide_pointer, "应用快捷方式", names, Palette.warm) { open(Route.Shortcuts) }
        }
        Footnote("长按应用图标即可使用这些快捷方式。桌面小组件（户型俯视图、场景、灯光）和「全部灯光」磁贴，" +
            "可在主屏幕和快捷设置中添加。")
    }
}

/** The platform connections, laid out right in Settings like the old Smart Life screen. */
@Composable
private fun ConnectionsSection(model: AppModel, open: (Route) -> Unit, confirm: (Confirmation) -> Unit) {
    val mijia = model.mijiaInfo
    PlatformSection(
        title = "米家",
        icon = R.drawable.lucide_plug,
        tint = Palette.mijia,
        connected = mijia.optBoolean("connected"),
        name = mijia.optString("account", "米家账号"),
        connectedDetail = "已连接 · ${mijia.optInt("devices")} 台设备",
        detail = "使用小米账号登录后，米家里的灯、空调和窗帘就能接入这个家。",
        connectLabel = "连接米家",
        onConnect = { open(Route.Mijia) },
        confirm = confirm,
        disconnectTitle = "断开米家？",
        disconnectMessage = "米家设备将恢复为本机上的模拟设备。",
        onDisconnect = { model.disconnect("mijia") },
    )
    val ha = model.homeAssistantInfo
    PlatformSection(
        title = "Home Assistant",
        icon = R.drawable.lucide_house_wifi,
        tint = Palette.homeAssistant,
        connected = ha.optBoolean("connected"),
        name = model.homeAssistantName ?: "Home Assistant",
        connectedDetail = ha.optString("url"),
        detail = "连接本地 Home Assistant，控制其中接入的灯具、空调和窗帘。",
        connectLabel = "连接 Home Assistant",
        onConnect = { open(Route.HomeAssistant) },
        confirm = confirm,
        disconnectTitle = "断开 Home Assistant？",
        disconnectMessage = "已链接的设备将恢复为本机上的模拟设备。",
        onDisconnect = { model.disconnect("homeassistant") },
    )
    val hue = model.hueInfo
    PlatformSection(
        title = "Philips Hue",
        icon = R.drawable.lucide_lightbulb,
        tint = Palette.hue,
        connected = hue.optBoolean("connected"),
        name = model.hueName ?: "Hue 桥接器",
        connectedDetail = hue.optString("host"),
        detail = "连接 Hue 桥接器，控制桥接器上的灯光。",
        connectLabel = "连接 Philips Hue",
        onConnect = { open(Route.Hue) },
        confirm = confirm,
        disconnectTitle = "断开 Philips Hue？",
        disconnectMessage = "已链接的灯光将恢复为本机上的模拟设备。",
        onDisconnect = { model.disconnect("hue") },
    )
    if (model.hub.cloud != null) {
        PlatformSection(
            title = "Smart Life",
            icon = R.drawable.lucide_plug,
            tint = Palette.smartLife,
            connected = model.smartLifeConnected,
            name = model.smartLifeAccount.ifEmpty { "已登录" },
            connectedDetail = when (model.linkedDevices) {
                0 -> "此户型中未链接设备"
                1 -> "正在控制 1 台设备"
                else -> "正在控制 ${model.linkedDevices} 台设备"
            },
            detail = "使用 Smart Life 或涂鸦智能账号登录后，户型里链接的灯和空调就会变成真实设备。",
            connectLabel = "连接 Smart Life",
            onConnect = { open(Route.SmartLife) },
            confirm = confirm,
            disconnectTitle = "退出 Smart Life 登录？",
            disconnectMessage = "灯和空调将恢复为本机上的模拟设备。",
            onDisconnect = { model.signOut() },
        )
    }
    Footnote("一个家里可以同时使用多个平台。连接后可在户型编辑器里把每盏灯、每台空调绑到具体设备。")
}

@Composable
private fun PlatformSection(
    title: String,
    icon: Int,
    tint: UiColor,
    connected: Boolean,
    name: String,
    connectedDetail: String,
    detail: String,
    connectLabel: String,
    onConnect: () -> Unit,
    confirm: (Confirmation) -> Unit,
    disconnectTitle: String,
    disconnectMessage: String,
    onDisconnect: () -> Unit,
) {
    Section(title) {
        if (connected) {
            Card {
                ListRow(icon, name, connectedDetail, tint, status = Palette.green)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("管理", Modifier.weight(1f), R.drawable.lucide_sliders_horizontal) { onConnect() }
                SecondaryButton("断开连接", Modifier.width(130.dp), tint = Palette.red) {
                    confirm(Confirmation(disconnectTitle, disconnectMessage, "断开连接") { onDisconnect() })
                }
            }
        } else {
            Card(padding = 16.dp) {
                Row(verticalAlignment = Alignment.Top) {
                    IconBadge(icon, tint)
                    Spacer(Modifier.width(14.dp))
                    androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("未连接", style = Type.title)
                        Text(detail, style = TextStyle(fontSize = 14.sp, color = Palette.muted, lineHeight = 19.sp))
                    }
                }
            }
            SecondaryButton(connectLabel, icon = R.drawable.lucide_link_2) { onConnect() }
        }
    }
}

@Composable
private fun AboutSection() {
    val context = LocalContext.current
    fun browse(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    Section("关于") {
        Card {
            InfoRow("版本", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            RowDivider()
            InfoRow("隐私", "无账号、无统计分析")
        }
        Footnote("House Control 只与你自己的设备通信：" + (if (BuildConfig.SMART_LIFE) "Smart Life 的涂鸦服务器、" else "") + "你的 Home Assistant、Hue 桥接器、" +
            "米家（小米云端）。除此之外不会向本机外发送任何数据。")
        Card {
            LinkRow(R.drawable.lucide_globe, "官网", "功能介绍、帮助与 Mac 应用", external = true) { browse(About.WEBSITE) }
            RowDivider()
            LinkRow(R.drawable.lucide_shield_check, "隐私政策", "不收集任何数据", Palette.green, external = true) { browse(About.PRIVACY) }
            RowDivider()
            LinkRow(R.drawable.lucide_circle_question_mark, "支持", "问题与反馈", Palette.warm, external = true) { browse(About.SUPPORT) }
        }
    }
    Section("开发者") {
        Card {
            LinkRow(R.drawable.lucide_at_sign, "${About.DEVELOPER} 的 X", "@0xProbabillity", Palette.text, external = true) { browse(About.X) }
            // The Play edition leaves out GitHub: its pages carry donation addresses and APK downloads.
            if (!BuildConfig.PLAY_STORE) {
            RowDivider()
            LinkRow(R.drawable.lucide_code_xml, "${About.DEVELOPER} 的 GitHub", "github.com/0xProbabillity", Palette.text, external = true) {
                browse(About.GITHUB)
            }
            RowDivider()
            LinkRow(R.drawable.lucide_package, "源代码", "House Control 是开源项目", Palette.text, external = true) { browse(About.SOURCE) }
            }
        }
    }
}

@Composable
private fun InfoRow(title: String, value: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = TextStyle(fontSize = 16.sp, color = Palette.text))
        Text(value, style = TextStyle(fontSize = 15.sp, color = Palette.muted))
    }
}
