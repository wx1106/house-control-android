package dev.housecontrol.android.mijia

import dev.housecontrol.android.core.DeviceKind
import dev.housecontrol.android.core.DeviceReading
import dev.housecontrol.android.core.DeviceService
import dev.housecontrol.android.core.ServiceDevice
import dev.housecontrol.android.core.double
import dev.housecontrol.android.core.jsonOf
import dev.housecontrol.android.core.string
import org.json.JSONObject
import java.io.File

/** The Xiaomi cloud as a House Control platform: lights, ACs, curtains and sensors. */
class MijiaService(directory: File) : DeviceService {
    val client = MijiaClient(File(directory, "mijia"))

    override val id = "mijia"
    override val title = "米家"
    override val isConnected get() = client.connected
    override val info: JSONObject get() = client.info
    override var onChange: (() -> Unit)? = null

    override suspend fun devices(): List<ServiceDevice> = client.serviceDevices().map { d ->
        ServiceDevice(
            id = d.string("id")!!,
            name = d.string("name") ?: d.string("id")!!,
            kind = DeviceKind.of(d.string("kind")) ?: DeviceKind.LIGHT,
            room = d.string("room"),
            online = d.optBoolean("online", true),
            capabilities = d.optJSONArray("capabilities")?.let { caps ->
                (0 until caps.length()).mapNotNull { caps.optString(it).takeIf { s -> s.isNotEmpty() } }
            } ?: emptyList(),
            range = d.double("min")?.let { lo -> d.double("max")?.let { hi -> lo to hi } },
            detail = d.string("detail") ?: "",
        )
    }

    override suspend fun read(ids: Set<String>): Map<String, DeviceReading> =
        client.read(ids).mapValues { (_, r) ->
            DeviceReading(
                light = r.optJSONObject("light"),
                ac = r.optJSONObject("ac"),
                features = r.optJSONObject("features"),
                cover = r.optJSONObject("cover"),
                temperature = r.double("temperature"),
                online = r.optBoolean("online", true),
            )
        }

    override suspend fun send(kind: DeviceKind, id: String, patch: JSONObject, state: JSONObject) {
        client.send(kind.raw, id, patch, state)
    }

    override fun disconnect() = client.disconnect()

    /** The platforms the editor's connection screen can offer for this build. */
    companion object {
        const val REGION_TITLES_TEXT = "cn: 中国大陆 · de: 欧洲 · us: 美国 · sg: 新加坡 · i2: 印度 · ru: 俄罗斯"
    }
}
