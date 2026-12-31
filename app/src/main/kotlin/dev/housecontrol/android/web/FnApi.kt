package dev.housecontrol.android.web

import android.util.Log
import dev.housecontrol.android.AppModel
import dev.housecontrol.android.core.DeviceKind
import dev.housecontrol.android.core.DeviceReading
import dev.housecontrol.android.core.HueService
import dev.housecontrol.android.core.ServiceFailure
import dev.housecontrol.android.core.jsonOf
import dev.housecontrol.android.core.keyList
import dev.housecontrol.android.core.strings
import dev.housecontrol.android.core.string
import dev.housecontrol.android.mijia.MijiaClient
import dev.housecontrol.android.mijia.MijiaFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * The fnOS server's `/api/…` endpoints, on the phone. The compiled fnOS page expects the
 * same routes and the same JSON shapes as `server/server.mjs` on the NAS; the work behind
 * them is done by the app's existing Kotlin services (Mi Home, Home Assistant, Philips Hue)
 * and its floor-plan store.
 */
class FnApi(private val model: AppModel) {
    data class Reply(val status: Int, val body: String)

    private val plans get() = model.plans
    private val hub get() = model.hub

    fun handle(method: String, path: String, query: String, bodyText: String): Reply {
        val body = parseBody(bodyText) ?: return failure(400, "请求体不是 JSON", null, null)
        return try {
            route(method, path, query, body)
        } catch (error: MijiaFailure) {
            failure(if (error.kind == "notConnected") 409 else 400, error.message ?: "米家出错了", error.kind, error.extra)
        } catch (error: ServiceFailure) {
            Reply(400, jsonOf("error" to (error.message ?: "操作失败"), "kind" to "denied").toString())
        } catch (error: Exception) {
            Log.e(TAG, "api $method $path failed", error)
            Reply(500, jsonOf("error" to (error.message ?: "内部错误")).toString())
        }
    }

