package dev.housecontrol.android.mijia

import dev.housecontrol.android.core.*
import okhttp3.Response
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

class MijiaFailure(val kind: String, message: String, val extra: JSONObject? = null) : Exception(message)

/**
 * Xiaomi cloud client, ported from the fnOS/Mac House Control implementation:
 * serviceLogin → serviceLoginAuth2 → location exchange, identity 2FA, ENCRYPT-RC4 signed APIs.
 */
class MijiaClient(private val dataDir: File) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val sessionFile = File(dataDir, "mijia.json")
    private val deviceFile = File(dataDir, "device.id")
    private var session: JSONObject? = null
    private var jar = LinkedHashMap<String, String>()
    private val pendingSign = HashMap<String, String>()
    private var pendingVerify: JSONObject? = null
    private val specs = HashMap<String, MiSpec>()
    private var urnIndex: Map<String, String>? = null
    var cache: List<MiDevice> = emptyList()
        private set

    var deviceId: String = loadDeviceId()
        private set

    val connected: Boolean get() = session != null

    init { load() }

    val info: JSONObject
        get() {
            val s = session ?: return jsonOf("connected" to false)
            val account = s.string("account") ?: s.string("userId") ?: ""
            val masked = if (account.length > 4) account.take(3) + "***" + account.takeLast(2) else account
            return jsonOf(
                "connected" to true, "account" to masked,
                "region" to (REGION_TITLES[s.string("region")] ?: s.string("region") ?: "cn"),
                "devices" to cache.size,
            )
        }

    companion object {
        val REGION_TITLES = mapOf("cn" to "中国大陆", "de" to "欧洲", "us" to "美国", "sg" to "新加坡", "i2" to "印度", "ru" to "俄罗斯")
        fun hostOf(region: String?) = if (region.isNullOrEmpty() || region == "cn") "api.io.mi.com" else "$region.api.io.mi.com"
        fun absolute(url: String) = if (url.startsWith("http")) url else "https://account.xiaomi.com$url"
        fun newDeviceId() = MijiaCrypto.newDeviceId()
    }

    private fun loadDeviceId(): String {
        val raw = runCatching { deviceFile.readText().trim() }.getOrDefault("")
        if (Regex("^[A-Za-z0-9]{6,32}$").matches(raw)) return raw
        val id = newDeviceId()
        saveDeviceId(id)
        return id
    }

    private fun saveDeviceId(id: String = deviceId) {
        try {
            deviceFile.parentFile?.mkdirs()
            deviceFile.writeText(id)
        } catch (_: Exception) { }
    }

    private fun adoptDeviceId() {
        val id = jar["deviceId"] ?: return
        if (id == deviceId || !Regex("^[A-Za-z0-9]{6,32}$").matches(id)) return
        deviceId = id
        saveDeviceId()
    }

    private fun load() {
        try {
            val raw = JSONObject(sessionFile.readText())
            if (raw.string("serviceToken") != null && raw.string("ssecurity") != null) session = raw
        } catch (_: Exception) { }
    }

    private fun save() {
        try {
            val s = session
            if (s == null) sessionFile.delete()
            else {
                sessionFile.parentFile?.mkdirs()
                sessionFile.writeText(s.toString())
            }
        } catch (_: Exception) { }
    }

    fun disconnect() {
        session = null
        jar.clear()
        pendingVerify = null
        cache = emptyList()
        specs.clear()
        save()
    }

    private fun cookieHeader(): String = jar.entries.joinToString("; ") { "${it.key}=${it.value}" }

    private fun absorbCookies(headers: okhttp3.Headers) {
        for (line in headers.values("Set-Cookie")) {
            val pair = line.split(";").firstOrNull() ?: continue
            val eq = pair.indexOf('=')
            if (eq > 0) jar[pair.substring(0, eq).trim()] = pair.substring(eq + 1).trim()
        }
    }

    private suspend fun hop(url: String, form: FormBody? = null, withCookie: Boolean = true): okhttp3.Response = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(url)
            .header("User-Agent", MijiaCrypto.userAgent(deviceId))
        if (withCookie && jar.isNotEmpty()) builder.header("Cookie", cookieHeader())
        if (form != null) builder.post(form) else builder.get()
        http.newCall(builder.build()).execute()
    }

    /** Follows 302s one hop at a time, keeping the Set-Cookie headers of every intermediate hop. */
    private suspend fun httpSend(url: String, form: FormBody? = null): okhttp3.Response {
        var current = url
        var body = form
        for (hop in 0 until 10) {
            val res = hop(current, body)
            absorbCookies(res.headers)
            adoptDeviceId()
            val location = res.header("Location")
            if (res.code < 300 || res.code >= 400 || location == null) return res
            current = absolute(location)
            body = null // 302 after POST turns into GET
        }
        throw MijiaFailure("server", "重定向次数太多，登录链异常")
    }

    private fun formOf(pairs: Map<String, String>): FormBody = FormBody.Builder().apply {
        for ((k, v) in pairs) addEncoded(k, MijiaCrypto.formEncode(v))
    }.build()

    private fun bodyJson(res: okhttp3.Response): JSONObject {
        val text = res.body?.string() ?: ""
        val cut = text.indexOf("&&&START&&&")
        val body = if (cut < 0) text else text.substring(cut + "&&&START&&&".length)
        return try { JSONObject(body) }
        catch (_: Exception) { throw MijiaFailure("server", "响应不是 JSON：${body.take(120)}") }
    }

    /** Login step 1 + 2 + location exchange; returns the saved session. */
    suspend fun login(account: String, password: String, region: String = "cn", icode: String? = null): JSONObject {
        val user = account.trim()
        if (user.isEmpty()) throw MijiaFailure("input", "请先填小米账号")
        if (password.isEmpty()) throw MijiaFailure("input", "请先填小米账号的密码")
        val zone = if (region in REGION_TITLES) region else "cn"
        if (!jar.containsKey("deviceId")) jar["deviceId"] = deviceId

        var sign = if (icode != null) pendingSign[user] else null
        if (sign == null) {
            val probe = bodyJson(httpSend("https://account.xiaomi.com/pass/serviceLogin?sid=xiaomiio&_json=true"))
            sign = probe.string("_sign") ?: throw MijiaFailure("server", "登录预检没有返回 _sign")
            pendingSign[user] = sign
        }
        val form = linkedMapOf(
            "sid" to "xiaomiio",
            "hash" to MijiaCrypto.md5Hex(password),
            "callback" to "https://sts.api.io.mi.com/sts",
            "qs" to "?sid=xiaomiio&_json=true",
            "user" to user,
            "_json" to "true",
            "_sign" to sign,
        )
        if (icode != null) form["icode"] = icode
        val step2 = bodyJson(httpSend("https://account.xiaomi.com/pass/serviceLoginAuth2", formOf(form)))
        val code = step2.optInt("code", -1)
        val location = step2.string("location")
        if (code != 0 || location == null) {
            step2.string("notificationUrl")?.let {
                val channels = beginVerification(it, user, password, zone)
                throw MijiaFailure("verify", "米家要求二次验证", jsonOf("verify" to channels))
            }
            step2.string("captchaUrl")?.let {
                throw MijiaFailure("captcha", "米家要求输入图形验证码", jsonOf("captcha" to absolute(it)))
            }
            val detail = step2.string("description") ?: step2.string("desc") ?: "登录被拒绝"
            throw MijiaFailure("denied", if (code == 70016 || code == 87001) detail else "$detail（$code）")
        }
        session = exchange(location, jsonOf(
            "userId" to (step2.string("userId") ?: ""),
            "ssecurity" to (step2.string("ssecurity") ?: ""),
            "passToken" to (step2.string("passToken") ?: ""),
            "cuserId" to (step2.string("cUserId") ?: ""),
            "region" to zone, "account" to user,
        ))
        pendingSign.remove(user)
        save()
        return session!!
    }

    private suspend fun exchange(location: String, base: JSONObject): JSONObject {
        httpSend(absolute(location))
        val token = jar["serviceToken"] ?: throw MijiaFailure("server", "登录成功但没拿到 serviceToken")
        return base.copy().apply {
            if (string("userId").isNullOrEmpty()) put("userId", jar["userId"] ?: "")
            put("serviceToken", token)
            put("savedAt", System.currentTimeMillis() / 1000)
        }
    }

    /** Returns a data:image/...;base64,... URL for the captcha image. */
    suspend fun captcha(pathname: String): String {
        val res = httpSend(absolute(pathname))
        val bytes = res.body?.bytes() ?: ByteArray(0)
        var type = res.header("Content-Type")?.substringBefore(";") ?: ""
        if (!type.startsWith("image/")) type = "image/png"
        return "data:$type;base64,${MijiaCrypto.b64(bytes)}"
    }

    private suspend fun beginVerification(rawUrl: String, account: String, password: String, region: String): List<JSONObject> {
        val url = absolute(rawUrl)
        httpSend(url)
        val context = url.substringAfter("context=", "").substringBefore("&")
        if (context.isEmpty()) throw MijiaFailure("server", "验证链接里没有 context，无法发起二次验证")
        val parsed = bodyJson(httpSend("https://account.xiaomi.com/identity/list?sid=xiaomiio&context=${MijiaCrypto.formEncode(context)}&_locale=en_US"))
        val listed = parsed.optJSONArray("options").strings().mapNotNull { it.toIntOrNull() }
        val preferred = if (parsed.has("flag")) parsed.optInt("flag") else null
        val options = if (listed.isNotEmpty()) listed else listOf(preferred ?: 4)
        val channels = listOf(4, 8).filter { it in options }.map {
            jsonOf("flag" to it, "isPhone" to (it == 4), "title" to (if (it == 4) "短信验证码" else "邮箱验证码"))
        }
        if (channels.isEmpty()) throw MijiaFailure("server", "这个账号要求的验证方式（${options.joinToString("、")}）不在短信/邮箱之列，暂时不支持")
        pendingVerify = jsonOf("account" to account, "password" to password, "region" to region,
            "options" to options, "preferred" to preferred, "flag" to JSONObject.NULL)
        return channels
    }

    suspend fun sendVerifyCode(captcha: String? = null) {
        val pending = pendingVerify ?: throw MijiaFailure("server", "没有进行中的二次验证")
        val preferred = pending.optInt("preferred", -1)
        val options = pending.optJSONArray("options").strings().mapNotNull { it.toIntOrNull() }
        val flag = pending.optInt("flag").takeIf { it == 4 || it == 8 }
            ?: (preferred.takeIf { it in options } ?: options.firstOrNull { it == 4 || it == 8 } ?: 4)
        pending.put("flag", flag)
        val channel = if (flag == 4) "Phone" else "Email"
        val probe = bodyJson(httpSend("https://account.xiaomi.com/identity/auth/verify$channel?_flag=$flag&_json=true"))
        if (probe.optInt("code", 0) != 0) throw MijiaFailure("server", "选择${if (flag == 4) "短信" else "邮箱"}验证失败，换个方式试试")
        val res = httpSend(
            "https://account.xiaomi.com/identity/auth/send${channel}Ticket?_dc=${System.currentTimeMillis()}",
            formOf(mapOf("_flag" to "$flag", "retry" to "0", "_json" to "true", "icode" to (captcha ?: ""))),
        )
        val body = bodyJson(res)
        val code = body.optInt("code", -1)
        if (code == 0) return
        if (code == 87001) {
            body.string("captchaUrl")?.let { throw MijiaFailure("captcha", "发码需要图形验证码", jsonOf("captcha" to absolute(it))) }
            throw MijiaFailure("denied", "发送验证码要图形验证码，但没有返回图片地址")
        }
        val detail = body.string("description") ?: body.string("desc") ?: ""
        val msg = when (code) {
            20024 -> "发送太频繁，小米把这条拦下来了。等一两分钟再重发；刚才那条验证码没有作废，直接填它也行"
            87011 -> "今天的验证码发送次数用完了，明天再试或改用另一种验证方式"
            else -> if (detail.isNotEmpty()) "发送验证码被拒：$detail（$code）" else "发送验证码被拒（$code），可以换个验证方式，或等一会儿再试"
        }
        throw MijiaFailure("denied", msg)
    }

    suspend fun verifyCode(rawCode: String): JSONObject {
        val pending = pendingVerify ?: throw MijiaFailure("server", "还没发送验证码")
        val flag = pending.optInt("flag").takeIf { it == 4 || it == 8 }
            ?: throw MijiaFailure("server", "还没发送验证码")
        val channel = if (flag == 4) "Phone" else "Email"
        val res = httpSend(
            "https://account.xiaomi.com/identity/auth/verify$channel?_dc=${System.currentTimeMillis()}",
            formOf(mapOf("_flag" to "$flag", "ticket" to rawCode.trim(), "trust" to "false", "_json" to "true")),
        )
        val body = bodyJson(res)
        val location = body.string("location")
        if (body.optInt("code", -1) != 0 || location == null) throw MijiaFailure("denied", "验证码不对或已过期，重新发一条再试")
        httpSend(absolute(location))
        jar["sdkVersion"] = "3.8.6"
        if (!jar.containsKey("deviceId")) jar["deviceId"] = deviceId
        adoptDeviceId()

        val step1 = bodyJson(httpSend("https://account.xiaomi.com/pass/serviceLogin?sid=xiaomiio&_json=true"))
        if (step1.optInt("code", -1) != 0 || step1.string("ssecurity") == null) {
            reloginAfterVerify(pending)?.let { return it }
            throw MijiaFailure("server", "二次验证已通过，但这台设备还没被小米放行（${step1.optInt("code", -1)}）。再登录一次通常就好了")
        }
        step1.string("location")?.let { httpSend(absolute(it)) }
        val token = jar["serviceToken"] ?: throw MijiaFailure("server", "二次验证通过但没拿到 serviceToken")
        session = jsonOf(
            "userId" to (step1.string("userId") ?: jar["userId"] ?: ""),
            "serviceToken" to token,
            "ssecurity" to (step1.string("ssecurity") ?: ""),
            "passToken" to (step1.string("passToken") ?: jar["passToken"] ?: ""),
            "cuserId" to (step1.string("cUserId") ?: jar["cUserId"] ?: ""),
            "region" to (pending.string("region") ?: "cn"),
            "account" to (pending.string("account") ?: ""),
            "savedAt" to System.currentTimeMillis() / 1000,
        )
        pendingVerify = null
        pendingSign.remove(pending.string("account"))
        save()
        return session!!
    }

    private suspend fun reloginAfterVerify(pending: JSONObject): JSONObject? {
        val account = pending.string("account") ?: return null
        val password = pending.string("password") ?: return null
        pendingVerify = null
        pendingSign.remove(account)
        kotlinx.coroutines.delay(800)
        return try {
            login(account, password, pending.string("region") ?: "cn")
        } catch (e: MijiaFailure) {
            if (e.kind == "verify") null else throw e
        }
    }

    /** Signed, RC4-encrypted call to /app<pathname>. */
    suspend fun call(pathname: String, body: Any): JSONObject = withContext(Dispatchers.IO) {
        val s = session ?: throw MijiaFailure("notConnected", "还没有登录米家账号")
        val ssecurity = s.string("ssecurity") ?: throw MijiaFailure("notConnected", "还没有登录米家账号")
        val nonce = MijiaCrypto.randomNonce()
        val signed = MijiaCrypto.signedNonce(ssecurity, nonce)
        val payload = MijiaCrypto.compactJSON(body)
        var params = listOf("data" to payload)
        val first = MijiaCrypto.signature(pathname, params, signed)
        params = (params + ("rc4_hash__" to first)).map { (k, v) -> k to MijiaCrypto.rc4Encrypt(signed, v) }
        val sign = MijiaCrypto.signature(pathname, params, signed)
        val formBuilder = FormBody.Builder().apply {
            for ((k, v) in params) addEncoded(k, MijiaCrypto.formEncode(v))
            addEncoded("signature", MijiaCrypto.formEncode(sign))
            addEncoded("ssecurity", MijiaCrypto.formEncode(ssecurity))
            addEncoded("_nonce", MijiaCrypto.formEncode(nonce))
        }
        val offset = -java.util.TimeZone.getDefault().rawOffset / 60000
        val signChar = if (offset < 0) '-' else '+'
        val tz = "GMT$signChar${"%02d".format(kotlin.math.abs(offset) / 60)}:${"%02d".format(kotlin.math.abs(offset) % 60)}"
        val cookie = listOf(
            "userId=${s.string("userId") ?: ""}",
            "yetAnotherServiceToken=${s.string("serviceToken")}",
            "serviceToken=${s.string("serviceToken")}",
            "locale=zh_CN", "timezone=$tz", "is_daylight=0", "dst_offset=0", "channel=MI_APP_STORE",
        ).joinToString("; ")
        val form = formBuilder.build()
        val req = Request.Builder()
            .url("https://${hostOf(s.string("region"))}/app$pathname")
            .post(form)
            .header("User-Agent", MijiaCrypto.userAgent(deviceId))
            .header("Cookie", cookie)
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("Accept-Encoding", "identity")
            .header("x-xiaomi-protocal-flag-cli", "PROTOCAL-HTTP2")
            .header("MIOT-ENCRYPT-ALGORITHM", "ENCRYPT-RC4")
            .build()
        val (code, text) = http.newCall(req).execute().use { it.code to (it.body?.string() ?: "") }
        if (code == 403) throw MijiaFailure("denied", "米家拒绝了这次请求（登录可能已过期，重新登录一次）")
        if (code != 200) throw MijiaFailure("server", "米家返回 $code")
        val plainText = text.trim()
        val plain = try { MijiaCrypto.rc4Decrypt(signed, plainText) }
        catch (_: Exception) { throw MijiaFailure("server", "响应解密失败") }
        try { JSONObject(plain) }
        catch (_: Exception) { throw MijiaFailure("server", "响应不是 JSON：${plain.take(120)}") }
    }

    suspend fun devices(): List<MiDevice> {
        val result = call("/home/device_list", mapOf(
            "getVirtualModel" to true, "getHuamiDevices" to 1,
            "get_split_device" to false, "support_smart_home" to true,
        ))
        cache = result.optJSONObject("result")?.optJSONArray("list").objects().mapNotNull { item ->
            val did = item.string("did") ?: return@mapNotNull null
            MiDevice(
                did = did,
                name = item.string("name") ?: item.string("model") ?: did,
                model = item.string("model") ?: "",
                online = if (item.has("isOnline")) item.optBoolean("isOnline", true) else true,
                room = item.string("room_name"),
                specURN = specFromExtra(item.string("extra")),
            )
        }
        return cache
    }

    private fun specFromExtra(extra: String?): String? {
        if (extra == null) return null
        return try {
            val obj = JSONObject(extra)
            val candidate = obj.string("model") ?: obj.optJSONObject("extra")?.string("model")
            candidate?.takeIf { it.startsWith("urn:miot-spec") }
        } catch (_: Exception) { null }
    }

    private suspend fun specURN(model: String): String? = try {
        val result = call("/miotspec/model", mapOf("model" to model))
        val r = result.optJSONObject("result")
        val raw = result.opt("result")
        val urn = (raw as? String) ?: (raw as? JSONObject)?.string("type")
        urn?.takeIf { it.startsWith("urn:") }
    } catch (_: Exception) { null }

    private suspend fun urnForModel(model: String): String? {
        if (urnIndex == null) {
            urnIndex = try {
                val res = http.newCall(Request.Builder().url("https://miot-spec.org/miot-spec-v2/instances?status=all").build()).execute().use { it }
                val root = JSONObject(res.body?.string() ?: "{}")
                val best = HashMap<String, Pair<String, Double>>()
                for (entry in root.optJSONArray("instances").objects()) {
                    val m = entry.string("model") ?: continue
                    val type = entry.string("type") ?: continue
                    if (!type.startsWith("urn:")) continue
                    val rank = entry.optDouble("ts", 0.0)
                    val seen = best[m]
                    if (seen == null || rank >= seen.second) best[m] = type to rank
                }
                best.mapValues { it.value.first }
            } catch (_: Exception) { emptyMap() }
        }
        return urnIndex?.get(model)
    }

    suspend fun spec(device: MiDevice): MiSpec? {
        val urn = device.specURN ?: specURN(device.model) ?: urnForModel(device.model) ?: return null
        specs[urn]?.let { return it }
        val res = try {
            val text = http.newCall(Request.Builder().url("https://miot-spec.org/miot-spec-v2/instance?type=${java.net.URLEncoder.encode(urn, "UTF-8")}").build()).execute().use { res: Response ->
                if (!res.isSuccessful) null else res.body?.string()
            } ?: return null
            JSONObject(text)
        } catch (_: Exception) { return null }
        val parsed = MijiaSpec.parseSpec(res, urn)
        parsed.role = MijiaSpec.roleOf(parsed)
        specs[urn] = parsed
        return parsed
    }

    /** All devices the editor may list, split into channels when a device has several services. */
    suspend fun serviceDevices(): List<JSONObject> {
        val list = cache.ifEmpty { devices() }
        val out = mutableListOf<JSONObject>()
        for (d in list) {
            val spec = try { spec(d) } catch (_: Exception) { null }
            val role = spec?.role ?: MijiaSpec.roleFromModel(d.model) ?: continue
            val channels = MijiaSpec.serviceOptions(spec, role)
            val targets: List<MiService?> = if (channels.isNotEmpty()) channels else listOf(null)
            for ((index, service) in targets.withIndex()) {
                val multi = targets.size > 1
                val id = if (multi) "${d.did}~${service?.iid}" else d.did
                val name = if (multi) "${d.name} ${index + 1}" else d.name
                val item = jsonOf(
                    "service" to "mijia", "id" to id, "name" to name,
                    "kind" to if (role == "sensor") "sensor" else role,
                    "online" to d.online, "capabilities" to emptyList<String>(), "detail" to "",
                )
                d.room?.let { item.put("room", it) }
                if (multi) item.put("channel", index + 1)
                when (role) {
                    "light" -> {
                        MijiaSpec.prop(service, "brightness")?.let { item.getJSONArray("capabilities").put("brightness") }
                        MijiaSpec.prop(service, "color-temperature")?.let { item.getJSONArray("capabilities").put("temp") }
                        MijiaSpec.prop(service, "color")?.let { item.getJSONArray("capabilities").put("color") }
                        val caps = item.getJSONArray("capabilities").strings()
                        item.put("detail", if (service?.type?.contains(":switch:") == true) "开关 · 只能开/关"
                        else "light · ${if (caps.isNotEmpty()) caps.joinToString(", ") else if (spec != null) "on/off" else "no spec"}")
                    }
                    "ac" -> {
                        val target = MijiaSpec.prop(service, "target-temperature")
                        if (target?.min != null && target.max != null) {
                            item.put("min", maxOf(target.min, 16.0)); item.put("max", minOf(target.max, 32.0))
                        }
                        item.put("detail", "air-conditioner · ${d.model}")
                    }
                    "cover" -> {
                        if (MijiaSpec.prop(service, "target-position") != null) item.getJSONArray("capabilities").put("position")
                        item.put("detail", "curtain · ${if (MijiaSpec.prop(service, "target-position") != null) "position" else "open/close"}")
                    }
                    "appliance" -> {
                        val caps = MijiaSpec.applianceCaps(service)
                        item.put("capabilities", caps)
                        item.put("detail", MijiaSpec.applianceLabel(service))
                        val target = MijiaSpec.prop(service, "target-temperature")
                        if (target?.min != null && target.max != null) {
                            item.put("min", target.min); item.put("max", target.max); item.put("unit", "°C")
                        }
                        val mode = MijiaSpec.prop(service, "mode")
                        if (mode != null && mode.choices.isNotEmpty()) {
                            val seen = HashSet<String>()
                            val modes = JSONArray()
                            for (choice in mode.choices) {
                                val label = MijiaSpec.choiceLabel(choice)
                                if (!seen.add(label)) continue
                                modes.put(jsonOf("value" to choice.value, "name" to label))
                            }
                            item.put("modes", modes)
                        }
                        val actions = MijiaSpec.applianceActions(spec).map {
                            jsonOf("id" to it.first, "label" to it.second)
                        }
                        if (actions.isNotEmpty()) item.put("actions", JSONArray(actions))
                        if (caps.isEmpty() && actions.isEmpty()) continue
                    }
                    else -> item.put("detail", MijiaSpec.sensorLabel(service))
                }
                out += item
            }
        }
        return out
    }

    /** Batch read of linked device ids (which may carry a "~siid" channel suffix). */
    suspend fun read(ids: Set<String>): Map<String, JSONObject> {
        val wanted = ids.map { raw ->
            val parts = raw.split("~", limit = 2)
            Triple(raw, parts[0], parts.getOrNull(1)?.toIntOrNull())
        }
        if (wanted.isEmpty()) return emptyMap()
        val dids = wanted.map { it.second }.toSet()
        val list = (cache.ifEmpty { devices() }).filter { it.did in dids }
        val queries = mutableListOf<JSONObject>()
        val plan = mutableListOf<Pair<MiDevice, MiSpec>>()
        for (d in list) {
            val spec = try { spec(d) } catch (_: Exception) { null } ?: continue
            val role = spec.role ?: continue
            val services = MijiaSpec.serviceOptions(spec, role).toMutableList()
            if (role == "ac") MijiaSpec.pickService(spec, "sensor", null)?.let { services += it }
            for (service in services) {
                for (p in service.properties.filter { it.readable }) {
                    queries += jsonOf("did" to d.did, "siid" to service.iid, "piid" to p.piid)
                }
            }
            if (services.isNotEmpty()) plan += d to spec
        }
        val values = HashMap<String, MutableMap<String, Any?>>()
        if (queries.isNotEmpty()) {
            val result = call("/miotspec/prop/get", mapOf("datasource" to 0, "params" to queries))
            for (row in result.optJSONArray("result").objects()) {
                if (row.optInt("code", -1) != 0) continue
                val did = row.string("did") ?: continue
                val map = values.getOrPut(did) { HashMap() }
                map["${row.optInt("siid")}.${row.optInt("piid")}"] = row.opt("value")
            }
        }
        val out = HashMap<String, JSONObject>()
        for ((raw, did, siid) in wanted) {
            val found = plan.firstOrNull { it.first.did == did } ?: continue
            val (device, spec) = found
            if (siid != null && MijiaSpec.serviceOptions(spec, spec.role).none { it.iid == siid }) continue
            out[raw] = MijiaSpec.readingOf(spec, values[did] ?: emptyMap(), device.online, siid)
        }
        return out
    }

    suspend fun send(kind: String, id: String, patch: JSONObject, state: JSONObject) {
        val parts = id.split("~", limit = 2)
        val did = parts[0]
        val siid = parts.getOrNull(1)?.toIntOrNull()
        val device = (cache.ifEmpty { devices() }).firstOrNull { it.did == did }
            ?: throw MijiaFailure("denied", "米家里找不到这台设备（可能已被移除）")
        val spec = spec(device) ?: throw MijiaFailure("denied", "取不到 ${device.name} 的能力描述")
        val acted = patch.string("action")?.let { action(did, spec, it) } ?: false
        val items = MijiaSpec.commandsOf(kind, spec, did, patch, state, siid)
        if (items.isEmpty()) {
            if (acted) return
            throw MijiaFailure("denied", "这台设备不支持该操作")
        }
        val result = call("/miotspec/prop/set", mapOf("params" to items))
        val rows = result.optJSONArray("result").objects()
        if (rows.isEmpty() || rows.any { it.optInt("code", -1) != 0 }) throw MijiaFailure("denied", "米家拒绝了这次操作")
    }

    private suspend fun action(did: String, spec: MiSpec, id: String): Boolean {
        val found = MijiaSpec.applianceActions(spec).firstOrNull { it.first == id }
            ?: throw MijiaFailure("denied", "这台设备没有「$id」这个动作")
        val result = call("/miotspec/action", mapOf("params" to jsonOf(
            "did" to did, "siid" to found.third.first, "aiid" to found.third.second, "in" to emptyList<Any>(),
        )))
        val code = result.optInt("code", result.optJSONObject("result")?.optInt("code", 0) ?: 0)
        if (code != 0) throw MijiaFailure("denied", "米家拒绝了这次操作（$code）")
        return true
    }
}

