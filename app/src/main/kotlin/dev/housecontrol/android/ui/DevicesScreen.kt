package dev.housecontrol.android.ui

import dev.housecontrol.android.BuildConfig
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.housecontrol.android.AppModel
import dev.housecontrol.android.R
import dev.housecontrol.android.core.DeviceKind
import dev.housecontrol.android.core.PlanEditor
import kotlinx.coroutines.launch
import org.json.JSONObject

/** A device of a connected platform, as `DeviceHub.allDevices` lists it. */
data class RealDevice(val raw: JSONObject) {
    val service: String get() = raw.optString("service")
    val deviceId: String get() = raw.optString("id")
    val ref get() = PlanEditor.DeviceRef(service, deviceId)
    val name: String get() = raw.optString("name").ifEmpty { deviceId }
    val kind: String get() = raw.optString("kind", "light")
    val online get() = raw.optBoolean("online", true)
    val detail: String get() = listOf(raw.optString("room"), raw.optString("detail")).filter { it.isNotEmpty() }.joinToString(" · ")
}

fun serviceTint(service: String) = when (service) {
    "smartlife" -> Palette.smartLife
    "homeassistant" -> Palette.homeAssistant
    "hue" -> Palette.hue
    "mijia" -> Palette.smartLife
    else -> Palette.warm
}

fun serviceIcon(service: String) = when (service) {
    "smartlife" -> R.drawable.lucide_plug
    "homeassistant" -> R.drawable.lucide_house_wifi
    "mijia" -> R.drawable.lucide_plug
    else -> R.drawable.lucide_lightbulb
}

fun serviceTitle(service: String) = when (service) {
    "smartlife" -> "Smart Life"
    "homeassistant" -> "Home Assistant"
    "hue" -> "Philips Hue"
    "mijia" -> "米家"
    else -> "Apple Home"
}

/** What a picker is choosing: the device of a lamp or AC, or an AC's thermometer. */
private data class Picking(val item: PlanEditor.Item, val sensor: Boolean)

/**
 * Every lamp and AC of the plan and the real device it is linked to; tapping one picks its
 * device from the list of everything the connected platforms have.
 */