    private fun route(method: String, path: String, query: String, body: JSONObject): Reply {
        val get = method == "GET"
        val post = method == "POST"
        val put = method == "PUT"

        when (path) {
            "/api/app/info" -> if (get) return ok(jsonOf(
                "version" to VERSION,
                "services" to services(),
                "regions" to regions(),
            ))
            "/api/services" -> if (get) return ok(jsonOf("services" to services()))
            "/api/plan" -> {
                if (get) return ok(JSONObject().put("plan", plans.customPlan() ?: JSONObject.NULL))
                if (put || post) {
                    val plan = body.optJSONObject("plan") ?: body
                    if ((plan.optJSONArray("rooms")?.length() ?: 0) == 0) {
                        return failure(400, "户型至少要有一间房（rooms）", null, null)
                    }
                    runBlocking { withContext(Dispatchers.Main) { model.savePlan(plan) } }
                    return ok(jsonOf("ok" to true))
                }
            }

            /* AI 接入：Android 版暂不提供本机 AI 网关，面板仍按 fnOS 的形状显示为未开启 */
            "/api/agent" -> if (get) return ok(agentInfo())
            "/api/agent/start" -> if (post) return failure(400, "Android 版暂未开放 AI 接入", null, null)
            "/api/agent/stop" -> if (post) return ok(agentInfo())
            "/api/agent/permissions" -> if (post) return ok(agentInfo())
            "/api/agent/state" -> if (get) return ok(jsonOf(
                "running" to false, "at" to System.currentTimeMillis(), "changes" to JSONObject.NULL,
            ))

            /* 米家 */
            "/api/mijia/login" -> if (post) {
                val account = body.optString("account")
                val password = body.optString("password")
                val region = body.string("region") ?: "cn"
                val icode = body.string("icode")
                runBlocking { hub.mijia.client.login(account, password, region, icode) }
                runCatching { runBlocking { hub.mijia.client.devices() } }
                return ok(jsonOf("services" to services()))
            }
            "/api/mijia/captcha" -> if (post) {
                val image = runBlocking { hub.mijia.client.captcha(body.optString("path")) }
                return ok(jsonOf("image" to image))
            }
            "/api/mijia/verify/send" -> if (post) {
                val captcha = body.string("captcha") ?: body.string("icode")
                runBlocking { hub.mijia.client.sendVerifyCode(captcha) }
                return ok(jsonOf("sent" to true))
            }
            "/api/mijia/verify/code" -> if (post) {
                runBlocking { hub.mijia.client.verifyCode(body.optString("code")) }
                runCatching { runBlocking { hub.mijia.client.devices() } }
                return ok(jsonOf("services" to services()))
            }
            "/api/mijia/devices" -> if (get) {
                val client = hub.mijia.client
                if (client.cache.isEmpty()) runCatching { runBlocking { client.devices() } }
                val devices = JSONArray()
                for (item in runBlocking { client.serviceDevices() }) devices.put(item)
                return ok(jsonOf("devices" to devices, "errors" to JSONObject()))
            }
            "/api/mijia/read" -> if (post) {
                val ids = body.optJSONArray("ids")?.strings()?.toSet().orEmpty()
                val readings = JSONObject()
                if (ids.isNotEmpty()) {
                    for ((id, reading) in runBlocking { hub.mijia.client.read(ids) }) readings.put(id, reading)
                }
                return ok(jsonOf("readings" to readings))
            }
            "/api/mijia/send" -> if (post) {
                val kind = body.string("kind") ?: "light"
                val id = body.string("id") ?: ""
                val patch = body.optJSONObject("patch") ?: JSONObject()
                val state = body.optJSONObject("state") ?: JSONObject()
                runBlocking { hub.mijia.client.send(kind, id, patch, state) }
                return ok(jsonOf("ok" to true))
            }
            "/api/mijia/disconnect" -> if (post) {
                hub.mijia.disconnect()
                return ok(jsonOf("services" to services()))
            }

            /* Home Assistant */
            "/api/ha/connect" -> if (post) {
                runBlocking { hub.connectHomeAssistant(body.optString("url"), body.optString("token")) }
                return ok(jsonOf("services" to services(), "homeassistant" to hub.homeAssistant.info))
            }
            "/api/ha/disconnect" -> if (post) {
                hub.disconnect("homeassistant")
                return ok(jsonOf("services" to services()))
            }
            "/api/ha/devices" -> if (get) {
                val devices = JSONArray()
                for (item in runBlocking { hub.homeAssistant.devices() }) devices.put(item.json("homeassistant"))
                return ok(jsonOf("devices" to devices, "errors" to JSONObject()))
            }
            "/api/ha/read" -> if (post) {
                val ids = body.optJSONArray("ids")?.strings().orEmpty()
                val readings = runBlocking { hub.homeAssistant.read(ids.toSet()) }
                return ok(jsonOf("readings" to readingsJson(ids, readings)))
            }
            "/api/ha/send" -> if (post) {
                val entity = body.string("entity") ?: body.string("id") ?: ""
                val patch = body.optJSONObject("patch") ?: JSONObject()
                val state = body.optJSONObject("state") ?: JSONObject()
                runBlocking { hub.homeAssistant.send(DeviceKind.LIGHT, entity, patch, state) }
                return ok(jsonOf("ok" to true))
            }

            /* Philips Hue */
            "/api/hue/pair" -> if (post) {
                val host = body.optString("host")
                val name = body.string("name") ?: "Android"
                return try {
                    runBlocking { hub.pairHue(host, null, name) }
                    ok(jsonOf("services" to services(), "hue" to hub.hue.info))
                } catch (_: HueService.ButtonNotPressed) {
                    ok(jsonOf("waiting" to true))
                }
            }
            "/api/hue/disconnect" -> if (post) {
                hub.disconnect("hue")
                return ok(jsonOf("services" to services()))
            }
            "/api/hue/devices" -> if (get) {
                val devices = JSONArray()
                for (item in runBlocking { hub.hue.devices() }) devices.put(item.json("hue"))
                return ok(jsonOf("devices" to devices, "errors" to JSONObject()))
            }
            "/api/hue/read" -> if (post) {
                val ids = body.optJSONArray("ids")?.strings().orEmpty()
                val readings = runBlocking { hub.hue.read(ids.toSet()) }
                return ok(jsonOf("readings" to readingsJson(ids, readings)))
            }
            "/api/hue/send" -> if (post) {
                val id = body.string("id") ?: ""
                val patch = body.optJSONObject("patch") ?: JSONObject()
                runBlocking { hub.hue.send(DeviceKind.LIGHT, id, patch, JSONObject()) }
                return ok(jsonOf("ok" to true))
            }
        }
        return failure(404, "没有这个接口", null, null)
    }

