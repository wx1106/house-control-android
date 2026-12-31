package dev.housecontrol.android.mijia

import dev.housecontrol.android.core.keyList
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64
import kotlin.math.floor

/** The wire protocol shared by the Mac/iPhone and fnOS versions of House Control. */
object MijiaCrypto {
    private val b64Encoder = Base64.getEncoder()
    private val b64Decoder = Base64.getDecoder()

    fun b64(bytes: ByteArray): String = b64Encoder.encodeToString(bytes)
    fun b64d(text: String): ByteArray = b64Decoder.decode(text.trim())

    fun sha256(input: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(input)
    fun sha1(input: ByteArray): ByteArray = MessageDigest.getInstance("SHA-1").digest(input)
    fun md5Hex(text: String): String = digestHex("MD5", text.toByteArray(Charsets.UTF_8)).uppercase()

    private fun digestHex(algorithm: String, input: ByteArray): String =
        MessageDigest.getInstance(algorithm).digest(input).joinToString("") { "%02x".format(it) }

    /** SHA-256(ssecurity || nonce), base64. */
    fun signedNonce(ssecurity: String, nonce: String): String =
        b64(sha256(b64d(ssecurity) + b64d(nonce)))

    /** SHA-1("POST&<pathname>&<k=v>&…&<signed_nonce>"), base64. */
    fun signature(pathname: String, params: List<Pair<String, String>>, signed: String): String {
        val parts = buildList {
            add("POST")
            add(pathname)
            for ((k, v) in params) add("$k=$v")
            add(signed)
        }
        return b64(sha1(parts.joinToString("&").toByteArray(Charsets.UTF_8)))
    }

    /** RC4 with the 1024-byte drop both sides perform before any data. */
    private fun rc4(key: ByteArray, data: ByteArray): ByteArray {
        val s = IntArray(256) { it }
        var j = 0
        for (i in 0..255) {
            j = (j + s[i] + (key[i % key.size].toInt() and 0xFF)) and 0xFF
            val t = s[i]; s[i] = s[j]; s[j] = t
        }
        var i = 0
        j = 0
        fun step(byte: Int): Int {
            i = (i + 1) and 0xFF
            j = (j + s[i]) and 0xFF
            val t = s[i]; s[i] = s[j]; s[j] = t
            return byte xor s[(s[i] + s[j]) and 0xFF]
        }
        repeat(1024) { step(0) }
        return ByteArray(data.size) { idx -> step(data[idx].toInt() and 0xFF).toByte() }
    }

    fun rc4Encrypt(signed: String, payload: String): String =
        b64(rc4(b64d(signed), payload.toByteArray(Charsets.UTF_8)))

    fun rc4Decrypt(signed: String, payload: String): String =
        String(rc4(b64d(signed), b64d(payload)), Charsets.UTF_8)

    /** 8 random bytes + the minutes since epoch as big-endian minimal bytes, whole thing base64. */
    fun randomNonce(): String {
        val raw = ByteArray(8).also { java.security.SecureRandom().nextBytes(it) }
        val minutes = floor(System.currentTimeMillis() / 60000.0).toLong()
        if (minutes <= 0) return b64(raw)
        var hex = minutes.toString(16)
        if (hex.length % 2 != 0) hex = "0$hex"
        val time = ByteArray(hex.length / 2) { idx ->
            hex.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
        return b64(raw + time)
    }

    /** Percent-encode everything except RFC 3986 unreserved characters. */
    fun formEncode(value: String): String {
        val out = StringBuilder()
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            val c = byte.toInt() and 0xFF
            val ch = c.toChar()
            if (c < 0x80 && (ch.isLetterOrDigit() || ch in "-._~")) out.append(ch)
            else out.append("%%%02X".format(c))
        }
        return out.toString()
    }

    /** Compact JSON with keys sorted recursively: the signature is order-sensitive. */
    fun compactJSON(value: Any?): String = when (value) {
        null -> "null"
        is Map<*, *> -> value.entries.sortedBy { it.key.toString() }
            .joinToString(",", "{", "}") { "${quote(it.key.toString())}:${compactJSON(it.value)}" }
        is Collection<*> -> value.joinToString(",", "[", "]") { compactJSON(it) }
        is Array<*> -> value.joinToString(",", "[", "]") { compactJSON(it) }
        is JSONObject -> compactJSON(value.keyList().associateWith { value.opt(it).let { v -> if (v === JSONObject.NULL) null else v } })
        is JSONArray -> compactJSON((0 until value.length()).map { value.opt(it).let { v -> if (v === JSONObject.NULL) null else v } })
        is String -> quote(value)
        is Boolean -> value.toString()
        is Number -> value.toString()
        else -> quote(value.toString())
    }

    private fun quote(s: String): String = buildString {
        append('"')
        for (ch in s) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
        append('"')
    }

    fun newDeviceId(): String = buildString {
        val alphabet = "ABCDEF"
        repeat(13) { append(alphabet[java.security.SecureRandom().nextInt(alphabet.length)]) }
    }

    fun userAgent(deviceId: String) =
        "Android-7.1.1-1.0.0-ONEPLUS A3010-136-$deviceId APP/xiaomi.smarthome APPV/62830"
}
