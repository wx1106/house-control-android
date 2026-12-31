package dev.housecontrol.android.ui

import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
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
import dev.housecontrol.android.sync.SyncClient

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

/** Which home is shown, the link to the Mac, Smart Life and the other connections. */
@Composable
fun SettingsScreen(model: AppModel, open: (Route) -> Unit, close: () -> Unit) {
    var confirm by remember { mutableStateOf<Confirmation?>(null) }
    Screen("设置", onClose = close) {
        HomeSection(model, open)
        EarlierSection(model) { confirm = it }
        ShortcutsSection(model, open)
        MacSection(model, open) { confirm = it }
        if (model.hub.cloud != null) SmartLifeSection(model, open) { confirm = it }
        ConnectionsSection(model, open)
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
            Footnote("在这里创建自己的家，或与 Mac / PC 上的 House Control 配对，那边画好的户型会自动同步过来。")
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
                            "它将成为本机和已配对 Mac 上的家；当前的家也会在这里保留一份。",
                            "恢复") { model.restoreEarlier(home) })
                    })
            }
        }
        Footnote("当文件、编辑器或已配对的 Mac 替换当前家之前，原来的家会在这里保留一份。")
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

@Composable
private fun MacSection(model: AppModel, open: (Route) -> Unit, confirm: (Confirmation) -> Unit) {
    Section("Mac 或 PC") {
        val name = model.macName
        if (name != null) {
            val status = model.syncStatus
            Card {
                ListRow(R.drawable.lucide_laptop, name, syncText(model), Palette.accent, status = syncColor(status))
                if (status is SyncClient.Status.Failed) {
                    RowDivider()
                    Text(status.reason, Modifier.fillMaxWidth().padding(14.dp), style = TextStyle(fontSize = 13.5.sp, color = Palette.red))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("立即同步", Modifier.weight(1f), R.drawable.lucide_refresh_cw) { model.syncNow() }
                SecondaryButton("取消配对", Modifier.width(120.dp), tint = Palette.red) {
                    confirm(Confirmation("与 $name 取消配对？", "户型仍保留在本机，但不再与电脑同步。", "取消配对") {
                        model.unpair()
                    })
                }
            }
            Footnote("两台设备在同一 Wi-Fi 下时，任一端保存的改动（户型、设备链接、Home Assistant 和 Hue）都会同步到另一端。")
        } else {
            Card(padding = 16.dp) {
                Row(verticalAlignment = Alignment.Top) {
                    IconBadge(R.drawable.lucide_laptop, Palette.accent)
                    Spacer(Modifier.width(14.dp))
                    androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("可选：连接 Mac 或 PC", style = Type.title)
                        Text("与 Mac 或 PC 上的 House Control 配对后，房间、灯具、设备链接和平台连接在两台设备上保持一致，" +
                            "改哪一边都一样。", style = TextStyle(fontSize = 14.sp, color = Palette.muted, lineHeight = 19.sp))
                    }
                }
            }
            PrimaryButton("与 Mac 或 PC 配对", icon = R.drawable.lucide_scan_qr_code) { open(Route.Pairing) }
        }
    }
}

private fun syncColor(status: SyncClient.Status) = when (status) {
    SyncClient.Status.Connected -> Palette.green
    is SyncClient.Status.Failed -> Palette.red
    else -> Palette.warm
}

private fun syncText(model: AppModel): String = when (model.syncStatus) {
    SyncClient.Status.Connected -> "已连接 · 已是最新"
    SyncClient.Status.Connecting -> "正在连接…"
    is SyncClient.Status.Failed -> "未同步"
    else -> model.lastSync?.let { "上次同步：" + DateUtils.getRelativeTimeSpanString(it).toString().lowercase() }
        ?: "正在此 Wi-Fi 中查找…"
}

@Composable
private fun SmartLifeSection(model: AppModel, open: (Route) -> Unit, confirm: (Confirmation) -> Unit) {
    Section("Smart Life") {
        if (model.smartLifeConnected) {
            Card {
                ListRow(R.drawable.lucide_shield_check, model.smartLifeAccount.ifEmpty { "已登录" },
                    when (model.linkedDevices) {
                        0 -> "此户型中未链接设备"
                        1 -> "正在控制 1 台设备"
                        else -> "正在控制 ${model.linkedDevices} 台设备"
                    }, Palette.green)
            }
            SecondaryButton("退出登录", tint = Palette.red) {
                confirm(Confirmation("退出 Smart Life 登录？", "灯和空调将恢复为本机上的模拟设备。", "退出登录") {
                    model.signOut()
                })
            }
        } else {
            Card(padding = 16.dp) {
                Row(verticalAlignment = Alignment.Top) {
                    IconBadge(R.drawable.lucide_plug, Palette.smartLife)
                    Spacer(Modifier.width(14.dp))
                    androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("未登录", style = Type.title)
                        Text("使用 Smart Life 或涂鸦智能账号登录后，户型里链接的灯和空调" +
                            "就会变成真实设备。", style = TextStyle(fontSize = 14.sp, color = Palette.muted, lineHeight = 19.sp))
                    }
                }
            }
            SecondaryButton("连接 Smart Life", icon = R.drawable.lucide_link_2) { open(Route.SmartLife) }
        }
    }
}

@Composable
private fun ConnectionsSection(model: AppModel, open: (Route) -> Unit) {
    Section("更多连接") {
        val mijia = model.mijiaInfo
        val mijiaOn = mijia.optBoolean("connected")
        Card {
            LinkRow(R.drawable.lucide_house_wifi, "Home Assistant", model.homeAssistantName ?: "连接你的服务器", Palette.homeAssistant,
                status = if (model.homeAssistantName != null) Palette.green else null) { open(Route.HomeAssistant) }
            RowDivider()
            LinkRow(R.drawable.lucide_lightbulb, "Philips Hue", model.hueName ?: "配对 Hue 桥接器", Palette.hue,
                status = if (model.hueName != null) Palette.green else null) { open(Route.Hue) }
            RowDivider()
            LinkRow(R.drawable.lucide_plug, "米家",
                if (mijiaOn) listOf(mijia.optString("account"), mijia.optString("region")).filter { it.isNotBlank() }.joinToString(" · ")
                else "登录小米账号，直连灯、空调与窗帘", Palette.mijia,
                status = if (mijiaOn) Palette.green else null) { open(Route.Mijia) }
        }
        Footnote("在这里或已配对电脑上设置的 Home Assistant 和 Hue，会通过加密连接共享，在两端都能用。" +
            "米家账号只保存在这台手机上，不随配对同步。" +
            "Apple Home 只存在于苹果设备：想在这里控制 HomeKit 或 Matter 配件，请把它们接入 Home Assistant。")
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
            "米家（小米云端），以及已配对的电脑。除此之外不会向本机外发送任何数据。")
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
