package dev.housecontrol.android.mijia

import dev.housecontrol.android.core.*
import dev.housecontrol.android.core.jsonOf
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** MIoT-Spec service/property/action description of one Xiaomi device. */
data class MiChoice(val value: Double, val name: String)
data class MiProperty(
    val siid: Int, val piid: Int, val name: String, val format: String,
    val readable: Boolean, val writable: Boolean, val min: Double?, val max: Double?,
    val choices: List<MiChoice>,
)
data class MiAction(val aiid: Int, val name: String)
data class MiService(val iid: Int, val type: String, val properties: List<MiProperty>, val actions: List<MiAction>)
data class MiSpec(val urn: String, val services: List<MiService>, var role: String? = null)

/** A Xiaomi device as returned by /home/device_list. */
data class MiDevice(
    val did: String, val name: String, val model: String, val online: Boolean,
    val room: String?, val specURN: String?,
)

object MijiaSpec {
    private val SENSOR_TYPES = listOf(
        ":environment:", ":temperature-humidity-sensor:", ":motion-sensor:",
        ":submersion-sensor:", ":smoke-sensor:", ":door-sensor:", ":magnet-sensor:",
    )
    private val APPLIANCE_TYPES = listOf(
        ":vacuum:", ":water-heater:", ":electric-blanket:", ":air-fryer:",
        ":water-dispenser:", ":television:", ":air-purifier:", ":dehumidifier:",
        ":humidifier:", ":heater:", ":fan:", ":kettle:", ":cooker:",
    )
    val APPLIANCE_ACTIONS = mapOf(
        "start-sweep" to Pair("start", "清扫"),
        "start-sweep-mop" to Pair("sweep-mop", "扫拖"),
        "start-mop" to Pair("mop", "拖地"),
        "stop-sweeping" to Pair("stop", "暂停"),
        "start-charge" to Pair("charge", "回充"),
    )
    private val CHOICE_LABELS = mapOf(
        "silent" to "静音", "basic" to "标准", "strong" to "强力", "full speed" to "全速",
        "custom" to "自定义", "common" to "常规", "mite removal" to "除螨",
        "off" to "已关闭", "idle" to "待机", "busy" to "运行中", "preheat" to "预热中",
        "sweeping" to "清扫中", "go charging" to "回充中", "charging" to "充电中",
        "paused" to "已暂停", "error" to "故障", "updating" to "升级中",
        "emptying" to "集尘中", "wash" to "洗拖布", "no faults" to "正常",
        "pump fault" to "水泵故障", "temperature fault" to "温度故障",
        "hydropenia" to "缺水", "low" to "低", "middle" to "中", "high" to "高",
    )

    fun panelMode(name: String): String? {
        val n = name.lowercase()
        return when {
            n.contains("cool") || n.contains("制冷") -> "cool"
            n.contains("heat") || n.contains("制热") -> "heat"
            n.contains("dry") || n.contains("除湿") -> "dry"
            n.contains("fan") || n.contains("送风") -> "fan"
            n.contains("auto") || n.contains("自动") -> "auto"
            else -> null
        }
    }

    fun panelFan(name: String): String? {
        val n = name.lowercase()
        return when {
            n.contains("turbo") || n.contains("强力") || n.contains("超强") -> "turbo"
            n.contains("high") || n.contains("高风") || n.contains("高速") -> "high"
            n.contains("med") || n.contains("mid") || n.contains("中风") || n.contains("中速") -> "medium"
            n.contains("low") || n.contains("低风") || n.contains("低速") || n.contains("静音") -> "low"
            n.contains("auto") || n.contains("自动") -> "auto"
            else -> null
        }
    }