@Composable
fun DevicesScreen(model: AppModel, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf(listOf<RealDevice>()) }
    var errors by remember { mutableStateOf(mapOf<String, String>()) }
    var loading by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<Picking?>(null) }
    var adding by remember { mutableStateOf(false) }
    // Survives DevicePicker / AddDevicesScreen so returning keeps the device list's scroll offset.
    val listScroll = rememberScrollState()

    fun load() {
        loading = true
        scope.launch {
            val (list, problems) = model.allDevices()
            devices = list.map(::RealDevice).sortedBy { it.name.lowercase() }
            errors = problems
            loading = false
            loaded = true
        }
    }
    LaunchedEffect(Unit) { if (model.hasAnyConnection) load() }

    val editor = remember(model.planVersion) { model.currentPlan?.let(::PlanEditor) }
    val current = picking
    if (current != null) {
        BackHandler { picking = null }
        val kind = if (current.sensor) "sensor" else when (current.item.kind) {
            DeviceKind.AC -> "ac"
            DeviceKind.COVER -> "cover"
            else -> "light"
        }
        DevicePicker(
            title = if (current.sensor) "${current.item.name} · 室温" else current.item.name,
            kind = kind,
            current = if (current.sensor) current.item.sensor else current.item.link,
            used = editor?.usedDevices.orEmpty(),
            devices = devices.filter { !current.sensor || it.service != "smartlife" || current.item.link?.service == "smartlife" },
            close = { picking = null },
        ) { device ->
            model.editPlan { if (current.sensor) it.setSensor(current.item.id, device?.raw) else it.link(current.item.id, device?.raw) }
            model.web.haptic("success")
            picking = null
        }
        return
    }
    if (adding) {
        BackHandler { adding = false }
        AddDevicesScreen(model, devices, editor?.usedDevices.orEmpty(), editor?.rooms.orEmpty()) { adding = false }
        return
    }

    Screen("设备", onBack = back, scrollState = listScroll, trailing = {
        if (loading) CircularProgressIndicator(Modifier.padding(end = 12.dp).size(18.dp), color = Palette.muted, strokeWidth = 2.dp)
        else if (model.hasAnyConnection) TextLink("刷新", color = Palette.accent) { load() }
    }) {
        if (!model.hasAnyConnection) {
            Card(padding = 16.dp) {
                Row(verticalAlignment = Alignment.Top) {
                    IconBadge(R.drawable.lucide_link_2, Palette.warm)
                    Column(Modifier.padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("尚未连接任何平台", style = Type.title)
                        Text((if (BuildConfig.SMART_LIFE) "请先在设置里连接 Smart Life、Home Assistant 或 Philips Hue" else "请先在设置里连接 Home Assistant 或 Philips Hue") +
                            "，连接后它们的设备会出现在这里供选择。",
                            style = TextStyle(fontSize = 14.sp, color = Palette.muted, lineHeight = 19.sp))
                    }
                }
            }
        } else if (errors.isNotEmpty()) {
            Problem(errors.entries.sortedBy { it.key }.joinToString("\n") { "${serviceTitle(it.key)}: ${it.value}" })
        }
        if (editor != null) {
            for (room in editor.rooms) {
                val items = editor.items.filter { it.room == room.id }
                if (items.isEmpty()) continue
                Section(room.title) {
                    Card {
                        items.forEachIndexed { i, item ->
                            if (i > 0) RowDivider()
                            ItemRow(item, devices.firstOrNull { it.ref == item.link }) { picking = Picking(item, false) }
                            if (item.kind == DeviceKind.AC) {
                                val sensor = devices.firstOrNull { it.ref == item.sensor }
                                Row(
                                    Modifier.fillMaxWidth().clickable { picking = Picking(item, true) }.heightIn(min = 44.dp)
                                        .padding(start = 66.dp, end = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("室温", Modifier.weight(1f), style = TextStyle(fontSize = 14.sp, color = Palette.muted))
                                    Text(sensor?.name ?: if (item.sensor != null) "已链接" else "使用空调读数",
                                        style = TextStyle(fontSize = 14.sp, color = if (item.sensor != null) Palette.text else Palette.faint))
                                    Chevron()
                                }
                            }
                        }
                    }
                }
            }
            if (editor.items.isEmpty()) {
                Card(padding = 16.dp) {
                    Text("这个家还没有灯或空调。可以把设备添加到房间，或在编辑器里绘制。", style = Type.body)
                }
            }
        }
        if (model.hasAnyConnection) PrimaryButton("添加设备到房间", icon = R.drawable.lucide_plus, enabled = loaded) { adding = true }
        Footnote(when {
            model.activePlan != "custom" -> "链接设备后，这个示例会变成你自己的家，保存在本机。"
            model.macName != null -> "改动会立即保存，并同步到 ${model.macName}。"
            else -> "改动会立即保存。"
        })
    }
}

@Composable
private fun ItemRow(item: PlanEditor.Item, device: RealDevice?, onClick: () -> Unit) {
    val link = item.link
    val icon = if (item.kind == DeviceKind.AC) R.drawable.lucide_air_vent else R.drawable.lucide_lamp_ceiling
    val tint = link?.let { serviceTint(it.service) } ?: Palette.faint
    val detail = when {
        link == null -> "模拟设备"
        device == null -> serviceTitle(link.service)
        !device.online -> "${device.name} · ${serviceTitle(link.service)} · 离线"
        else -> "${device.name} · ${serviceTitle(link.service)}"
    }
    ListRow(icon, item.name, detail, tint, onClick, status = if (link != null) (if (device?.online == false) Palette.red else Palette.green) else null) { Chevron() }
}

