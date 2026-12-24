package io.github.seewoassistant.auraunlock.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class BridgeStatus(
    val ok: Boolean,
    val locked: Boolean = false,
    val controllerReady: Boolean = false,
    val auth: Boolean = true,
    val version: String? = null,
    val deviceName: String? = null,
    val error: String? = null,
    val message: String? = null,
    val httpCode: Int = 0,
)

data class UnlockOutcome(
    val ok: Boolean,
    val locked: Boolean = false,
    val error: String? = null,
    val message: String? = null,
    val httpCode: Int = 0,
)

/**
 * 最小化的 HTTP 客户端。刻意不引入 OkHttp/Retrofit：
 * v0.1 只有 status 和 unlock 两个接口，HttpURLConnection 足够且体积更小。
 */
class BridgeApi(
    host: String,
    private val port: Int,
    private val token: String,
) {
    private val host: String = host.trim()
        .removePrefix("http://")
        .removePrefix("https://")
        .trimEnd('/')

    suspend fun status(): BridgeStatus = withContext(Dispatchers.IO) {
        val response = request("GET", "/api/v1/status")
        val json = parseJson(response.body)
        if (response.code in 200..299 && json?.optBoolean("ok") == true) {
            BridgeStatus(
                ok = true,
                locked = json.optBoolean("locked", false),
                controllerReady = json.optBoolean("controllerReady", false),
                auth = json.optBoolean("auth", true),
                version = json.optString("version").ifBlank { null },
                deviceName = json.optString("deviceName").ifBlank { null },
                httpCode = response.code,
            )
        } else {
            BridgeStatus(
                ok = false,
                error = json?.optString("error")?.ifBlank { null },
                message = json?.optString("message")?.ifBlank { null },
                httpCode = response.code,
            )
        }
    }

    suspend fun unlock(): UnlockOutcome = withContext(Dispatchers.IO) {
        val response = request("POST", "/api/v1/unlock")
        val json = parseJson(response.body)
        if (response.code in 200..299 && json?.optBoolean("ok") == true) {
            UnlockOutcome(
                ok = true,
                locked = json.optBoolean("locked", false),
                message = json.optString("message").ifBlank { null },
                httpCode = response.code,
            )
        } else {
            UnlockOutcome(
                ok = false,
                locked = json?.optBoolean("locked", false) ?: false,
                error = json?.optString("error")?.ifBlank { null },
                message = json?.optString("message")?.ifBlank { null },
                httpCode = response.code,
            )
        }
    }

    private fun request(method: String, path: String): HttpResult {
        if (host.isBlank()) throw IOException("host is empty")
        val url = URL("http://$host:$port$path")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 3_000
            readTimeout = 5_000
            useCaches = false
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            // auth=false 时桥不要求令牌；此时不发送空 header。
            if (token.isNotBlank()) {
                setRequestProperty("X-Aura-Token", token)
            }
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }

        try {
            if (method == "POST") {
                conn.doOutput = true
                conn.outputStream.use { it.write("{}".toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return HttpResult(code, body)
        } finally {
            conn.disconnect()
        }
    }

    private fun parseJson(body: String): JSONObject? {
        if (body.isBlank()) return null
        return runCatching { JSONObject(body) }.getOrNull()
    }

    private data class HttpResult(val code: Int, val body: String)
}