    fun roleOf(spec: MiSpec): String? {
        for (s in spec.services) {
            if (s.type.contains(":light:")) return "light"
            if (s.type.contains(":air-conditioner:")) return "ac"
            if (s.type.contains(":curtain:")) return "cover"
        }
        if (spec.services.any { it.type.contains(":switch:") }) return "light"
        if (spec.services.any { s -> SENSOR_TYPES.any { s.type.contains(it) } }) return "sensor"
        if (spec.services.any { s -> APPLIANCE_TYPES.any { s.type.contains(it) } }) return "appliance"
        return null
    }

    fun roleFromModel(model: String?): String? {
        val n = model?.lowercase() ?: return null
        return when {
            n.contains("aircondition") || n.contains("air_condition") || n.contains(".ac") -> "ac"
            n.contains("curtain") || n.contains("cover") || n.contains("blind") -> "cover"
            n.contains("light") || n.contains("lamp") || n.contains("bulb") || n.contains("ceiling") -> "light"
            n.contains("switch") || n.contains("plug") || n.contains("socket") || n.contains("outlet") -> "light"
            n.contains("sensor") || n.contains("thermo") || n.contains("humid") ||
                n.contains("flood") || n.contains("leak") || n.contains("smoke") || n.contains("motion") -> "sensor"
            n.contains("vacuum") || n.contains("waterheater") || n.contains("blanket") ||
                n.contains("fryer") || n.contains("waterdispenser") || n.contains("television") -> "appliance"
            else -> null
        }
    }

    fun serviceOptions(spec: MiSpec?, role: String?): List<MiService> {
        if (spec == null || role == null) return emptyList()
        return when (role) {
            "light" -> spec.services.filter { it.type.contains(":light:") }.ifEmpty { spec.services.filter { it.type.contains(":switch:") } }
            "ac" -> spec.services.filter { it.type.contains(":air-conditioner:") }
            "cover" -> spec.services.filter { it.type.contains(":curtain:") }
            "appliance" -> spec.services.filter { s -> APPLIANCE_TYPES.any { s.type.contains(it) } }
            else -> spec.services.filter { s -> SENSOR_TYPES.any { s.type.contains(it) } }
        }
    }

    fun pickService(spec: MiSpec?, role: String?, siid: Int?): MiService? {
        val options = serviceOptions(spec, role)
        return if (siid != null) options.firstOrNull { it.iid == siid } else options.firstOrNull()
    }

    fun prop(service: MiService?, name: String): MiProperty? = service?.properties?.firstOrNull { it.name == name }

    private fun propertyName(urn: String): String {
        val parts = urn.split(":")
        return if (parts.size >= 4 && parts[2] in listOf("property", "action", "event")) parts[3] else urn
    }

    fun parseSpec(root: JSONObject, fallbackUrn: String): MiSpec {
        val services = root.optJSONArray("services").objects().mapNotNull { s ->
            val iid = s.optInt("iid", -1)
            val type = s.string("type") ?: return@mapNotNull null
            if (iid < 0) return@mapNotNull null
            val properties = s.optJSONArray("properties").objects().mapNotNull { raw ->
                val piid = raw.optInt("iid", -1)
                val rawType = raw.string("type") ?: return@mapNotNull null
                if (piid < 0) return@mapNotNull null
                val access = raw.optJSONArray("access").strings().ifEmpty { listOf("read") }
                val range = raw.optJSONArray("value-range")
                val choices = raw.optJSONArray("value-list").objects().map { c ->
                    MiChoice(c.optDouble("value", 0.0), c.string("description")
                        ?: c.string("description-en") ?: c.opt("value")?.toString() ?: c.optDouble("value").toString())
                }
                MiProperty(
                    siid = iid, piid = piid, name = propertyName(rawType),
                    format = raw.string("format") ?: "string",
                    readable = "read" in access, writable = "write" in access,
                    min = range?.let { if (it.length() > 0) it.optDouble(0).takeIf { v -> !v.isNaN() } else null },
                    max = range?.let { if (it.length() > 1) it.optDouble(1).takeIf { v -> !v.isNaN() } else null },
                    choices = choices,
                )
            }
            val actions = s.optJSONArray("actions").objects().mapNotNull { a ->
                val aiid = a.optInt("iid", -1)
                val aType = a.string("type") ?: return@mapNotNull null
                if (aiid < 0) null else MiAction(aiid, propertyName(aType))
            }
            MiService(iid, type, properties, actions)
        }
        return MiSpec(root.string("type") ?: fallbackUrn, services)
    }

