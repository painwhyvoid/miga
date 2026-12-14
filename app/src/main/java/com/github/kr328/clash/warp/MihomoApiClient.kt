package com.github.kr328.clash.warp

import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Lightweight client for Mihomo local REST API (http://127.0.0.1:9090).
 */
object MihomoApiClient {
    private const val BASE_URL = "http://127.0.0.1:9090"

    suspend fun isControllerReachable(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val url = URL("$BASE_URL/version")
            val conn = (url.openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 500
                readTimeout = 500
                setRequestProperty("Connection", "close")
            }
            val code = conn.responseCode
            conn.disconnect()
            code in 200..299
        }.getOrDefault(false)
    }

    suspend fun waitControllerReachable(timeoutMs: Long = 3000L): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && currentCoroutineContext().isActive) {
            if (isControllerReachable()) return true
            delay(100)
        }
        return isControllerReachable()
    }

    suspend fun reloadConfigs(configFilePath: String? = null): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val url = URL("$BASE_URL/configs?force=true")
            val conn = (url.openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection).apply {
                requestMethod = "PUT"
                connectTimeout = 3000
                readTimeout = 5000
                doOutput = true
                setRequestProperty("Connection", "close")
                setRequestProperty("Content-Type", "application/json")
            }
            val body = if (!configFilePath.isNullOrBlank()) {
                "{\"path\":${WgToMihomoConverter.yamlQuote(configFilePath)}}"
            } else {
                "{}"
            }
            try {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
                val code = conn.responseCode
                if (code !in 200..299) {
                    error("PUT /configs returned HTTP $code")
                }
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun switchProxy(groupName: String, channelName: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val encodedGroup = URLEncoder.encode(groupName, "UTF-8").replace("+", "%20")
            val url = URL("$BASE_URL/proxies/$encodedGroup")
            val conn = (url.openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection).apply {
                requestMethod = "PUT"
                connectTimeout = 3000
                readTimeout = 3000
                doOutput = true
                setRequestProperty("Connection", "close")
                setRequestProperty("Content-Type", "application/json")
            }
            val body = "{\"name\":${WgToMihomoConverter.yamlQuote(channelName)}}"
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
            val code = conn.responseCode
            conn.disconnect()
            if (code !in 200..299) {
                error("Mihomo API returned HTTP $code for group $groupName")
            }
        }
    }

    suspend fun updateRuleProvider(providerName: String): Result<Unit> = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(providerName, "UTF-8").replace("+", "%20")
        val url = URL("$BASE_URL/providers/rules/$encoded")
        var lastError: Throwable? = null

        for (attempt in 1..3) {
            val attemptResult = runCatching {
                val conn = (url.openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection).apply {
                    requestMethod = "PUT"
                    connectTimeout = 10000
                    readTimeout = 15000
                    doOutput = true
                    setRequestProperty("Connection", "close")
                }
                try {
                    conn.outputStream.use { }
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        error("Failed to update rule provider $providerName: HTTP $code")
                    }
                } finally {
                    conn.disconnect()
                }
            }
            if (attemptResult.isSuccess) {
                return@withContext Result.success(Unit)
            }
            val err = attemptResult.exceptionOrNull()
            lastError = err
            if (err is IOException && attempt < 3) {
                AppLogger.core("Повтор ($attempt/2) обновления rule-provider $providerName после ${err.javaClass.simpleName}: ${err.message}")
                delay(250)
            } else {
                break
            }
        }
        Result.failure(lastError ?: IOException("Failed to update rule provider $providerName"))
    }

    suspend fun updateAllRuleProviders(names: Collection<String>): List<Pair<String, Result<Unit>>> {
        return names.map { it to updateRuleProvider(it) }
    }

    suspend fun getProxyDelay(
        proxyName: String,
        timeoutMs: Int = 3000,
        testUrl: String = "http://www.gstatic.com/generate_204",
    ): Int? = withContext(Dispatchers.IO) {
        runCatching {
            val encodedName = URLEncoder.encode(proxyName, "UTF-8").replace("+", "%20")
            val encodedUrl = URLEncoder.encode(testUrl, "UTF-8")
            val url = URL("$BASE_URL/proxies/$encodedName/delay?timeout=$timeoutMs&url=$encodedUrl")
            val conn = (url.openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs + 500
                readTimeout = timeoutMs + 1000
                setRequestProperty("Connection", "close")
            }
            val code = conn.responseCode
            val body = if (code in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                ""
            }
            conn.disconnect()
            if (code !in 200..299 || body.isBlank()) return@runCatching null
            val obj = JsonParser.parseString(body).asJsonObject
            obj.get("delay")?.asInt?.takeIf { it > 0 }
        }.getOrNull()
    }

    suspend fun streamTraffic(
        onSample: suspend (downBytesPerSec: Long, upBytesPerSec: Long) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val url = URL("$BASE_URL/traffic")
        val conn = (url.openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 3000
            readTimeout = 5000
            setRequestProperty("Connection", "close")
        }
        try {
            if (conn.responseCode !in 200..299) return@withContext
            conn.inputStream.bufferedReader().use { reader ->
                while (currentCoroutineContext().isActive) {
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (trimmed.isEmpty()) continue
                    runCatching {
                        val obj = JsonParser.parseString(trimmed).asJsonObject
                        val up = obj.get("up")?.asLong ?: 0L
                        val down = obj.get("down")?.asLong ?: 0L
                        onSample(down, up)
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }
}