    /** The three platforms the fnOS edition knows, in the shape the page expects. */
    private fun services(): JSONObject = JSONObject().apply {
        put("mijia", hub.mijia.info)
        put("homeassistant", hub.homeAssistant.info)
        val hue = hub.hue.info
        if (hub.hue.isConnected) hue.put("lights", hueLights())
        put("hue", hue)
    }

    /** How many lamps the bridge has, as the fnOS page shows next to its address ("… · 12 盏灯"). */
    @Volatile private var hueLightCount = -1
    @Volatile private var hueLightAt = 0L

    private fun hueLights(): Int {
        val now = System.currentTimeMillis()
        if (hueLightCount >= 0 && now - hueLightAt < 15_000) return hueLightCount
        val count = runCatching { runBlocking { hub.hue.devices() }.count { it.kind == DeviceKind.LIGHT } }.getOrNull()
        if (count != null) {
            hueLightCount = count
            hueLightAt = now
            return count
        }
        return if (hueLightCount >= 0) hueLightCount else 0
    }

    /** The saved home, for the page's `plans/custom.json` URL ("我的家"). */
    fun customPlan(): JSONObject? = plans.customPlan()

    private fun regions(): JSONObject = JSONObject().apply {
        for ((id, title) in MijiaClient.REGION_TITLES) put(id, title)
    }

    private fun agentInfo(): JSONObject = jsonOf(
        "running" to false,
        "path" to "",
        "startedAt" to null,
        "permissions" to jsonOf("control" to true, "edit" to true),
        "activity" to JSONArray(),
        "sessions" to JSONArray(),
        "version" to VERSION,
    )

    private fun readingsJson(ids: List<String>, readings: Map<String, DeviceReading>): JSONObject {
        val out = JSONObject()
        for (id in ids) {
            val reading = readings[id]
            out.put(id, if (reading == null) jsonOf("online" to false) else readingJson(reading))
        }
        return out
    }

    private fun readingJson(reading: DeviceReading): JSONObject = JSONObject().apply {
        put("online", reading.online)
        reading.light?.let { put("light", it) }
        reading.ac?.let { put("ac", it) }
        reading.features?.let { put("features", it) }
        reading.cover?.let { put("cover", it) }
        reading.temperature?.let { put("temperature", it) }
    }

    private fun parseBody(text: String): JSONObject? {
        if (text.isBlank()) return JSONObject()
        return try {
            JSONObject(text)
        } catch (_: JSONException) {
            null
        }
    }

    private fun ok(body: JSONObject) = Reply(200, body.toString())

    private fun failure(status: Int, message: String, kind: String?, extra: JSONObject?): Reply {
        val body = JSONObject().put("error", message)
        if (kind != null) body.put("kind", kind)
        if (extra != null) for (key in extra.keyList()) body.put(key, extra.get(key))
        return Reply(status, body.toString())
    }

    companion object {
        private const val TAG = "HouseControl"
        private const val VERSION = "1.5.7"
    }
}