    private fun numOf(values: Map<String, Any?>, property: MiProperty?): Double? {
        if (property == null) return null
        return when (val raw = values["${property.siid}.${property.piid}"]) {
            is Number -> raw.toDouble()
            is Boolean -> if (raw) 1.0 else 0.0
            is String -> raw.trim().toDoubleOrNull()
            else -> null
        }
    }

    private fun boolOf(values: Map<String, Any?>, property: MiProperty?): Boolean? {
        if (property == null) return null
        return when (val raw = values["${property.siid}.${property.piid}"]) {
            is Boolean -> raw
            is Number -> raw.toDouble() != 0.0
            else -> null
        }
    }

    private fun choiceLabel(choice: MiChoice): String =
        CHOICE_LABELS[choice.name.lowercase()] ?: choice.name

    fun sensorLabel(service: MiService?): String {
        val type = service?.type ?: ""
        return when {
            type.contains(":submersion-sensor:") -> "水浸传感器"
            type.contains(":smoke-sensor:") -> "烟雾传感器"
            type.contains(":motion-sensor:") -> "人体移动"
            type.contains(":door-sensor:") || type.contains(":magnet-sensor:") -> "门窗传感器"
            prop(service, "temperature") != null && prop(service, "relative-humidity") != null -> "温湿度传感器"
            prop(service, "temperature") != null -> "温度传感器"
            prop(service, "relative-humidity") != null -> "湿度传感器"
            else -> "传感器"
        }
    }

    fun applianceLabel(service: MiService?): String {
        val t = service?.type ?: ""
        return when {
            t.contains(":vacuum:") -> "扫地机器人"
            t.contains(":water-heater:") -> "热水器"
            t.contains(":electric-blanket:") -> "水暖毯"
            t.contains(":air-fryer:") -> "空气炸锅"
            t.contains(":water-dispenser:") -> "净饮机"
            t.contains(":television:") -> "电视"
            t.contains(":air-purifier:") -> "空气净化器"
            t.contains(":dehumidifier:") -> "除湿机"
            t.contains(":humidifier:") -> "加湿器"
            t.contains(":heater:") -> "取暖器"
            t.contains(":fan:") -> "风扇"
            t.contains(":kettle:") -> "电热水壶"
            t.contains(":cooker:") -> "电饭煲"
            else -> "电器"
        }
    }

    fun applianceCaps(service: MiService?): List<String> = buildList {
        if (prop(service, "on")?.writable == true) add("power")
        if (prop(service, "target-temperature")?.writable == true) add("target-temp")
        val mode = prop(service, "mode")
        if (mode?.writable == true && mode.choices.isNotEmpty()) add("mode")
    }

    fun applianceActions(spec: MiSpec?): List<Triple<String, String, Pair<Int, Int>>> {
        if (spec == null) return emptyList()
        val out = mutableListOf<Triple<String, String, Pair<Int, Int>>>()
        for (service in spec.services) {
            for (action in service.actions) {
                val known = APPLIANCE_ACTIONS[action.name] ?: continue
                if (out.any { it.first == known.first }) continue
                out += Triple(known.first, known.second, service.iid to action.aiid)
            }
        }
        return out
    }