/** Every device of the right kind, grouped by platform, plus "None". */
@Composable
private fun DevicePicker(
    title: String, kind: String, current: PlanEditor.DeviceRef?, used: Map<PlanEditor.DeviceRef, String>,
    devices: List<RealDevice>, close: () -> Unit, choose: (RealDevice?) -> Unit,
) {
    Screen(title, onBack = close) {
        Card {
            ListRow(R.drawable.lucide_unlink, if (kind == "sensor") "使用空调读数" else "不链接 — 模拟设备",
                if (kind == "sensor") "使用空调自己的读数，或模拟数值" else "只在 3D 视图里显示，不控制任何设备",
                Palette.faint, onClick = { choose(null) }) { Check(current == null) }
        }
        val candidates = devices.filter { it.kind == kind }
        if (candidates.isEmpty()) Footnote(when (kind) {
            "sensor" -> "已连接的平台里没有温度传感器。"
            "ac" -> "已连接的平台里没有空调。"
            "cover" -> "已连接的平台里没有窗帘。"
            else -> "已连接的平台里没有灯或插座。"
        })
        for ((service, list) in candidates.groupBy { it.service }) {
            Section(serviceTitle(service)) {
                Card {
                    list.forEachIndexed { i, device ->
                        if (i > 0) RowDivider()
                        val usedBy = used[device.ref]?.takeIf { device.ref != current }
                        val detail = listOfNotNull(device.detail.ifEmpty { null }, usedBy?.let { "已被 $it 使用" }, if (!device.online) "离线" else null).joinToString(" · ")
                        ListRow(serviceIcon(service), device.name, detail.ifEmpty { null }, if (device.online) serviceTint(service) else Palette.faint,
                            onClick = { choose(device) }) { Check(device.ref == current) }
                    }
                }
            }
        }
    }
}

/** Puts several real devices into a room at once, already linked. */
@Composable
private fun AddDevicesScreen(
    model: AppModel, devices: List<RealDevice>, used: Map<PlanEditor.DeviceRef, String>, rooms: List<PlanEditor.Room>, close: () -> Unit,
) {
    var chosen by remember { mutableStateOf(setOf<String>()) }
    var room by remember { mutableStateOf(rooms.firstOrNull()?.id ?: NEW_ROOM) }
    var roomName by remember { mutableStateOf("") }
    val candidates = devices.filter { it.kind != "sensor" && it.ref !in used }
    Screen("添加设备", onBack = close) {
        Section("房间") {
            Card {
                rooms.forEachIndexed { i, r ->
                    if (i > 0) RowDivider()
                    ListRow(R.drawable.lucide_square_dashed, r.title, null, Palette.accent, onClick = { room = r.id }) { Check(room == r.id) }
                }
                if (rooms.isNotEmpty()) RowDivider()
                ListRow(R.drawable.lucide_house_plus, "新建房间…", null, Palette.warm, onClick = { room = NEW_ROOM }) { Check(room == NEW_ROOM) }
            }
            if (room == NEW_ROOM) Card(padding = 16.dp) { InputField("房间名称", roomName, { roomName = it }, "厨房") }
        }
        Section("设备") {
            if (candidates.isEmpty()) Footnote("已连接平台的所有设备都已经在户型里了。")
            else Card {
                candidates.forEachIndexed { i, device ->
                    if (i > 0) RowDivider()
                    val key = "${device.service}|${device.deviceId}"
                    ListRow(if (device.kind == "ac") R.drawable.lucide_air_vent else R.drawable.lucide_lightbulb, device.name,
                        listOf(serviceTitle(device.service), device.detail).filter { it.isNotEmpty() }.joinToString(" · "),
                        serviceTint(device.service), onClick = { chosen = if (key in chosen) chosen - key else chosen + key }) { Check(key in chosen) }
                }
            }
            Footnote("它们会分散摆放在房间里，稍后可在编辑器中拖动到位。")
        }
        PrimaryButton(
            if (chosen.isEmpty()) "添加" else "添加 ${chosen.size} 台",
            enabled = chosen.isNotEmpty() && (room != NEW_ROOM || roomName.isNotBlank()),
        ) {
            val picked = candidates.filter { "${it.service}|${it.deviceId}" in chosen }.map { it.raw }
            model.editPlan { editor ->
                val target = if (room == NEW_ROOM) editor.addRoom(roomName.trim()) else room
                editor.add(picked, target)
            }
            model.web.haptic("success")
            close()
        }
    }
}

private const val NEW_ROOM = "\u0000new"