    /** Converts raw <code>"siid.piid" -> value</code> properties into the panel's state. */
    fun readingOf(spec: MiSpec, values: Map<String, Any?>, online: Boolean, siid: Int? = null): JSONObject {
        val reading = jsonOf("online" to online)
        if (!online) return reading
        when (spec.role) {
            "appliance" -> {
                val service = pickService(spec, "appliance", siid)
                val a = JSONObject()
                numOf(values, prop(service, "on"))?.let { a.put("on", it != 0.0) }
                numOf(values, prop(service, "target-temperature"))?.let { a.put("target", it) }
                numOf(values, prop(service, "temperature"))?.let { a.put("temperature", it) }
                numOf(values, prop(service, "mode"))?.let { a.put("mode", it) }
                val statusProperty = prop(service, "status")
                numOf(values, statusProperty)?.let { status ->
                    a.put("status", status)
                    statusProperty?.choices?.firstOrNull { it.value == status }?.let { a.put("statusText", choiceLabel(it)) }
                }
                numOf(values, prop(service, "battery-level"))?.let { a.put("battery", it) }
                numOf(values, prop(service, "water-level"))?.let { a.put("water", it) }
                reading.put("appliance", a)
            }
            "light" -> {
                val service = pickService(spec, "light", siid)
                val light = jsonOf("on" to (boolOf(values, prop(service, "on")) ?: false))
                numOf(values, prop(service, "brightness"))?.let { light.put("brightness", max(0.01, min(1.0, it / 100.0))) }
                numOf(values, prop(service, "color-temperature"))?.let {
                    light.put("temp", max(1700.0, min(6500.0, it))); light.put("color", JSONObject.NULL)
                }
                numOf(values, prop(service, "color"))?.let {
                    light.put("color", "#%06x".format(it.toLong() and 0xFFFFFF)); light.put("temp", JSONObject.NULL)
                }
                reading.put("light", light)
            }
            "ac" -> {
                val service = pickService(spec, "ac", siid)
                val ac = jsonOf("on" to (boolOf(values, prop(service, "on")) ?: false))
                numOf(values, prop(service, "target-temperature"))?.let { ac.put("target", it) }
                val modeProperty = prop(service, "mode")
                val modeValue = numOf(values, modeProperty)
                if (modeValue != null) modeProperty?.choices?.firstOrNull { it.value == modeValue }
                    ?.let { panelMode(it.name) }?.let { ac.put("mode", it) }
                val fanProperty = prop(service, "fan-level")
                val fanValue = numOf(values, fanProperty)
                if (fanValue != null) fanProperty?.choices?.firstOrNull { it.value == fanValue }
                    ?.let { panelFan(it.name) }?.let { ac.put("fan", it) }
                boolOf(values, prop(service, "vertical-swing"))?.let { ac.put("swing", if (it) "swing" else "off") }
                spec.services.firstOrNull { it.type.contains(":environment:") }?.let { env ->
                    numOf(values, prop(env, "temperature"))?.let { ac.put("roomTemp", it) }
                }
                val modes = modeProperty?.choices?.mapNotNull { panelMode(it.name) }?.toSet() ?: emptySet()
                val fans = fanProperty?.choices?.mapNotNull { panelFan(it.name) }?.toSet() ?: emptySet()
                reading.put("ac", ac)
                reading.put("features", jsonOf(
                    "modes" to listOf("cool", "heat", "dry", "fan", "auto").filter { it in modes },
                    "fans" to FanOrder.filter { it in fans },
                    "swing" to (prop(service, "vertical-swing")?.writable == true),
                    "sleep" to false, "eco" to false,
                ))
            }
            "cover" -> {
                val service = pickService(spec, "cover", siid)
                val cover = JSONObject()
                val position = numOf(values, prop(service, "current-position"))
                    ?: numOf(values, prop(service, "target-position"))
                if (position != null) {
                    cover.put("position", max(0.0, min(1.0, position / 100.0)))
                    cover.put("on", position > 0)
                } else boolOf(values, prop(service, "on"))?.let {
                    cover.put("on", it); cover.put("position", if (it) 1.0 else 0.0)
                }
                reading.put("cover", cover)
            }
            else -> {
                val sensor = pickService(spec, "sensor", siid)
                numOf(values, prop(sensor, "temperature"))?.let { reading.put("temperature", it) }
                numOf(values, prop(sensor, "relative-humidity"))?.let { reading.put("humidity", it) }
            }
        }
        return reading
    }

    private val FanOrder = listOf("auto", "low", "medium", "high", "turbo")

    /** Converts a panel patch into MIoT `set_properties` items. */
    fun commandsOf(kind: String, spec: MiSpec?, did: String, patch: JSONObject, state: JSONObject, siid: Int? = null): List<JSONObject> {
        val service = pickService(spec, kind, siid) ?: return emptyList()
        val set = { property: MiProperty, value: Any -> jsonOf("did" to did, "siid" to property.siid, "piid" to property.piid, "value" to value) }
        val merged = patch.copy()
        if (!merged.has("on") && state.bool("on") == true &&
            listOf("brightness", "temp", "color").any { merged.has(it) }) merged.put("on", true)
        val out = mutableListOf<JSONObject>()
        when (kind) {
            "light" -> {
                if (merged.has("on") && !merged.isNull("on")) prop(service, "on")?.let { out += set(it, merged.getBoolean("on")) }
                if (merged.has("brightness")) prop(service, "brightness")?.let {
                    out += set(it, max(0.01, min(1.0, merged.optDouble("brightness", 1.0))) * 100)
                }
                if (merged.has("temp")) prop(service, "color-temperature")?.let {
                    out += set(it, merged.optDouble("temp", 3200.0).roundToInt())
                }
                if (merged.has("color")) prop(service, "color")?.let {
                    val hex = merged.string("color")?.removePrefix("#") ?: ""
                    if (hex.length == 6) hex.toLongOrNull(16)?.let { v -> out += set(it, v) }
                }
            }
            "ac" -> {
                if (merged.has("on") && !merged.isNull("on")) prop(service, "on")?.let { out += set(it, merged.getBoolean("on")) }
                if (merged.has("target")) prop(service, "target-temperature")?.let {
                    out += set(it, Math.round(merged.optDouble("target", 23.0) * 10) / 10.0)
                }
                if (merged.has("mode")) prop(service, "mode")?.let { p ->
                    val wanted = merged.string("mode")
                    p.choices.firstOrNull { panelMode(it.name) == wanted }?.let { out += set(p, it.value) }
                }
                if (merged.has("fan")) prop(service, "fan-level")?.let { p ->
                    val wanted = merged.string("fan")
                    p.choices.firstOrNull { panelFan(it.name) == wanted }?.let { out += set(p, it.value) }
                }
                if (merged.has("swing")) prop(service, "vertical-swing")?.let {
                    out += set(it, merged.string("swing") != "off")
                }
            }
            "cover" -> {
                val target = prop(service, "target-position")
                if (target != null) {
                    when {
                        merged.has("position") -> out += set(target, max(0.0, min(1.0, merged.optDouble("position", 0.0))) * 100)
                        merged.has("on") && !merged.isNull("on") -> out += set(target, if (merged.getBoolean("on")) 100.0 else 0.0)
                    }
                }
            }
            "appliance" -> {
                prop(service, "on")?.takeIf { it.writable }?.let { p ->
                    if (merged.has("on") && !merged.isNull("on")) out += set(p, merged.getBoolean("on"))
                }
                prop(service, "target-temperature")?.takeIf { it.writable }?.let { p ->
                    if (merged.has("target")) {
                        val v = max(p.min ?: Double.NEGATIVE_INFINITY, min(p.max ?: Double.POSITIVE_INFINITY, merged.optDouble("target", 0.0)))
                        out += set(p, v.roundToInt())
                    }
                }
                prop(service, "mode")?.takeIf { it.writable }?.let { p ->
                    if (merged.has("mode")) {
                        val v = merged.optDouble("mode", Double.NaN)
                        if (p.choices.any { it.value == v }) out += set(p, v)
                    }
                }
            }
        }
        return out
    }
}
